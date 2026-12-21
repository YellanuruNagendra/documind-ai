# DocuMind AI

Private document question answering, implemented one approved phase at a time.

**Current scope: Phase 8 implemented, with explicit acceptance limits.** Authenticated private collections accept PDF/DOCX/TXT files and support stateless questions with hybrid pgvector/BM25 retrieval and optional Cohere reranking, configurable Spring AI LLM integration, backend-validated source citations, and explicit abstention. Configured real providers generate concise natural-language answers supported by exact source quotes; citation validation and a separate model grounding check gate the result. Default mock mode is a deterministic development fixture. Hybrid retrieval is enabled by default; reranking is disabled until explicitly configured. Private chat sessions/history, grounded follow-ups, page navigation and feedback are active. The offline Python Ragas utility, curated corpus and repeatable JSON/CSV/Markdown reports are implemented; real-model scores remain unmeasured without credentials.

The UI uses a premium 2026 visual system: self-hosted Plus Jakarta Sans typography with larger hierarchy, a deep navy sidebar, crisp white surfaces, restrained blue-violet accents, the shared Lucide brain identity and reduced-motion-aware effects. The reusable upload studio adds a glossy cloud, real transferred-byte progress, separate backend processing/readiness and manual retry. Dashboard, collections, documents, chat, citations, source viewing, feedback, settings and authentication share one responsive system. Backend workflows and security remain unchanged. See [current theme, supported scope, assets and exact verification commands](docs/reference-theme.md), [shared component usage](docs/design-system.md), [authentication UI](docs/auth-ui.md) and [workspace data semantics](docs/workspace-ui.md).

Uploads accept **up to 30 MiB per file**. A Java PDF book must also fit the existing 500-page, 1,000,000-character and 5,000-chunk processing limits; split longer books into chapters. Scanned/image-only PDF pages now use local Tesseract OCR (English by default), with bounded processing and original page references. OCR can contain errors; verify cited pages. See [OCR setup and limits](docs/ocr.md). See [ingestion limits](docs/ingestion.md).

The default embedding and answer adapters are explicitly development fixtures, not a semantic AI quality evaluation. No provider key is needed for startup. Configure an independent embedding provider and OpenRouter, Gemini or Groq for live AI, with optional automatic primary-to-fallback switching (for example Gemini to Groq on quota/rate-limit or transport failure); see [RAG configuration](docs/rag.md), [hybrid retrieval/reranking](docs/retrieval.md), and [ingestion](docs/ingestion.md).

Optional **semantic search with safe reindexing** uses a local CPU model and a second owner-scoped pgvector index, preserving originals and existing citations. See [setup, OpenRouter configuration, index controls and limits](docs/semantic-search.md). Search-by-meaning results work independently of chat; generated answers need a real configured chat provider.

## Start with Docker

Requirements: Docker Engine and Compose v2; network access for first dependency/image downloads. No paid services or provider API keys are required.

For a fresh checkout, from the repository root:

```bash
python3 infra/init_env.py
```

The helper creates random local database/JWT secrets in a new 0600 `.env`, prints no secret, and refuses to overwrite existing configuration. For occupied ports, pass `--database-port`, `--backend-port`, and `--frontend-port`; host connection/proxy URLs are updated too. No third-party API key is generated or required. Never commit the private file.

```bash
docker compose --env-file .env -f infra/compose.yaml up --build -d
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:5173/api/health
```

Open http://localhost:5173 and create an account. Registration requires a valid email, display name, and password of 12–72 characters, with a maximum of 72 UTF-8 bytes. Accounts are not seeded. Create, open, edit, and delete collections; update your display name through the account name link or Settings. Open a collection to upload documents. Use “Ask this collection” for a one-question generated answer with validated source excerpts. Use “Chat with this collection” to save questions, follow-ups, answers and feedback. Conversations lists your private sessions; the quick-question form remains stateless. Open cited pages or use “View pages” to navigate sources. DOCX/TXT citations use labeled text-preview pages, not invented original page numbers. PDFs retain original page numbers; scanned pages use local OCR when no native text is present. Unreadable/low-confidence pages stay OCR_REQUIRED and can be retried.

Healthy responses contain `status`, `database`, and `vectorExtension`, all `UP`. The UI checks actual services and supports retry. Startup requires successful migrations. Dependency failures return a safe HTTP 503.

```bash
docker compose --env-file .env -f infra/compose.yaml logs --tail=100 backend
docker compose --env-file .env -f infra/compose.yaml down
```

`down` preserves database data. `down -v` deletes it. Database initialization credentials apply only to a fresh volume; changing `.env` does not update an existing database password. Migrations are additive: V1 enables pgvector; V2 adds users, sessions, refresh token hashes, and owned collections; V3 adds document jobs, chunks/vectors, upload quota events, and the embedding profile. V4 adds operational question quota events only; it stores no question/answer text. V5 backfills stored generated BM25 term/length statistics from existing chunk text; inserts/updates/deletions maintain them atomically. This migration takes a table lock and requires backfill storage/time on large corpora. V6 adds private chat/messages/citation references/feedback and source/collection deletion triggers. Deleting cited sources redacts their derived saved answers/excerpts; user-authored questions remain until the conversation is deleted. The named document_data volume persists source and preview files. Back up it and the database together. `down -v` deletes both volumes.

## Ports in this workspace

Existing unrelated services occupy 5432 and 8080. The private local `.env` uses **55432** for PostgreSQL, **58080** for the backend, and **5173** for the frontend. Existing services were left untouched. Check http://localhost:58080/api/health directly or http://localhost:5173/api/health through nginx. Example settings retain conventional defaults.

All Compose ports bind to loopback. Override `DATABASE_PORT`, `BACKEND_PORT`, and `FRONTEND_PORT` as needed. Compose uses internal service names. For a host-run backend, also update `DATABASE_URL`; for host frontend development, set `VITE_API_PROXY_TARGET` to the backend host URL. Never place secrets in `VITE_` variables.

## Host development

Requirements: Java 21, Maven 3.9+, Node 22.12+ or Node 24, npm, Docker.

```bash
docker compose --env-file .env -f infra/compose.yaml up -d db
set -a
. ./.env
set +a
mvn -f backend/pom.xml spring-boot:run
```

In another terminal:

```bash
cd frontend
npm ci
npm run dev
```

A host backend listens on 8080 by default; override with `SERVER_PORT=58080` if 8080 is occupied, matching `VITE_API_PROXY_TARGET`. Use either the full Compose stack or host frontend/backend processes, avoiding port conflicts. Vite listens on 5173 with strict port selection.

## Verification

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend ci
npm --prefix frontend run build
```

Host backend tests require Tesseract with English language data and DejaVu Sans; Docker runtime includes both. See [OCR setup](docs/ocr.md).

Maven runs **233 tests**: 129 unit/web tests and 104 integration tests against disposable real pgvector containers. Docker absence fails the integration suite rather than skipping it. Checks cover migrations, vector SQL, readiness, sanitized errors, registration, password hashing, login, validation, private CRUD, guessed IDs, token expiry/tampering, refresh replay, concurrent refreshes, logout revocation, CSRF, own-profile updates, parsing safety, page metadata, Unicode overlap, provider errors/retries, atomic indexing, quota enforcement, deletion races, orphan cleanup, model/dimension compatibility, exact vector RAG, known/unknown questions, strict citation validation, model/source injection, real citation pages/excerpts/similarities, selected LLM provider protocols/retries/timeouts, question limits and deletion during generation/reranking. Phase 5 adds analytical BM25 scores, uncapped frequencies/Unicode, V4→V5 backfill, hybrid deduplication/reciprocal rank fusion, Cohere protocols/index validation/retries/timeouts, tenant-scoped statistics and four synthetic retrieval fixtures. The generated `backend/target/hybrid-retrieval-evaluation.json` reports fixture ranks, not real-model quality. Phase 6 checks saved/idempotent turns, feedback, ownership, lease fencing, grounded follow-ups, source-deletion redaction, PDF/TXT/DOCX page rendering/text and safe failures. `mvn test` runs the unit/web suites only. Container image builds skip tests; run verification separately. Do not pass a Docker socket to application containers.

Optional browser verification uses Python Playwright and an installed Chrome/Chromium:

```bash
python3 -m venv /tmp/documind-browser-venv
/tmp/documind-browser-venv/bin/pip install playwright==1.62.0
/tmp/documind-browser-venv/bin/python infra/tests/phase2_smoke.py
```

If needed, set `CHROME_PATH` or install the Playwright browser with `python -m playwright install chromium`. Set `DOCUMIND_TEST_URL` if the frontend port differs. The script creates two uniquely named synthetic accounts and deletes its collection on success; it leaves test accounts for inspection. Browser checks cover protected routes, registration/login/logout, session restoration, automatic refresh/retry, CRUD, cross-user read/update/delete denial, profile, mobile overflow, and absence of persistent access tokens. It saves screenshots to `/tmp` or `DOCUMIND_SCREENSHOT_DIR`. Run only against a test/local environment. Test accounts created during this implementation were removed after verification.

For the document upload/browser flow, run against the started stack:

```bash
/tmp/documind-browser-venv/bin/python infra/tests/phase3_smoke.py
```

This creates synthetic PDF/DOCX/TXT, malformed and image-only PDF fixtures, verifies real upload/progress/download/text metadata, checks cross-user denial, and deletes its collection/files. It leaves uniquely named synthetic accounts for inspection. Implementation-run accounts were removed after verification. No live provider key or user document is used by the smoke script.

For basic RAG browser verification:

```bash
/tmp/documind-browser-venv/bin/python infra/tests/phase4_smoke.py
```

It uses synthetic evidence with preview page 2, verifies exact citations and source download, known/unknown/empty questions, private scope, stateless reload, source deletion and later abstention, and a simulated provider-outage UI. It removes its test collection/documents and leaves uniquely named accounts for inspection. Implementation-run synthetic accounts are removed separately. No paid-provider call is needed.

## Authentication and deployment boundary

- Passwords use BCrypt cost 12; emails normalize to lowercase. DTOs reject unknown properties and invalid input.
- HS256 access JWTs last 15 minutes. Validate signature, exact expiry, issuer, audience, subject, and active database session. Logout/replay revokes the session before natural JWT expiry.
- Refresh tokens are 256-bit random opaque values. Only SHA-256 hashes persist. Rotation locks the session row; consumed tokens remain to detect replay. Sessions expire absolutely after 30 days.
- Refresh tokens use HttpOnly, SameSite=Strict cookies scoped to `/api/auth`. Access JWTs stay in memory, outside localStorage/sessionStorage.
- Cookie authentication mutations require a CSRF header plus matching cookie. Explicit bearer-token requests are exempt by Spring Security because authentication is not an ambient cookie. The frontend still sends CSRF headers on mutations. GET `/api/auth/csrf` returns the masked header token. Cookies and API responses are not cached. Frontend proxying avoids cross-origin access.
- `AUTH_COOKIE_SECURE=false` is exclusively for loopback HTTP development. Set it to `true` behind HTTPS; the standalone backend defaults to Secure cookies. Do not expose the local Compose stack publicly.
- Web Locks serialize refresh rotation between supported browser tabs; one in-flight refresh is shared per tab. Unsupported browsers may trigger strict replay revocation during simultaneous cross-tab refreshes and require a new login.
- Phase 8 adds shared database-backed HMAC auth budgets, bounded auth/upload/request work, strict JSON, safe generic errors, request IDs/privacy-safe metadata logs, CSP/origin guards, constrained containers and deployment/backup tooling. Expired sessions and old quota counters are eligible for periodic cleanup; live refresh replay records are preserved. Automatic signing-key rotation, password recovery/email verification and parser process isolation remain unimplemented. See [security controls](docs/security-review.md), [deployment/backup](docs/deployment.md), and [acceptance limits](docs/acceptance.md).

Embedding and LLM options in `.env.example` are active and independent. LLM_PROVIDER is mock, openrouter, gemini, or groq; selected live adapters require their own key/model. Optional `LLM_FALLBACK_PROVIDER` (none, openrouter, gemini, or groq) switches to a second real provider when the primary fails or returns unusable structured output, with `LLM_FALLBACK_COOLDOWN_SECONDS` controlling how long the failed primary is skipped; fallback never uses mock and does not bypass citation or grounding validation. Spring AI ChatClient/embedding adapters are configured manually without provider auto-configuration starters. BM25/hybrid options are active. Set RAG_HYBRID_ENABLED=false for vector-only mode. Optional reranking requires RAG_RERANK_ENABLED=true, RERANK_PROVIDER=cohere and your own COHERE_API_KEY/COHERE_RERANK_MODEL; disabled mode needs no Cohere key and never invents rerank scores. The mock answer selector only selects literal sentences; it is not a live-model or semantic-quality result. Keep `.env`, storage, logs, and generated output out of source control.

See [chat/history/viewer/feedback](docs/chat.md), [hybrid retrieval/reranking](docs/retrieval.md), [RAG setup/limits](docs/rag.md), [ingestion](docs/ingestion.md), [architecture](docs/architecture.md), [API](docs/api.md), [OpenAPI contract](docs/openapi.json), and [phase report](docs/phase-status.md).


Phase 6 browser regression (requires the running default mock-provider stack, Playwright and Chrome as above):

```bash
python3 infra/tests/phase6_smoke.py
```

Chat turns, answers, excerpts and feedback are now saved privately in PostgreSQL. Deleting a conversation removes its history; deleting a collection removes its conversations even if file cleanup must retry. Source deletion redacts affected assistant answers and feedback. Read [retention, request retries, follow-up and viewer limits](docs/chat.md) before enabling remote providers. Live-model connectivity/quality remains unverified; development follow-ups are labeled fixtures. Phase 7 adds opt-in authenticated generation-context capture and offline evaluation; see [setup, mock/real separation and actual mock report](evaluation/README.md). Phase 8 hardening and local acceptance are implemented; external deployment and real-model quality remain unverified.

## Offline evaluation

The [Phase 7 runner](evaluation/README.md) includes 60 source-reviewed cases across PDF/DOCX/TXT, independent judge/embedding configuration, native Ragas metrics, private snapshots and replayable JSON/CSV/Markdown reports. Default Compose startup runs no Python or paid judge; context export is disabled unless explicitly enabled. The expanded dataset has 40 answerable and 20 unanswerable cases, with canonical page/chunk validation and documented source reviews. The [actual local mock report](evaluation/examples/mock-report.md) records observed coverage and errors, with **no Ragas scores**. Real provider connectivity/semantic quality is unverified. The Python suite has 37 tests, including native Ragas loopback protocol fixtures; fixture scores are never presented as real AI quality.

```bash
python3 -m venv evaluation/.venv
evaluation/.venv/bin/python -m pip install -r evaluation/requirements-lock.txt
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval validate
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
```

The [actual mock report](evaluation/examples/mock-report.md) records its coverage and limitations. Existing numerical retrieval tests remain algorithm fixtures. Phase 8 is complete within the documented local/protocol acceptance scope; real-model quality and public deployment prerequisites remain explicit.

## Final local acceptance and operations

```bash
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
python3 infra/acceptance.py --output infra/reports/new-unique-run
```

The isolated acceptance command generates its own private secrets/project/ports/empty volumes, builds source, exercises mock document/chat/ownership/citation/error flows, creates a quiesced DB+document backup, restores DB state into a disposable database, verifies archived source hashes, checks dependency recovery and deletes only its test project. It preserves the main application's data. Reports/backups/env files under `infra/reports/` are ignored/private. See [actual acceptance](docs/acceptance.md), [production profile and recovery](docs/deployment.md), and [phase status](docs/phase-status.md). A production profile is supplied but no remote site is published, no TLS gateway is provisioned, and mock checks do not establish AI quality.
