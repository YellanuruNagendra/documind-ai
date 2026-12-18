# Current reference theme: frosted DocuMind

The December 14 Instagram reel reference supersedes the earlier dark palette. Every existing screen now shares frosted blue-white surfaces, dark slate text, blue/violet actions, pale lavender details and soft outlined cards. The existing dashboard composition remains. The implementation adapts the reference to real product capabilities; it is not a pixel-identical screenshot with placeholder data.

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
| Login, registration and system states | Frosted split-screen brand/artwork, shared fields/buttons, native validation, password visibility, loading and connection-error presentation |

The mobile sidebar uses a native expandable navigation menu. The profile dropdown uses native disclosure, keeps real account details and links to existing settings. Both work without an additional UI dependency. All destinations and security boundaries remain.

## Shared implementation

`frontend/src/ui/theme.css` owns semantic color, type, size, radius, shadow and motion tokens plus shared controls, fields, states and surfaces. `Button.tsx`/`LinkButton` retain native events, refs and form behavior. `icons.tsx` wraps Lucide with consistent sizing/stroke. `Brand.tsx` supplies the same vector brain mark and Inter wordmark throughout the application. `PageSearch.tsx` provides a labeled, reusable search field explicitly scoped to the loaded page. `CollectionVisual.tsx` supplies decorative Lucide covers chosen from collection names.

`workspace.css` and `auth.css` own layout/art composition and consume shared tokens; the base stylesheet also consumes the frosted palette. This is one design system, not a theme library layered onto individual pages. Inter remains locally bundled with its existing OFL. No package, manifest, lockfile, remote font, runtime image generation or paid dependency was added.

Artwork gently floats, the brand softly glows, surfaces reveal once and buttons/cards respond to hover/press. All animation/transform effects honor `prefers-reduced-motion`; busy state remains visible with motion disabled. Mobile buttons have at least 44 px height, dialogs fit narrow viewports, and keyboard focus remains visible. Document page images retain their original white paper appearance.

## Real data and supported features

Dashboard documents are explicitly **Documents in view**, summed from the currently shown collections; an unavailable count is `—`. Collection/conversation totals come from existing owner-scoped APIs. The fourth card describes privacy rather than inventing answer accuracy. Recent conversations use actual titles and dates. Backend/database/vector connectivity is shown as connected only after the existing health response confirms all three are UP; it does not claim provider health.

The wide toolbar entry opens the collection library; it is not an unimplemented global search. Local searches match collection name/description and document filename on the loaded page only. The status filter uses actual document status values. Server pagination and all mutation/ingestion logic are unchanged; filters do not search other pages.

Sources and feedback remain in their existing document/chat contexts. No global sources index, feedback-history API, audit event feed, notifications, billing tier, demo video, global document search, page thumbnail endpoint, extra settings or answer-quality metric was invented. Upload percentages come only from browser upload progress events, with an indeterminate bar when total bytes are unavailable. HTTP acceptance is distinct from backend indexing readiness. [Full behavior and limitations](reel-ui.md).

## Artwork provenance

The existing `frontend/public/images/knowledge-folder.png` is reused without editing or regenerating it for this transformation (1536 × 1024 RGBA, 1,590,124 bytes). It was generated during the preceding reference work with the **imagegen skill / built-in image tool**, transparent-background mode, then copied into the project. Its original output was `/home/headrun/.codex/generated_images/01a2362d-31c9-7a80-8e33-eca73f75767f/exec-5ae6418e-b9e4-45ca-9522-ff16a3483082.png`. The old laptop hero, Manrope font and original auth artwork source are retained; existing work was not deleted.

Original folder prompt, verbatim:

> Use case: stylized-concept. Asset type: transparent 3D decorative hero for DocuMind AI dashboard. A premium glossy violet-blue open document folder with several white sheets floating at angles around it, a luminous cyan outlined brain symbol centered on the front face of the folder, and one thin blue-violet orbital ring curving around the group. Rounded beveled layered folder forms, thick acrylic/glossy material, subtle lilac-blue reflections, soft realistic shadows, a few tiny four-point glints. Isometric three-quarter composition, floating grouped illustration, full subject visible with generous space at all edges. This must be a folder, not a laptop or computer. Match a modern clean light lavender-white AI document assistant dashboard. Purple #7024ef, indigo #3838ed, cyan highlights, white paper. Paper has simple abstract violet lines, no text or letters. No wordmark, no interface, no people, no background surface. True transparent background. Clean premium 3D rendering suitable for placing on a pale lavender hero banner.

## Repeatable verification

Run at the repository root with Java 21, Maven, Node, Docker Compose, Python Playwright and local Chrome/Chromium available:

```bash
mvn -B -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml build frontend
docker compose --env-file .env -f infra/compose.yaml up -d --no-deps frontend
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/workspace_ui_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/auth_ui_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/phase2_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/phase3_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/phase4_smoke.py
DOCUMIND_SCREENSHOT_DIR=infra/reports/reel-ui python3 infra/tests/phase6_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

Create the report directory first. Ports reflect this local stack. `CHROME_PATH`, `DOCUMIND_TEST_URL` and `DOCUMIND_SCREENSHOT_DIR` are optional browser overrides. Real workflow scripts create synthetic accounts and remove their collections; only exact known test accounts may be cleaned up after verifying they own no collections. Never run them against production.

The presentation checks use browser API fixtures and produce desktop/mobile screenshots; their document content and answers are test data. Real workflow scripts exercise the local backend with the currently configured development models. Neither proves live-model semantic quality. Actual completed checks, preservation evidence, file list and remaining limits are recorded in [phase status](phase-status.md). Private logs/screenshots are under ignored `infra/reports/reel-ui/`.
