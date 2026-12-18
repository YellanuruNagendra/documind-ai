# Frosted UI and upload motion — December 14, 2026

The [selected Instagram reel](https://www.instagram.com/reel/Dg2ZJLJJ-NK/) was inspected in the browser. Its frosted blue-white cards, glossy cloud, file travel, color fill, success check and retry states inform this implementation. This is an adaptation to DocuMind’s existing product, not a claim to reproduce the creator’s code, font or artwork exactly. The dashboard layout, DocuMind identity and existing features remain.

## Shared implementation

`frontend/src/ui/theme.css` owns the light palette, self-hosted Inter, blue-purple gradients, pill controls, rounded surfaces, focus rings, semantic states and motion. Existing shared `Button`/`LinkButton`, Lucide wrappers and brand are used throughout dashboard, collections, documents, questions, conversations, citations, source viewer, feedback, settings, authentication and system screens. Page styles retain their layout responsibilities. No animation library, paid dependency, remote font or copied reel asset is installed.

`upload/DocumentUploader.tsx` owns the reusable drop space and current-batch transfer list. `upload/UploadCloud.tsx` is an original decorative SVG, with clipped color fill and a floating file driven by measured byte progress. `upload/upload.css` owns only that component’s illustration/layout. Motion includes hover/press feedback, existing artwork float, gentle cloud float, processing breath and file travel. Reduced motion removes these effects while retaining meaningful text/status controls. Compact controls reach 44 px on mobile.

## Upload states and integrity

- Browser `XMLHttpRequest.upload` events provide the transferred-byte ratio, including multipart overhead. Unknown totals remain indeterminate; no timer invents a percentage. Small local transfers may complete too quickly to show intermediate frames.
- A completed byte transfer still waits for the server acknowledgement. A successful upload receipt shows queued/processing, never invented indexing progress. Polling the existing owner-scoped document endpoint shows ready only when the backend reports `READY`; only then does the cloud turn green.
- Network/server failures preserve the current batch with an explicit retry. There is no automatic network resend. The existing one-time 401 refresh/retry stays in the shared API pipeline. Processing failures retry ingestion of the existing document ID, without uploading a duplicate.
- Navigation aborts the active client transfer. Transport acknowledgement can be lost after a server accepts a file: the error asks users to check their documents before retrying. This is not resumable or idempotent upload, and it adds no new backend protocol.
- The same in-memory bearer token, CSRF acquisition, cookie credentials and centralized 401 refresh are reused by the upload-only transport. Other requests continue using fetch. No authentication state is persisted in browser storage. Backend authorization, API endpoints, nginx/CSP, upload limits, parsing/OCR, RAG, citation validation and provider configuration are unchanged.
- The existing 30 MiB per-file, 10 uploads/minute and 200 files/collection bounds remain. PDF/DOCX/TXT acceptance and empty/malformed/oversized validation remain authoritative on the server. Current-batch state is temporary; the document list remains the source of truth after navigation.

## Repeatable verification

Run in a local development environment from the repository root, never production. Real workflow tests create synthetic accounts and clean their collections. Keep exact account emails for guarded cleanup; never delete by a broad prefix.

```bash
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml up -d --build --no-deps frontend
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/workspace python3 infra/tests/workspace_ui_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/auth python3 infra/tests/auth_ui_smoke.py
python3 infra/tests/upload_motion_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/boundary python3 infra/tests/upload_limit_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/phase2 python3 infra/tests/phase2_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/phase3 python3 infra/tests/phase3_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/phase4 python3 infra/tests/phase4_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/phase6 python3 infra/tests/phase6_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui/ocr python3 infra/tests/ocr_smoke.py
MAVEN_OPTS='-Xmx192m -XX:ActiveProcessorCount=2' mvn -B -f backend/pom.xml '-DargLine=-Xmx640m -XX:ActiveProcessorCount=2' verify
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

Create report directories first. Browser tests require Python Playwright and local Chrome/Chromium. `DOCUMIND_TEST_URL`, `DOCUMIND_SCREENSHOT_DIR` and `CHROME_PATH` select the local target/output/browser. Run resource-heavy checks sequentially. Presentation tests use isolated browser API/transport fixtures: their progress events, account details, sources and answers are known test inputs. The native 30 MiB test separately exercises real multipart transport through nginx and Spring. Neither fixture results nor development-provider workflows establish live AI quality. Evaluation code is unchanged; no new live-provider quality/connectivity claim is made.

Actual results and remaining limitations are recorded in [phase status](phase-status.md). Private screenshots and logs are under ignored `infra/reports/reel-ui/`.

For this constrained machine, the final backend run is split into one unit run and three sequential integration batches. Each batch uses a fresh fork per test class; no source/test exclusions are added. The offline flag assumes dependencies are already cached (omit it on a fresh machine):

```bash
MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -DreuseForks=true -DforkCount=1 '-DargLine=-Xmx384m -XX:MaxDirectMemorySize=96m -XX:MaxMetaspaceSize=256m -XX:ActiveProcessorCount=2' test
for test_group in HybridRagIT,RagIT,Bm25MigrationIT ChatIT,AuthCollectionsIT,DatabaseIT DocumentIngestionIT,EvaluationIT,SecurityHardeningIT; do
  MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -DreuseForks=false -DforkCount=1 '-DargLine=-Xmx384m -XX:MaxDirectMemorySize=96m -XX:MaxMetaspaceSize=256m -XX:ActiveProcessorCount=2' -Dit.test="$test_group" failsafe:integration-test failsafe:verify || exit 1
done
```
