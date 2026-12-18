# Semantic search and safe reindexing

Semantic search finds passages by meaning, alongside the existing BM25 keyword search and RRF merge. It uses a second pgvector index; original PDFs/DOCX/TXT, pages, OCR text, chunk IDs, source checksums, legacy vectors and saved citations remain intact. Spring AI remains the Java orchestration layer. There is no additional vector database or LangChain/LangGraph service.

## Local setup

The ordinary startup still needs no paid AI service and defaults to the existing development embeddings/chat. To enable genuine local semantic embeddings:

```bash
python3 infra/enable_semantic.py
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml build semantic backend frontend
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml up -d
```

On a resource-constrained machine, build one service at a time. The helper creates ignored `.env.semantic` with a fresh private service token and mode 0600; it never overwrites an existing file or changes `.env`. This token authenticates the private local model service; it is not a third-party API key. Keep using both env/Compose files for later starts so the semantic settings persist. The semantic container has no published host port, runs as an unprivileged user with a read-only root filesystem, 512 MiB memory cap and bounded CPU/request concurrency. It downloads only public model data at image build; document inference runs locally. Remote answer providers still receive selected context when configured.

Open a collection and click **Enable semantic search**. A background rebuild shows actual indexed/total passage counts. **Search by meaning → Find passages** returns source passages that can be opened in the existing viewer. It makes no chat-model call and labels results as passages rather than generated answers. **Ask this collection** and saved chat automatically use the semantic profile once its complete generation is published.

For natural-language answers, configure the already-supported OpenRouter adapter privately in `.env`:

```dotenv
LLM_PROVIDER=openrouter
OPENROUTER_API_KEY=
OPENROUTER_MODEL=
```

Supply your actual key/model locally, then recreate the backend. The selected model must support the JSON response contract described in [RAG](rag.md). Chat and embedding configuration are independent. Enabling embeddings does not turn the mock chat fixture into a real language model. No key or model is invented, and a real provider never silently switches to mock on failure.

After supplying your actual OpenRouter key/model locally, recreate the backend:

```bash
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml up -d --force-recreate backend
```

Do **not** change the original `EMBEDDING_PROVIDER` to migrate existing documents: that profile guard still prevents incompatible global vector changes. The additive semantic index avoids deleting or re-uploading your files.

## Configuration

| Variable | Default | Meaning |
| --- | --- | --- |
| `SEMANTIC_EMBEDDING_PROVIDER` | `disabled` | `disabled`, `local`, or `openai-compatible` |
| `SEMANTIC_EMBEDDING_BASE_URL` | `http://semantic:8081` | Local private service, loopback, or HTTPS remote embedding endpoint |
| `SEMANTIC_EMBEDDING_API_KEY` | empty | Generated local service token, or the configured remote embedding key |
| `SEMANTIC_EMBEDDING_MODEL` | `all-MiniLM-L6-v2-1110a243-windowed-v1` | Explicit embedding model identity |
| `SEMANTIC_EMBEDDING_DIMENSIONS` | `384` | Must match actual model output; local mode requires 384 |
| `SEMANTIC_WORKER_ENABLED` | `true` | Background indexing; disabled in integration fixtures |

Local mode accepts only the exact private `semantic:8081` service or loopback endpoints; the general remote adapter retains HTTPS/loopback restrictions. Local mode requires the pinned model/dimensions and a private token of at least 32 characters. There is no API for users or document contents to choose endpoint URLs or provider secrets.

## Model and dependencies

The CPU service uses quantized ONNX **sentence-transformers/all-MiniLM-L6-v2**, pinned repository revision `1110a243fdf4706b3f48f1d95db1a4f5529b4d41`. Download and startup both verify SHA-256 for model and tokenizer. Files are data only; no remote model code, pickle, PyTorch runtime or GPU is loaded. Direct and transitive Python dependencies are pinned in `semantic/requirements.lock.txt`.

Mean pooling and L2 normalization follow the [official model card](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2). The ONNX artifact is `onnx/model_quint8_avx2.onnx` (23,046,789 bytes), optimized for the tested x86 CPU environment. Bounded 254-content-token windows cover all text in a chunk; length-weighted pooling then normalizes one 384-dimensional vector. Long chunks are not silently truncated to the first window. This aggregation has its own `windowed-v1` model identity and is not asserted to equal sentence-transformers’ default truncating pipeline. See [ONNX Runtime](https://onnxruntime.ai/docs/api/python/api_summary.html) and [Tokenizer API](https://huggingface.co/docs/tokenizers/python/latest/api/reference.html). The model’s Apache-2.0 metadata/license is linked from its model repository.

This is an English-focused model, not a guarantee of retrieval accuracy. Similarity is a measured cosine score, not an accuracy percentage. Existing retrieval thresholds, BM25, RRF and optional Cohere settings still apply. Reranking is not required for local startup.

## Index integrity and failure behavior

Flyway V9 adds owner-consistent semantic jobs/vectors with cascading chunk/collection foreign keys and a `search_chunks` view. Jobs embed canonical existing chunks in batches of 32. Each generation is separate from the currently published generation. Provider calls hold no database locks; publication validates ownership/readiness, source text fingerprints, vector count/dimensions/finite nonzero values, current job token and five-minute lease.

Only a complete generation becomes active, in one transaction. Failed/cancelled/stale jobs cannot replace the active generation. Upload publication takes the collection lock so semantic publication cannot race a document commit. New READY documents queue an enabled semantic collection for rebuilding. While coverage is incomplete or a changed target requires rebuilding, the original search index remains available and responses report the actual legacy profile/development mode. A failed rebuild retains a complete old semantic generation when it still covers the current corpus; otherwise the UI explicitly shows original search availability. Provider failure during a semantic query returns a safe error, not an invented answer.

Deleting a chunk/document/collection cascades semantic vectors. Disabling semantic search cancels the token and removes only semantic vectors; source files and original search remain. Citation checks reread the active profile and canonical content after generation, rejecting a changed/deleted/disabled source snapshot. Saved citations retain their original document/chunk/page identity.

Index workers use bounded leases, resumable staging and up to three interrupted attempts. Requests to rebuild are owner-scoped and limited to ten per user/hour; duplicate in-progress rebuilds are idempotent. Source search shares the configured per-user question quota and has a two-request process concurrency bound. The model service serializes inference and returns 503 when busy. Progress counts come from actual stored vectors, never a timer.

## API

All endpoints require authentication and collection ownership; mutations retain CSRF protections.

| Endpoint | Purpose |
| --- | --- |
| `GET /api/collections/{id}/search/status` | Configuration, effective mode, progress, job errors and answer-provider mode; no secrets |
| `POST /api/collections/{id}/search/reindex` | Queue/enable a staged index; HTTP 202 |
| `DELETE /api/collections/{id}/search/semantic` | Cancel/disable semantic indexing; originals retained |
| `POST /api/collections/{id}/search` | `{ "question": "yearly vacation allowance" }` → validated source passages |

Question length is 1–2000 characters. Source results contain backend-constructed document/chunk IDs, name, actual page/range/kind, excerpt and measured similarity. They are not LLM-provided citations or an AI answer.

## Verification and limits

`SemanticSearchIT` covers staging/promotion, original preservation, RAG routing/citations, ownership/authentication/input validation, partial failure/retry, retained old generations, new uploads, deletion/cancellation races, invalid vectors, expired leases, configuration errors and rebuild quotas. Python model tests exercise real inference, paraphrase ranking, protocol/auth/batch/base64 handling, busy responses and complete window coverage. Browser checks cover source opening, semantic activation/rebuild, paraphrase search, mobile layout and existing document/chat workflows.

A successful semantic match does not establish answer entailment or a calibrated AI quality score. Live OpenRouter connectivity/answer quality requires an actual configured key/model and separate verification. Whole-book totals still need a dedicated complete-corpus counting method; top-k passages do not prove an exact total. Existing upload/parser/OCR limits remain.

Actual results, backup/preservation evidence and remaining prerequisites are recorded in [phase status](phase-status.md), with private logs/screenshots under ignored `infra/reports/semantic-search/`.

## Repeatable checks

Run from the repository root, sequentially on a constrained machine. The backend commands cover every current test class; the offline flag assumes dependencies are cached. Integration tests require Docker. Browser checks create isolated synthetic accounts and remove their collections; remove exact synthetic accounts only after checking they own no remaining content. Python evaluation tests require the evaluation dependencies/PYTHONPATH described in its README.

```bash
MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -DreuseForks=true -DforkCount=1 '-DargLine=-Xmx384m -XX:MaxDirectMemorySize=96m -XX:MaxMetaspaceSize=256m -XX:ActiveProcessorCount=2' test
for test_group in HybridRagIT,RagIT,Bm25MigrationIT ChatIT,AuthCollectionsIT,DatabaseIT,SemanticSearchIT DocumentIngestionIT,EvaluationIT,SecurityHardeningIT; do
  MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -DreuseForks=false -DforkCount=1 '-DargLine=-Xmx384m -XX:MaxDirectMemorySize=96m -XX:MaxMetaspaceSize=256m -XX:ActiveProcessorCount=2' -Dit.test="$test_group" failsafe:integration-test failsafe:verify || exit 1
done
npm --prefix frontend run build
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
PYTHONPATH=evaluation python3 -m unittest discover -s evaluation/tests -v
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml exec -T semantic python -m unittest test_server -v
python3 infra/tests/semantic_search_smoke.py
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml ps
curl --fail http://localhost:5173/api/health
curl --fail http://localhost:58080/api/health
```

The local HTTP service accepts bounded Spring AI chunked requests and Content-Length requests, rejecting ambiguous framing. These protocol checks were added after a real browser upload/reindex check exposed an initial HTTP 413 incompatibility; the final real-model/browser rerun passed. No live chat-provider or Ragas quality score is inferred from these checks.
