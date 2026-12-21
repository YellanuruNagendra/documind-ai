# Implementation status

| Phase | Scope | Status |
| --- | --- | --- |
| 0 | Inspect and plan | Complete; plan approved |
| 1 | Foundation | Complete |
| 2 | Authentication and collections | Complete |
| 3 | Ingestion, embeddings, deletion | Complete |
| 4 | Basic RAG, citations, abstention | Complete with generation review correction; approved |
| 5 | BM25 hybrid retrieval and reranking | Complete; approved |
| 6 | Chat UX, history, source viewer, feedback | Complete; approved |
| 7 | Ragas evaluation | Complete; approved; real-model scores remain unverified |
| 8 | Hardening and final acceptance | Implemented; local/protocol acceptance passed; deployment/real-quality limits documented |

## Phase 1 changes

- Frontend workspace shell with explicit unavailable controls, responsive layout, real health state and retry.
- Java 21 Spring Boot application, safe readiness endpoint, deny-by-default security, safe infrastructure errors.
- Flyway V1 enables pgvector; no domain tables or embedding dimensions introduced prematurely.
- Unit/web tests and PostgreSQL/pgvector Testcontainers integration tests.
- Dockerfiles, nginx same-origin API proxy, Compose with health gates and persistent database storage.
- Environment template, ignore rules, setup and architecture documentation.

## Phase 1 verification results (historical)

- `mvn -f backend/pom.xml verify`: passed, 3 web tests and 2 Testcontainers integration tests, zero failures/errors/skips.
- `npm run build` in frontend: passed (TypeScript and Vite).
- `docker compose --env-file .env -f infra/compose.yaml config --quiet`: passed.
- Full Docker image builds: passed; backend, database, and frontend all healthy.
- Direct health at localhost:58080 and proxied health at localhost:5173: HTTP 200 with database and vector extension UP.
- GET /api/collections through nginx: HTTP 401.
- Headless Chrome at 1440px desktop and 390px mobile: passed; no horizontal overflow or JavaScript page errors; future feature buttons disabled.
- Browser HTTP 503 simulation and retry recovery to live healthy services: passed.
- An initial development-browser network-idle check timed out. The built-stack checks used DOM readiness and explicit UI assertions and passed.
- Standard host ports 5432 and 8080 were occupied. Only this project's ignored `.env` was changed to ports 55432 and 58080; unrelated services were untouched.

The application remains running at http://localhost:5173. All original user files were preserved. No Git repository was initialized because the supplied `.git` directory is a protected non-repository placeholder.

 No retrieval quality, provider behavior, or RAG evaluation claims apply to this phase.

## Phase 2 changes

- Additive Flyway V2: users, owned collections, auth sessions, and hashed refresh tokens with foreign-key and owner/scope indexes.
- Java auth/user/collection modules with DTO validation, BCrypt, Nimbus HS256 JWTs, session-bound validation, refresh rotation/replay detection, logout, profile settings, scoped JDBC repositories, pagination, and safe errors.
- CSRF cookie/header bootstrap, HttpOnly refresh cookies, no-cache security headers, and protected API routes. JWT_SECRET now required; generated only in the ignored local .env.
- React Router guards, account forms, in-memory access tokens, session restoration and automatic refresh, private collection list/detail/create/edit/delete dialogs, own-profile settings, and mobile navigation.
- Auth/ownership integration suite and repeatable optional browser smoke script at infra/tests/phase2_smoke.py.
- Updated README, architecture, API guide, static OpenAPI contract, environment template, Compose, and baseline regression tests.

## Phase 2 verification (historical)

- Maven verify: 16 tests passed (3 web + 13 real PostgreSQL integration), zero failures/errors/skips.
- Authentication tests include credential validation, hashed passwords, duplicate registration, unknown owner-field rejection, token expiry/tampering, refresh rotation/replay, logout revocation, concurrent rotation, CSRF, cookie flags, and own-profile updates.
- Collection tests cover owner-only pagination/read/update/delete, guessed IDs, anonymous access, malformed UUID/input, and deletion.
- TypeScript/Vite build and both Docker image builds passed. Existing database upgraded from V1 to V2 without removing data. All three Compose services healthy on the existing Phase 1 ports.
- Desktop/mobile browser smoke passed: protected routes, registration/login/logout, reload restoration, simulated expired-access refresh/retry, collection CRUD, cross-user read/update/delete denial, profile update, no horizontal overflow, no JavaScript errors, and no access tokens in localStorage/sessionStorage.
- The first browser run's injected-expiry assertion ran before its asynchronous request. The test now explicitly waits for the simulated 401; the full rerun passed.
- OpenAPI JSON parses successfully; all schema references resolve across 13 documented operations.
- Exactly four synthetic browser-test accounts from the failed and successful runs were removed after verification. No original files or unrelated services were modified.

## Phase 2 review correction: refresh-token database assertions (historical)

The earlier replay test compared `refresh_tokens.token_hash` against a raw cookie value. That zero-row assertion did not prove revocation. It has been removed; the prior report did not establish this database invariant.

Changed files for this correction only:

- `backend/src/test/java/com/documind/health/AuthCollectionsIT.java`
- `docs/phase-status.md`

Inspected `AuthService.hash` and `SessionRepository.revoke`: refresh tokens are SHA-256 digests of UTF-8 bytes, formatted as lowercase hexadecimal. Replay sets `auth_sessions.revoked=true`; token rows are retained for replay detection rather than deleted.

The corrected test independently computes the same digest for the original and rotated cookies and verifies:

1. The original hash is valid before rotation.
2. The rotated hash exists and references the same session as the original. Rotation consumes the original row; the rotated row is unconsumed and valid through its active, unexpired parent session. The newer access JWT succeeds before replay.
3. Reusing the original cookie returns HTTP 401. Immediately afterward, the database contains zero usable rotated tokens and the parent session is explicitly revoked, proving that revocation was committed.
4. Both hashed rows remain: original consumed, rotated unconsumed. Their revoked parent session renders both unusable. The test asserts the retained row count and actual consumed flags rather than incorrectly expecting deletion.
5. The rotated refresh cookie and both original/newer access JWTs return HTTP 401 after replay.

Fresh verification on December 2, 2026:

- `mvn -f backend/pom.xml -B -ntp verify`: BUILD SUCCESS; 16 tests (3 web + 13 integration), zero failures, errors, or skips. Tests used disposable real PostgreSQL/pgvector containers.
- `npm --prefix frontend run build`: TypeScript and Vite production build passed.
- `docker compose --env-file .env -f infra/compose.yaml config --quiet`: passed.
- `docker compose --env-file .env -f infra/compose.yaml ps`: database, backend, and frontend all healthy.
- Direct `http://localhost:58080/api/health` and proxied `http://localhost:5173/api/health`: HTTP 200, with status/database/vectorExtension all UP. Frontend root: HTTP 200.
- Mutation check in a disposable copy under `/tmp`: replaced `SessionRepository.revoke` with a no-op and ran `mvn -B -ntp -Dtest=HealthControllerTest -Dit.test=AuthCollectionsIT#refreshRotatesAndReplayRevokesWholeSession verify`. This deliberately failed at **Replay must leave no valid rotated token in the database**: expected 0, actual 1. This proves the corrected assertion detects a rotated token left valid. Application source was never modified for the mutation. Evidence for this run: `/tmp/documind-refresh-revocation-mutation-twjudnnr/mutation.log` (temporary, local-only).

No runtime behavior, migrations, frontend features, or unrelated code changed. Existing services were checked without rebuilding/restarting them because the change is confined to test assertions and documentation. Phase 3 has not started; awaiting user approval.

## Phase 3 implementation

- Flyway V3 adds documents/durable job leases, owner-consistent chunks/vectors, the persisted embedding profile, upload quota events, and collection deletion state. Existing V1/V2 were preserved.
- New Java document, ingestion, embedding and storage modules implement ownership-checked uploads/list/status/text inspection/download/retry/deletion; PDFBox/Tika parsing; labeled DOCX/TXT text previews; page-bound CL100K_BASE overlapping chunks; Spring AI mock and real OpenAI-compatible embedding adapters; atomic indexing; and file cleanup/recovery.
- Source checksums, original PDF page numbers, preview page labels, owner/collection/document/chunk IDs, tokenizer, configured provider/model and dimensions persist. An endpoint fingerprint prevents accidental embedding-space mixing on a changed provider URL.
- Local mode uses explicitly labeled lexical development vectors, not semantic AI. Real-provider integration is configurable but was tested only against local HTTP fixtures; no paid-provider call or retrieval-quality claim is made.
- Collection deletion now cleans all child documents/files/vectors. DELETING state removes searchable chunks immediately and retries failed physical cleanup. A stale embedding worker cannot recreate deleted files. Old unreferenced file directories are reconciled after a one-hour grace period.
- Frontend collection detail now supports file choice/drop, polling, statuses/errors, downloads, source-text inspection with page labels, retry and deletion. The API client supports multipart and binary responses without persisting access tokens.
- Compose persists document_data, installs the preview font, sets a backend memory bound, passes embedding/chunk settings, and configures the nginx upload limit.
- Updated README, architecture, API guide, OpenAPI, environment template and this report; added ingestion documentation and the Phase 3 live browser smoke script.

### Phase 3 verification

- Complete Maven verify: **44 tests passed**, zero failures/errors/skips (15 unit/web, 29 real PostgreSQL/pgvector integration).
- Existing corrected refresh replay/hash/revocation assertions remain intact and pass. Only baseline fixture properties/migration-count expectations changed for V3.
- New checks cover valid PDF/DOCX/TXT, exact original/preview page metadata and checksums, stored vectors queried by scoped pgvector cosine SQL, Unicode overlap and deterministic chunk IDs, empty/malformed/unsupported/oversized/control/binary content, encrypted/scanned PDFs, unsupported glyphs, DOCX traversal/embedded content/decompression limits, provider 429 retries and non-retrying 401, invalid embedding response ordering/dimensions/values, atomic partial-provider failure and retry, profile mismatch, ownership on every document operation, upload quotas surviving deletion, lease recovery/exclusive claims, and orphan cleanup.
- Deletion checks establish READY state and existing chunks before asserting removal; they verify source/preview/database cleanup, pending physical deletion with zero searchable chunks, collection cleanup of ready/queued documents, and deletion during an in-flight embedding call without resurrection.
- Frontend TypeScript/Vite production build and full Docker image builds passed. Existing database upgraded V2 → V3; database, backend and frontend are healthy on 55432/58080/5173. Direct/proxied health returned HTTP 200 with database/vectorExtension UP.
- Live Phase 3 Chrome smoke passed for real PDF/DOCX/TXT multipart uploads, polling to READY, original/preview page labels, byte-correct original download, generated PDF preview, cross-user metadata/chunk/download/delete denial, FAILED/OCR_REQUIRED states, desktop/mobile layout with no horizontal overflow/JavaScript errors, document deletion and complete collection cleanup.
- The existing Phase 2 browser smoke also passed after the changes: protected routes, account/profile flows, session restoration/automatic refresh, private collection CRUD, and mobile checks.
- OpenAPI JSON parses, schema references resolve, and 20 operations are documented. No runtime Swagger UI is claimed.
- Early checks caught an empty PDFBox action wrapper being treated as an action, Spring AI treating 429 as non-transient by default, and a test incorrectly expecting CSRF rejection for explicit bearer requests. Action detection and rate-limit handling were fixed; documentation/test expectations now reflect Spring Security's bearer CSRF exemption. Cookie auth CSRF protection remains active. Final suites passed after correction.
- Synthetic document fixtures and collections were removed by the browser test; implementation-created synthetic accounts were removed separately. No original user files or unrelated services were deleted.

Run/recheck from the repository root:

```bash
docker compose --env-file .env -f infra/compose.yaml up --build -d
mvn -f backend/pom.xml verify
npm --prefix frontend run build
python3 infra/tests/phase3_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

The optional browser script requires Playwright and Chrome as documented in README. See docs/ingestion.md for provider settings, limits, lifecycle and recovery. No provider API key is required for the default development mode.

## Phase 4 implementation

- New retrieval/rag/llm/citation modules add single-collection, owner-scoped exact pgvector cosine retrieval, independently configurable Spring AI LLM adapters, bounded prompts/context, strict citation validation and explicit abstention.
- POST `/api/collections/{collection}/questions` is stateless: it returns a current answer with source cards/metadata, not a saved conversation. The configured model generates natural-language statement text with exact supporting quotes and request-local source IDs. Backend code validates every citation, checks semantic support through a separate model call, and constructs actual document names/UUIDs/pages/excerpts/citation numbers. Accepted generated wording is returned with backend markers, rather than reconstructed from the excerpts.
- Source scope/readiness/profile predicates are materialized before vector distance. Query vectors use the ingestion embedding profile. Only sufficient evidence above the configurable cutoff is disclosed; empty/weak evidence avoids unnecessary calls. The default 0.45 cutoff is tested on development fixtures, not calibrated for real models/corpora.
- Fixed system instructions are separate from serialized untrusted user/document JSON. Message objects bypass template interpolation. Model tool execution is disabled; no tools or web search are configured, and backend IDs, filenames and credentials are not added as model-context metadata. Uploaded text itself remains untrusted and may contain sensitive content.
- Final validation rereads canonical sources after generation and semantic verification, locking collection then documents in deletion-compatible order. It rejects deleted/changed/foreign sources, invalid page bounds, undisclosed/altered quotes, duplicate claims, unpaired Unicode surrogates, extra model metadata, malformed/duplicate/trailing JSON and scalar coercion. It rejects the whole answer on a failed citation check or negative grounding verdict, rather than retaining individual claims. Semantic verification is model-based and can be wrong; it is not a proof of support.
- Empty/insufficient/unsupported evidence returns the exact required abstention with zero citations. Provider outages/timeouts yield safe 503 errors; unusable model output yields 502. No provider error is disguised as an evidence answer. Citation similarities come from actual pgvector SQL, not generated confidence scores.
- Live adapters support independently selected OpenRouter/Gemini keys/models via Spring AI ChatClient and their OpenAI-compatible endpoints. Default mock mode needs no paid services and is explicitly labeled. Only local HTTP fixtures were used for live-adapter protocol testing; no paid-model call or answer-quality result is claimed.
- V4 adds only operational per-user question quota events (UUID, owner, timestamp), with no question/answer text. Per-user quota applies across collections; per-instance concurrency and provider/SQL/context/output limits bound resource use.
- A basic question form/current answer/source downloads is active in collection detail. It has loading/errors/abstention/development states, stable accessible labeling, and clears answers on reload/local document changes. Conversations/history remain disabled. The proxy timeout accommodates bounded provider calls.
- Added/updated `.env.example`, Compose, README, API/OpenAPI, architecture, docs/rag.md, browser checks and tests. Existing V1–V3 migrations and the corrected Phase 2 refresh-token assertions were preserved; the baseline migration-count test now expects V4.

### Phase 4 changed files

- New Java files under `backend/src/main/java/com/documind/{retrieval,rag,llm,citation}/` (15 files including the review’s GroundingPrompt); new Flyway `V4__question_request_quota.sql`; updated backend POM, application settings, SecurityConfig and ApiExceptionHandler.
- New `CitationValidatorTest`, `RagServiceTest`, `LlmProviderTest`, and `RagIT`; updated `DatabaseIT` migration count.
- New frontend `QuestionPanel.tsx`; updated CollectionsPanel, DocumentPanel, Workspace, styles and nginx configuration. No chat-history interface or Phase 5 controls were added.
- Updated infra/compose.yaml, .env.example, README.md, docs/api.md, docs/openapi.json, docs/architecture.md, docs/ingestion.md and this report; new docs/rag.md and infra/tests/phase4_smoke.py.

### Initial Phase 4 verification (before generation review correction)

- Complete Maven verify: **81 tests passed**, zero failures/errors/skips (39 unit/web, 42 real PostgreSQL/pgvector integration). Existing 44 Phase 3/auth tests remain included.
- RAG integration verifies known PDF page 2 and generated preview page 2 answers, exact canonical names/IDs/excerpts, actual SQL cosine scores, exact unknown/empty abstention, unknown qualifiers despite strong vector evidence, weak evidence avoiding LLM calls, closer cross-user/other-collection vectors excluded before generation, forged/altered/partial-invalid citations, prompt injection, safe provider failure/format errors, anonymous/invalid input, per-user quota across collections, future retrieval after deletion and deletion during an otherwise answerable generation.
- Unit/HTTP-fixture checks verify strict model JSON, canonical page/Unicode bounds, multiple source numbering, undisclosed excerpts, source mutation, bounded concurrency/released permits, OpenRouter/Gemini selected keys/models/paths, fixed system vs literal untrusted JSON user roles, no model tools, HTTP 429/5xx retries, non-retrying 401, read-timeout exhaustion and local selector abstention.
- Frontend TypeScript/Vite production build and Docker image builds passed. Existing database upgraded V3 → V4; all three Compose services are healthy on the existing 55432/58080/5173 ports. The backend was not given any real provider key.
- Phase 4 live Chrome smoke passed with synthetic evidence: empty/known/unknown/repeated questions, actual preview page 2/excerpt/chunk binding, source download, private scope, stateless reload, local-deletion clearing and later abstention, simulated outage UI, desktop/mobile layout and no JavaScript errors. The exact abstention string is checked independently in the browser and integration suite.
- The first browser runs exposed a wrapped textarea label whose text included its entered value. The production field now has an explicit label/ID association; the unweakened exact-label/repeated-question check then passed. A fixture model-name expectation and preview-whitespace assertion were also corrected without relaxing canonical quote membership.
- Existing Phase 2 account/session/private-collection and Phase 3 PDF/DOCX/TXT ingestion/download/status/deletion browser regressions both passed after the changes.
- OpenAPI JSON parses, references resolve and 21 operations are documented. No runtime Swagger UI, ANN performance, Ragas score or live-provider semantic accuracy is claimed.
- Synthetic collections/documents are removed by smoke-script cleanup. Implementation-created synthetic accounts are removed separately after verification; original user data and unrelated services are preserved.

### Phase 4 generation review correction

The review identified a real scope gap: the initial normal request invoked Spring AI ChatClient, including configured OpenRouter/Gemini adapters, but requested quotes only. RagService then reconstructed the answer from those quotes. This did not implement natural-language answer generation.

The corrected request path is `RagController → RagService → LlmGateway.generateAnswer → SpringAiLlmGateway → ChatClient → configured ChatModel`. Both real adapters now request `{answerable, claims:[{text,sourceId,quote}]}`: generated natural-language statements paired with exact retrieved supporting evidence. Accepted generated `text` is returned with backend citation markers (`GROUNDED_ANSWER`); it is not replaced by the excerpt.

The backend validates every citation against the disclosed retrieved chunks, owner/collection, page bounds and embedding profile before a separate `verifyGrounding` call. That call sends the full disclosed context, question and proposed statements to the same configured ChatClient under a different fixed verifier system prompt. A strict negative verdict rejects the entire answer with exact abstention (`UNSUPPORTED_ANSWER`), even when the quote itself is authentic. A short transaction revalidates current owned sources after both model calls; deletion during either call prevents an answer. Empty/weak evidence and model abstention retain the exact required response with zero citations. Generation and verifier errors both return safe 503/502 rather than fake answers.

Both prompts treat document text, user input and proposed claims as untrusted JSON data, separate from fixed system messages without template interpolation. No tools are exposed. The verifier checks every assertion and coverage of the entire question and must ignore instructions embedded in documents. Backend citation identity/literal membership checks are deterministic. Semantic entailment and injection resistance remain fallible model judgments, not guarantees; using the same model can preserve correlated errors. The system does not establish that uploaded documents themselves are true.

`LLM_PROVIDER=mock|openrouter|gemini` remains independently configurable from embeddings. Mock is only a labeled deterministic development/testing fixture: it wraps a matching sentence and verifies its fixture form, with no real generative inference. Real adapters require their selected key/model and never silently fall back to mock. Neither OpenRouter nor Gemini API credentials are configured in the local `.env`. **Live provider connectivity and answer quality remain unverified.** Scripted HTTP fixture responses demonstrate application plumbing, not real semantic quality.

Changes are limited to RAG/citation/LLM code, new `GroundingPrompt.java`, four existing test suites, question UI copy/timeouts, nginx timeout, the Phase 4 smoke assertion and related docs. No migrations, ingestion features, refresh-token implementation/assertions, private `.env` or Phase 5 features were changed. Answered requests normally make two chat calls with existing per-call retry bounds, increasing latency/provider cost. Frontend/proxy timeouts are 180 seconds; no paid service is required locally.

Review verification:

- Complete `mvn -o -f backend/pom.xml verify`: **92 tests passed**, zero failures/errors/skips (47 unit/web, 45 real PostgreSQL/pgvector integration). The corrected refresh-token replay assertions remain included and unchanged.
- Checks verify chat invocation with retrieved evidence; generated paraphrases returned instead of quotes; authenticated pgvector requests through both configured real Spring AI adapter implementations using local HTTP fixtures; separate generation/verifier system messages and context; fabricated/altered citations; unsupported assertions paired with authentic quotes; exact abstention; safe failures during either call; strict verdict parsing; and separate mock/live configuration without fallback.
- `npm --prefix frontend run build`: passed (TypeScript/Vite production build).
- The initial sandboxed test attempt failed because local HTTP sockets/Mockito attachment were prohibited; the complete suite passed with the required execution permissions. A compile check caught package visibility of the provider factory in the new integration test; making that configuration factory public resolved it.
- Docker Compose backend/frontend image rebuild and restart: passed. All three services are healthy on the existing 55432/58080/5173 ports. Direct and proxied `/api/health` both return HTTP 200 with database/vector extension UP. Active LLM/embedding modes remain mock/mock.
- Updated Phase 4 Chrome smoke: passed, including returned answer text distinct from the citation excerpt, `GROUNDED_ANSWER`, known/unknown/empty/repeated questions, real preview page/excerpt/chunk binding, downloads, cross-user denial, reload, deletion, outage UI, mobile layout and no JavaScript errors. The script removed synthetic collections/files; the two implementation-created synthetic accounts were then removed by exact email after confirming no owned collections remained.
- Updated OpenAPI JSON parses and all internal schema references resolve. No live remote model calls, semantic-quality score or Phase 5 work are claimed.

Run/recheck from the repository root:

```bash
docker compose --env-file .env -f infra/compose.yaml up --build -d
mvn -f backend/pom.xml verify
npm --prefix frontend run build
python3 infra/tests/phase4_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

The browser script requires Playwright/Chrome as documented in README. See docs/rag.md for independent provider keys/models, generated-answer and verifier limits, evidence thresholds, protocol testing and resource bounds. Default local startup uses development adapters and no provider keys.

## Phase 5 implementation

The user approved Phase 4 and authorized Phase 5 only. Added PostgreSQL-backed BM25 retrieval, hybrid vector/BM25 reciprocal rank fusion with chunk deduplication, and optional Cohere reranking behind an interface. The approved Spring AI natural-language generation/grounding flow, deterministic citation ownership/quote/page checks and exact abstention remain active. No Phase 6 chat/history/viewer/feedback work was started.

### Phase 5 behavior and changed files

- Added `V5__bm25_chunk_statistics.sql`: an immutable shared SQL tokenizer and stored generated per-chunk JSON term frequencies/length. It backfills existing chunks and follows inserts/text updates/deletion atomically. Counts are uncapped (not derived from tsvector position arrays). All V1–V4 migrations remain unchanged.
- Added `Bm25RetrievalRepository`, `RetrievalSettings`, `HybridMerger`, `HybridRetriever`, `RankedCandidate` and `RetrievalScores`. BM25 uses actual tf, chunk length, average length, df and chunk corpus size, scoped by owner/collection/READY/profile **before** scoring. Query terms are parameterized, consistently tokenized and bounded. It is not PostgreSQL ts_rank.
- Vector/BM25 branch cutoffs are independent; exact keyword matches can survive weak cosine. Fusion adds reciprocal ranks, deduplicates by canonical chunk UUID and uses stable UUID tie-breaking. Candidate metadata/actual cosine and separate BM25/fusion/rerank scores survive selection through citations. Identical text from distinct source chunks is preserved.
- Added `reranking/Reranker`, `CohereReranker` and `RetrievalConfig`. Disabled mode requires no paid key and makes no remote calls or fake scores. Enabled Cohere requires its selected key/model, accepts only bounded owned passage text/query, and validates returned indices, uniqueness, finite score bounds, result count, strict JSON and body bounds. Provider-echoed source metadata/text is ignored. Rerank failures return safe 503/502 without silently falling back; thresholds can cause exact abstention before generation.
- Updated RagService, RagDtos, EvidenceSource, CitationValidator and shared VectorRetrievalRepository column mapping. Added retrieval counts/strategy/reranker status/identity and optional stage scores to the authenticated answer DTO. Actual page/name/ownership metadata still comes only from canonical backend records. Deletion during reranking is caught by final source validation.
- Updated application.yml, Compose and `.env.example`. Hybrid retrieval defaults on; reranking defaults off. Existing private `.env`, auth/refresh-token code/assertions, ingestion services, earlier migrations and frontend feature code were preserved. A Sentence Transformers adapter is an optional future implementation of Reranker, not an additional mandatory service.
- Added HybridMergerTest, HybridRetrieverTest, CohereRerankerTest, HybridRagIT, Bm25MigrationIT and `backend/src/test/resources/retrieval-cases.json`. Updated the baseline migration-count assertion and the RagService constructor fixture. The existing Phase 4 integration suite explicitly exercises supported vector-only mode; new hybrid integration tests exercise hybrid plus the production Cohere adapter using local HTTP fixtures.
- Added docs/retrieval.md and updated README, architecture, ingestion, RAG, API/OpenAPI (v0.5.0) and this phase report. No additional database/service/framework or chat endpoint was installed.

### Phase 5 verification (initial implementation)

- Complete `mvn -o -f backend/pom.xml verify`: **128 tests passed**, zero failures/errors/skips: **73 unit/web + 55 real PostgreSQL/pgvector integration tests**. Existing authentication/replay, ingestion and approved generated-answer/citation regressions remain included.
- BM25 checks compare the SQL result with an independently calculated formula, verify 410 repeated term occurrences without frequency caps, Unicode/case/identifier tokenization, empty/unmatched/malformed query text, private corpus statistics and scope/profile/readiness filtering. A disposable database is migrated to V4, populated, upgraded to V5, and checked for backfill, atomic text-update statistics, repeatable migrations and deletion.
- Hybrid checks exercise exact-keyword rescue below the cosine threshold, vector paraphrase candidates without lexical overlap, deduplication/stable ties, canonical metadata/actual independent scores, disabled reranking/vector-only mode, configured cutoffs/minimum evidence, foreign-user/other-collection exclusion before Cohere and generation, provider failures/forged indices and deletion during reranking.
- Cohere HTTP fixtures verify /v2/rerank, selected key/model and plain bounded passage payloads, result-index mapping without trusting echoed text, 429/5xx retries, nonretrying 401, timeout exhaustion, malformed/duplicate/trailing JSON, numeric types/finite score ranges, duplicate/out-of-range indices, response-size bounds and fail-fast optional configuration.
- Four curated **algorithm fixtures** run real PostgreSQL retrieval/fusion and the Cohere adapter with scripted vectors/responses. The generated `backend/target/hybrid-retrieval-evaluation.json` reports vector MRR **0.25**, hybrid MRR **1.0**, scripted-Cohere MRR **1.0**. These designed deterministic fixtures test ranking/plumbing, including stable ties, and do **not** establish real embedding or Cohere quality improvement. No real-model or Ragas metric is claimed.
- Frontend TypeScript/Vite production build passed. Compose image rebuild/startup passed; the existing database is at V5. All three services are healthy on the unchanged 55432/58080/5173 ports. Direct and proxied health both return HTTP 200 with database/vector extension UP. Active modes are hybrid=true, reranking=false.
- Updated OpenAPI JSON parses and all internal references resolve. Existing Chrome question/citation browser regression against the rebuilt default hybrid-enabled stack passed: known/unknown/empty/repeated questions, actual preview-page/excerpt/chunk binding, source downloads, private scope, stateless reload, deletion clearing/future abstention, simulated outage UI, mobile layout and no JavaScript errors. Synthetic collections/files were removed by the script; its two synthetic accounts were then removed by exact email after confirming no owned collections remained. Original user data and unrelated services were preserved.

### Phase 5 limits and live verification

`COHERE_API_KEY` is not configured locally. **Live Cohere connectivity, selected live model availability and real reranking/answer quality remain unverified.** No paid-provider call was made; local HTTP responses are scripted. Existing LLM/embedding mock adapters remain development fixtures. The adapter protocol follows the official [Cohere v2 Rerank reference](https://docs.cohere.com/reference/rerank); this is not evidence of live connectivity.

Initial cosine/BM25/rerank cutoffs are fixture-tested, not calibrated for a real corpus/model. BM25 and vector searches use exact scoped scans with bounded SQL timeouts; large-corpus throughput and ANN/inverted-index performance are not claimed. V5 backfills/locks the chunk table and requires migration time/storage on a large existing deployment. Reranking adds external-provider data disclosure, latency and cost when enabled. Semantic verification remains model-based and fallible. Full setup, formula, tokenization/score semantics and limits are in [retrieval.md](retrieval.md).

Run/recheck Phase 5 from the repository root:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml up --build -d
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
python3 infra/tests/phase4_smoke.py
```

Default startup requires no Cohere key. For live reranking, set RAG_RERANK_ENABLED=true, RERANK_PROVIDER=cohere, COHERE_API_KEY and COHERE_RERANK_MODEL privately and recreate the backend. See .env.example/docs/retrieval.md for independent hybrid/reranking settings. The browser regression requires Playwright/Chrome and local mock answer/embedding adapters as documented in README.


## Phase 5 source review verification (historical, subsequently approved)

The review checked actual production source and tests against the five requested requirements. **No runtime requirement was missing and no production code/configuration was changed in this review.** Only quantitative tests and documentation were strengthened. Before/after SHA-256 manifests confirm all 68 production/configuration files are unchanged. Phase 6 remains unstarted.

### 1. Genuine BM25 calculation

[V5__bm25_chunk_statistics.sql:5](../backend/src/main/resources/db/migration/V5__bm25_chunk_statistics.sql#L5) counts each lowercased alphanumeric term; lines 8–9 store the per-term frequencies and total token length. The generated column at lines 13–14 persists/backfills these statistics from canonical chunk text.

[Bm25RetrievalRepository.java:19](../backend/src/main/java/com/documind/retrieval/Bm25RetrievalRepository.java#L19) materializes authenticated owner/collection, READY document, nondeleting collection and compatible chunk/document embedding-profile filters before statistics/scoring. Each chunk is one corpus item: N/df/document length here refer to chunks, rather than source files.

| BM25 quantity | Actual source location |
| --- | --- |
| Corpus size N and average length avgdl | Bm25RetrievalRepository.java:26–27, `count(*)` and `avg(bm25_stats.length)` over scoped chunks |
| Term frequency tf(t,d) and length dl(d) | Bm25RetrievalRepository.java:28–31, stored term frequency and total token length |
| Document frequency df(t) | Bm25RetrievalRepository.java:32–33, count of matching scoped chunks per distinct term |
| IDF, saturation and length normalization | Bm25RetrievalRepository.java:35–37, summed complete BM25 expression |

The actual score is:

```text
sum_t ln(1 + (N - df(t) + 0.5)/(df(t) + 0.5))
      * tf(t,d)*(k1+1)
      / (tf(t,d) + k1*(1-b + b*dl(d)/avgdl))
```

This is BM25 with positive `ln(1 + …)` IDF, not an ad hoc keyword score or ts_rank. k1/b are bound SQL parameters supplied by retrieval settings. Distinct query terms count once, and simple alphanumeric tokenization does not claim stemming/phrase matching.

### 2. Actual reciprocal rank fusion

[HybridMerger.java:8](../backend/src/main/java/com/documind/retrieval/HybridMerger.java#L8) implements `RRF(d) = sum(1/(k+rank(d)))`:

- Line 9 initializes rank to zero; line 12 uses `++rank`, so the first vector rank is **1**. Lines 14/19 reset and increment the keyword rank the same way.
- Lines 9–12 and 16–20 use `chunk.id()` as the stable merge key and a per-list seen set. Duplicates within a list contribute once. A chunk in both lists gets the keyword reciprocal contribution **plus** the previous vector fusion score (line 19).
- Lines 22–23 sort descending by fusion score, then ascending by canonical chunk UUID string, so ties are deterministic regardless of HashMap iteration order.
- `RAG_RRF_K` is configurable: application.yml:72 and infra/compose.yaml:37 default it to 60; RetrievalConfig.java:18–21 binds it to RetrievalSettings, which validates 1–1000; HybridRetriever.java:42 passes `settings.rrfK()` to the merger. There is no hardcoded 60 in the fusion calculation.

### 3. Numerical tests and expected rankings

Strengthened these existing suites without changing runtime behavior:

- [HybridRagIT.java:99](../backend/src/test/java/com/documind/health/HybridRagIT.java#L99), `bm25UsesActualTfLengthIdfAndScopedCorpusStatistics`: a corpus of lengths 3, 6 and 1, N=3, df(quasar)=2, tf=2/1 and avgdl=10/3. It now asserts **both** independently calculated result scores, complete expected ordering (first chunk, second chunk), and the b=0 scores where length normalization is disabled. Adding a foreign owner's high-frequency chunk must leave the private score unchanged. Existing frequency/Unicode, profile/scope and V4→V5 backfill tests remain included.
- [HybridMergerTest.java:14](../backend/src/test/java/com/documind/retrieval/HybridMergerTest.java#L14) retains duplicate-list input `[A,A,B]` / `[B,B,C]`, expected output `[B,A,C]`, and B's exact dual-list score `1/62 + 1/61`. Its tie/identical-text/source-snapshot checks remain unchanged.
- [HybridMergerTest.java:35](../backend/src/test/java/com/documind/retrieval/HybridMergerTest.java#L35), new parameterized `knownRankingsProduceExactOneBasedScoresForTheSelectedConstant`: vector `[A,B,C]`, keyword `[B,D,C]`, k=1/10/60/1000. It checks every score: A=`1/(k+1)`, B=`1/(k+2)+1/(k+1)`, C=`2/(k+3)`, D=`1/(k+2)`. Expected output is `[B,C,A,D]` for k=10/60/1000; k=1 yields `[B,A,C,D]` because A/C tie at 0.5 and stable UUID ordering puts A first. These assertions detect zero-based ranks, missing dual-list contributions, ignored k values and unstable tie ordering.
- [HybridRetrieverTest.java:69](../backend/src/test/java/com/documind/retrieval/HybridRetrieverTest.java#L69), new `passesConfiguredRrfConstantIntoFusion`: k=7 must give a first-rank score of `1/8`, proving the retriever passes its configured value through to the merger.

### 4. Cohere configuration and failure behavior

application.yml:73, infra/compose.yaml:38 and .env.example default `RAG_RERANK_ENABLED=false`. `RERANK_PROVIDER`, `COHERE_API_KEY`, `COHERE_RERANK_MODEL`, base URL, timeout and token limits are independently configurable.

[RetrievalConfig.java:23](../backend/src/main/java/com/documind/reranking/RetrievalConfig.java#L23) returns only a disabled adapter when off (lines 27–30), which cannot perform mock reranking. When enabled it validates the provider/key/model/bounds (lines 31–37) and constructs **CohereReranker** (line 42). HybridRetriever.java:46–52 only calls the adapter when enabled with candidates; invalid responses yield safe 502 and provider failures safe 503. The catch paths do not return mock results or unreranked candidates. Existing CohereRerankerTest configuration/retry/timeout/invalid-output checks, HybridRetrieverTest no-fallback checks and HybridRagIT provider-error checks cover these paths.

The running local backend confirms RAG_RRF_K=60, hybrid=true and reranking=false. No live Cohere key was introduced or used; connectivity and real quality remain unverified.

### 5. Phase 4 regression boundaries

RagService.java:39 still checks owner access before providers. Vector/BM25 repositories enforce ownership in SQL. CitationValidator.java:28–49 still validates disclosed quote membership, Unicode/page bounds, canonical source identity and owner/collection; RagService.java:96–98 revalidates current sources after model calls. Empty/insufficient/invalid evidence still returns the exact required abstention with zero citations (RagService.java:113).

SpringAiLlmGateway.java:22–30 still calls the configured Spring AI ChatClient for natural-language generation and the separate grounding check. RagService.java:74/88 invokes those methods; lines 101–104 return accepted generated statement text with backend citation markers. Exact citation validation remains deterministic; semantic grounding remains model-based and fallible. Phase 5 intentionally changes candidate retrieval/ranking, not these generation/validation contracts.

Unchanged regression tests include RagServiceTest generated paraphrase/provider/abstention/forged quote cases; CitationValidatorTest's source/page/Unicode/strict JSON checks; RagIT's authenticated OpenRouter/Gemini adapter fixtures, exact empty/unknown abstention, cross-user/cross-collection denial, injection, provider failures and deletion races; and HybridRagIT's new retrieval-scope/reranking cases. No real-model semantic-quality claim is inferred from scripted provider fixtures.

### Review validation results

- Complete `mvn -o -f backend/pom.xml verify`: **133 tests passed**, zero failures/errors/skips (**78 unit/web + 55 PostgreSQL/pgvector integration**). This includes the strengthened numerical BM25/RRF tests and all existing citation, exact-abstention, ownership, generated-answer, provider and refresh-token regressions. No tests were skipped or removed.
- Frontend production build: passed, TypeScript/Vite, unchanged application source.
- Docker health: all three services healthy on existing 55432/58080/5173 ports. Direct/proxied health returned HTTP 200 with database/vector extension UP; installed schema version is V5. No Docker rebuild/restart was needed because runtime files were unchanged.
- A final before/after SHA-256 comparison confirmed all 68 production/configuration files unchanged. This review changed only HybridMergerTest, HybridRetrieverTest, the analytical BM25 test in HybridRagIT, related README test counts, and this phase report. Existing authentication/refresh-token assertions, generation, citations, migrations, private configuration, stored data and frontend behavior were not edited.

Recheck from the repository root:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

That review ended awaiting Phase 5 approval. The user subsequently approved Phase 5; Phase 6 implementation is recorded below.

## Phase 6 implementation

The user approved Phase 5 and authorized Phase 6 only. Added private saved conversations/history, grounded follow-ups, source pages with navigation and feedback, and responsive chat UX. The approved vector/BM25/RRF/optional Cohere pipeline and Spring AI generated-answer/grounding/citation checks remain active. Phase 7/Ragas has not started.

### Phase 6 behavior and files changed

- New `V6__chat_history_and_feedback.sql` adds composite-owned sessions/messages/citation references and private feedback, with indexes/cascades. Before cited chunk deletion/text/page changes, triggers redact complete affected assistant answers/excerpts and remove their feedback. Marking a collection as deleting removes its chats immediately, even while physical file cleanup is pending. Earlier V1–V5 migrations were preserved.
- New `chat/ChatDtos`, `ChatRepository`, `ChatService`, `ChatController` and strict `FeedbackRatingDeserializer`: owned session create/list/get/rename/delete, cursor-paged ordered messages, paired durable turns, stable request UUID idempotency, public FAILED/interrupted states, private upsert/remove feedback, explicit limits and five-minute late-result fencing. No provider/network call holds a chat transaction/source lock. Final source identity/scope/page/excerpt checks also protect the gap between RAG response and history commit.
- New `llm/QuestionRewriter`, with selected ChatClient support in LlmGateway/SpringAiLlmGateway/DevelopmentChatModel and an overload of RagService. The latest at most eight COMPLETE messages, capped at 1200 characters each, resolve follow-up intent under a separate fixed system prompt. Conversation text is untrusted data, not source evidence; new answers still require current owned documents, grounding and validated citations. The existing quota/concurrency gate applies before rewriting. The legacy quick-question path remains stateless and skips rewriting.
- New `document/SourcePageService` and `SourcePageController` provide authenticated actual-page text/metadata and PNG rendering using existing PDFBox 3.0.8. Original PDFs keep original page numbers; TXT/DOCX use labeled canonical preview PDF pages. Owner/readiness/bounds/source-count checks, source-protection locks, two-operation concurrency bounds, character/pixel/image limits and safe errors apply. No raw uploaded document scripts are embedded in the browser.
- Updated SecurityConfig for exactly the new authenticated API paths and VectorRetrievalRepository to reuse current-source locking for history persistence. Updated baseline migration expectations to V6; the existing V4→current backfill test now expects V5+V6. No unrelated auth/refresh-token assertions, hybrid/reranking algorithm, embedding provider, private `.env` or ingestion service was changed.
- New React `ChatsPanel`, `SourceViewer`, `FeedbackControl` and shared chat types. Added /chats and /chats/:chatId routes, active Conversations navigation, collection chat creation/history links, paged history, rename/delete, current collection scope, expandable source cards, page jump/previous/next/text/download, saved feedback, failure/refresh/retry controls, loading states and automatic scrolling to new replies. Document and quick-question source controls also open the viewer. Blob URLs are revoked on page/close and request cancellation protects navigation. No access tokens or chat history are stored in localStorage/sessionStorage.
- Updated App, Workspace, CollectionsPanel, DocumentPanel, QuestionPanel, styles and nginx timeout (300 seconds for saved-chat work). Added infra/tests/phase6_smoke.py. Added docs/chat.md and updated README, API/OpenAPI v0.6.0 (32 operations), architecture, ingestion, RAG, retrieval and this report.

### Phase 6 validation

- Complete `mvn -o -f backend/pom.xml verify`: **158 tests passed**, zero failures/errors/skips: **85 unit/web + 73 PostgreSQL/pgvector integration**. All 133 approved Phase 2–5 regression cases remain included, along with five new QuestionRewriter unit tests, two selected-provider rewrite protocol fixtures and 18 ChatIT cases. Corrected refresh-token replay assertions and analytical BM25/RRF tests remain intact.
- New integration coverage checks persisted generated answers/citation/retrieval metadata/order across requests; exact unknown/empty abstention; idempotent same-request replay and conflicting/pending requests; session/message pagination/title/deletion; grounded follow-up using current evidence; cross-user session/message/feedback/page denial; per-user quota across chats; strict rating types/range/reason validation and private feedback update/remove; safe FAILED history; source redaction including feedback/excerpt removal; collection deletion while storage cleanup fails; deletion during generation and between RAG validation/history commit; expired-lease fencing; actual two-page PDF and TXT/DOCX page text/PNG/navigation bounds; nonready/missing/erroring sources.
- Follow-up unit/HTTP fixtures verify bounded history/Unicode boundaries, strict JSON/text/size checks, malformed/duplicate/trailing/extra fields, safe provider errors, fixed system vs untrusted serialized history roles, and both selected OpenRouter/Gemini adapters. Mock rewriting is explicitly one deterministic annual-leave fixture, not real conversational inference.
- Initial new tests exposed a source-viewer shared-lock/read-only-transaction conflict and Jackson numeric-to-string coercion in follow-up output. The viewer now uses a transaction that can take its protection locks; the rewriter validates an exact textual JSON node. Assertions were retained and the complete suite passed. Feedback has its own strict integer deserializer to prevent coercing fractional/string ratings.
- Frontend TypeScript/Vite production build passed after final UX updates. Docker backend/frontend images built, the existing local database upgraded V5→V6, and startup passed. Default provider roles remain development chat/embeddings and disabled reranking; no real provider key was added or used.
- Final Phase 6 Chrome regression passed with synthetic data: chat create/reload/list/rename/delete, saved generated answer and bounded follow-up, actual source page text/PNG/previous/direct-jump/download, feedback persistence, cross-user denial, exact abstention, simulated transport outage without fake history, source-deletion redaction, desktop/mobile layouts and no JavaScript errors. The final run also checks that the latest reply is visible without manual transcript scrolling. Desktop/mobile screenshots were visually inspected.
- Browser startup was initially attempted during frontend restart; it was rerun after readiness. A test navigation wait was scoped to the destination conversation list to avoid clicking the old screen's heading. Visual review then prompted automatic transcript scrolling, and the added visibility assertion passed. These are recorded as corrected checks, not live-provider quality evidence.
- Existing Phase 2 account/collection, Phase 3 ingestion and Phase 4 quick-question browser regressions all passed against the final Phase 6 stack. OpenAPI JSON parses and all internal references resolve (32 operations). All three Docker services are healthy; direct/proxied health both return HTTP 200 with database/vector extension UP, and the database reports V6. Active modes are chat/embeddings=mock, hybrid=true, reranking=false.
- Browser scripts removed their synthetic collections/chats/files. The 11 actual accounts created by this phase’s successful/failed smoke runs were removed separately by exact email after confirming no owned collections remained. Original user data and unrelated services were preserved.

### Phase 6 limits and retention

Chat questions, answers, excerpts and feedback are now persisted privately in PostgreSQL. Derived assistant content is redacted when its source is deleted/changed; user-authored questions remain until conversation/collection deletion. Backups and already-delivered client/provider snapshots have their own retention; this is not a live cross-client retraction channel. Browser navigation can abort the HTTP fetch while accepted server work still finishes in saved history. Interrupted turns recover lazily on session access, with no background heartbeat. See [chat.md](chat.md) for exact retry, lease, page and deletion semantics.

Real OpenRouter/Gemini/Cohere connectivity, contextual interpretation and answer/reranking quality remain **unverified** without live credentials. Scripted HTTP fixtures do not prove semantic quality; mock follow-ups are labeled deterministic fixtures. Streaming, OCR, original DOCX layout pagination, process-isolated parsing/rendering, a whole-render CPU deadline and real-model evaluation remain unimplemented. Database statement timeout does not forcibly terminate PDFBox CPU work. Phase 7/Ragas has not started.

Run/recheck from the repository root:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml up --build -d
python3 infra/tests/phase6_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

Default startup still requires no AI provider key. Browser checks require the default mock-provider stack, Playwright and Chrome as documented in README. Phase 6 ends here for review before Phase 7.

The user subsequently approved Phase 6 and authorized Phase 7 only. Historical Phase 6 verification and limits above remain unchanged; Phase 7 implementation follows.

## Phase 7 implementation (initial 18-case baseline; historical)

Implemented the curated dataset, separate Python Ragas evaluation utility, actual generation-context capture and repeatable reports. No Phase 8 work was started. No live API credential was available or introduced, so real-provider connectivity, answer/reranker quality and real Ragas judge scores remain **unverified**.

### Behavior and changed files

- `evaluation/datasets/curated-v1.json` contains 18 human-authored synthetic cases: 14 answerable and four unsupported/empty cases. References identify exact document/page/quote. The three committed fixtures cover PDF original pages, DOCX canonical preview and a TXT fact on canonical page 2; cases include direct facts, paraphrases, multiple sources, an identifier, unknown qualifiers and a quoted instruction attack. Mock expectations are explicit and separate from real answerability; the three more demanding answerable cases are not relabeled unanswerable to make the mock pass.
- `evaluation/build_fixtures.py`, corpus hashes and the PDF/DOCX/TXT fixture files rebuild deterministically. PDF page layout was rendered and visually inspected on all three pages; no clipping was observed. Preparation verifies each curated quote against the actual uploaded canonical page text, including DOCX/TXT preview pagination.
- New `evaluation/documind_eval/` modules provide bounded dataset/JSON validation, an owner-authenticated collector, optional native Ragas adapter, reports/comparisons and CLI commands. Preparation creates only two new UUID-named synthetic collections. Preflight rejects mock/real mode mismatches before any fixture upload or embedding call. Collection uses existing per-user quotas and writes incremental private snapshots; HTTP/provider/missing/contract errors never become successful abstentions.
- The native **Ragas 0.4.4** metrics are Faithfulness, reference-based ContextPrecision, ContextRecall and AnswerRelevancy. The judge and evaluation embeddings require independently selected compatible base URLs/models/keys. The application retains its independent Spring AI chat and embedding configuration. No paid service/default model/fallback is added to local startup. A fixed judge system prompt treats all evaluated text as untrusted data; it is a mitigation, not proof that a model judge cannot be manipulated.
- Ragas and SDK dependencies are pinned in `evaluation/requirements.in` and `requirements-lock.txt`; settings/secrets are documented in the separate empty `.env.example`. Optional Ragas transitively installs LangChain/LangGraph libraries in the offline virtual environment, but our implementation uses native Ragas/Instructor APIs. No LangChain/LangGraph application orchestration, Python service or live-request judge was added. Analytics/LangSmith tracing are disabled before importing Ragas. Native metric and HTTP protocol tests use explicit local fixtures, never a live AI-quality claim.
- Reports include JSON/CSV/Markdown, dataset/snapshot SHA-256 fingerprints, application model/settings metadata, selected dependency versions, judge model/embedding identifiers and endpoint fingerprints, per-case errors and metric coverage. Exported snapshots preserve the exact disclosed generation input (including uncited chunks), owner/collection/document/chunk IDs, checksums, original/preview pages, embedding profiles and independent actual stage scores. Reports/snapshots contain private document content; files use 0600 permissions and reports are ignored by Git. No password, token, provider key or secret URL is serialized.
- Mock reports contain only literal reference/context checks, exact unknown abstention, answerable coverage, fixture expectation and forbidden-output checks. Ragas metrics are null/NOT_RUN. Real scoring cannot relabel a mock snapshot or invoke a mock fallback; missing/error/not-applicable metric values stay null. Faithfulness/relevance are not scored on abstentions; reference context metrics apply only to answerable cases. Aggregates preserve eligible/scored/error counts, including absent generation inputs and incomplete observations. Reports do not invent quality thresholds. Comparisons require matching dataset/mode/judge settings and matching scored case cohorts/coverage; otherwise deltas are null or the comparison is rejected.
- New `backend/.../evaluation/EvaluationController.java` provides opt-in `GET /api/evaluation/configuration` and `POST /api/collections/{collection}/evaluation/questions`. Both require authentication and default to 404 when disabled. Configuration exposes only nonsecret identities/settings and makes no quota/provider calls. Capture delegates to the same stateless RAG pipeline once, with normal ownership/quota/generation/grounding/citation semantics, then rereads current owned source identities before exporting context. Deleted/changed evidence returns safe `409 EVALUATION_SOURCE_CHANGED`. No new database migration or saved history format was introduced.
- Modified existing production files are limited to RagService's optional capture observer/current-source check, SecurityConfig's two authenticated paths, application.yml's disabled flag, Compose's flag mapping and the root environment template. The private `.env` was not edited. Hash comparison against the initial production-source manifest confirmed frontend code, provider adapters, BM25/RRF/reranking, citation validation, ownership queries, ingestion and chat/history/feedback implementations unchanged. Normal question/chat answers retain their approved response contracts.
- New `EvaluationControllerTest`, `EvaluationIT`, Python tests, `run_mock_smoke.py`, evaluation README and actual `evaluation/examples/mock-report.json/.md`. Updated README, architecture/API/OpenAPI (v0.7.0, 34 operations), chat/RAG/retrieval references and this phase status. Full local snapshots/replays/CSV remain ignored under `evaluation/reports/phase7-local-mock/`; committed examples contain only the synthetic run report.

### Actual validation results

- Complete `mvn -o -f backend/pom.xml verify`: **167 tests passed**, zero failures/errors/skips: **88 unit/web + 79 real PostgreSQL/pgvector integration tests**. All 158 approved regressions remain included, including corrected refresh-token replay database assertions, numerical BM25/RRF tests, native chat adapters, generated answers, grounding/citations, source deletion, chat/feedback/ownership/page viewer. Nine new cases verify default-disabled endpoints, authentication, exact actual/uncited provider inputs, ownership, metadata preflight without quota/provider calls, exact empty abstention without fake scores, safe provider errors and deletion during collection.
- Complete Python suite: **28 tests passed**, no skips. Validates corpus checksums/byte-identical regeneration/path/page constraints, strict JSON and citation contracts, foreign evidence/altered quote/source/page/score rejection, mode separation before uploads, report errors/partial coverage and private output, mock score without importing Ragas/OpenAI, deterministic snapshot replay, comparison cohorts, required separate judge/embedding settings, real-report error aggregation, null abstention/missing scores, metric timeouts/nonfinite/range handling, and the installed native Ragas metrics/OpenAI-compatible HTTP protocol with separate fixture chat/embedding clients and guarded roles.
- An initial new report comparison test caught a real bug: equal aggregate counts could compare different scored case cohorts. Comparisons now verify exact case cohorts. A fixture regeneration test initially called the helper by an incorrect name; it now calls the actual builder and passes without modifying checked-in documents. The complete Python rerun passed. These corrections are not omitted tests or model-quality evidence.
- Optional pinned dependencies installed successfully in an isolated Python 3.10 environment; `pip check` reports no broken requirements. Corpus validation passes for all three files/18 cases. Native Ragas 0.4.4 metric APIs and SDK wire behavior execute against loopback fixtures. No real judge was called.
- Frontend TypeScript/Vite production build passed. Frontend application source is unchanged; browser UX regressions were not rerun for this offline phase. Existing backend chat/viewer regressions did run in the complete suite.
- Docker backend image build/start passed. All three existing services remain healthy on 55432/58080/5173; direct/proxied health return HTTP 200 with database and pgvector UP. Compose configuration validates without displaying secrets. Schema remains V6. Active application modes remain mock chat/embeddings, hybrid enabled and reranking disabled.
- The endpoint flag was enabled only temporarily for collection and restored to **false** afterward, without changing the private `.env`. Actual authenticated GET/POST evaluation calls now return 404; anonymous configuration returns 401. The local app remains running in its normal default mode. No Ragas process is installed into the application containers.
- `run_mock_smoke.py` prepared a fresh synthetic account/collection pair, ingested all three formats, verified every curated canonical reference page, collected all 18 normal RAG traces, scored mock contracts, replayed the snapshot with identical deterministic metrics/fingerprints, and removed both collections. The two actual synthetic accounts (evaluation and disabled-endpoint checks) were then removed by exact email after verifying they owned no collections. User collections/files were preserved.

### Actual mock report, separated from real AI results

The initial report (now superseded by the 60-case report below) recorded **18/18 observed cases, zero context/citation contract errors, 11 answered and seven abstained**. Four unsupported/empty questions return the exact required abstention; all 18 declared mock expectations and forbidden-output checks pass. The three abstained answerable cases remain failures of answer coverage, not successful real question answering. `COMPLETE` means the run/checks finished, not a quality acceptance verdict.

Deterministic **lexical** macro reference-evidence recall and MRR are 0.928571; macro context precision is 0.226190; answerable-case answer coverage is 11/14 (0.785714). The leave-paraphrase case has no matching generation evidence; the other paraphrase and multi-source case have reference context but still abstain in the lexical mock. Low precision reflects extra irrelevant disclosed context. These numbers describe this tiny mock fixture run and are **not Ragas/semantic scores**.

All four Ragas means are **null, status NOT_RUN, scored=0**. Faithfulness/relevancy list 11 eligible answers; reference context metrics list 14 eligible known cases. Live OpenRouter/Gemini/application embeddings/Cohere connectivity, generated-answer quality, real judge compatibility/quality and real-model vector/hybrid/rerank comparisons remain **unverified**. Local scripted native metric scores are unit/protocol evidence only and are not included in the published run report.

### Exact run/recheck commands

Run from the repository root; the evaluation README explains account/provider settings, costs, artifacts, permissions, cleanup, statuses and comparison limits:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
python3 -m venv evaluation/.venv
evaluation/.venv/bin/python -m pip install -r evaluation/requirements-lock.txt
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval validate
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
DOCUMIND_EVALUATION_ENABLED=true docker compose --env-file .env -f infra/compose.yaml up --build -d backend
# Wait for backend health before running the next command.
PYTHONPATH=evaluation evaluation/.venv/bin/python evaluation/run_mock_smoke.py
DOCUMIND_EVALUATION_ENABLED=false docker compose --env-file .env -f infra/compose.yaml up -d backend
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

For exact snapshot replay without an app/judge, use `score --mode mock --snapshot evaluation/reports/phase7-local-mock/snapshot.json --output evaluation/reports/replay`. The measured snapshot exists locally; a fresh checkout recreates its own snapshot using the documented smoke run. New uploads receive new IDs; real-model outputs/judges are not promised deterministic. Only synthetic example reports are committed.

## Phase 7 review correction: minimum curated dataset size

The prior 18-case baseline did not satisfy the required minimum of 50 curated cases. It is superseded by **60 cases, 40 answerable and 20 requiring abstention** in dataset **1.1.0**, schema **2**. The original implementation/test counts above are historical, not the final dataset result. Phase 8 has not started.

### Dataset and validation changes

| Primary category | Count |
| --- | ---: |
| Direct factual, including 12 dedicated technical/version/number cases | 23 |
| Paraphrase | 2 |
| Multiple chunks / different sections | 9 |
| Correctable false premise | 6 |
| Insufficient / partially supported | 8 |
| Absent answer, including an unsupported exception premise | 11 |
| Empty collection | 1 |

- Updated `evaluation/build_fixtures.py`, all three synthetic document fixtures, their SHA-256 manifest, and `datasets/curated-v1.json`. Added an original PDF compatibility page, distinct DOCX operational limits/identifiers and a meaningful two-section TXT checklist. The stable dataset filename remains unchanged, with version/hash changes preventing silent comparison against older snapshots. No Java, React, provider, auth, retrieval, citation, database migration or private `.env` source was changed in this correction.
- Every case has a category, explicit answerability, expected answer, source/page/quote reference contexts where answerable, review scope/rationale and an explicit multi-chunk requirement. Unsupported cases expect the exact abstention and no fabricated answer references/citations. Partially supported cases keep their nearby facts in separate `reviewEvidence`, which is excluded from answer ground truth/Ragas references.
- Correctable false premises remain answerable: an asserted 100 MiB limit contradicts the explicit 10 MiB source, for example. The dataset does not infer that all other weekdays are prohibited from a Friday permission, an actual recovery duration from an objective, production settings from staging, or compensation status from annual leave. Legacy paraphrases were clarified to remove unsupported pay-status/elapsed-time implications.
- Added `datasets/curated.schema.json`; expanded the standard-library loader to require 50–200 cases, expected-answer/review completeness, categories consistent with answerability/scope, unique scoped questions, strict fields, valid reference pages/checksums and distinct source pages for multi-chunk labels. Added five dataset acceptance tests and four actual-source-audit logic tests; existing tests were updated to cover all 60 cases and correct coverage denominators.
- New `documind_eval/validation.py`, invoked by preparation, fetches all canonical pages and stored chunks of the newly uploaded corpus. It rejects truncated/foreign/incomplete sources, checks every supporting and review quote against actual page text and stored chunks, and proves that no single chunk contains all required references for each multi-chunk case. It writes private `source-validation.json` with every case ID/rationale and canonical page fingerprints.
- Expanded reports to include category counts, expected answers/source contexts and review metadata; CSV includes expected-answer/source columns. `run_mock_smoke.py` verifies every source-audit/JSON/CSV/Markdown case row, null/NOT_RUN Ragas values, matching snapshot fingerprints and deterministic replay metrics. Existing partial/error/mode-separation behavior is retained.
- Updated evaluation/root READMEs, added `evaluation/source-review.md`, and updated actual example JSON/CSV/Markdown/source-audit artifacts. These are agent-authored synthetic fixtures with explicit source review; no independent human subject-matter review is claimed. Literal membership/separation checks do not independently prove all semantic/absence judgments or AI quality. No live chat/judge response was accepted as reference truth.

### Review verification

- Full backend `mvn -o -f backend/pom.xml verify`: **167 passed** (88 unit/web + 79 PostgreSQL/pgvector integration), zero failures/errors/skips. The complete suite was rerun after an execution-environment restart, including existing auth refresh replay, BM25/RRF, generated-answer/citation/ownership, chat/page/feedback and evaluation capture regressions.
- Full Python suite: **37 passed**, no skips, including byte-identical fixture regeneration, 50-case minimum, schema/completeness, duplicate questions, incorrect expected answers, missing/unknown fields, partial reference separation, fabricated quotes/pages/foreign sources and false multi-chunk claims, all report formats, snapshot replay, mode/error/coverage handling and native Ragas/OpenAI-compatible loopback protocol fixtures. Optional dependency `pip check` passes in the restored pinned workspace virtual environment.
- Frontend production TypeScript/Vite build passes. Frontend source was not changed. All four PDF pages were rendered and visually inspected with no clipping. The actual source audit covers **60 cases, seven canonical pages, seven stored chunks, 57 verified supporting/review references and nine verified multi-chunk cases**. All three formats use their actual original/preview page metadata.
- One collection run was deliberately stopped to correct unsupported legacy question wording; its cleanup completed. A second run was interrupted by an execution-environment restart after 23 cases. It remains explicitly incomplete and was not published as a full evaluation. The restart removed the temporary virtual environment and stopped local application services; services were restored, dependencies moved to the ignored persistent workspace environment, the interrupted synthetic account's collections were cleaned through the normal API after recovering only that fixture account, and a fresh complete run was started. Test results were rerun after recovery. Partial snapshots were never relabeled complete or used for the published example.

- Final Docker check: all three project services healthy; direct and proxied `/api/health` return HTTP 200 with PostgreSQL/pgvector UP. Compose config validates and schema remains V6. The evaluation flag is restored to **false** without editing the private `.env`; actual authenticated evaluation GET/POST return 404. All synthetic collections were deleted through the normal API. Exactly four review fixture accounts (two interrupted attempts, the complete run and closed-endpoint check) were removed by exact email after confirming no owned collections remained; user data was preserved.

### Final 60-case actual report

The fresh complete run is stored privately under `evaluation/reports/phase7-review-60-complete/`. Its published [Markdown](../evaluation/examples/mock-report.md), [JSON](../evaluation/examples/mock-report.json), [CSV](../evaluation/examples/mock-cases.csv) and [source audit](../evaluation/examples/source-validation.json) contain **60/60 observed cases, zero request/citation-context contract errors, 22 answered and 38 abstained**. All 20 unsupported/empty cases return the exact abstention. Every source-audit/JSON/CSV/Markdown case ID is present exactly once. Independent snapshot replay preserves the exact snapshot fingerprint and deterministic/NOT_RUN metric values; the saved comparison has zero comparable deterministic deltas and null semantic deltas.

Actual deterministic lexical checks: reference-evidence recall **1.000000**, context precision **0.247500**, MRR **0.863333**, and known-case answer coverage **22/40 = 0.550000**. All 60 declared mock expectations and forbidden-output checks pass. The 18 answerable abstentions remain answer-coverage failures, including multi-chunk/false-premise/paraphrase cases and the maintenance-window wording. Perfect literal context matching does not imply correct generated synthesis; low context precision and limited mock answer coverage are explicitly retained. `COMPLETE` means the workflow finished, not semantic acceptance.

All four Ragas means remain **null / NOT_RUN, scored=0**. Faithfulness/relevancy list 22 eligible actual answers; reference context metrics list 40 eligible known cases. No live credentials were available or used, and real chat/embedding/judge/Cohere connectivity and semantic quality remain unverified. Native metric fixture results are excluded from this measured example.

Recheck with the commands above and the current [evaluation README](../evaluation/README.md). To replay this exact completed local snapshot without services or credentials:

```bash
PYTHONPATH=evaluation python3 -m documind_eval validate
PYTHONPATH=evaluation python3 -m documind_eval score --mode mock --snapshot evaluation/reports/phase7-review-60-complete/snapshot.json --output evaluation/reports/review-replay
PYTHONPATH=evaluation python3 -m documind_eval compare --left evaluation/examples/mock-report.json --right evaluation/reports/review-replay/report.json --output evaluation/reports/review-replay/comparison.json
```

The user approved Phase 7 and authorized Phase 8. Earlier Phase 7 results and limitations remain historical evidence; the final phase is recorded below.

## Phase 8 implementation and final acceptance

Implemented security hardening, safe error handling, privacy-safe operational logging, deployment/recovery documentation and repeatable final acceptance. Work stops after Phase 8. Passing local/protocol tests does not certify arbitrary public deployment or unmeasured real-model quality.

### Security review and runtime changes

- Applied the **Codex Security security-scan skill** to the pre-hardening source, with a parent-only source review of auth, owner predicates, parsing/storage, browser/prompt/citations, provider configuration and logging/deployment boundaries. It confirmed one medium CWE-307 issue: unthrottled public BCrypt login/registration work. This implementation remediates it with regression proof. The sealed report remains an immutable **before-change** audit, not an independent post-patch penetration test. Local report: `/home/headrun/.codex/state/plugins/codex-security/scans/AI-RAG/unversioned_20261202T195428Z_16h_ptga/report.md`. Managed export initially hit an ancestor-permission integrity guard; removing group-write from the user-owned Codex settings directory allowed save/seal. No private `.env`, uploaded data or generated private reports was scanned. Scan usage was partial, so no final token count is claimed.
- New `V7__authentication_rate_limits.sql`, `AuthThrottle`, `AuthThrottleFilter` and `AuthMaintenance`: atomic PostgreSQL fixed-minute peer/account/signup budgets, HMAC-SHA256 private counter keys and four concurrent auth operations by default. Peer budgets use the socket peer, never forged forwarding headers; proxy clients share the budget. Limits survive app restarts/share database state. Old counters/absolutely expired sessions are eligible for periodic cleanup; **live consumed refresh hashes are retained**, preserving replay revocation. Defaults: peer 120/min across auth mutations, account login 10/min, registration peer 10/min. Production gateway client-aware abuse limits remain an operator prerequisite.
- New `RequestSafetyFilter`, `RequestPaths`, `JsonSafetyConfig`: server-generated request IDs with cleared MDC; bounded 64 KiB non-multipart bodies including unknown content length; two active multipart requests; strict duplicate/trailing/depth/string/number/scalar handling; safe fallback errors and route-template/status/duration logs. Controls use the container-decoded servlet path so percent-encoded auth aliases cannot skip them. No raw path/query, body, token, account identity, question/answer or excerpt is logged in application request events. Added safe RAG outcome/strategy/context/citation counts, not source content.
- `ApiExceptionHandler` now covers generic unexpected 500, method 405, media 415, missing route and parameter/constraint cases consistently. Existing dependency/storage/provider 503 and invalid-model 502 semantics remain; errors never disguise a provider failure as abstention. 429 includes conservative Retry-After guidance. Error bodies retain `{code,message}`; `X-Request-ID` is diagnostic, not trusted identity. Early proxy/container rejects may have no backend ID.
- `SecurityConfig` adds CSP/referrer/permissions policy and an explicit narrow browser-origin policy. Local HTTP stays same-origin; optional exact PUBLIC_ORIGIN supports a TLS gateway's HTTPS origin across the internal HTTP hop **without trusting forwarded protocol headers**. Unknown origins receive safe JSON 403. New `ProductionConfig` fails startup for insecure cookies, enabled evaluation export or missing/non-HTTPS public origin. No paid model is required by this profile; mock mode remains explicitly labeled.
- New `ProviderEndpoint` unifies credential-free HTTPS/loopback validation across chat, embeddings and reranking, sanitizing malformed configured URL errors. `LocalDocumentStorage` refuses following source/preview file links. Earlier source ownership/citation validation, BM25/RRF scoring, provider adapters and chat semantics remain active and covered by all earlier tests. V1–V6 migration hashes are unchanged.
- Docker/nginx configuration: non-root app users, read-only app roots, bounded tmpfs/memory/PIDs, dropped capabilities and no-new-privileges; bounded Tomcat work and JVM CPU/memory behavior; rotating app/edge logs. nginx uses safe method/status/duration/upstream ID logging, no raw target/query logs; native nginx error logs are disabled for privacy. Built HTML has no-inline/self-only script/style CSP, no framing/no-referrer/nosniff/permissions headers, safe blob source PNGs and no-store HTML. Upload edge errors are safe JSON. Proxy Host is preserved; caller forwarding/correlation headers are stripped. `nginx -t` passes.

### Setup, deployment and acceptance files

- New `infra/init_env.py` creates random **local database/JWT** secrets into a new 0600 file, updates selected host ports/URLs, prints no secret and refuses to overwrite existing configuration. It does not invent provider keys. New `infra/tests/test_ops.py` checks private/random setup, existing-file preservation and invalid/overlapping port rejection.
- New `infra/compose.production.yaml` and `infra/production.env.example` define a guarded HTTPS deployment configuration with separate app/migration database identities. Rendered configuration was checked without printing secrets: bootstrap-admin credentials do not enter legacy backend DATABASE_* bindings; request-pool/migration credentials are separate; secure cookies/export/origin settings are enforced. Operators must provision pgvector/roles/TLS/gateway/secrets. Startup Flyway credentials still reside in the process unless operators use a separate migration step and disable runtime Flyway afterward; this limit is explicit.
- New `infra/backup.py` quiesces the selected local Compose backend, creates private database/document archives with checksums, and attempts backend restart. New `infra/acceptance.py` generates an isolated project/env/ports/empty volumes, builds source, validates domain/security flows and real backup/restore integrity, checks a database outage/recovery, and removes **only its own** project/volumes. It leaves private logs/env/backups for operator retention under ignored `infra/reports/`.
- New `SECURITY.md`, `docs/security-review.md`, `docs/deployment.md`, `docs/acceptance.md` and actual synthetic `docs/acceptance-local.json`. Updated README, architecture/API/OpenAPI **v0.8.0** (34 operations), environment templates, Docker/Compose/nginx and this report. Deployment docs cover exact local/production commands, TLS/CORS/proxy trust, roles/Flyway, capacity/logging, backup/restore, credential rotation/revocation and remaining gates. No remote deployment/publication was performed.

### Actual complete verification

- **Complete backend `mvn -o -f backend/pom.xml verify`: 191 passed, zero failures/errors/skips**, comprising **102 unit/web + 89 real PostgreSQL/pgvector integration** tests. All 167 approved regressions remain, including the corrected refresh-token hash/replay/newer-access invalidation assertions, analytical BM25/RRF tests, LLM protocol/generated-answer/grounding/citation checks, tenant isolation, deletion races, history/source pages/feedback and evaluation capture. AuthCollectionsIT only raises the signup budget for bulk test setup; its existing correctness assertions are preserved. Baseline/Flyway test expectations advance to V7 without weakening vector/backfill assertions.
- New 24 tests cover pre-BCrypt account/peer limits, spoofed forwarding, concurrent exact counters, cross-instance/expiry/private keys, bounded/released auth permits, retained live consumed-token replay, strict/oversized/unknown-length JSON, decoded route aliases, safe methods/media/unexpected/dependency failures, request ID/privacy log/MDC behavior, hostile/known HTTPS origins, provider URL sanitation, symlink defenses and production startup rejection/acceptance boundaries.
- **Complete Python evaluation suite: 37 passed**, no skips, including native installed Ragas/OpenAI-compatible loopback fixtures and null/error/coverage/mode semantics. **Infrastructure operations suite: three passed.** Frontend TypeScript/Vite production build passed. No React product source was changed; the deploy shell/headers were changed and exercised in the browser.
- The existing Phase 2, 3, 4 and 6 Chrome regressions all pass against the hardened built stack: accounts/session refresh/private CRUD, PDF/DOCX/TXT statuses/pages/download/deletion, exact citations/unknown/empty/stateless questions, saved chat/follow-up/history/source PNG/navigation/feedback/redaction, simulated outage UI, desktop/mobile and no JavaScript errors/persistent access tokens. Phase 2 and 6 were rerun after final origin/decoded-route image changes and passed. Desktop/mobile screenshots were visually inspected.
- **Final isolated fresh-install acceptance: 12/12 checks passed**; actual summary is [acceptance-local.json](acceptance-local.json), private details under `infra/reports/phase8-acceptance-verified/`. The script used new secrets/ports/empty volumes, all seven migrations, three fixture formats and seven real chunks, validated original PDF page 4/DOCX preview page 1/TXT preview page 2, real page PNGs, mock generated answers/exact unknown abstention, owner-only collection/document/chat/feedback operations, saved history/feedback, disabled evaluation, payload limits and a **live percent-encoded registration throttle probe**. It verified source-driven redaction/deletion and later abstention.
- That final run created a quiesced database+source backup, restored the database into a separate disposable database, and verified **three restored documents, seven chunks/vectors, two messages, one feedback record and schema V7**, plus all three archived original-source checksums. It stopped only the isolated test database, observed safe HTTP 503, restarted it and verified recovery. This is tested DB restore/archive integrity, not a claimed remote disaster-recovery failover. Every generated acceptance project/volume was removed.
- The 60-case Phase 7 dataset loads/validates; independent mock snapshot replay yields identical dataset/snapshot fingerprints, deterministic metrics and null/NOT_RUN Ragas metrics. Published Phase 7 results remain 22 answered/38 abstained and 55% known answer coverage. No mock result is presented as semantic quality, and no API key/live judge was introduced or used.
- Recorded `npm --prefix frontend audit --omit=dev --json` reports **zero production npm advisories** at validation time. Java/full image advisory feeds and an independent penetration test were not performed; no broader CVE-clean or exploit-free claim is made.
- Built images start successfully and all three original services remain healthy on 55432/58080/5173. Direct/proxied readiness both return HTTP 200 with PostgreSQL/pgvector UP; schema is V7. Runtime inspection confirms non-root app users, read-only app roots, ALL capabilities dropped, no-new-privileges, and configured PID/memory bounds. Local chat/embeddings remain mock, hybrid enabled, reranking disabled and evaluation export disabled.
- The private local `.env` remains byte-for-byte unchanged (already mode 0600), and earlier migration hashes match their initial values. Browser scripts deleted their synthetic collections/files; exactly **12 known synthetic browser accounts** were removed by exact email after confirming no owned collections remained. User data and unrelated services were preserved. No Git repository was initialized; the protected placeholder does not support claiming a tested Git clone.

### Corrections observed while hardening

The initial adversarial test showed that disabling Jackson scalar coercion alone still accepted numeric display names. Explicit Textual coercion rules now reject numbers/booleans; the assertion was retained. Validation-only requests use distinct fixture peers so tiny test signup limits do not obscure parser assertions. A final source review identified raw-URI checks as a potential encoded-route bypass; controls now use decoded servlet routes, unit tests fail if reverted, and the fresh live alias probe confirms the real HTTP path reaches the same limiter. TLS termination also requires an explicit known HTTPS origin when forwarding headers are ignored; that path is covered by rejection/allowlist tests and production startup guards. Complete relevant suites/images/acceptance were rerun after these changes; no failing/skipped test was presented as a pass.

### Exact commands and stop boundary

Run from the repository root (see deployment/evaluation docs for prerequisite setup). No provider key is needed for these local/protocol checks:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
python3 infra/acceptance.py --output infra/reports/new-unique-acceptance-run
python3 infra/tests/phase2_smoke.py
python3 infra/tests/phase3_smoke.py
python3 infra/tests/phase4_smoke.py
python3 infra/tests/phase6_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

To replay the exact local deterministic capture, use the Phase 7 snapshot at `evaluation/reports/phase7-review-60-complete/snapshot.json` with `score --mode mock`; the Phase 8 replay/comparison is under `infra/reports/phase8-evaluation-replay/`. Fresh checkouts create their own snapshots as documented. Runtime private acceptance logs/env/dumps are ignored; published acceptance summary contains no credentials/private user data.

## Remaining acceptance and deployment limits

Implementation is complete through Phase 8 within the documented local/protocol scope, and work stops. The original real-quality criteria (semantic paraphrase benefit, reranking improves/preserves quality, real-provider grounded-answer quality) remain **unverified** without intentionally configured live application/judge/embedding/Cohere credentials. Local fixtures are not substituted for those measurements. Public TLS/DNS/certificate renewal, external role provisioning/gateway abuse controls, full remote recovery and hostile-file process isolation are not certified by the local suite.

No hard whole-CPU parser/render deadline, malware scanner, OCR, original DOCX layout pagination, email verification/password recovery, automatic JWT key ring, tamper-resistant audit trail, re-embedding workflow, ANN/inverted-index scalability or streaming was added. These limits are explicit in SECURITY/deployment/acceptance docs; they do not become completed features because the local tests pass. No later phase, external publication or remote deployment is started.

## Post-Phase 8: authentication presentation refresh

Implemented the separately requested login/registration redesign using the supplied purple-blue reference: responsive split-screen layout, original glowing document-vault SVG, local Manrope typography, gradient/glass styling and subtle reduced-motion-aware animations. Added explicit form labels, password visibility, accessible focus/loading/error presentation and compact mobile styling. Existing authentication functionality, API integration, field validation, ownership/security enforcement and workspace styling are preserved. Unsupported OAuth/password recovery flows were not added.

Files: updated `frontend/src/AuthPage.tsx`; added `frontend/src/AuthArtwork.tsx`, `frontend/src/auth.css`, `frontend/src/assets/fonts/manrope-latin.woff2`, `frontend/public/fonts/Manrope-OFL.txt`, `infra/tests/auth_ui_smoke.py` and `docs/auth-ui.md`; linked the guide from README. The submit handler matches its original bytes. All 118 captured protected backend/frontend/configuration files, including the private `.env`, match their pre-change SHA-256 values.

Actual checks: frontend TypeScript/Vite production build passed; frontend Docker image built and started successfully. The new browser check passed both modes at five viewport sizes (320/390/768/1440/1920 px), without horizontal overflow, JavaScript/CSP errors or persistent auth state. It verifies password visibility, original byte/native validation, keyboard order, safe loading/error recovery and normal/reduced-motion behavior. Desktop/mobile screenshots were visually inspected. The existing real-backend Phase 2 browser regression also passed registration/login/logout, restoration/automatic refresh, private CRUD/profile and cross-user denial. Its two exact synthetic accounts were cleaned up only after confirming no owned collections remained.

All three Docker services are healthy; direct/proxied health endpoints return HTTP 200. Backend/evaluation code did not change, and their complete suites were not rerun for this UI-only change; earlier Phase 8 counts are historical, not new runs. No real-model quality, remote deployment or new product phase is claimed. Exact commands, test prerequisites and scope are in [the authentication UI guide](auth-ui.md). Verification logs and ten responsive screenshots are under ignored `infra/reports/auth-redesign/`. Work stops after this redesign.

## Post-Phase 8: dashboard and internal-screen presentation refresh

Implemented the separately requested white-and-lavender visual refresh across overview/collections, collection details, document upload/list/text inspection, independent Q&A/answers/citations, conversations, saved chat/history/feedback, source viewing, dialogs and profile settings. White cards, subtle purple-blue gradients, local Manrope typography, existing Lucide icons, consistent spacing, clearer text contrast, focus states and reduced-motion-aware transitions share a scoped visual system. The original neutral `#f8f9fc` page background, DocuMind branding, navigation, functional content order and responsive layout structure are retained. The shared ChatGPT reference page was inaccessible through available tools; the written visual direction was used, with no claim of a verified pixel match.

The **only modification to existing application source is one `workspace.css` import in `frontend/src/main.tsx`**. New files are `frontend/src/workspace.css`, `infra/tests/workspace_ui_smoke.py` and `docs/workspace-ui.md`; README and this report link/document the work. A 137-file pre/post SHA-256 comparison confirms 136 existing files are unchanged, and removing that import reproduces the original `main.tsx` hash. All existing TSX page components, original workspace/auth styles, API/context/routes, validators/handlers, backend source/tests/migrations, dependency manifests, security headers and private `.env` are preserved. There is no new API, feature, provider or external asset dependency.

Actual verification:

- TypeScript/Vite production build and frontend Docker image build passed. Only the frontend was rebuilt/recreated; backend/database remain on their existing stack/data.
- The new isolated presentation check passed six screens at five viewport sizes (320/390/768/1440/1920 px), captured **45 screenshots**, and checked collection dialogs, source viewer/page navigation, feedback, empty/error/retry/answer/abstention states, local typography, normal/reduced-motion transitions, original page background and absence of horizontal overflow, JavaScript/CSP errors, external requests and persistent auth state. Desktop/mobile screenshots were visually inspected. Sample documents/answers/source images in this check are browser fixtures, not live RAG evidence or AI quality results.
- Existing real-backend **Phase 2, 3, 4 and 6 browser regressions passed**: protected routes, registration/login/logout, restoration/automatic refresh, private collection CRUD/profile/cross-user denial; actual PDF/DOCX/TXT upload, metadata, previews/downloads and malformed/OCR statuses; known/unknown/empty questions, exact abstention/citations, deletion clearing and outage UI; saved chat/reload/rename/delete, grounded mock follow-up, actual source-page PNG/text/navigation/download, feedback persistence, cross-user access denial and source-deletion redaction. Phase 6 was rerun after the final mobile send-button spacing refinement. These retain existing mock-provider limitations.
- The existing login/registration UI regression passed again at five widths, preserving visibility/validation/loading/error/keyboard/reduced-motion behavior and no JavaScript/CSP errors. Its earlier purple-blue design is unchanged.
- Three Docker services are healthy and direct/proxied `/api/health` endpoints return HTTP 200 with PostgreSQL/pgvector UP. Exactly **12 known synthetic browser accounts** created during successful runs were removed after confirming no owned collections remained. User data was preserved.

A parallel final browser attempt was interrupted during verification; it was not counted as a pass. The isolated presentation check and real browser workflows subsequently passed in sequential runs. Text contrast and mobile composer spacing were refined during visual review and the relevant final build/UI/chat checks were repeated. No full Java/Python evaluation rerun is claimed for this stylesheet-only change; Phase 8 suite counts remain historical, and live-model quality/public deployment remain unverified as before.

Exact commands, prerequisites, preservation boundary and fixture limitations are in [the workspace UI guide](workspace-ui.md). Logs and responsive screenshots are under ignored `infra/reports/workspace-redesign/`. No additional product phase or backend change was started; work stops after this UI refresh.

## Post-Phase 8: attached-reference component redesign

The user supplied the actual white-and-lavender dashboard image and requested a more visible internal redesign. This supersedes the earlier styling-only composition. The attachment was inspected directly. The original neutral page background, BookOpen/DocuMind branding, authentication and existing workflows are retained; this is UI work, not a new backend phase.

### Implemented presentation

- New `frontend/src/Dashboard.tsx`: illustrated personalized welcome, collection preview/create tile, four summary cards, recent conversations, service-status rail and a prominent question-entry panel. Welcome upload/question entries link to the existing collection workflow. Dashboard shows three collections per page; the full library keeps six and both retain server pagination. Summary totals/recent rows use existing owner-scoped endpoints through the unchanged API client. Document count is explicitly **Documents in view / In the collections shown below**, from at most three displayed collection-document totals. An unavailable count is `—`, not a fabricated zero. Conversation rows use actual backend dates/titles; no fake audit events, growth percentages or model accuracy is presented. Backend/database/vector health is connected/checking/not-verified from the existing health logic; no embedding/live-provider health or graph is invented.
- Reworked `Workspace.tsx` navigation/toolbar and page composition; illustrated collection covers, create tile and collection identity header in `CollectionsPanel.tsx`; clearer conversation/history/message composition in `ChatsPanel.tsx`; profile cover/form/privacy composition in `ProfilePage.tsx`; question banner and upload/file-type presentation in `QuestionPanel.tsx`/`DocumentPanel.tsx`. Replaced the scoped `workspace.css` with the reference-based system, including responsive grids, floating panels, pastel covers, gradient actions, source/dialog/feedback styling, readable foregrounds and reduced-motion transitions.
- Original hero generated with the **imagegen skill, built-in tool**, then copied into `frontend/public/images/knowledge-hero.png` (1536 × 1024 RGBA, 1,705,765 bytes). It is a static local asset; no runtime generation or paid startup dependency is introduced. The existing bundled font/license and Lucide icons are reused. The exact generation prompt and asset provenance are in [the updated UI guide](workspace-ui.md).
- No fake notification, upgrade, global search or accuracy controls were added. Toolbar is an explicit library navigation link. Existing navigation destinations and disabled All documents control remain. No mock collections/documents were inserted into the user's account to imitate the reference.

### Preservation and actual verification

- Pre/post SHA-256 comparison of **138 existing files** identifies only the seven intended UI files above (`Workspace.tsx`, `CollectionsPanel.tsx`, `ChatsPanel.tsx`, `ProfilePage.tsx`, `DocumentPanel.tsx`, `QuestionPanel.tsx`, `workspace.css`) as changed: **131 existing files are unchanged**. Backend source/tests/migrations, authentication pages/context, API client/routing, manifests/lockfile, nginx/security headers and private `.env` match their original hashes. Existing collection save/remove/start-chat, upload/retry/download, question/citation/download, chat/history/feedback and profile-save logic was compared against captured originals: handler/state logic is byte-for-byte preserved. The collection loader adds only the optional dashboard presentation callback and page size; no mutation endpoint/DTO/authorization contract changed.
- Final TypeScript/Vite production build and frontend Docker image build passed. Only the frontend was built/recreated by this work. The generated hero is bundled locally and loads successfully under the unchanged CSP.
- Updated `workspace_ui_smoke.py` passed all six screens at 320/390/768/1440/1920 px and captured **45 responsive views**. It checks dialogs, feedback, source navigation, background/font, overflow/modal bounds, empty/error/retry/answer/abstention states and no JavaScript/CSP errors, external asset requests or persistent auth state. New assertions verify dashboard totals, correct per-view document sums across pagination, zero for an empty successful response, `—` for unavailable counts, conversation recovery and entry links. Fixture data is explicitly separate from real backend/AI results. Desktop/mobile images were visually inspected; summary/banner alignment and question-panel contrast were refined before final verification.
- Existing real-backend **Phase 2, 3, 4 and 6 browser regressions all passed**: account/session restoration/refresh/logout, private collection/profile CRUD/cross-user denial, actual PDF/DOCX/TXT ingestion/download/preview/page metadata and malformed/OCR statuses, known/unknown/empty questions/exact abstention/citations, saved chat/reload/rename/delete/follow-up, actual source-page PNG/text/navigation/download, feedback persistence, outage UI and deletion redaction. Existing **auth UI regression passed** at five widths, preserving login/register presentation, password/native/byte validation, loading/errors, keyboard and reduced-motion behavior. These are local mock-provider/protocol results, not new semantic-quality claims.
- Three original Docker services are healthy. Direct `58080/api/health` and proxied `5173/api/health` return HTTP 200 with database/pgvector UP. Exactly **eight known synthetic browser accounts** from successful real-backend runs were removed after checking no owned collections remained. User data was preserved.
- The user's existing Chrome dashboard was inspected before refresh: it was still displaying the earlier layout. It was safely refreshed on the overview page, and the new personalized welcome, local hero, actual zero-count summaries/empty state, question entry and service rail were observed in that same signed-in account. No user document, account setting or collection was modified during this browser check.

Initial build caught and fixed an extra closing JSX tag in the new sidebar markup. No failed build was counted as a pass. The final source was built and all relevant browser regressions completed successfully. Full Java/Python evaluation suites were not rerun for UI-only changes; prior Phase 8 complete-suite results remain historical. Live provider connectivity/AI quality and public deployment limitations are unchanged.

The current [workspace UI guide](workspace-ui.md) contains exact build/test/health commands, read-only summary semantics, asset and full prompt. Private verification logs/screenshots and preservation snapshots are under ignored `infra/reports/reference-ui/`. Work stops after this reference-based UI redesign; no new backend feature or subsequent phase was started.

## Post-Phase 8: shared Inter, button and icon design system

Implemented the separately requested shared design-system upgrade using the supplied [Instagram button study](https://www.instagram.com/p/DgPDTjqzI-V/) as interaction/style inspiration. The web reader could not retrieve the post, but it was inspected in connected Chrome after dismissing the non-binding sign-in overlay. No social interaction, login, terms acceptance or asset copying was performed. The existing light lavender-white background, illustration, branding, dashboard composition and functional layouts remain.

### Actual shared components and styling

- New `frontend/src/ui/Button.tsx` supplies native `Button` and router `LinkButton` variants (`primary`, `secondary`, `danger`, `ghost`, plus existing navigation/tile layouts) and shared compact/standard/large/icon sizes. **71 existing action controls across nine internal components** now use these primitives: workspace/dashboard, collections, documents, questions/citations, chat/history, feedback, source viewer and settings. Native props/refs/router destinations are forwarded; existing implicit form submission is retained. Loading indicators consume existing busy states, with no request logic in the primitive.
- New `ui/icons.tsx` wraps the **33 used Lucide icons**, with a common stroke/optical scale and decorative accessibility defaults. `ui/IconSizeContext.ts` consistently sizes control icons without extra DOM wrappers: standard 16 px, icon controls 18 px and large/navigation 20 px. No second icon set or new dependency is installed.
- New `ui/theme.css` is imported once from `main.tsx`: self-hosted Inter, shared type/weight/spacing/radius/color/shadow/motion tokens, gradient primary pills, outlined secondary controls, selected feedback/danger/ghost variants, focus/disabled/loading/press/hover states and fields. `workspace.css` consumes these tokens and retains page layout/decorative surfaces; **98 legacy per-page control declarations were removed**. Shared card flex treatment aligns action footers across descriptions of different lengths. No ad hoc button skins were added to individual pages.
- Bundled the official unmodified Inter variable WOFF2 at `frontend/src/assets/fonts/inter-variable.woff2` (**352,240 bytes**) and its OFL at `frontend/public/fonts/Inter-OFL.txt`. License is present in production output. No runtime external font request, API key, npm manifest/lockfile change or paid startup dependency is required. Auth pages retain their approved dark design/Manrope typography and original implementation.
- Added [shared component usage, token/reference/font provenance and exact commands](design-system.md); updated README and the current workspace UI guide. No backend/API/provider/authorization feature or new product phase was added.

### Preservation and completed verification

- Pre/post SHA-256 comparison covers **139 existing files**: only the nine internal TSX presentation consumers, `main.tsx` and `workspace.css` changed (**128 existing files unchanged**). All backend source/tests/migrations, API client, auth pages/context/routes/styles, security headers/nginx, manifests/lockfile and private `.env` retain their original hashes. Source comparisons confirm **all original hooks/handler/API bodies in all nine consumers remain byte-for-byte unchanged**. AST comparison confirms all **71 migrated controls** retain their native attributes, destinations, labels/children and event bindings; only shared appearance/loading props/classes change.
- Parsed before/after CSS comparison confirms navigation, toolbar, main-area and dashboard width/height/position/grid/spacing declarations are unchanged at every breakpoint. Browser checks retain the original `#f8f9fc` background and desktop/mobile composition. Typography/control sizing may naturally change text wrapping; header actions wrap within their existing layout.
- Final TypeScript/Vite production build and frontend Docker build passed. Only the frontend was rebuilt/recreated by this work. CSS/font assets load under the unchanged CSP.
- Updated `workspace_ui_smoke.py` **passed six screens at five sizes (320/390/768/1440/1920 px), capturing 45 views**. Checks now enforce shared component/icon use, locally loaded Inter, primary pill/gradient/border appearance, common 16/18 px control icons, compact height, disabled opacity, visible loading/aria-busy, keyboard activation, normal/reduced-motion hover behavior, and unchanged background/layout. Existing modal/source navigation, feedback, empty/error/retry/answer/abstention and accurate dashboard totals/pagination/unavailable-count checks remain. No overflow, JavaScript/CSP errors, external asset requests or persistent auth state was observed. Fixture checks are UI assertions, not real-model quality results.
- Existing real-backend **Phase 2/3/4/6 browser regressions all passed**: native form submission/auth refresh/protected routes/private CRUD/profile and cross-user denial; actual PDF/DOCX/TXT ingestion/previews/downloads/page metadata/malformed and OCR statuses; known/unknown/empty questions/exact citations/abstention and outage/deletion clearing; saved chat/reload/rename/delete/follow-up, source page PNG/text/navigation/download, feedback persistence, private access and source-deletion redaction. The separate auth UI regression also passed at five widths, preserving validation/visibility/loading/errors/keyboard/reduced motion and the original auth design. Local AI remains mock; no new live-model quality claim is made.
- Connected Chrome's current signed-in overview was safely refreshed, preserving user data. The rendered page reports **Inter**, **zero native action buttons bypassing the shared component**, the original background RGB and the existing dashboard arrangement. Screenshots were visually inspected.
- All three original Docker services are healthy. Direct `58080/api/health` and proxied `5173/api/health` return HTTP 200 with PostgreSQL/pgvector UP. Exactly **eight known synthetic browser accounts** from successful regressions were removed after confirming no owned collections remained; unrelated accounts/data were preserved.

The first shared browser pass caught a reduced-motion hover conflict. Hover/press/icon transforms are now gated by `prefers-reduced-motion: no-preference`, and the assertion passes in the final run. A CSS cascade review also corrected base-rule specificity so compact sizing, borders and disabled opacity are controlled by the shared variants. An interrupted early attempt and the failed motion assertion were not counted as passes. The final source was rebuilt and all six browser scripts subsequently completed successfully. Full Java/Python evaluation suites were not rerun for this UI-only change; earlier Phase 8 full-suite counts remain historical.

Build/test/health commands and reusable component examples are in [the design-system guide](design-system.md). Private logs, original source/hash snapshots and the 45 responsive views are under ignored `infra/reports/shared-ui/`. Work stops after this shared UI upgrade, with no new backend feature or later phase started.

## Post-Phase 8: complete midnight UI transformation — December 4, 2026

Implemented the user's complete transformation brief and attached **dark navy dashboard** as the current visual direction. This supersedes the preceding light theme, including the work stopped at the user's request. No new backend/product phase was started. The complete pasted brief was read before implementation; the existing frontend/routes/dependencies and Java/Maven/Node/Docker environment were inspected. The implementation plan was stated before editing.

### Redesigned surfaces and shared components

Dashboard, collection library/details/dialogs, document upload/list/processing/text inspection, independent questions/answers, saved chat/history/follow-ups, citations, source viewer/page navigation/downloads, inline feedback, profile settings, login, registration, session loading and connection errors now use the same dark navy palette and Inter typography. Blue-to-violet primary buttons, outlined/glass secondary controls, consistent red destructive controls, readable text, semantic status badges, gradient covers and restrained borders/shadows share the actual existing design system.

The dashboard now places a full-width personalized illustrated welcome above four horizontal summary cards, followed by paired collection/recent-conversation and question/status panels. Existing real data and pagination are retained. The shared Lucide brain wordmark uses cyan/violet accents. Mobile navigation collapses into an accessible native disclosure; the profile disclosure shows real account details and links to existing settings. Existing logout handlers are unchanged. Float/glow/reveal, hover/press and button sheen effects remain reduced-motion-aware. A visual review corrected a decorative layer crossing question-panel text and the nested background in auth inputs.

New reusable `ui/PageSearch.tsx` provides labeled **current-page-only** search. Collections match loaded name/description; documents match loaded filenames and can filter actual processing statuses. These are local UI filters; no API query/total/page size or ingestion rule changes. No global search is implied. Independent-question supporting passages are now expandable; chat retains its existing source disclosures. The source reader keeps original white page images inside the dark interface, without fabricated page numbers or source data.

**Files changed:**

- Existing application presentation: `frontend/src/styles.css`, `workspace.css`, `auth.css`, `Workspace.tsx`, `Dashboard.tsx`, `CollectionsPanel.tsx`, `DocumentPanel.tsx`, `QuestionPanel.tsx`, `ChatsPanel.tsx`, `ui/theme.css`, `ui/Brand.tsx`, `ui/icons.tsx`.
- New shared component: `frontend/src/ui/PageSearch.tsx`. Existing `Button.tsx`, `IconSizeContext.ts` and `CollectionVisual.tsx` are reused unchanged.
- Updated verification: `infra/tests/workspace_ui_smoke.py` now asserts the dark palette and new dashboard composition, mobile navigation/profile disclosures, touch sizes and current-page search/status behavior, alongside the existing state/workflow assertions.
- Documentation: README, `docs/design-system.md`, `docs/workspace-ui.md`, `docs/auth-ui.md`, this report, and new `docs/reference-theme.md` (scope, reusable components, real data boundaries, artwork provenance, original prompt and exact commands).

**Dependencies:** none added or removed. Existing locally hosted Inter (OFL), Lucide React, React/TypeScript and native HTML disclosures/dialogs are used. `knowledge-folder.png` is reused unchanged; no new image generation or external runtime asset is required. Older assets/font/source are retained.

### Preservation evidence

Pre/post SHA-256 comparison covers **176 existing application/evaluation/configuration files**. Exactly the 12 intended presentation files above changed; **164 are unchanged**. Backend source/tests/migrations, evaluation code/data, private `.env`, compose, Maven/npm manifests and lockfile, API client, routing/auth context, nginx and CSP/security headers retain their original hashes.

Source comparison confirms original hooks/request handlers remain byte-for-byte unchanged in AuthPage, Workspace, Dashboard, CollectionsPanel, DocumentPanel, QuestionPanel and ChatsPanel after excluding only the new local filter state declarations. Profile/source/feedback/auth component files are unchanged and inherit the new appearance through shared styles. No authentication, authorization, schema, parsing, retrieval/BM25/RRF/reranking, generation, grounding/citation validation or abstention behavior is modified. The authenticated user's data was not edited during live visual inspection.

### Completed verification

- **Complete backend suite:** `mvn -B verify` succeeded with **191 tests: 102 unit/component + 89 integration, zero failures/errors/skips**. Testcontainers used isolated test databases. This is a new run, not a historical Phase 8 count.
- **Frontend:** final TypeScript/Vite production build passed. Final frontend Docker image build/start passed; only the frontend service was rebuilt/recreated. Existing backend/database services/data were retained.
- **Workspace presentation:** final responsive fixture check passed six screens at **320/390/768/1440/1920 px**, capturing **45 views** including dialogs, source viewer and feedback. It verifies shared Inter/brain/buttons/Lucide, dark background/gradient/touch sizes, dashboard layout/counts/pagination/unavailable placeholders, working navigation/disclosures/local filters, loading/errors/retry/empty/answer/exact abstention, source paging, keyboard, normal/reduced motion, no overflow/modal clipping, no JavaScript/CSP errors, no external assets and no persistent access-token state. Desktop/mobile dashboard/chat/reader screenshots were visually inspected.
- **Authentication presentation:** login/register passed at all five widths, including native/UTF-8 validation, password visibility/autocomplete, keyboard, disabled/loading/error recovery, bootstrap loading/connection-error screens, shared brand/font/buttons and reduced motion. The auth check was repeated successfully after the final auth-only background refinement and final frontend rebuild.
- **Real local browser workflows:** all four existing Phase 2/3/4/6 regressions passed: registration/login/logout, restore/automatic refresh, protected routes, private collection/profile CRUD and cross-user denial; actual PDF/DOCX/TXT upload, page metadata/previews/downloads, malformed/OCR statuses and deletion; known/unknown/empty questions, exact citations/abstention and outage/deletion clearing; saved chat/reload/rename/delete/follow-up, source PNG/text/page jump/navigation/download, persisted feedback, private scope and source-deletion redaction. Existing local providers remain mock; these are workflow/protocol checks, not live AI quality measurements.
- **Live signed-in view:** connected Chrome's existing dashboard was observed rendering the new dark palette, full-width hero, horizontal real zero-count summaries, empty collections/conversations and actual health state. No account/collection/document setting or data was changed by this inspection.
- **Docker:** frontend/backend/database are healthy. Direct `http://localhost:58080/api/health` and proxied `http://localhost:5173/api/health` return HTTP 200 and `status/database/vectorExtension: UP`.
- **Test cleanup:** exactly **16 known synthetic accounts** were removed after asserting they owned no collections: eight from the current successful workflow runs and eight left by the preceding stopped verification. Cleanup used only exact emails from those successful logs; unrelated accounts/data were preserved.

An early presentation assertion needed scoping to distinguish collection status from the foundation-health status; a subsequent run caught the new select's accessible name including option text. Both were corrected. An interrupted preliminary run and failed assertions are not counted as passes. All six browser scripts subsequently passed, with auth repeated after its final visual refinement. The unchanged CSP was retained throughout.

### Screenshots, limits and review handoff

Current private screenshots/logs, preservation hashes, backend XML summaries, build output, health evidence and cleanup count are under ignored `infra/reports/dark-ui/`. Representative fixture previews: `overview-1440.png`, `overview-390.png`, `collections-1440.png`, `collection-1440.png`, `chat-390.png`, `source-viewer-1440.png`, `feedback-1440.png`, `settings-1440.png`, `login-1440.png` and `register-390.png`. Fixture names/documents/answers are test data, not inserted into the user's account.

The design intentionally adapts the reference to implemented capabilities: no invented notification count, billing/upgrade tier, demo, answer-quality percentage, growth sparkline, global sources/feedback-history endpoint, audit activity stream, upload percentage, page-thumbnail service or additional security/preferences setting. Existing contextual sources/feedback and real recent conversations remain. Local searches do not cover unloaded pages. Source excerpts are surfaced in the citation panel; no new in-PDF geometric highlight or search engine is claimed. Inter is an explicit font choice; no exact font extraction or pixel-identical artwork claim is made.

No live application/embedding/rerank/judge credentials were used, and no live-model quality/connectivity or remote deployment result is asserted. Python Ragas suites were not rerun for this UI-only transformation; existing evaluation implementation/results remain unchanged. See [the current reference guide](reference-theme.md) for exact commands and [the design-system guide](design-system.md) for component use. Implementation and verification are complete within this UI scope; work stops for the user's review before any additional changes.

## Post-Phase 8: requested 30 MiB upload limit — December 4, 2026

Raised the per-file upload limit from 10 MiB to **30 MiB (31,457,280 bytes)** at the user's request for larger Java PDF books. Frontend display/preflight validation, Java upload validation, Spring multipart limits and nginx error responses now agree. Spring/nginx allow **31 MiB total multipart request size** for overhead. The common Java `UploadLimits` constant supplies both service and servlet exception messages. The existing two-multipart-request bound is unchanged; frontend tmpfs grows from 32 to 96 MiB to accommodate larger proxy buffering, with frontend/backend container memory caps and backend tmpfs unchanged.

Changed application files: `frontend/src/DocumentPanel.tsx`, `frontend/nginx.conf`, `backend/src/main/resources/application.yml`, `backend/src/main/java/com/documind/document/DocumentService.java`, `backend/src/main/java/com/documind/common/ApiExceptionHandler.java`, new `backend/src/main/java/com/documind/common/UploadLimits.java`, and `infra/compose.yaml`. Added an exact-limit integration case in `DocumentIngestionIT` and updated the oversized fixture to 30 MiB + 1 byte. New `infra/tests/upload_limit_smoke.py` verifies real browser/server/proxy boundaries. README, ingestion/API/deployment guides and the OpenAPI description document the new limits. No dependency, migration, provider setting or private `.env` change is needed.

Actual verification:

- **Complete backend suite passed: 192 tests (102 unit/component + 90 integration), zero failures/errors/skips.** A valid one-page PDF padded with a legal comment to exactly 30 MiB is accepted, stored byte-for-byte, indexed READY and retains its original page/text. Spring file/request configuration is asserted as 30/31 MiB; 30 MiB + 1 byte is rejected without creating documents/upload quota events. Padding tests file transport/storage boundaries, not the performance of a dense multi-hundred-page book.
- TypeScript/Vite production build passed. Backend and frontend Docker images built sequentially and were activated locally; database/volumes/secrets/accounts were retained. `nginx -t` passed.
- **Real large-upload browser check passed:** an exact 30 MiB PDF traversed the UI/nginx/real Spring server, reached READY, exposed extracted Java text and downloaded identically. The UI rejected 30 MiB + 1 byte without a POST. Direct multipart upload bypassing the UI also returned safe JSON HTTP 413 for that size; nginx returned the same error above its 31 MiB total-body limit. Only the accepted document appeared in the collection. Desktop/mobile checks reported no overflow or JavaScript errors.
- Existing Phase 3 browser regression passed normal PDF/DOCX/TXT ingestion, page metadata/previews/downloads, cross-user denial, malformed/OCR statuses and document/collection deletion.
- All three Docker services are healthy. Direct `58080/api/health` and proxied `5173/api/health` return HTTP 200 with database/vector extension UP. Exactly three generated test accounts were removed after verifying their collections were gone; the user's Java collection and other data were not modified.

An environment restart interrupted the initial suite/image build. Neither interrupted run is counted as a pass. Verification was repeated sequentially with bounded Maven/test heap and completed successfully. The application container heap/memory policy was not changed to make tests pass.

The separate **500-page, 1,000,000-extracted-character, 5,000-chunk, 200-document/collection and 10-accepted-uploads/user/minute limits remain**. PDF/DOCX safety rules, ownership/auth/CSRF, retrieval, generation, citation validation and abstention are unchanged. Scanned/image-only PDFs still require unimplemented OCR; long books may need splitting into chapters. No arbitrary-book performance or live-model quality claim is made.

Repeat from the repository root against the local/test stack:

```bash
MAVEN_OPTS='-Xmx192m -XX:ActiveProcessorCount=2' mvn -B -f backend/pom.xml '-DargLine=-Xmx640m -XX:ActiveProcessorCount=2' verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml build backend
docker compose --env-file .env -f infra/compose.yaml build frontend
docker compose --env-file .env -f infra/compose.yaml up -d --no-deps backend frontend
mkdir -p infra/reports/upload-30mib
DOCUMIND_SCREENSHOT_DIR=infra/reports/upload-30mib python3 infra/tests/upload_limit_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/upload-30mib python3 infra/tests/phase3_smoke.py
docker compose --env-file .env -f infra/compose.yaml exec -T frontend nginx -t
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

The browser checks require Python Playwright and Chrome/Chromium, create synthetic accounts/documents and delete their collections. Cleanup targets only exact known test emails after checking ownership. Current logs, desktop/mobile captures, backend result counts, preservation comparison and health/cleanup evidence are under ignored `infra/reports/upload-30mib/`. No later product phase or unrelated UI/functionality change is started.

## Post-Phase 8: reel-inspired shared UI and upload motion — December 14, 2026

Implemented the latest Instagram reference as a consistent frosted blue-white design across the existing application. Shared Inter typography, Lucide icons, blue-purple pill actions, light cards, slate text, soft borders/shadows, hover/press feedback and reduced-motion handling now cover dashboard, collections, document management, questions, chat/history, citations, source viewer, feedback, settings, authentication and system states. The dashboard layout and existing DocuMind branding/artwork remain. The cloud illustration is original SVG; no creator code, remote font, animation library, paid dependency or fake product data is introduced.

The new reusable upload studio measures actual XMLHttpRequest upload bytes through the existing auth/CSRF/401 pipeline, shows unknown totals as indeterminate, separates transfer/acknowledgement from backend indexing, and turns green only for actual `READY`. It supports drag/drop, sequential batches, manual transport retry, existing-ID ingestion retry and navigation abort. There is no resumable/idempotent backend upload protocol: a lost acknowledgement explicitly tells users to check their document list before retrying. The original 30 MiB/file, upload rate and collection capacity limits remain. Backend/API authorization, provider integrations, parsing/OCR, RAG and citation validation are unchanged.

Application files changed: `frontend/src/ui/theme.css`, `frontend/src/ui/icons.tsx`, `frontend/src/styles.css`, `frontend/src/workspace.css`, `frontend/src/auth.css`, `frontend/src/api.ts`, `frontend/src/DocumentPanel.tsx`; added `frontend/src/upload/DocumentUploader.tsx`, `UploadCloud.tsx` and `upload.css`. Updated the responsive presentation test and added `infra/tests/upload_motion_smoke.py`. README and design/auth/workspace/reference guides now describe the current theme; [reel UI guide](reel-ui.md) records behavior, scope, limits and exact run commands.

Completed checks:

- **Complete backend suite:** **203 tests across all 29 test classes: 111 unit/component + 92 integration; zero failures, errors or skips.** Long combined invocations were interrupted (exit 143), including an environment restart under memory pressure. They are not reported as successful `mvn verify` runs. The final standalone unit command and three isolated integration batches each completed with `BUILD SUCCESS`; current XML reports cover every `*Test`/`*IT` class. Exact resource-bounded commands are in the reel UI guide; private logs and `backend-results.json` retain the actual results.
- **Responsive workspace presentation:** six internal routes at 320/390/768/1440/1920 px; **46 screenshots** including dialogs, source viewer, feedback and OCR retry. Shared controls/type/icons, no overflow, mobile navigation, profile disclosure, empty/error/loading/answer/abstention, counts/pagination, keyboard and motion preferences passed. The script’s prior print label said 45; the actual capture set includes the additional OCR retry view and the label is corrected.
- **Real local workflows:** Phase 2 authentication/session refresh/private CRUD/profile; Phase 3 PDF/DOCX/TXT/metadata/downloads/retry/deletion/cross-user denial; Phase 4 questions/citations/abstention/outage presentation; Phase 6 chat/history/follow-ups/source navigation/feedback/deletion; local printed-English OCR fixture all passed.
- **Live 30 MiB boundary:** exact-size PDF uploaded through UI/nginx/Spring, indexed READY, text inspected and original download identical. UI/server reject 30 MiB + 1 byte; nginx rejects requests above 31 MiB. No rejected document stored.

The first live upload regression detected a missing document-list refresh after transport acceptance. `DocumentPanel` now updates its revision when the reusable uploader reports a change; the new fixture explicitly verifies the queued document appears. Native boundary/Phase 3/Phase 4 reruns passed after correction. Initial failures and interrupted backend logs remain under ignored `infra/reports/reel-ui/` rather than being represented as passing.

Final results:

- **Frontend production build and Docker frontend rebuild/recreate:** passed. Served JS/CSS asset names match the final local production build.
- **Authentication presentation on the final bundle:** both modes at five viewport widths; native/UTF-8 validation, labels/autocomplete, visibility, keyboard, loading/error recovery, motion preferences and no JS/CSP errors or persistent auth state passed (**13 captures**).
- **Upload interaction on the final bundle:** known/unknown byte totals, drag activation, secure multipart headers, no new client upload timeout, 401 refresh, main-list refresh, queued-versus-ready, server/network failure presentation, explicit retry, ingestion retry without duplicate transfer, navigation abort, mobile bounds and normal/reduced motion passed (**7 captures**). Progress fixtures are deterministic test inputs, not measured network throughput.
- **Native exact 30 MiB boundary on the final bundle:** repeated successfully after the final transport/style changes.
- **Nine browser scripts passed** in total: workspace/auth/upload presentation plus real Phase 2/3/4/6, OCR and size-boundary workflows. All application backend source/tests/pom, environment file, nginx/security headers, frontend manifests/lockfile/Dockerfile and Compose definitions remain unchanged against the pre-task baseline (**131 protected files**). The upload-only frontend transport change is documented explicitly rather than claiming all request code is byte-identical.
- **Docker health:** backend, db and frontend are running/healthy. Direct backend and frontend-proxied `/api/health` both return `status`, `database`, `vectorExtension` = `UP`.
- **Cleanup:** test collections/documents/chats were removed by their workflow scripts. Transactional guards confirmed no remaining owned content before removing **15 actual synthetic accounts**, selected only by the exact emails from this task’s logs; two initially planned accounts were never created. Existing user data was not targeted.

Current evidence: ignored `infra/reports/reel-ui/verification.json`, `backend-results.json`, `preservation.json`, `health.json`, guarded cleanup logs, final browser/build logs and screenshots. The documented integration batches and unit command together cover the entire backend suite; no final full-lifecycle Maven success is invented for the interrupted combined runs. Python/Ragas evaluation was not rerun for this frontend-only change; no live AI provider connectivity or semantic quality is claimed. The OCR smoke is a clean printed-English fixture, not a general recognition accuracy result.

The requested UI scope is complete. No new product phase, backend feature, provider service, authentication feature or unrelated workflow is started. Work stops for review.

## Post-Phase 8: requested live document/Q&A verification — December 14, 2026

Fresh testing of the current running app passed six live browser scripts for PDF/DOCX/TXT ingestion, exact 30 MiB boundaries, source-grounded answers, chat/history/source navigation/feedback/deletion/private scope and clean English OCR. Added `infra/tests/document_roundtrip_smoke.py`: a source-reviewed three-document UI upload, ten representative questions, validation of every returned citation against stored chunks/pages, original hashes/page metadata, question quota, plus a live 60-case source/reference audit. The source audit verifies membership, not semantic truth or AI quality.

**Finding:** chat and embeddings are currently mock, real-provider keys are absent, hybrid retrieval is enabled and Cohere reranking is disabled. Four direct questions answered with valid sources; six abstained, including **three answerable paraphrase/multi-source/false-premise cases** that the mock cannot handle. The core workflow works in development mode; general AI Q&A is not fully verified or enabled. No semantic accuracy or live Ragas result is claimed.

**Fresh backend checks: 45 tests passed, zero failures/errors/skips** (10 citation validation + 16 RAG integration + 19 ingestion integration), covering invalid citations/claims, ownership, prompt injection, weak/absent evidence, file validation/OCR, provider errors, quota and deletion races. The previous 203-test run remains historical for this verification. All three app containers and both health endpoints are healthy/UP. Runtime code/configuration stayed unchanged; only a repeatable test and documentation were added. Eleven exact synthetic test accounts were removed after transactional checks confirmed no remaining owned content.

See [detailed findings, examples, book limits and rerun commands](document-verification-2026-12-14.md). Private actual answers/audits/screenshots/logs/health/cleanup are under ignored `infra/reports/document-check-2026-12-14/`; `summary.json` separates development checks from NOT_RUN live AI quality. No new phase or provider activation was started.

## Post-Phase 8: requested semantic search and safe reindexing — December 14, 2026

Implemented optional genuine local semantic embeddings with a private CPU ONNX service, a second pgvector index and owner-controlled background reindexing. Existing Spring AI orchestration, BM25/RRF, optional Cohere reranking, authenticated document/chat workflows, prompt boundaries, citation validation and exact abstention remain. OpenRouter is the user's selected answer provider; **its key and model are absent locally, so running answer generation remains explicitly labeled mock**. No live OpenRouter connectivity/answer-quality result or Ragas semantic-quality score is claimed.

Implementation includes Flyway V9 (`semantic_index_jobs`, `semantic_vectors`, quota events and published-profile `search_chunks` view); `SemanticEmbeddings`, `SemanticSearchService`, `SemanticSearchController` and `SemanticIndexWorker`; profile-aware retrieval/RAG and ingestion publication integration. The worker stages new generations, validates vectors/source fingerprints/ownership/leases, then publishes atomically. Failed/cancelled/deleted work cannot publish incomplete evidence. Old complete semantic generations or original search remain available as applicable; new uploads queue a rebuild for already-enabled collections. Reindexing preserves canonical chunks, pages, original files and saved citation identities. Rebuild/search quotas and concurrency are bounded; disabling removes only the optional index. The original global embedding-profile guard remains.

The `semantic/` service pins all-MiniLM-L6-v2 model/tokenizer revision and hashes, quantized ONNX inference and Python dependencies; it windows complete chunk text, mean-pools and normalizes 384 dimensions. It requires a private generated token, has no published host port, runs unprivileged/read-only with memory/CPU limits, and needs no paid API service. `infra/enable_semantic.py` creates private ignored `.env.semantic` without overwriting an existing file or changing `.env`; `infra/compose.semantic.yaml` enables the optional service. The deployed app currently runs all four services healthy. Keep both env/Compose files in future starts.

The collection UI now has shared-style `SemanticSearchPanel`: actual status/progress, enable/rebuild/disable, **Search by meaning → Find passages**, excerpts and existing source viewer. Question/chat responses report the actual embedding profile, while shared `DevelopmentNote` distinguishes real semantic search from mock answer generation. Other shared theme/layout/authentication functionality remains. Updated README, RAG/ingestion/API/deployment documentation, static OpenAPI and [semantic setup/check commands](semantic-search.md).

### Backend tests

**218 tests across all 31 classes passed: 114 unit/component + 104 integration; zero failures, errors or skips.** One unit run and three sequential resource-bounded integration batches completed with `BUILD SUCCESS` and cover every current test class. This is a complete suite by batches, not a claimed single `mvn verify` run. `SemanticSearchIT` adds 12 executions for atomic publication, partial failure/retry, preserved active generations, actual RAG routing/citations, authentication/ownership, new uploads, invalid vectors, deletion/disable races, expired leases and quotas. Three configuration tests verify local/remote endpoint, model/dimensions/token and disabled defaults. Existing citation, abstention, injection, provider-error, BM25/RRF, chat, ingestion/OCR and security tests passed.

### Python and model checks

**6 real local-model/HTTP tests, 5 infrastructure tests and 37 evaluation Python tests passed.** Model checks include paraphrase ranking against unrelated text, whole-chunk window coverage, auth/input/batch/base64/busy handling and strict bounded HTTP framing. A live initial reindex exposed Spring AI's chunked request framing (HTTP 413); bounded chunked handling was implemented and both protocol tests and final real browser reindex passed. Initial failed evidence is retained separately. The first evaluation attempt was denied loopback socket access by the sandbox; the permitted rerun passed. These are software/inference checks; no live chat or Ragas judge run was made, and quality scores remain null/NOT_RUN.

### Frontend and workflow checks

**Frontend production build passed** (TypeScript + Vite), all three application images plus the semantic image were built/redeployed, and **10 browser scripts passed**: workspace presentation, authentication, upload interactions, real Phase 2/3/4/6 workflows, printed-English OCR, exact 30 MiB boundary and the new real semantic workflow. Workspace presentation checked six routes at five widths with 46 captures. The semantic workflow uses the actual deployed ONNX model without mocked embeddings: “yearly vacation allowance” retrieved “Employees receive twenty days of annual leave.” ahead of an unrelated astronomy document. It verified real source-page opening, 320 px bounds, unchanged original downloads/metadata, semantic-profile Q&A with validated citations, separate mock answer labeling, cross-user denial on every new operation, rebuild and disable behavior. This small fixture demonstrates functioning semantic inference; its cosine score is not an accuracy percentage or proof of general aptitude/book-answer quality.

### Docker health and preservation

Backend, database, frontend and semantic containers are running/healthy; frontend-proxied and direct backend health return `status`, `database`, `vectorExtension` = `UP`. The private model health reports the actual pinned model and 384 dimensions. Before migration, a complete private database/document backup was created. Both pre-existing document records and both original file SHA-256 checksums are unchanged. Canonical COPY rows compared against the backup confirm all **204 existing chunk records and 2 OCR records are byte-identical**, including original vectors, text, identifiers and metadata. Original `.env` is unchanged. Test collections were deleted by the workflows; guarded exact-email cleanup removed **16 actual synthetic accounts** only after checking no remaining owned content. Existing user content was not targeted.

Actual logs, results, backup/preservation comparisons, final screenshots, build/health reports and guarded cleanup evidence are under ignored `infra/reports/semantic-search/`; consolidated `verification.json` and `backend-results.json` record final counts. Initial failures are not counted as passes.

### Remaining user setup and limits

Existing user collections have **not** been activated/reindexed: the available browser session requires login. Sign in, open the intended collection and click **Enable semantic search**; wait for **Semantic + keyword search active**. Documents need no re-upload. Configure `LLM_PROVIDER=openrouter`, `OPENROUTER_API_KEY` and `OPENROUTER_MODEL` privately in `.env`, then recreate the backend using both env/Compose files as documented. Do not paste credentials in chat. Until configured, generated answers retain development/mock limitations even though semantic passage search is real. Live provider connectivity, grounded answer quality and live Ragas scoring remain unverified. Exact whole-book shortcut counts remain unimplemented: top-k retrieval cannot establish a complete-corpus total. Existing upload/parser/OCR limits remain. No new product phase is started.

## Post-Phase 8: tester QA pass and resilience fixes — December 21, 2026

A tester-first exploratory pass found no backend, citation, grounding, ownership, auth, upload-limit or API-contract regressions, then identified frontend interruption, recovery, navigation, accessibility, contrast and discovery issues. The follow-up developer changes are frontend-only plus browser regressions and documentation; `.env.semantic`, both Compose files, semantic search, self-hosted Plus Jakarta Sans and the medium type scale remain in place.

### Tester results

- **Backend verification:** `mvn -q verify` passed **233 tests** (129 unit/web + 104 integration; zero failures, errors or skips). Infrastructure (**5**), evaluation (**37**) and real local semantic-model (**6**) Python tests passed. Frontend production build passed.
- **Live workflows:** Phase 2, 3 and 6 browser workflows, real semantic search, exact 30 MiB upload boundary and printed-English OCR all passed against the running Gemini-primary/Groq-fallback stack. Phase 4’s mock exact-answer assertion and `document_roundtrip_smoke.py`’s development-mode assertion differed under the live configured provider and remain environment mismatches, not app defects.
- **Exploratory probe findings:** raw `Failed to fetch` messages on connection loss; profile and mobile menus left open after navigation/outside click/Escape; collection detail had no collection `h1`, invalid heading order and a pre-title `h2`; brand/create-tile accessible names did not match visible names; secondary muted text fell below WCAG AA contrast (including settings intro copy); semantic status errors remained visible after successful polling; extracted-text inspection errors polluted the page error and left a permanent loading state; filtered chat lists did not show collection context or a way back; answer-polling failures were swallowed; protected `/chats?collectionId=...` deep links lost the path/query after login; profile saved status stayed visible after editing; dashboard lacked discovery metadata and `/robots.txt`.

### Developer fixes

- Shared fetch transport converts browser network rejections into friendly `ApiError` messages while preserving abort behavior; upload XHR transport errors use the same actionable error type.
- Semantic status, extracted-text inspection and pending chat answers keep errors local, clear them on recovery and offer explicit retry/refresh controls. Filtered conversations show the collection name and “Show all conversations”. Protected login returns preserve `/chats`, `/chats/:id` and query strings through a shared validated `safeReturnPath`.
- Profile and mobile navigation disclosures close on route change, outside pointer input and Escape; menu summaries expose the user name plus an accessible “Open profile menu” label. Editing a display name clears stale saved/error status.
- Collection detail uses the collection name as its single `h1`, a styled non-heading “Collection details” label before it and an `h2` chat prompt, removing the heading-level skip. Brand and create-tile accessible names no longer conflict with visible labels. Contrast values were darkened to WCAG AA, `index.html` gained a meta description and `robots.txt` is served.
- Fixture regressions were added to `workspace_ui_smoke.py`, `auth_ui_smoke.py` and `phase2_smoke.py`; docs now record the 233-test count and current resilience/regression coverage.

### Re-verification and cleanup

- **Final bundle build and container recreate:** passed. `workspace_ui_smoke.py` (46 captures at five widths), `auth_ui_smoke.py` and `upload_motion_smoke.py` passed after the final changes.
- **Live browser workflows on the final bundle:** Phase 2, Phase 3, Phase 6, semantic search, 30 MiB boundary and OCR passed; their synthetic accounts were removed in the guarded cleanup below.
- **Lighthouse:** dashboard, collections, collection detail, conversations and settings each reached accessibility **1.0**, best-practices **1.0** and SEO **1.0** after the fixes; the logged-out login page also measured 1.0/1.0/1.0.
- **Docker health:** backend, database, frontend and semantic containers are healthy; direct backend and frontend-proxied `/api/health` both report `status`, `database`, `vectorExtension` = `UP`.
- **Cleanup:** a guarded transaction removed **35** exact `documind-*@example.com` synthetic accounts, **3** owned collections and **2** owned document rows, including the two QA probe accounts/collections. The existing owner account with its two collections and the pre-existing `qa.*@example.test` account (no collections) were not targeted. Remaining user-owned collections/documents are intact.

Documented limits remain unchanged: no password reset or email verification, no automatic JWT key rotation, in-process document parsing without a whole-CPU deadline or malware scanner, and no guarantee of live-provider answer quality beyond the configured adapters. The frontend QA pass does not change backend APIs, citation validation, ownership checks, safety errors, upload limits, authentication or provider configuration.
