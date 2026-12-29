# Current visual theme: premium DocuMind workspace

The December 21, 2026 visual refresh supersedes the earlier frosted-only treatment. Every screen now shares a deep navy sidebar and dark accent hero, crisp white content surfaces, larger self-hosted Plus Jakarta Sans typography, restrained blue-violet actions, semantic status colors and generous spacing. The existing dashboard composition and real product capabilities remain. Earlier reference notes and phase history are preserved in `docs/phase-status.md`.

## Implemented screens

| Surface | Presentation |
| --- | --- |
| Dashboard | Full-width personalized hero and local AI-folder art; horizontal statistics; collection/recent-conversation panels; question entry and real service status |
| Collections and details | Illustrated covers, create/edit/delete dialogs, current-page search, private collection identity and existing question/document workflows |
| Document management | Glossy animated cloud/drop zone, measured byte progress, separate processing/readiness, manual transfer retry, real processing badges, current-page filename search and status filter, original/preview downloads, retry, text inspection and deletion confirmation |
| Q&A and chat | Distinct user/assistant bubbles, brain avatar, existing loading/retry/error states, readable responses and expandable supporting passages |
| Sources | Modal document reader with real original/preview page labels, jump/previous/next, excerpt panel, white page canvas, text disclosure and download |
| Feedback | Inline helpful/not-helpful selection, reason editor, saved state and existing update/removal controls |
| Settings | Profile identity, existing personal-information form and privacy/security context |
| Login, registration and system states | Deep navy story panel with artwork, crisp white form pane, shared fields/buttons, native validation, password visibility, loading and connection-error presentation |

The mobile sidebar uses a native expandable navigation menu. The profile dropdown uses native disclosure, keeps real account details and links to existing settings. Both work without an additional UI dependency. All destinations and security boundaries remain.

## Shared implementation

`frontend/src/ui/theme.css` owns base semantic color, type, size, radius, shadow and motion tokens plus shared controls, fields, states and surfaces. `frontend/src/ui/redesign.css` is the current visual layer: self-hosted Plus Jakarta Sans, enlarged type scale, navy sidebar, refreshed dashboard/auth/chat/upload/settings surfaces and responsive polish. `Button.tsx`/`LinkButton` retain native events, refs and form behavior. `icons.tsx` wraps Lucide with consistent sizing/stroke. `Brand.tsx` supplies the same vector brain mark and wordmark throughout the application. `PageSearch.tsx` provides a labeled, reusable search field explicitly scoped to the loaded page. `CollectionVisual.tsx` supplies decorative Lucide covers chosen from collection names.

`workspace.css` and `auth.css` remain layout/art foundations, consumed by the current theme layer. Plus Jakarta Sans is locally bundled with its SIL OFL; Inter remains a local fallback. No package, manifest, lockfile, remote font, runtime image generation or paid dependency was added.

Artwork gently floats, the brand softly glows, surfaces reveal once and buttons/cards respond to hover/press. All animation/transform effects honor `prefers-reduced-motion`; busy state remains visible with motion disabled. Mobile buttons have at least 44 px height, dialogs fit narrow viewports, and keyboard focus remains visible. Document page images retain their original white paper appearance.

## Real data and supported features

Dashboard documents are explicitly **Documents in view**, summed from the currently shown collections; an unavailable count is `—`. Collection/conversation totals come from existing owner-scoped APIs. The fourth card describes privacy rather than inventing answer accuracy. Recent conversations use actual titles and dates. Backend/database/vector connectivity is shown as connected only after the existing health response confirms all three are UP; it does not claim provider health.

The wide toolbar entry opens the collection library; it is not an unimplemented global search. Local searches match collection name/description and document filename on the loaded page only. The status filter uses actual document status values. Server pagination and all mutation/ingestion logic are unchanged; filters do not search other pages.

Sources and feedback remain in their existing document/chat contexts. No global sources index, feedback-history API, audit event feed, notifications, billing tier, demo video, global document search, page thumbnail endpoint, extra settings or answer-quality metric was invented. Upload percentages come only from browser upload progress events, with an indeterminate bar when total bytes are unavailable. HTTP acceptance is distinct from backend indexing readiness. [Full behavior and limitations](reel-ui.md).

## Resilience, accessibility and discovery

The workspace treats transport interruptions as recoverable states rather than dead ends: browser network failures map to actionable messages while request aborts stay silent; semantic indexing status, extracted-text inspection and pending-answer polling keep their errors local with retry controls and clear them on recovery; filtered conversation views name their collection and link back to all conversations; profile and mobile menus close on navigation, outside pointer input and Escape. Protected login return paths preserve `/chats` and collection query parameters. Collection detail pages use the collection name as the single `h1` with no skipped heading levels, creation tiles avoid conflicting accessible names, shared muted text meets WCAG AA contrast, and `index.html` includes a meta description with a served `robots.txt`. The fixture UI smokes retain regression checks for these behaviors, and Lighthouse on the main internal screens reports accessibility, best practices and SEO at 1.0.

## Artwork provenance

The dashboard/auth hero artwork (generated earlier with the **imagegen skill / built-in image tool** in transparent-background mode; original 1536 × 1024 RGBA, 1,590,124 bytes) is now served as `frontend/public/images/knowledge-folder.webp` (~121 KB, visually equivalent) to keep the login page fast; the lossless PNG originals were removed from the deployed bundle. Earlier fonts/licences and original auth artwork source are otherwise retained.

Original folder prompt, verbatim:

> Use case: stylized-concept. Asset type: transparent 3D decorative hero for DocuMind AI dashboard. A premium glossy violet-blue open document folder with several white sheets floating at angles around it, a luminous cyan outlined brain symbol centered on the front face of the folder, and one thin blue-violet orbital ring curving around the group. Rounded beveled layered folder forms, thick acrylic/glossy material, subtle lilac-blue reflections, soft realistic shadows, a few tiny four-point glints. Isometric three-quarter composition, floating grouped illustration, full subject visible with generous space at all edges. This must be a folder, not a laptop or computer. Match a modern clean light lavender-white AI document assistant dashboard. Purple #7024ef, indigo #3838ed, cyan highlights, white paper. Paper has simple abstract violet lines, no text or letters. No wordmark, no interface, no people, no background surface. True transparent background. Clean premium 3D rendering suitable for placing on a pale lavender hero banner.

## Repeatable verification

Run at the repository root with Java 21, Maven, Node, Docker Compose, Python Playwright and local Chrome/Chromium available:

```bash
mvn -B -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml build frontend
docker compose --env-file .env -f infra/compose.yaml up -d --no-deps frontend
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/workspace_ui_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/auth_ui_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/phase2_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/phase3_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/phase4_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/ui-refresh python3 infra/tests/phase6_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

Create the report directory first. Ports reflect this local stack. `CHROME_PATH`, `DOCUMIND_TEST_URL` and `DOCUMIND_SCREENSHOT_DIR` are optional browser overrides. Real workflow scripts create synthetic accounts and remove their collections; only exact known test accounts may be cleaned up after verifying they own no collections. Never run them against production.

The presentation checks use browser API fixtures and produce desktop/mobile screenshots; their document content and answers are test data. Real workflow scripts exercise the local backend with the currently configured development models. Neither proves live-model semantic quality. Actual completed checks, preservation evidence, file list and remaining limits are recorded in [phase status](phase-status.md). Private logs/screenshots are under ignored `infra/reports/`.
