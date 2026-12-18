# Hybrid retrieval and optional reranking (Phase 5)

The stateless question API now uses owner-scoped vector retrieval plus BM25 by default. The approved Phase 4 generation, grounding check, citation validation and exact abstention remain active. Phase 6 now adds [saved chat/history, follow-ups, page viewing and feedback](chat.md). Phase 7 now provides [offline Ragas evaluation](../evaluation/README.md), separate from live retrieval requests.

## BM25 storage and scoring

Flyway V5 adds a stored generated `document_chunks.bm25_stats` column. A single immutable SQL tokenizer splits text into Unicode alphanumeric runs and lowercases them using the database locale. It stores uncapped term frequencies and total token count. Hyphens/apostrophes split terms; there is no stemming, synonym expansion, phrase matching or stop-word removal. Query text uses the same tokenizer, with at most 64 distinct terms in lexical order; repeated query terms count once. SQL parameters carry all user text.

Adding the generated column backfills existing chunks; new inserts/text updates recompute statistics atomically. Deleting a chunk removes its statistics with the row. No external keyword database, background indexing job or extension is installed. V1–V4 are unchanged. The migration rewrites/backfills the chunk table and needs a table lock and additional storage; plan a maintenance window for a large existing corpus.

Scoring is actual BM25, not `ts_rank`. Each chunk is one corpus item:

```text
score(q,d) = sum over matching distinct query terms t:
  ln(1 + (N - df(t) + 0.5) / (df(t) + 0.5))
  * tf(t,d) * (k1 + 1)
  / (tf(t,d) + k1 * (1 - b + b * dl(d) / avgdl))
```

`N`, document frequency `df` and average chunk length `avgdl` use only the authenticated owner's selected collection, READY documents and compatible embedding profiles. Other users, other collections, pending/deleting documents and incompatible profiles do not contribute even to corpus statistics. Scope filters are materialized before score/vector evaluation. Empty corpora/queries return no keyword hits. The default candidate count is 20. Results include actual query cosine similarity even for keyword hits below the vector threshold.

This implementation computes exact scoped corpus statistics in SQL with a ten-second transaction timeout and existing scope indexes. It scans scoped chunk statistics; it is not an inverted-index search engine and no large-corpus latency/throughput claim is made. Vector search also remains exact, without an ANN index.

## Hybrid merge and evidence selection

1. Authenticate/check collection ownership and reserve the existing question quota before query embedding or remote calls. An empty collection skips providers.
2. Retrieve vector and BM25 top-K lists within the same scope/profile. Validate source metadata before any passage is disclosed to a reranker.
3. Keep vector hits meeting `RAG_MIN_SIMILARITY` and keyword hits meeting `RAG_BM25_MIN_SCORE`. A keyword hit does **not** need to meet the cosine cutoff. This lets exact identifiers survive weak vector similarity.
4. Deduplicate by chunk UUID, once per list and across lists. Distinct source chunks remain distinct even when their text is identical. Inconsistent snapshots for one UUID fail closed.
5. Use equal-weight reciprocal rank fusion: `fusionScore = sum(1 / (RAG_RRF_K + eligibleListRank))`. Rank starts at one after filtering. Raw cosine and BM25 scores are not added. Sort descending, break ties by chunk UUID, and cap at `RAG_HYBRID_TOP_K`.
6. If configured, rerank the merged candidates. Otherwise retain fusion order without a remote call. Apply the rerank score cutoff when enabled.
7. Select up to the existing context limit and character budget, then enforce minimum evidence. Generation and its separate grounding check use only these excerpts. Current sources/ownership are validated again before returning generated text/citations, including when deletion occurs during reranking.

`RAG_HYBRID_ENABLED=false` retains vector-only mode; reranking can independently be enabled for its vector candidates. Failure of embeddings, SQL or an enabled reranker does not silently switch retrieval modes. Enabled reranker failures return safe errors rather than a fabricated evidence abstention.

## Cohere configuration

Startup defaults to hybrid retrieval with reranking **disabled**, requiring no paid service. To enable Cohere, set these privately in `.env` and recreate the backend:

```dotenv
RAG_RERANK_ENABLED=true
RERANK_PROVIDER=cohere
COHERE_API_KEY=
COHERE_RERANK_MODEL=
```

Supply your own compatible model identifier and key; no mandatory paid model or fabricated key is provided. Enabled reranking fails startup if the selected provider/key/model or bounded settings are invalid. Disabling reranking requires no key/model, performs no network request and does not produce mock relevance scores. `Reranker` is an interface; a Sentence Transformers service could implement it later but is not installed or required.

The Java adapter calls Cohere's v2 `/v2/rerank` endpoint with the selected model, query, bounded plain-text passages, `top_n` and `max_tokens_per_doc`. Only passage text is sent: backend names, owner/document/chunk IDs and page metadata are not added. Uploaded text itself may contain sensitive information. Enabling a remote provider sends this text and the question to that provider; application deletion cannot retract data already sent.

The default base is `https://api.cohere.com`. An administrator-controlled override requires HTTPS, except loopback HTTP for local fixtures; credentials/query/fragment in the URL are rejected. Redirects are disabled. The adapter sends at most 100 passages, each at most 4000 characters with intact Unicode boundaries. Cohere may truncate passages further to its token bound. Connect timeout is three seconds; read timeout defaults to ten seconds (allowed 1–15). HTTP 429/5xx and connection/read failures get at most two attempts with 250ms backoff. Other non-200 responses do not retry. Response bodies are limited to 64 KiB, and provider errors, prompts and keys are not logged by this path.

Every returned result must have a unique, in-range integer index and a finite numeric relevance score in `[0,1]`, with the expected result count. Numeric strings, duplicate indices/JSON keys, trailing JSON and oversized/malformed bodies are rejected. Results map back to the exact submitted candidate snapshot; echoed provider documents or source metadata are ignored. Relevance scores are provider outputs, not answer confidence or proof of entailment. Outages return `503 RERANK_PROVIDER_UNAVAILABLE`; invalid output returns `502 INVALID_RERANK_RESPONSE`. There is no silent fallback.

| Variable | Default | Meaning |
| --- | --- | --- |
| RAG_HYBRID_ENABLED | true | BM25 + vector fusion; false retains vector-only mode |
| RAG_BM25_TOP_K | 20 | Keyword candidates, 1–100 |
| RAG_HYBRID_TOP_K | 40 | Unique fused candidates, 1–100 |
| RAG_BM25_K1 | 1.2 | Term-frequency saturation, greater than zero and at most 3 |
| RAG_BM25_B | 0.75 | Length normalization, 0–1 |
| RAG_BM25_MIN_SCORE | 0.1 | Initial keyword cutoff, nonnegative |
| RAG_RRF_K | 60 | Rank fusion constant, 1–1000 |
| RAG_RERANK_ENABLED | false | Optional remote reranking |
| RAG_RERANK_TOP_K | 5 | Reranked candidates, 1–10; must satisfy minimum evidence |
| RAG_RERANK_MIN_SCORE | 0.1 | Initial provider relevance cutoff, 0–1 |
| RERANK_PROVIDER | cohere | Required supported provider when enabled |
| COHERE_RERANK_MODEL | empty | Required selected model when enabled |
| COHERE_BASE_URL | https://api.cohere.com | Administrator-controlled base URL |
| COHERE_TIMEOUT_SECONDS | 10 | Per-attempt read timeout, 1–15 |
| COHERE_MAX_TOKENS_PER_DOC | 2048 | Provider truncation bound, 128–4096 |

The cosine, BM25 and rerank cutoffs have been exercised on known/unknown fixtures, not calibrated on real embeddings/Cohere/customer corpora. Adjust them with representative data; no universal relevance threshold is claimed. Reranking adds a remote call and latency/cost; existing question quota/concurrency bounds still apply. The 180-second frontend/proxy timeout can expire before the full configured provider retry budget, especially with slow embedding/chat providers.

## API metadata

Citation `similarity` remains the actual pgvector cosine score. Citations also carry `bm25Score`, `fusionScore`, and `rerankScore`; stages without an eligible candidate score have `null`, not fabricated scores. The LLM does not receive or construct these fields.

`retrieval.strategy` is `HYBRID_RRF` or `VECTOR_COSINE`. `vectorCount`/`bm25Count` count returned raw candidates before their thresholds. `mergedCount` and the compatible `candidateCount` field count unique eligible candidates after the fusion cap, before reranking/context selection. `contextCount` is the actual disclosed count. `rerankStatus` is `DISABLED`, `SKIPPED_NO_CANDIDATES`, or `APPLIED` (even if the cutoff removes all results). `rerankProvider`/`rerankModel` identify the configured adapter, or `disabled`/empty when off. Phase 5 added no new endpoint/chat storage; Phase 6 now adds a separate saved chat API, preserving these retrieval/citation score semantics.

## Verification and its limits

The full backend suite includes analytical BM25 score checks, uncapped frequencies, Unicode/case/identifier matching, empty/malformed query text, V4→V5 backfill/update/delete, hybrid deduplication/ties, exact-keyword rescue, vector-only paraphrase candidates, both retrieval scopes/profile/readiness filters, source metadata/real scores, disabled mode, provider protocols/retries/timeouts/invalid indexes, exact abstention, and deletion during reranking. Existing authentication, ingestion and Phase 4 generated-answer/citation tests remain included. The Phase 4 regression suite explicitly exercises supported vector-only mode; the new HybridRagIT suite exercises hybrid plus the real Cohere adapter against a local HTTP fixture.

`backend/src/test/resources/retrieval-cases.json` contains four curated **algorithm fixtures**, including identifiers and a paraphrase query. Vectors and Cohere responses are scripted. `HybridRagIT` measures ranks from real PostgreSQL BM25/vector queries, fusion and the adapter, writing `backend/target/hybrid-retrieval-evaluation.json`. In the verified run, vector MRR was 0.25, hybrid MRR 1.0 and scripted-Cohere MRR 1.0. These deterministic values test expected plumbing/ranking behavior on the designed fixtures, including tie-breaking; they are **not evidence of real semantic retrieval or Cohere quality improvement**.

No live Cohere credentials were used. Live connectivity, model availability and real reranking/answer quality remain unverified. Ragas and a real-model quality benchmark remain future work; no Ragas metric is reported.

Official protocol reference: [Cohere v2 Rerank](https://docs.cohere.com/reference/rerank). The BM25 formula follows the term-frequency saturation, length normalization and inverse-document-frequency framework described by [Robertson and Zaragoza](https://www.staff.city.ac.uk/~sbrp622/papers/foundations_bm25_review.pdf), with positive `ln(1 + …)` IDF.

Run from the repository root:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml up --build -d
docker compose --env-file .env -f infra/compose.yaml ps
```

Phase 6 chat/history, page viewing and feedback are now implemented; Phase 7 provides the [offline evaluation utility and curated report](../evaluation/README.md); real-model quality remains unverified.
