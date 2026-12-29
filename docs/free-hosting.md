# Free deployment: Vercel + Render + Neon

Status: deployment configuration prepared; a running service is verified separately.

## Hosting layout

- Vercel serves `frontend/` and proxies `/api/*` to the Render HTTPS backend.
- Render builds `backend/Dockerfile` on the Free plan. No paid disk is required.
- Neon Free stores users, collections, vectors, conversations, and document bytes.
- Gemini generates answers and embeddings; Groq remains configured as the fallback chat provider.

Render Free loses filesystem changes on sleep/redeploy and sleeps after inactivity.
The new `DOCUMENT_STORAGE_PROVIDER=postgres` adapter stores originals/previews in
PostgreSQL instead. The adapter defaults to a shared 200 MiB byte budget; this
project's Render blueprint configures 400 MiB. Quota decisions are serialized across
instances; this leaves database space for vectors and metadata but does not remove
the database provider's overall quota. This layout is intended for a small portfolio
demo. It has cold starts and free-tier quotas, not an always-on availability promise.

## Provision the database

Create a separate Neon Free project using PostgreSQL 16, preferably near the
backend's Singapore region. Enable pgvector with `CREATE EXTENSION IF NOT EXISTS vector`.
Use the direct JDBC hostname for Flyway/session-scoped operations, with verified
TLS (`sslmode=verify-full`), database username, and password in separate Render
environment variables. The JDBC URL must not contain a password.

For role separation, create a schema-owning migration role and a distinct request
role. Set `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, and `SPRING_FLYWAY_PASSWORD`
for migrations; grant the request role schema usage plus table SELECT/INSERT/
UPDATE/DELETE and corresponding default privileges on future application tables.
Never grant the request role schema creation or writes to Flyway history. See
`deployment.md` for the existing production-role model.

## Deploy the backend

Use `render.yaml` from branch `codex/free-hosting`, selecting only the Free plan.
Enter database credentials privately. Generate a new JWT secret for this deployment;
do not reuse local sessions or import local user data. The blueprint configures
secure cookies, the exact Vercel `PUBLIC_ORIGIN`, bounded memory, PostgreSQL
document storage, and `/api/health` readiness.

Copy the existing Gemini/Groq keys only into private Render environment variables
with the owner's permission. Use the Gemini key for `EMBEDDING_API_KEY` too.
The Gemini embedding adapter sends requests to `/v1beta/openai/embeddings` and
requests 768 dimensions. Real API calls remain subject to provider quotas. Never
put API keys, database passwords, or JWT secrets in Vercel `VITE_*` variables.

Before activating traffic, check that the chosen Gemini model belongs to the
intended free API tier and that provider billing has not been enabled unexpectedly.
The existing Groq provider must be verified independently if it returns HTTP 403.
Fallback cannot overcome an invalid/restricted provider account.

## Connect the frontend

Once Render assigns its real HTTPS hostname, run from the repository root:

```bash
python3 infra/configure_vercel.py --backend-origin https://YOUR-BACKEND.onrender.com
```

Review and publish the generated `frontend/vercel.json` to the Vercel-connected
branch. API rewrites precede the SPA fallback and preserve `/api`. The browser
continues to use relative URLs, so refresh and CSRF cookies remain same-origin.
The configuration also restores the security headers previously served by nginx.
Vercel external rewrites time out after 120 seconds; AI operations must complete
within that window. Do not cache private API responses.

## Verify after deployment

1. Confirm `/api/health` through the Vercel domain returns JSON with UP statuses.
2. Register a disposable test account; verify login, refresh, logout, and re-login.
3. Create a private collection; upload a small synthetic TXT/PDF and wait for READY.
4. Ask a supported question, inspect citation text/page, and ask an unsupported
   question to confirm abstention. Confirm the answer identifies a live provider.
5. Refresh a nested route directly and open the source viewer.
6. Restart the backend and confirm the same document and source remain accessible.
7. Use a second account to confirm private collections/documents stay inaccessible.

No live-deployment verification is implied by a local build or test result.

References:
- https://render.com/docs/free
- https://neon.com/docs/introduction/plans
- https://ai.google.dev/gemini-api/docs/openai
- https://vercel.com/docs/routing/rewrites
