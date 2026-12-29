# DocuMind AI

**Private, source-grounded document Q&A for PDF, DOCX and TXT collections.**

DocuMind AI is a full-stack RAG (retrieval-augmented generation) application where each user works inside isolated private collections. Users upload documents, ask questions or hold grounded conversations, inspect exact cited pages, and give feedback. The backend validates every citation against owned source text and runs a separate grounding check before returning a generated answer; when evidence is insufficient, it abstains instead of guessing.

The default Docker setup runs locally with deterministic mock AI adapters and needs no API keys. Real providers can be enabled independently for embeddings, chat generation, reranking and semantic search.

## Live demo

**https://documind-ai-topaz-three.vercel.app** — frontend on Vercel, backend and semantic search on Render (Singapore, free plan), database on Neon. Open the home page and click **Explore read-only demo** to browse a seeded sample workspace without registering; create a free account to upload your own documents. Deployment and seeding steps: [docs/live-deployment.md](docs/live-deployment.md).

![DocuMind AI workspace dashboard](docs/screenshots/workspace-dashboard.webp)

## Screenshots

| Collection workspace | Grounded chat |
| --- | --- |
| ![Collection workspace with documents and upload studio](docs/screenshots/collection-workspace.webp) | ![Grounded chat answer with expandable citations](docs/screenshots/grounded-chat.webp) |

| Source viewer | Citations and page navigation |
| --- | --- |
| ![Source viewer with rendered PDF page and excerpt panel](docs/screenshots/source-viewer.webp) | The workspace links answers to exact source pages, original/preview downloads and OCR-aware page labels. |

<sub>Screenshots come from automated browser UI checks using synthetic fixture collections, not private user data.</sub>

## Highlights

- **Private collections and documents** — owner-scoped CRUD for accounts, collections, documents, chats and feedback enforced in service and repository queries.
- **Document ingestion** — PDF, DOCX and TXT uploads up to **30 MiB per file**, durable leased processing jobs, atomic chunk/vector indexing, and safe deletion cleanup.
- **Scanned-PDF OCR** — local Tesseract OCR for image-only PDF pages, with bounded document/page budgets and original page references preserved.
- **Hybrid retrieval** — exact owner-scoped pgvector cosine search combined with true BM25 keyword scoring and reciprocal rank fusion. Optional Cohere v2 reranking is disabled by default.
- **Grounded answers** — generated statements must carry validated exact source quotes; a second model call verifies grounding, and weak or unsupported evidence produces explicit abstention.
- **Saved conversations** — stateless quick questions plus private paginated chat history, idempotent turns, bounded grounded follow-ups, feedback and source-deletion redaction.
- **Source viewer** — authenticated page text and bounded PNG rendering for PDFs, with labeled preview pages for DOCX/TXT (no invented original PDF pages).
- **Optional semantic search** — a local CPU ONNX embedding service (`all-MiniLM-L6-v2`) powers a second owner-scoped semantic index with safe background reindexing.
- **Provider flexibility** — mock development adapters plus OpenRouter, Gemini, Groq and compatible embedding endpoints, with optional primary-to-fallback chat failover.
- **Production-minded security** — BCrypt, short-lived in-memory access JWTs, rotating hashed refresh cookies, CSRF protection, HMAC-keyed PostgreSQL auth budgets, strict JSON, CSP, privacy-safe logs and non-root read-only containers.
- **Repeatable QA** — backend unit and real-pgvector integration tests, Python service tests, a 60-case offline Ragas evaluation harness, browser smokes and isolated backup/restore acceptance.

## Architecture

```mermaid
flowchart LR
    Browser["React 19 + TypeScript workspace"] -->|same-origin HTTPS / proxy| Nginx["Nginx edge<br/>CSP, safe logs, API proxy"]
    Nginx --> API["Spring Boot 3.5 API<br/>Spring Security, validated DTOs"]
    API --> DB[("PostgreSQL 16<br/>+ pgvector 0.8")]
    API --> Files[("Private document volume<br/>originals + previews")]
    API --> OCR["Local Tesseract OCR"]
    API --> Embed["Embedding adapter<br/>mock or live provider"]
    API --> LLM["Chat adapter<br/>OpenRouter / Gemini / Groq"]
    API -. optional .-> Rerank["Cohere v2 reranker"]
    API -. optional .-> Semantic["Local ONNX semantic service"]
    Semantic -. second pgvector index .-> DB
    Eval["Offline Python evaluation harness<br/>(outside request path)"] -. opt-in export .-> API
```

- **Frontend:** React 19, TypeScript, Vite, React Router, bespoke CSS design system, Lucide icons and self-hosted Plus Jakarta Sans.
- **Backend:** Java 21, Spring Boot 3.5, Spring Security resource server, Spring AI 1.1, JDBC repositories, Flyway migrations, PDFBox and Apache Tika.
- **Data:** PostgreSQL 16 with pgvector 0.8.1 for vectors and full-text metadata; named volumes persist database and document files.
- **Retrieval pipeline:** scoped candidates → exact cosine / BM25 → RRF fusion → optional rerank → citation validation → separate grounding verification → owned-source recheck.

The backend remains a modular monolith with explicit boundaries between controllers, services, repositories, provider adapters and storage. Details are in [architecture](docs/architecture.md).

## Tech stack

| Layer | Technologies |
| --- | --- |
| Web UI | React 19, TypeScript, Vite 8, React Router 7, Lucide, self-hosted Plus Jakarta Sans |
| API | Java 21, Spring Boot 3.5, Spring Security, Spring AI 1.1, Maven |
| Documents & AI | PDFBox, Apache Tika, jtokkit, Tesseract OCR, pgvector, BM25, RRF, optional Cohere reranking |
| Data | PostgreSQL 16, pgvector 0.8.1, Flyway |
| Semantic service | Python, ONNX Runtime, Hugging Face tokenizers, all-MiniLM-L6-v2 |
| Evaluation & QA | Python `unittest`, Ragas 0.4, Playwright browser smokes, Testcontainers, Docker Compose |

## Quick start

Requirements: Docker Engine and Compose v2, plus network access for first image/dependency downloads. No paid services or provider API keys are required for the default local stack.

From the repository root:

```bash
# Creates .env with random local database/JWT secrets; refuses to overwrite existing files.
python3 infra/init_env.py

docker compose --env-file .env -f infra/compose.yaml up --build -d
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:5173/api/health
```

Open <http://localhost:5173> and create an account. Accounts are not seeded.

If ports are already occupied, pass free ports to the init helper:

```bash
python3 infra/init_env.py --database-port 55432 --backend-port 58080 --frontend-port 5173
```

All Compose ports bind to loopback. `down` preserves data; `down -v` deletes the database and document volumes. Never commit `.env` or `.env.semantic`.

### Optional semantic search

```bash
python3 infra/enable_semantic.py
docker compose --env-file .env --env-file .env.semantic \
  -f infra/compose.yaml -f infra/compose.semantic.yaml up --build -d
```

See [semantic search setup and limits](docs/semantic-search.md). Semantic search works independently of chat; generated answers still require a configured chat provider.

### Host development

Requirements: Java 21, Maven 3.9+, Node 22.12+ (or Node 24), npm, Docker, Tesseract with English data and DejaVu Sans.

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

The host backend listens on `8080` by default; set `SERVER_PORT` and `VITE_API_PROXY_TARGET` if you use another port. Do not run host processes and the full Compose stack against the same ports simultaneously.

## Configuration

Configuration is environment-driven through `.env`; see [`.env.example`](.env.example) for every option.

- `LLM_PROVIDER`: `mock`, `openrouter`, `gemini` or `groq`; selected live adapters require their own key and model.
- `EMBEDDING_PROVIDER`: `mock` or `openai-compatible`; model, dimensions and base URL must remain compatible with indexed data.
- `RAG_HYBRID_ENABLED`: enables BM25 + vector fusion (enabled by default).
- `RAG_RERANK_ENABLED`: opt-in Cohere reranking; disabled mode needs no Cohere key and never invents scores.
- `LLM_FALLBACK_PROVIDER`: optional second live chat provider used when the primary fails or returns unusable structured output; never falls back to mock and never bypasses citation or grounding checks.
- `AUTH_COOKIE_SECURE`: `false` only for loopback HTTP development; set `true` behind HTTPS.
- `PUBLIC_ORIGIN`: exact external origin when TLS terminates at a gateway.

The mock adapters are deterministic development fixtures, not a claim of semantic AI quality. Live provider protocols are covered by local HTTP fixtures; no paid credentials are included.

## Verification

Last verified locally on December 21, 2026:

| Suite | Result |
| --- | --- |
| Backend `mvn verify` | **233 tests** — 129 unit/web + 104 integration against disposable real pgvector containers |
| Frontend production build | TypeScript + Vite build passed |
| Infrastructure Python tests | 5 passed |
| Evaluation Python tests | 37 passed |
| Semantic service tests | 6 passed |
| Browser/UI smokes | Fixture UI, auth, workspace, upload and grounded-chat flows passed |
| Lighthouse (internal fixture screens) | Accessibility, best practices and SEO at 1.0 |

Reproduce the main checks:

```bash
mvn -B -f backend/pom.xml verify
npm --prefix frontend ci
npm --prefix frontend run build

python3 -m unittest discover -s infra/tests -p 'test_*.py' -v

# Semantic service tests use the container's Python 3.12 environment:
docker compose --env-file .env --env-file .env.semantic \
  -f infra/compose.yaml -f infra/compose.semantic.yaml \
  exec -T semantic python -m unittest test_server -v

python3 -m venv evaluation/.venv
evaluation/.venv/bin/python -m pip install -r evaluation/requirements-lock.txt
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval validate
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
```

Backend integration tests require Docker; they fail rather than silently skip when Docker is unavailable. Browser smokes are optional and use synthetic accounts and documents; never run them against production. See [reference theme and UI verification](docs/reference-theme.md), [acceptance boundaries](docs/acceptance.md) and [phase status](docs/phase-status.md) for exact evidence.

## Security and privacy

- Passwords use BCrypt cost 12. HS256 access JWTs live only in memory and last 15 minutes; refresh tokens are 256-bit opaque values stored only as SHA-256 hashes in HttpOnly, SameSite=Strict cookies.
- Refresh rotation locks the session row and detects replay; logout/replay revokes the session before natural token expiry.
- Cookie-authenticated mutations require a CSRF header plus matching cookie. CSP, frame denial, no-sniff, no-referrer and strict browser-origin checks are enforced.
- Shared PostgreSQL-backed fixed-minute auth budgets and concurrency bounds protect login/registration work; request logs omit raw paths, tokens, questions, answers and document excerpts.
- Application containers run non-root with read-only roots, dropped capabilities, resource bounds and loopback-only local ports.
- Uploaded documents and chat history are private and untrusted model input. The system is not a secure sandbox for hostile public uploads; see the limits below.

For local Compose, keep `AUTH_COOKIE_SECURE=false` only on loopback HTTP. A public deployment requires an HTTPS gateway, secure cookies, external secrets, gateway rate limits and tested backups. Read [SECURITY.md](SECURITY.md), [security review](docs/security-review.md) and [deployment and recovery](docs/deployment.md).

## Known limitations

This is a portfolio/reference implementation with explicit, tested boundaries — not a certified public SaaS:

- Default mock adapters are not a semantic quality evaluation. Live answer quality, retrieval quality and Ragas judge scores remain unmeasured without real provider credentials.
- Hybrid retrieval uses exact owner-scoped scans with bounded query timeouts; ANN/HNSW indexes and inverted-index scale tuning are not implemented.
- DOCX/TXT citations use labeled canonical text-preview pages; original DOCX layout/pagination is not reproduced.
- OCR is bounded local Tesseract for printed English by default and can contain recognition errors; verify original cited pages.
- Parsing and rendering run inside the JVM without a separate parser worker, malware scanner or whole-CPU deadline. Add isolation before accepting hostile public uploads.
- Password reset/email verification, automated JWT signing-key rotation, remote backup failover, tamper-resistant audit logs and gateway/TLS provisioning are not included.
- Docker image tags and Python/npm/Maven dependencies are pinned, but container image digests are not. Dependency advisory checks are point-in-time observations, not certification.

See [docs/acceptance.md](docs/acceptance.md) and [docs/phase-status.md](docs/phase-status.md) for the complete evidence and limits.

## Documentation

| Topic | Document |
| --- | --- |
| Architecture and boundaries | [docs/architecture.md](docs/architecture.md) |
| API and OpenAPI contract | [docs/api.md](docs/api.md) · [docs/openapi.json](docs/openapi.json) |
| RAG configuration and limits | [docs/rag.md](docs/rag.md) |
| Ingestion and upload limits | [docs/ingestion.md](docs/ingestion.md) |
| OCR | [docs/ocr.md](docs/ocr.md) |
| Hybrid retrieval and reranking | [docs/retrieval.md](docs/retrieval.md) |
| Semantic search service | [docs/semantic-search.md](docs/semantic-search.md) |
| Chat, history and source viewer | [docs/chat.md](docs/chat.md) |
| Offline Ragas evaluation | [evaluation/README.md](evaluation/README.md) |
| UI design system and theme | [docs/design-system.md](docs/design-system.md) · [docs/reference-theme.md](docs/reference-theme.md) |
| Security boundary and review | [SECURITY.md](SECURITY.md) · [docs/security-review.md](docs/security-review.md) |
| Deployment, production profile and backup | [docs/deployment.md](docs/deployment.md) |
| Local acceptance | [docs/acceptance.md](docs/acceptance.md) |
| Full phase and QA record | [docs/phase-status.md](docs/phase-status.md) |

## License

Released under the [MIT License](LICENSE).
