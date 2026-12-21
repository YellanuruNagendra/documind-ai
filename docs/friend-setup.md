# DocuMind AI — Start Here

Source snapshot packaged on December 18, 2026. Extract the ZIP first and open a terminal inside the `DocuMind-AI` folder. This is the complete current source snapshot, not a patch that requires earlier versions.

## What is included

- React/TypeScript UI with self-hosted Plus Jakarta Sans typography, Lucide icons, responsive cards/buttons, animations and upload progress.
- Java 21/Spring Boot/Spring AI backend, authentication, private collections, PDF/DOCX/TXT ingestion, chat/history, feedback, source viewer, validated citations and insufficient-evidence abstention.
- PostgreSQL/pgvector and Flyway migrations V1–V9; vector/BM25 hybrid retrieval with RRF and optional reranking.
- 30 MiB uploads, bounded local Tesseract OCR and optional local semantic embeddings with safe per-collection reindexing.
- Docker build/startup files, tests, documentation and Python evaluation utility with a 60-case synthetic curated corpus and explicitly labeled mock example reports.
- The original implementation specification and third-party font/model notices.

Private `.env` files, API keys, database backups/volumes, user-uploaded books, accounts, chats, local test logs/screenshots, dependency installations and compiled output are excluded. Synthetic evaluation PDF/DOCX/TXT fixtures are included intentionally. This package starts with a fresh database; it does not migrate the sender's private data.

## Start locally without paid services

Install Docker Engine/Desktop with Compose v2 and Python 3. The container builds install Java/Node dependencies; a host Java/Maven/Node installation is not needed for this Docker startup. First builds require internet access. Docker must be running.

From the extracted `DocuMind-AI` directory:

```bash
python3 infra/init_env.py --database-port 55432 --backend-port 58080 --frontend-port 5173
python3 infra/enable_semantic.py
```

These helpers generate your own private credentials and refuse to overwrite existing configuration. If Python is named `python` on your system, use that command instead. If a selected port is occupied, choose another before creating `.env`.

Build one service at a time on machines with limited memory:

```bash
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml build semantic
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml build backend
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml build frontend
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml up -d
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml ps
```

The semantic model is downloaded and hash-verified during its image build; the model weights are not bundled in the ZIP. Its quantized model was tested on an x86 CPU; ARM compatibility is not verified. For basic startup without that optional service, use `docker compose --env-file .env -f infra/compose.yaml up --build -d` instead.

Open http://localhost:5173 and register a new account. Create a collection, upload documents, wait for READY, then click **Enable semantic search** and wait for **Semantic + keyword search active**. **Search by meaning** finds source passages using the actual local embedding model. Original files do not need to be re-uploaded for reindexing. The PDF parser and OCR have additional bounds; see `docs/ingestion.md` and `docs/ocr.md` for large books.

## Free OpenRouter answers

Default chat mode is a deterministic mock for development. It is limited and does not establish AI answer quality. Semantic passage search works independently of this chat setting.

For free hosted answers, create an OpenRouter account and your own key at https://openrouter.ai/settings/keys. Update only these existing entries in your generated `.env`:

```dotenv
LLM_PROVIDER=openrouter
OPENROUTER_API_KEY=YOUR_OWN_KEY
OPENROUTER_MODEL=openrouter/free
```

`YOUR_OWN_KEY` is a placeholder: replace it privately. Use `openrouter/free` on its own, which routes among free models. Do not substitute the paid model examples elsewhere in historical documentation. Keep `RAG_RERANK_ENABLED=false`; the optional Cohere integration is not needed. Local semantic embeddings need no paid API key. Never share your private `.env`.

Recreate the backend after editing:

```bash
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml up -d --force-recreate backend
```

Free OpenRouter models have request limits and variable availability. DocuMind can make multiple calls per question for generation, verification and follow-ups. Review current details at https://openrouter.ai/openrouter/free and https://openrouter.ai/docs/api_reference/limits. Real-provider output-format compatibility, answers and citations must be checked with your actual credentials. No live OpenRouter or Ragas quality result is included or claimed.

## Free Gemini answers with automatic Groq fallback

You need one free API key from each provider. Keep both keys only in your private `.env`; never paste them into chat or commit them.

1. **Gemini key:** open https://aistudio.google.com/apikey, sign in, click **Create API key**, and copy the key. In the model list, choose a current free Flash-Lite model (for example `gemini-3.5-flash-lite` if it is available in your account).
2. **Groq key:** open https://console.groq.com/keys, sign in, click **Create API Key**, copy the key, and choose a current production model from https://console.groq.com/docs/models (for example `openai/gpt-oss-120b`). Groq's site may show paid **Developer plan** prices, but creating a key uses the default **Free plan** and does not require upgrading or adding a payment method. As of December 18, 2026, Groq's official Free-plan limits for `openai/gpt-oss-120b` are 10 requests/minute, 100 requests/day, 8,000 tokens/minute and 200,000 tokens/day at the organization level; exceeding any limit returns HTTP 429. Check your exact limits at https://console.groq.com/settings/limits. Limits change, so treat these as current guidance rather than a guarantee.
3. Update these entries in `.env` (replace both placeholders with your real keys):

```dotenv
LLM_PROVIDER=gemini
GEMINI_API_KEY=YOUR_GEMINI_KEY
GEMINI_MODEL=gemini-3.5-flash-lite
GROQ_API_KEY=YOUR_GROQ_KEY
GROQ_MODEL=openai/gpt-oss-120b
GROQ_BASE_URL=https://api.groq.com/openai
LLM_FALLBACK_PROVIDER=groq
LLM_FALLBACK_COOLDOWN_SECONDS=60
LLM_TIMEOUT_SECONDS=30
RAG_REQUESTS_PER_MINUTE=4
```

The backend tries Gemini first. If Gemini returns a rate-limit/quota error (HTTP 429), a 5xx, a transport failure, malformed structured output, or answerable claims whose citations fail validation, it retries transient errors once, then automatically uses Groq for that validated operation. A valid Gemini abstention or valid “unsupported” grounding verdict is respected and never re-asked to Groq. Gemini is skipped for 60 seconds after a failure, then tried again automatically on the next request. Citation validation and the separate grounding check still run normally; a failed grounding verdict never falls back to a mock answer. Each answer shows the provider/model actually used, including when Groq handled the request as fallback.

Recreate the backend after editing `.env`:

```bash
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml up -d --force-recreate backend
```

Check that the backend starts and is healthy:

```bash
curl --fail http://localhost:58080/api/health
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml logs --tail=100 backend
```

If startup fails, check for a missing/blank `GEMINI_API_KEY`, `GEMINI_MODEL`, `GROQ_API_KEY` or `GROQ_MODEL`, or a fallback provider equal to the primary. Free tiers have daily/rate limits and model names can change; if Google AI Studio or Groq Console shows a different available free model ID, use that exact ID in `.env`. Keeping `RAG_REQUESTS_PER_MINUTE=4` leaves headroom because each answered question normally makes two model calls and Gemini/Groq free limits are measured per minute/day. Live answer quality and compatibility still need to be checked with your actual keys.

## Verification and known limits

The last completed implementation verification was December 14, 2026: 218 backend tests (114 unit/component + 104 integration), 48 Python tests (6 semantic service + 5 infrastructure + 37 evaluation), 10 browser scripts and frontend production build passed. Four containers were healthy on that machine at that time. Packaging on December 18 verifies archive integrity, file hashes and exclusion of private configuration; it does not repeat application tests or prove deployment on another computer. Older phase reports record historical counts; the latest entry in `docs/phase-status.md` is authoritative for that implementation run.

For exact test/build commands, see `docs/semantic-search.md`, `README.md` and `evaluation/README.md`. Java tests on the host require Java 21, Maven, Docker, Tesseract English data and the fonts described in the OCR guide; frontend host builds require the Node/npm versions documented in README. Live evaluation requires separately configured judge/embedding credentials; mock report scores are not semantic quality scores.

Whole-book exact counting is not implemented. Top-k retrieval cannot prove the total number of shortcuts throughout a book. OCR accuracy, broad semantic answer quality and public production deployment remain subject to the documented acceptance limits. Public hosting requires the TLS/origin/cookie/secret/database setup in `docs/deployment.md`; the default Compose stack is for loopback local use.

Stop without deleting data:

```bash
docker compose --env-file .env --env-file .env.semantic -f infra/compose.yaml -f infra/compose.semantic.yaml down
```

Keep using both env/Compose files for future semantic-enabled starts. Do not add `-v` unless you intend to delete the database and uploaded files.

## Package contents and integrity

`MANIFEST.sha256` lists a SHA-256 hash for every included payload file. `PACKAGE-INFO.json` describes this source package. A checksum file next to the ZIP verifies the whole archive. All included source/assets are taken from the shared workspace at packaging time, with generated/private directories excluded. Review `docs/phase-status.md` for implementation history and `SECURITY.md` for security guidance.
