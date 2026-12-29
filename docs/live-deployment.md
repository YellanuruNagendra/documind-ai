# Live deployment: Vercel + Render (free) + Neon

Production shape:

| Layer | Host | Region/plan | Notes |
| --- | --- | --- | --- |
| Frontend | Vercel | global edge | Vite build from `frontend/`, config in `frontend/vercel.json` |
| Backend API | Render web service (Docker, `backend/Dockerfile`) | Singapore, free | Sleeps when idle; kept warm by `.github/workflows/keep-warm.yml` |
| Semantic search | Render web service (Docker, `semantic/Dockerfile`) | Singapore, free | CPU ONNX (`all-MiniLM-L6-v2`); sleeps when idle too |
| Database | Neon PostgreSQL + pgvector | managed | Schema owned by Flyway migrations on backend startup |
| Files | Neon PostgreSQL blobs (`PostgresDocumentStorage`, migrations V10/V11) | same Neon database | Durable on free plan within the configured 400 MiB `DOCUMENT_STORAGE_MAX_BYTES` budget; local Compose uses filesystem storage instead |

`render.yaml` is a blueprint for fresh deployments. On the existing backend
service, do **not** re-import it; create only the semantic service and add the
variables below.

## One-time setup (account owner actions)

### 1. Clean Vercel URL (free rename) — done

The project is named `documind-ai`, but `documind-ai.vercel.app` belongs to
another Vercel team, so the project was renamed to `documind-ai-nagendra`.
Production URL: `https://documind-ai-nagendra.vercel.app` (verified: landing
page, `/api/health` and favicon all serve correctly). Code copies of this URL
(`frontend/index.html` OG tags, `.github/workflows/keep-warm.yml`, `render.yaml`,
`README.md`, `infra/seed_demo.py` default) were updated to match.

Remaining owner action: on the Render backend service set
`PUBLIC_ORIGIN=https://documind-ai-nagendra.vercel.app` and redeploy.

### 2. Semantic service on Render

1. Render dashboard → **New → Web Service** → connect this repository, branch `main`.
2. Runtime **Docker**, Docker context `./semantic`, Dockerfile path `./semantic/Dockerfile`, region **Singapore**, plan **Free**.
3. Environment variables:
   - `SEMANTIC_SERVICE_TOKEN` = a generated secret of at least 32 characters (example: `python3 -c "import secrets; print(secrets.token_urlsafe(48))"`)
   - `MODEL_DIR` = `/models`
4. Deploy. The build downloads checksum-verified model files (several minutes).
   Health check path is `/health`.

### 3. Backend environment additions (Render)

Add/update these variables on the existing backend service, then redeploy:

| Variable | Value |
| --- | --- |
| `SEMANTIC_EMBEDDING_PROVIDER` | `local` |
| `SEMANTIC_EMBEDDING_BASE_URL` | `https://documind-semantic.onrender.com` |
| `SEMANTIC_EMBEDDING_API_KEY` | same secret as the semantic service's `SEMANTIC_SERVICE_TOKEN` |
| `DOCUMIND_DEMO_EMAIL` | `demo@documind.demo` |
| `PUBLIC_ORIGIN` | your final Vercel URL (see step 1) |
| `AUTH_COOKIE_SECURE` | `true` |
| `DOCUMENT_STORAGE_PROVIDER` | `postgres` (verify this is already set on the existing service; it must stay `postgres` in production) |

The backend binds to Render's `PORT` automatically. Leave existing database,
JWT and provider variables unchanged.

### 4. Seed the read-only demo workspace

From a local checkout of this repository (the backend may take 30–60 seconds
to wake on the first request — keep the command running):

```bash
DEMO_PASSWORD='<choose-a-strong-seed-password>' \
python3 infra/seed_demo.py --base-url https://documind-ai-nagendra.vercel.app
```

This registers/logs in the demo user, creates the **Demo Workspace**
collection, uploads and indexes the sample document, and seeds a saved
conversation. The script is idempotent — re-running reuses existing records.
Afterwards, visitors can click **Explore read-only demo** on the home page.
The backend enforces read-only access server-side for passwordless
demo-login sessions (stateless questions/search still work; uploads, chats,
feedback and profile changes return `403 DEMO_READONLY`). The seed script's
ordinary password session for the same account is the operator exception used
to seed and maintain the workspace — keep that seed password private and
unused elsewhere. The seed also pre-builds the semantic index when semantic
search is configured.

### 5. Verify

```bash
curl --fail https://documind-ai-nagendra.vercel.app/api/health
curl --fail https://documind-semantic.onrender.com/health
curl --fail https://documind-ai-nagendra.vercel.app/favicon.ico -o /dev/null -w '%{content_type}\n'
curl --fail https://documind-ai-nagendra.vercel.app/
```

Then open the site: landing page renders with screenshots, **Explore demo**
opens the seeded workspace, and asking the seeded questions returns cited
answers. On the collection page, **Enable semantic search** should now be
available (first enable reindexes in the background; the free semantic
instance may need its wake-up minute).

## Known free-plan limits

- **Sleep:** both Render free services sleep after inactivity. The keep-warm
  workflow pings every 10 minutes (GitHub schedules can be delayed), so cold
  starts are rare but still possible. A paid always-on plan removes them.
- **Sleep + uploads:** a first upload/question after sleep can wait for the
  backend (and, for semantic reindex, the semantic service) to wake.
- **Storage budget:** uploaded files persist as blobs in Neon
  (`document_blobs`, total capped by `DOCUMENT_STORAGE_MAX_BYTES`, configured
  as 400 MiB on Render; adapter default 200 MiB). The Dashboard meter counts
  originals and previews against this shared budget, with a warning at 80%.
  This is separate from Neon's database-wide quota. When the file budget is full,
  uploads fail with a storage-capacity
  message until documents are deleted. Staying within Neon's free database
  size is the operator's responsibility; move to object storage (S3/R2) and
  `DOCUMENT_STORAGE_PROVIDER=file` before inviting heavy real-world use.
  The merged `render.yaml` backend service tracks `main`; the existing
  service still tracks `codex/free-hosting` until you switch its branch in
  Render settings (both branches contain the same merged code).
- **Demo quota:** anyone can open stateless questions as the shared demo
  user. Provider quota/rate limits apply to the demo identity; monitor your
  LLM provider usage after publishing the demo link.
- **Page images:** first view of a PDF page renders on the backend CPU
  (slow on free instances); afterwards the rendered page is cached in the
  `document_page_cache` table (Postgres storage) or on disk (file storage)
  and served with private cache headers.
