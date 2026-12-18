# Architecture and phase boundaries

The specification PDF in the repository is the source of truth. Its nine phases (0–8) require approval between phases.

## Foundation

Browser → React workspace → same-origin API proxy → Spring Boot modular monolith → PostgreSQL with pgvector.

- Frontend: React 19, TypeScript, Vite, CSS, Lucide icons. Authenticated account/profile screens, private collections, and guarded routes. Collection document upload/status/download/text-inspection flows are active; stateless questions with validated source cards are active; Private Conversations/history, grounded follow-ups, source-page viewing and feedback are active.
- Backend: Java 21, Spring Boot 3.5.16, Maven, Spring Security resource server with Nimbus JWT, JDBC repositories, validated DTOs, and centralized safe errors.
- Spring AI BOM: 1.1.2. The official [1.1 compatibility documentation](https://docs.spring.io/spring-ai/reference/1.1/getting-started.html) supports Spring Boot 3.4/3.5. Embedding and chat adapters are configured explicitly; no chat/provider auto-configuration starter is enabled.
- Database: PostgreSQL 16 / pgvector 0.8.1. Flyway owns schema changes. V1 enables the extension; V2 adds users, owned collections, sessions, and refresh token hashes; V3 adds documents, durable job fields, page-aware chunks/vectors, an embedding profile, and upload quota events; V4 adds question quota events; V5 adds generated BM25 term/length statistics; V6 adds private conversations/messages/citation references/feedback and source-redaction/collection-delete triggers. Vector dimensions are checked per row. Phase 4 uses exact cosine retrieval; ANN indexes are not implemented. The default development adapter explicitly uses 64 dimensions; real providers require a separately configured, validated dimension.
- Readiness: GET /api/health verifies a live database query and installed vector extension. Successful migration is required during application startup. This endpoint intentionally exposes no model names, connection strings, credentials, or database version.
- Security: health, CSRF bootstrap, and authentication entry points are public. Own-profile, collection, document, and question APIs require valid bearer JWTs and an active database session. Collection, document, and retrieval repository queries scope resources by the owner from the JWT. Other APIs remain denied. No HTTP session is created; cookie-based CSRF protection is enabled. Passwords are hashed with BCrypt; access JWTs are held in memory, and rotating refresh tokens use HttpOnly SameSite=Strict cookies.
- Runtime: separate frontend/backend images run as non-root users. Compose exposes ports only on loopback and persists the database in a named volume.

## Planned modules

Implemented auth/user/collection modules follow layered boundaries. Controllers handle HTTP and DTO validation; services own use cases and authorization; repositories enforce scoped data access; adapters isolate external providers and file storage. Auth, user, collection, document, ingestion, embedding and storage modules are implemented. Vector retrieval, RAG, citation and LLM adapter modules are added in Phase 4; BM25/hybrid retrieval and the configurable reranking module are implemented in Phase 5; chat/history, bounded follow-up rewriting, page viewing and feedback are implemented in Phase 6.

Ingestion preserves owner/collection/document/chunk IDs, page range/kind, configured model/provider identity, tokenizer and embedding dimensions. Persistent leased jobs and deletion tokens protect atomic indexing; a worker completing after deletion cannot resurrect files or vectors. See [ingestion](ingestion.md) for lifecycle and failure recovery.

Phase 4 scopes vector candidates before scoring, checks evidence, generates natural-language statements from untrusted excerpts, and validates source references in the backend. A separate model call checks semantic support before the generated text can be returned. Phase 5 adds scoped keyword retrieval, hybrid merging/deduplication, and optional Cohere reranking. True BM25 requires term frequencies, lengths, and corpus statistics; PostgreSQL ts_rank is not BM25. Phase 7 implements Ragas as a separate offline Python utility; no judge or Python code runs in application requests.

DOCX/TXT have tested canonical PDF text-preview pages, labeled TEXT_PREVIEW; original PDF pages remain ORIGINAL_PDF. Original DOCX layout/pagination is not claimed. Image-only PDF pages are recognized by local Tesseract. V8 stores canonical OCR page text/provenance with composite ownership foreign keys; chunks retain original page numbers and OCR metadata. Rendering/downloads use the original PDF. Low-confidence or disabled OCR remains OCR_REQUIRED and retryable. See [OCR architecture and limits](ocr.md).

## Operational limits

Docker access in the implementation environment requires elevated tool execution. No Docker socket is passed to runtime containers. Dependency downloads likewise require network-enabled execution here. The host was memory-constrained during Phase 0; avoid unnecessarily concurrent services. Image tags and dependency locks are pinned, but container image digests are not yet locked. Public production health/liveness policy and deployment hardening belong to Phase 8.

## Phase 2 transaction rules

Registration commits the user and session together. Collection mutations are transactional and scoped by both resource and owner UUID. Refresh locks a session row before checking token consumption and rotating; replay commits revocation even though the request then fails. Logout takes the same session lock, preventing a concurrent refresh from escaping session revocation. JWT verification consults session state on every protected request for immediate revocation at authentication time. In-flight requests already authenticated may still finish.

Strict refresh replay detection deliberately invalidates a session on duplicate use. Frontend initialization shares a promise under React StrictMode, parallel API failures share refresh work, and Web Locks serialize supported browser tabs. Expired-session/token-row cleanup remains future hardening.

API details are maintained in `docs/openapi.json` and `docs/api.md`. The OpenAPI contract is a static developer artifact; no runtime Swagger UI has been installed. The security implementation follows the official [Spring Security CSRF documentation](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html) and [JWT resource server documentation](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html).

## Phase 3 boundaries

Spring AI EmbeddingModel adapters are behind EmbeddingGateway; local development uses labeled lexical hash fixtures and real semantic vectors require an independently configured provider. Provider/model/dimensions/endpoint identity are pinned against existing indexed data. Phase 3 established ingestion; Phase 4 adds the question endpoint described below. ANN indexes remain unimplemented. All chunk insertion is atomic with READY state. Deletion removes chunks immediately and uses a durable pending state if file cleanup must retry.

Compose now persists sources/previews in document_data and installs the preview font. Application document files remain outside the frontend build/static root. Uploaded DOCX/TXT are displayed only as escaped text or generated PDF attachments, and original files require owner-authorized downloads. Parsing is bounded and executes no embedded attachments/macros; antivirus and isolated parser processes remain outside the implemented scope.

Spring Security exempts explicit bearer authentication from CSRF (no ambient auth cookie). Cookie-based register/login/refresh/logout retain CSRF protection; the frontend continues to send headers on all mutations. This corrects the earlier broad wording that every bearer request required the header.

## Phase 4 basic RAG

The collection-scoped question controller derives the owner from the JWT. RagService reserves a persistent per-user quota and uses a bounded per-instance semaphore. VectorRetrievalRepository materializes ownership/readiness/profile predicates before exact cosine scoring, then the service applies configured evidence/context limits. Queries use the same embedding adapter as ingestion. Phase 4 originally added no HNSW/ANN, BM25, hybrid merge or reranking path; Phase 5 extends retrieval as described below.

Spring AI ChatClient receives fixed system instructions and serialized untrusted JSON user data through message objects (no document template interpolation). The model proposes natural-language statement text, exact supporting quotes and request-local source IDs. CitationValidator enforces strict JSON, bounded statement text without forged citation markers, literal disclosed/canonical quote membership (tolerating only line-wrap whitespace differences while storing the exact source substring), Unicode/page bounds, source identity and ownership. After initial validation, a separate fixed verifier prompt checks every generated assertion and question coverage against the disclosed context. Negative verdicts abstain; verifier errors fail safely. RagService rechecks current sources in a short transaction after both model calls, locking collection then documents to match deletion ordering. It returns the generated statement wording with backend-constructed markers and canonical citation metadata. Semantic verification is fallible and uses the same configured provider/model; it is not a guarantee of entailment.

V4 stores only question-quota operational events, not private question/answer text. The endpoint is stateless; Phase 6 now adds separate saved chat/history/feedback operations. Provider failures are safe HTTP errors distinct from the exact evidence abstention. The default Spring AI model is a labeled deterministic local answer/verification fixture; live OpenRouter/Gemini protocols are verified only against local HTTP fixtures. See [RAG configuration and limits](rag.md).

## Phase 5 hybrid retrieval and reranking

RagService delegates candidate selection to HybridRetriever after scope validation and query embedding. Bm25RetrievalRepository calculates true BM25 from generated chunk statistics and owner/collection/READY/profile-scoped N/df/average length. HybridMerger filters eligible lists, deduplicates chunk UUIDs and combines reciprocal ranks with stable ties. Each candidate retains canonical source metadata, actual cosine and separate optional BM25/fusion/rerank scores.

Reranker isolates the optional Cohere v2 adapter. Disabled mode performs no network work and needs no key. Enabled mode fails startup without selected credentials/model, validates bounded passage-index responses, applies a configured score cutoff, and fails safely without silent fallback. Only scoped passage text/query reach Cohere; IDs/names/pages remain backend metadata. Source deletion after retrieval/reranking is still caught by Phase 4 final validation. All three provider roles (embeddings, generation and reranking) are independently configured.

V5 is an additive stored-generated-column migration with backfill; it changes no previous migration or ingestion service. Exact scoped statistics/vector scans have bounded SQL timeouts; no ANN, inverted-index scalability or real-provider quality claim is made. See [configuration, formulas, API metadata and fixture evaluation](retrieval.md). Phase 6 now adds saved chat/history, source pages and feedback as described below.


## Phase 6 conversations and source pages

ChatController/ChatService/ChatRepository provide owned session CRUD, cursor-paged messages and idempotent durable paired turns. Short collection/session transactions reserve a five-minute fenced lease; all rewrite/RAG/provider calls occur outside database transactions. The existing RAG quota/concurrency gates apply before optional bounded history rewriting. Spring AI receives history as untrusted JSON for intent resolution, never as factual evidence; the approved retrieval/generation/grounding/citation path remains active.

A final history transaction acquires collection, source-document and session locks, rereads cited sources and saves generated text, answer/retrieval metadata and composite-owned citation references. V6 triggers redact derived answers/excerpts/feedback when sources disappear/change and delete chats as soon as a collection is marked deleting. User-authored questions are retained until chat/collection deletion. Expired turns recover lazily and late/deleted requests cannot resurrect history. Private feedback is not model context or an evaluation/training pipeline.

SourcePageService uses existing PDFBox and stored originals/canonical previews for actual page text and bounded PNG rendering. Its authenticated endpoints enforce ownership/readiness/page bounds and hold shared source locks during reads. The React modal uses temporary authenticated image blobs, page controls, text fallback and download. Parsing/rendering is not process-isolated; database timeout is not a whole-CPU deadline. New chat routes support responsive history, expandable sources, feedback, errors and loading rather than token streaming. See [contracts and limitations](chat.md). Phase 7 adds the offline evaluation boundary below.


## Phase 7 evaluation boundary

An optional authenticated EvaluationController exports the exact context list disclosed to the existing generation call, the validated answer and nonsecret configuration. RagService capture delegates to the same answer flow and rechecks current owned sources before releasing the snapshot. The feature is disabled by default; normal question/chat response contracts remain unchanged. Ownership, quotas, generation, grounding, citations, hybrid retrieval and optional Cohere selection continue through their approved code paths.

The independent Python CLI prepares only new synthetic owned collections, validates canonical reference pages, captures bounded traces, and produces fingerprinted reports. Native Ragas 0.4 metric collections use a separately configured guarded judge and evaluation embedding client. Upstream LangChain/LangGraph dependencies are confined to the optional evaluation virtual environment and are not used to orchestrate this application. Missing/error/not-applicable scores stay null; mock checks cannot invoke a judge or become real reports. Exact snapshot replay preserves deterministic metrics; live models/judges are not promised deterministic. See [dataset, commands, metrics and limitations](../evaluation/README.md). Real-model connectivity and semantic evaluation remain unverified without credentials. Phase 8 now implements the hardening/operations boundary below.


## Phase 8 hardening and operations

RequestSafetyFilter bounds non-multipart JSON and concurrent multipart work, generates request IDs and records only route-template metadata. JsonSafetyConfig removes ambiguous/coerced input; ApiExceptionHandler centralizes safe generic/method/media/dependency failures. AuthThrottle uses V7 atomic HMAC-keyed fixed-minute PostgreSQL budgets, with a per-instance concurrency semaphore and retention cleanup that preserves live replay records. Controls use decoded servlet paths and disregard caller forwarding identities. A configured exact public origin supports TLS termination without trusting forwarded protocol headers.

The constrained containers use non-root users, read-only root filesystems, tmpfs, memory/PID bounds, dropped capabilities and no-new-privileges. The production profile and optional Compose overlay enforce cookie/export/HTTPS-origin settings and separate configured database request/migration credentials. Local setup creates new private secrets without replacing existing files. Isolated acceptance builds a new project with empty volumes and validates domain flows, quiesced backup/DB restore/source checksums and outage recovery. See [security review](security-review.md), [deployment/recovery](deployment.md), and [actual acceptance boundaries](acceptance.md). Real-model quality, remote gateway provisioning and whole-process parser isolation remain unverified/unimplemented as stated there.
