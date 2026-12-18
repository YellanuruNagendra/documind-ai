# Deployment and recovery

## Local installation

Requirements: Docker Engine + Compose v2 and network access for first image/dependency downloads. Java 21/Maven 3.9+, Node 22.12+/npm and Python 3.10+ are needed only for host tests/development. Provider keys are optional for mock startup.

From a clean source directory, generate a **new** private environment file:

```bash
python3 infra/init_env.py
# If ports are occupied, choose free ports while creating the new file:
# python3 infra/init_env.py --database-port 55432 --backend-port 58080 --frontend-port 5173
docker compose --env-file .env -f infra/compose.yaml config --quiet
docker compose --env-file .env -f infra/compose.yaml up --build -d
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:5173/api/health
```

The helper generates only local database/JWT secrets with mode 0600, prints no secret, and refuses to replace an existing file. It updates host connection/proxy URLs for chosen ports. It does not invent third-party API keys. Preserve existing `.env` and volumes; changing initialization passwords does not change passwords in an existing PostgreSQL volume. The workspace uses 55432/58080/5173 because other services occupy conventional database/backend ports.

Docker builds compile source and use the locked npm dependencies; image builds skip Java tests, so run the tests below separately. Local ports are bound to loopback. Sources/previews and PostgreSQL use separate persistent volumes; `down` preserves them, `down -v` destroys them. Never apply the acceptance script's volume cleanup to your real project.

Register an account, create a collection, upload PDF/DOCX/TXT, wait for READY, then ask a supported question. Inspect filename/page/excerpt and open the source viewer. DOCX/TXT pages are canonical text-preview pages; image-only PDF pages use bundled local Tesseract OCR (English); see [OCR configuration](ocr.md). Chat/history/feedback are private and retained until deletion, with source-driven answer redaction. Mock outputs are labeled fixtures. Configure independent real chat and application embeddings to evaluate real AI; optional Cohere and offline Ragas judge/embeddings each need separate keys. See the existing provider/evaluation guides; none is mandatory for local startup.

## HTTPS deployment profile

This repository supplies a constrained deployment configuration, not automatic internet publication. Preprovision the database and migration/app roles, secret storage, backups and a trusted gateway before exposing traffic. Keep the frontend/backend/database host ports on loopback or private networks; the TLS gateway fronts only the frontend. Do not expose backend/database ports as public services.

Copy `infra/production.env.example` to an ignored private file outside source control, set its secrets, and replace the example PUBLIC_ORIGIN with the exact browser HTTPS origin (no path). Complete provider settings only if intentionally using real models.

```bash
# Example path; create/protect the directory using your deployment's secret policy.
chmod 600 /secure/path/documind-production.env
docker compose --env-file /secure/path/documind-production.env -f infra/compose.yaml -f infra/compose.production.yaml config --quiet
docker compose --env-file /secure/path/documind-production.env -f infra/compose.yaml -f infra/compose.production.yaml up --build -d
docker compose --env-file /secure/path/documind-production.env -f infra/compose.yaml -f infra/compose.production.yaml ps
```

The overlay sets the production profile, secure cookies, disabled evaluation export, the external HTTPS origin and separate request-pool/migration database credentials. It also overrides legacy DATABASE_* bindings so bootstrap-admin credentials are not inherited by the app. The profile fails startup for insecure cookies, enabled export or missing/non-HTTPS PUBLIC_ORIGIN. Mock mode remains allowed/labeled; the profile does not turn fixture results into real AI.

A TLS gateway must terminate HTTPS, restrict expected Host/SNI names, forward the original Host, set HSTS on its HTTPS responses and apply client-aware connection/body/rate limits. A host gateway can proxy to `127.0.0.1:5173` (or your chosen frontend port). Configure its own timeouts to accommodate saved turns (the application nginx read timeout is 300s). Test certificate renewal and secure cookie behavior before users depend on it. TLS/DNS/certificate provisioning and a live public gateway were not tested by local acceptance.

Backend forwarding headers are deliberately ignored; nginx strips caller forwarding headers. PUBLIC_ORIGIN lets the backend recognize the known HTTPS origin across the internal HTTP hop without trusting `X-Forwarded-Proto`. Keep that exact allowlist narrow; an arbitrary origin gets 403 without an allow-origin header. Peer auth limits apply to the proxy connection, so users behind nginx share that budget. They are **not** verified end-client-IP limits. Use client-aware throttling at the trusted gateway and tune the documented shared peer budget for legitimate traffic.

### Database roles and migration order

The bundled local PostgreSQL bootstrap user is a superuser for convenience. Do not use it for application requests. For deployment:

1. An operator/admin enables pgvector in the target database and provisions a non-superuser migration role owning the application schema, plus a separate non-superuser app role. Set distinct passwords through your secret tooling, not command arguments or checked-in SQL.
2. Revoke public schema creation from untrusted roles. Give the migration role the DDL rights required by Flyway; give the app role schema USAGE and only SELECT/INSERT/UPDATE/DELETE on application tables. Configure equivalent default privileges for future migration-created domain tables. The app needs writes for auth/rate/quotas/chats/feedback/jobs, not role creation or superuser rights. Avoid granting the app writes to Flyway history.
3. Run migrations before admitting traffic, then validate. V7 is additive auth-rate state and expiry indexes; V1–V6 are preserved. pgvector must already exist when a non-superuser migrator runs V1's `IF NOT EXISTS`. Backfill migrations can lock tables; budget storage/time and schedule upgrades accordingly.
4. The supplied overlay passes migration credentials for startup Flyway. This keeps request-pool privileges separate but still places the migration secret in the process. For stronger separation, run your trusted Flyway tooling as a separate deployment step and set `SPRING_FLYWAY_ENABLED=false` in a private overlay; remove migration credentials from the long-running container. Do not disable migrations unless the exact deployed schema has already been migrated/validated.

Role provisioning and a remote managed database are operator responsibilities, not automated by Compose. The isolated acceptance test verifies the local complete schema, pgvector persistence, migrations and restore; it does not certify arbitrary external role/TLS configurations.

## Logging, monitoring and capacity

Backend logs carry generated request IDs, method, route template, status, duration, safe failure categories and RAG outcomes/counts. No raw query/path, credential, question, answer or excerpt is included in those application records. Edge logs contain safe method/status/duration/upstream request ID only; native nginx request-bearing error logs are disabled. Use health, container status, safe edge logs and `docker compose exec frontend nginx -t` to diagnose proxy configuration. API request IDs are diagnostic, not trusted client identities. Restrict log access and retention; Docker backend/frontend logs rotate at 10 MiB × three files.

The per-file upload limit is 30 MiB; Spring and nginx allow 31 MiB per multipart request for form overhead. The frontend tmpfs is 96 MiB for temporary upload buffering, while its container memory limit stays 128 MiB; the backend remains 768 MiB with 128 MiB tmpfs. Keep external gateway limits at least 31 MiB if this endpoint is proxied. Page/text/chunk/parser safeguards remain unchanged.

Monitor readiness, 429/5xx rates, duration, disk/volume usage, heap/container restarts, failed/deleting ingestion, provider budgets and database saturation. Database failure returns safe 503; alerts/recovery remain your deployment's responsibility. Hikari uses five connections/instance; auth concurrency, two multipart/source rendering operations, question concurrency and Tomcat connection/thread limits bound work. Read-only app roots, tmpfs, dropped capabilities, no-new-privileges and memory/PID limits do not replace process isolation. Parsing/rendering still has no hard whole-CPU deadline. Restrict signup/uploads and add isolated parsing/malware controls before accepting arbitrary hostile public documents. Provider circuit breakers, email verification/recovery, distributed gateway abuse controls and autoscaling are not implemented.

Do not put secrets in URLs or VITE variables or enable AI/HTTP/SQL debug logging for private traffic. Keep process/environment/backup/log access restricted. Dependency checks, image digest pinning and scanning, key/certificate rotation and operating-system updates belong in deployment CI/operations; a passing app suite is not a security certification.

## Quiesced backups and restore

Back up the database and document volume at the **same logical point**; backing up only one can lose sources or leave metadata referencing missing files. `infra/backup.py` supports the supplied local Compose layout and briefly stops/restarts its backend. Quiesce all other writers/replicas too. It creates a **new** 0700 directory with 0600 files, binary PostgreSQL dump, document tar, operation log and checksum manifest. It excludes `.env` and provider/JWT secrets. Keep those separately in your secret store; protect/encrypt backups and define retention.

```bash
python3 infra/backup.py --env-file .env --project documind --output /secure/backups/documind-YYYYMMDD
```

The output directory must not already exist. Inspect its manifest/checksums and the command exit status. A failed backup attempts to restart the backend and reports an error; verify readiness after either outcome. This helper targets Compose's `db` service/`document_data` mount; remote database deployments need equivalent trusted tooling. It is not an online multi-writer snapshot coordinator. Keep the environment file private, and never pass a database password on a command line.

For restore, use a separate isolated project first, then plan any production replacement explicitly:

1. Verify artifact SHA-256 values and decrypt through your secret tooling. Restore only trusted backup archives; inspect/reject absolute paths, traversal entries, symlinks and hard links before extraction.
2. Stop all application writers. Provision the target database with compatible PostgreSQL/pgvector and roles, then restore the custom-format dump with trusted `pg_restore` tooling. Restoring into a live populated database may replace/delete data; do not use the isolated-test cleanup commands on production.
3. Restore the document archive's `uploads` tree into the target `/app/storage` volume. Preserve UUID paths, private directory permissions and ownership matching the backend user. Do not restore through symlinks or expose the archive over HTTP.
4. Supply the correct application/provider secret configuration separately. Start the app, validate Flyway/schema/profile compatibility, health, document/chunk counts, source hashes, page viewing, known citations, unknown abstention, ownership and saved history/feedback. Coordinate embedding model/profile changes with reindexing; re-embedding is not implemented.
5. Restore deletion/retention policy too: historical backups may resurrect source/chat data later deleted. Rotate/revoke restored sessions if the backup/keys were exposed or session continuity is undesirable.

The automated acceptance script actually creates a quiesced backup, restores the database into a separate disposable database, checks schema/documents/vectors/messages/feedback and verifies every archived source against its original checksum. It does **not** claim a remote disaster-recovery failover or an independently provisioned production restore.

### Secrets and emergency rotation

There is one configured JWT signing key, not a key ring. Coordinate a new random signing key across instances. Existing access JWTs cease validation; **refresh sessions do not automatically disappear just because the signing key changes**. If forcing logout or responding to compromise, revoke the appropriate `auth_sessions` rows through an authorized operator workflow as well. Retain consumed refresh records for live sessions so replay detection keeps working. The periodic maintenance job removes sessions eligible one day after absolute expiry and old quota state when it runs; workload may delay cleanup, so this is not a hard deletion deadline. It does not delete live replay history. Rotate provider/database credentials in their provider/database and secret store, restart safely, verify connectivity, and avoid publishing old/new values in logs or support tickets.

## Repeatable acceptance

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend ci
npm --prefix frontend run build
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
python3 -m unittest discover -s infra/tests -p 'test_*.py' -v
python3 infra/acceptance.py --output infra/reports/new-unique-acceptance-run
```

The final command creates **only its own unique Compose project**, new private secrets, ports and empty volumes. It tests all three source formats, exact pages/citations, mock known/unknown answers, private operations, history/feedback/source PNGs, disabled evaluation, payload bounds, backup/restore integrity, a safe DB outage/recovery, source redaction/deletion and later abstention. Finally it removes only that project's containers/volumes. The original application's data is untouched. Runtime reports/backups/env files remain private and ignored under `infra/reports/`; remove them according to your retention policy. The supplied workspace has no usable Git repository; acceptance exercises source builds and fresh application state, not a claimed successful Git clone.

See [acceptance.md](acceptance.md) for actual pass/unverified results. Browser regressions and the 60-case deterministic replay are documented in README/evaluation docs. Real-model scoring still needs separately configured application and judge/embedding credentials; mock acceptance is never a semantic-quality measurement.

Configuration references: [Spring Security 6.5 headers/CORS](https://docs.spring.io/spring-security/reference/6.5/servlet/appendix/namespace/http.html). The configuration was compiled and exercised against the resolved Spring Security 6.5.11 dependencies; newer snapshot documentation was not treated as evidence for these tests.

## Optional local semantic inference

See [semantic search setup](semantic-search.md) for the additional private CPU embedding container, private token generation and additive per-collection indexing. Keep both `.env`/`.env.semantic` and both Compose files in later deployment commands; the base configuration alone defaults to disabled semantic embeddings. No host inference port is published. Existing production origin, cookies, database roles and TLS requirements still apply. Configure OpenRouter chat credentials independently; local semantic embeddings require no paid API key.
