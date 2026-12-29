# Phase 8 API

The complete static OpenAPI 3.0 contract is [openapi.json](openapi.json). Import it into an OpenAPI viewer for schema and response details. Runtime Swagger UI is not implemented.

## Browser authentication

GET `/api/auth/csrf` returns `{token, headerName}` and sets an HttpOnly CSRF cookie. Send the returned header/token and matching cookies on cookie authentication mutations (login, registration, refresh, logout). Explicit bearer-token requests are exempt by Spring Security; the frontend sends the header on those mutations as well. The token is masked by Spring Security's default XOR handler; use the returned value rather than reading a cookie.

Successful registration/login/refresh returns `{accessToken, expiresAt, user: {id, email, displayName}}`. Refresh tokens never appear in JSON: they are sent in an HttpOnly, SameSite=Strict `documind_refresh` cookie, path `/api/auth`, with Secure configurable for local HTTP. API responses use no-cache/no-store security headers.

Send `Authorization: Bearer <accessToken>` on protected endpoints. The frontend stores this token only in memory. A reload rotates the refresh cookie; an expired access response triggers one shared refresh and retry. Logout revokes the cookie's current session, clears the cookie, and invalidates its access JWTs. Other sessions from separate logins remain active.

| Method | Path | Access / result |
| --- | --- | --- |
| GET | /api/health | Public; database and pgvector readiness |
| GET | /api/auth/csrf | Public; CSRF initialization |
| POST | /api/auth/register | CSRF; email/password/displayName; 201 |
| POST | /api/auth/login | CSRF; email/password; 200 |
| POST | /api/auth/refresh | CSRF + refresh cookie; rotate; 200 |
| POST | /api/auth/logout | CSRF + optional refresh cookie; revoke; 204 |
| GET | /api/auth/me | JWT; own profile; 200 |
| PATCH | /api/auth/me | JWT; displayName; 200 |
| GET | /api/collections | JWT; own paginated collections; 200 |
| POST | /api/collections | JWT; name/description; 201 |
| GET | /api/collections/{id} | JWT; own collection; 200 |
| PATCH | /api/collections/{id} | JWT; replace name/description; 200 |
| DELETE | /api/collections/{id} | JWT; own collection; 204 |

List accepts zero-based `page >= 0` (default 0), `size` from 1 to 100 (default 20), and returns `{items, page, size, total}` ordered by creation descending with UUID tie-breaker. Collection name is required, trimmed, nonblank, max 120; description max 2000, default empty. PATCH accepts the same input as create; omitted description becomes empty.

Registration requires display name (trimmed, nonblank, max 80), valid email (max 254), and password (min 12 characters, max 72 UTF-8 bytes). Emails normalize to lowercase with trimmed surrounding whitespace. Profile updates change display name only. Unknown DTO fields, including client-supplied owner IDs, return 400.

## Errors

Error shape: `{code, message}`. Invalid input/UUID/pagination: 400; invalid login/token/session: 401; missing/invalid CSRF or denied policy: 403; unknown collection or another user's collection: identical 404; registration conflict: 409; database failure: safe 503. Private ownership is enforced in backend repository predicates, not inferred from frontend visibility. No passwords, hashes, token values, or connection details are returned in errors.

Health success is `{status: "UP", database: "UP", vectorExtension: "UP"}`. Flyway must complete before serving requests. The chat/history/viewer/feedback APIs below require authenticated ownership; unspecified API routes remain denied.

## Document APIs

All document APIs authenticate using a bearer JWT. Ownership is enforced for collections, individual document IDs, chunks, retries, downloads and deletion. No owner ID is accepted from the client.

| Method | Path | Result |
| --- | --- | --- |
| POST | /api/collections/{collection}/documents | Multipart `file`; 202 queued record |
| GET | /api/collections/{collection}/documents | Paginated owned documents |
| GET | /api/documents | All owned documents across collections; paginated filename search and status filter |
| GET | /api/storage | Shared original/preview bytes, configured byte limit, and signed-in user's byte usage; unavailable counters are null for filesystem storage |
| GET | /api/collections/{collection}/questions/examples | Up to four example questions derived from ready owned passages, with general prompts when headings are unavailable |
| GET | /api/documents/{id} | Status and metadata |
| GET | /api/documents/{id}/chunks | Ready document passages with page metadata; paginated |
| GET | /api/documents/{id}/file | Authorized original download |
| GET | /api/documents/{id}/file?preview=true | Ready original PDF or generated PDF text preview |
| POST | /api/documents/{id}/retry | Retry FAILED ingestion; 202 |
| DELETE | /api/documents/{id} | Remove source, preview, chunks/vectors; 204 |

The cross-collection `/api/documents` list accepts `q` (trimmed, case-insensitive literal filename substring, max 255 characters), `status` (`ALL`, `QUEUED`, `PROCESSING`, `READY`, `FAILED`, `OCR_REQUIRED`, `DELETING`), and `page`/`size`. Search and status filters apply before pagination and to `total`. Items contain `{document, collectionName}`; `document` is the usual metadata record. Deleting collections and other users' documents are excluded.

Lists use the existing zero-based page/size conventions (size 1–100, default 20). Documents return `id`, `collectionId`, `name`, `mimeType`, `size`, `status`, `pageKind`, `pageCount`, `chunkCount`, `embeddingProvider`, `embeddingModel`, `embeddingDimensions`, `errorMessage`, and `createdAt`. Values not yet known are null; they are never fabricated. Chunk pages contain `id`, `documentId`, `collectionId`, `text`, `pageStart`, `pageEnd`, and `tokenCount`; they are inspection results, not answer citations or relevance scores.

Limits: 30 MiB/file, 10 accepted uploads/user/minute (survives document deletion), 200 files/collection, 500 pages, 1,000,000 extracted characters, 5000 chunks. Unsupported extension/MIME: 415; invalid/empty filename/file: 400; oversized: 413; upload quota: 429. Malformed or textless content is stored with FAILED status after ingestion, preserving the source for owner inspection/deletion. Image-only PDF pages use local OCR when enabled. Disabled or unreadable/low-confidence OCR yields OCR_REQUIRED and no chunks; engine errors/time limits yield FAILED. Retry is allowed from FAILED or OCR_REQUIRED. READY document responses add `ocrPageCount`; source-page responses add `textSource` (OCR/PDF_TEXT/TEXT_PREVIEW) and nullable `ocrConfidence`. See [OCR](ocr.md). Sources are downloaded as attachments with nosniff and CSP sandbox, not rendered as active HTML.

READY is committed only after a full parse/chunk/embed/store succeeds. Queued/processing documents cannot expose chunks or previews. Failed physical deletion yields DELETING with zero searchable chunks and HTTP 503; the durable worker retries cleanup. Collection deletion applies the same cleanup to its ready, failed, and queued documents and hides the collection while pending. See [ingestion lifecycle](ingestion.md).

## Hybrid RAG

POST `/api/collections/{collection}/questions` with a bearer JWT and `{question}`. Input is trimmed/nonblank, maximum 2000 characters; unknown fields are rejected. The collection must belong to the authenticated user. This is a stateless one-question endpoint; saved conversations use the separate chat endpoints below.

HTTP 200 returns `requestId`, `collectionId`, `status`, `answer`, `citations`, `reason`, `retrieval`, configured LLM/embedding identities, and `developmentMode`. ANSWERED contains LLM-generated natural-language statements with server-numbered markers (`reason=GROUNDED_ANSWER`), after citation validation and a separate grounding-verifier call. Each citation contains its server number, request-local source ID, real document/chunk UUID, document name, actual page/range/kind, exact excerpt, and real retrieval cosine similarity. Optional `bm25Score`, `fusionScore` and `rerankScore` retain their separate stage scores; absent stages use null. Retrieval metadata now includes raw vector/BM25 counts, bounded unique merged count, actual context count, HYBRID_RRF or VECTOR_COSINE strategy, and reranking status/provider/model. The LLM supplies statement text and supporting source IDs/quotes; it cannot supply document metadata or citation numbers. The backend validates every citation against owned retrieved evidence and rereads current source records before returning it. Semantic support is model-checked rather than mathematically guaranteed.

ABSTAINED always returns exactly “I don’t know. The uploaded documents do not contain sufficient information to answer this question.” with no citations. Empty/weak evidence avoids unnecessary model calls. Model refusal, an unvalidated/forged/stale source, or a negative semantic-verifier verdict (`UNSUPPORTED_ANSWER`) also fails closed. Both generation and verifier failures use the same safe error handling. Enabled reranker outages return `503 RERANK_PROVIDER_UNAVAILABLE`; invalid rerank indices/scores/output return `502 INVALID_RERANK_RESPONSE`, without fallback or chat invocation. Other provider outages return safe HTTP 503 after any configured automatic fallback provider has also failed; malformed/unusable provider output from all attempted providers returns safe HTTP 502 instead of invented answers or disguised abstention. A valid model abstention or negative grounding verdict is final and is not retried on another provider. Per-user request quotas and instance concurrency bounds return 429. Other-user/missing collections return the same 404 before any provider call.

The frontend collection detail includes an independent question form, current answer and source cards/downloads. It explicitly labels development adapters and clears the answer on reload/local document changes. The quick-question form remains stateless; separate Conversations screens now implement saved chat/history/feedback and a page viewer. See [RAG contract, provider setup and evidence limits](rag.md) and [hybrid retrieval/reranking configuration and score semantics](retrieval.md).


## Saved conversations, feedback and source pages

All operations derive ownership from the authenticated JWT and enforce it on the backend. Missing/foreign IDs return the same 404. Request JSON rejects unknown fields.

| Method and endpoint | Input/output |
| --- | --- |
| POST /api/collections/{collection}/chats | `{title?}` → 201 session with fixed collection scope |
| GET /api/chats | Optional collectionId, page/size → owned session page |
| GET /api/chats/{id} | Owned session metadata/processing state |
| PATCH /api/chats/{id} | `{title}` → renamed session |
| DELETE /api/chats/{id} | 204, cascades messages/citations/feedback |
| GET /api/chats/{id}/messages | Optional exclusive before sequence, size 1–100 → items/nextBefore/hasMore |
| POST /api/chats/{id}/messages | `{clientRequestId: UUID, content}` → `{user,assistant}` paired turn |
| POST /api/messages/{id}/feedback | `{rating: 1 or -1, reason?}` → private feedback |
| DELETE /api/messages/{id}/feedback | 204, removes owned feedback |
| GET /api/documents/{id}/pages/{page} | Actual page text/metadata, capped text with truncation flag |
| GET /api/documents/{id}/pages/{page}/image | Authenticated PNG of that original/canonical preview page |

Message content is 1–2000 characters, titles 1–120 and optional feedback reasons at most 1000. Rating must be a strict JSON integer, not a fractional number or numeric string. Feedback is allowed only on COMPLETE assistant messages. One session permits one active question; pending/conflicting request IDs give safe 409. Repeating a completed/failed/redacted request UUID/content returns the same turn without duplicate model calls or quota use. A five-minute lease fences late results and recovers interrupted turns on the next session access.

History is saved in PostgreSQL, in sequence order with USER/ASSISTANT roles and COMPLETE/PROCESSING/FAILED/SOURCE_REMOVED statuses. COMPLETE assistant messages contain the approved answer metadata/citations, including exact abstention when needed. Provider/rewriter errors save a safe FAILED entry and return 502/503, not an invented answer. Follow-ups use bounded untrusted history only for question rewriting; current owner-scoped documents remain the only evidence. Existing per-user question limits apply across chats and stateless questions.

Deleting or changing cited chunks redacts the entire derived assistant answer/excerpts and removes its feedback; user-authored questions remain. Deleting a collection removes its chats immediately, including while file cleanup is pending. Page reads enforce owner/readiness/bounds before parsing; unavailable/deleted sources fail safely. The browser uses escaped text and authenticated PNGs, not raw uploaded scripts. See [chat, source viewer, concurrency and retention details](chat.md). Offline Phase 7 evaluation is documented below; token streaming is not implemented.

## Optional offline evaluation capture

Both routes require an authenticated JWT and `DOCUMIND_EVALUATION_ENABLED=true`. They return 404 when disabled (the default); anonymous calls return 401. No Python/Ragas/judge runs in a Java request. No additional database migration or provider key is required for mock capture.

| Method and endpoint | Result |
| --- | --- |
| GET /api/evaluation/configuration | Nonsecret model/embedding identities, development mode, retrieval/reranker settings; no provider or quota calls |
| POST /api/collections/{collection}/evaluation/questions | Same validated `{question}`/owned stateless RAG flow and quotas; `EvaluationTrace` containing the actual generation inputs and normal validated answer |

The trace contains schema version 1, `contextStage=GENERATION_INPUT`, `generationInvoked`, the ordinary `DocumentAnswer`, all actually disclosed contexts (including uncited ones), and exposed retrieval settings. Contexts retain source/owner/collection/document/chunk IDs, checksums, text prefixes, real original/preview pages, independent stage scores and embedding profiles. Insufficient evidence may produce no generation inputs; abstention can also follow generation with context. No fabricated context/semantic score is returned. A final current-source identity/ownership check refuses stale/deleted evidence with `409 EVALUATION_SOURCE_CHANGED`. Context snapshots are private exported document text and are not retracted when a source is later deleted. Provider/validation/ownership/rate errors retain the normal question semantics.

The separate [Python runner](../evaluation/README.md) verifies fixture identities/reference pages, captures these traces and writes reports. Mock capture cannot be relabeled as real evaluation. It uses independently configured judge/embedding keys only for explicit real scoring; default startup and mock reports never call a judge.

## Phase 8 request and security behavior

Requests reaching the backend receive a server-generated `X-Request-ID`; caller IDs are replaced. Error bodies keep `{code,message}` and do not expose exceptions or private request data. Unexpected controller errors are safe 500 `INTERNAL_ERROR`; unsupported methods/media are 405/415; ordinary dependency/storage failures remain 503. Too-large non-multipart bodies are 413 `REQUEST_TOO_LARGE` (64 KiB), including unknown-length input; file limits are 30 MiB/file and 31 MiB total multipart. Strict JSON rejects duplicate/trailing content, excessive nesting/string/number sizes and number/boolean-to-text coercion. Two multipart requests can run per instance; saturation returns 429 `UPLOAD_BUSY`.

Authentication has shared PostgreSQL fixed-minute budgets (default peer 120, account login 10, registration peer 10) and four active operations per instance. The peer is the actual socket peer, never a caller-supplied forwarded address. Proxy users share that budget; public deployments need trusted gateway limits. 429 responses include `Retry-After: 60`. Decoded servlet routes are used so percent-encoded auth aliases do not skip the budget/body controls. Every live session keeps its consumed refresh hashes for replay detection; old operational counters and absolutely expired sessions are eligible for periodic cleanup.

Browser-origin access is same-origin by default. An optional exact PUBLIC_ORIGIN supports a known HTTPS gateway across an internal HTTP hop; unknown origins receive safe 403 without allow-origin headers. No wildcard origins are accepted. Production requires secure cookies, disabled evaluation export and an explicit HTTPS PUBLIC_ORIGIN. No raw forwarded protocol/client identity is trusted. CSP/framing/nosniff/referrer/permissions headers protect built browser/API responses; source downloads retain their sandbox policy. See [security boundaries](security-review.md) and [deployment](deployment.md). Response bodies and ownership/citation/chat contracts remain unchanged.

## Optional semantic collection search

The [semantic search guide](semantic-search.md) describes the optional second index and its configuration. Authenticated owners can read `GET /api/collections/{collection}/search/status`, enable/rebuild with `POST /api/collections/{collection}/search/reindex` (202), disable with `DELETE /api/collections/{collection}/search/semantic` (200), or find passages with `POST /api/collections/{collection}/search` using the existing Question body (200). Other-user/missing collections return 404. Rebuilds and searches are bounded; configuration/provider errors fail safely without mock fallback. Disable preserves original documents/search. Status reports the effective profile and answer-provider mode independently; passage search does not generate an answer. These routes are included in the static OpenAPI contract.
