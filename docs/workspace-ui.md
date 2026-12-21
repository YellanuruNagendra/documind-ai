# Reference-based workspace redesign

The December 2026 refresh defines the current visual treatment: a deep navy sidebar and dark hero, crisp white content surfaces, larger Plus Jakarta Sans typography, blue-violet gradient actions, the shared brain wordmark and local folder artwork. The existing horizontal statistics and paired content-panel layout remain. Every existing internal and authentication screen consumes the same tokens. See [the current reference theme](reference-theme.md) for scope, motion, local filters and exact verification commands.

## Screens and interaction boundary

- **Overview:** personalized welcome, locally bundled 3D folder illustration, three collection cards per page plus a create tile, real workspace summaries, recent conversations and service status. Upload/question entry links lead to the existing collection workflow; they do not bypass collection ownership or pretend that a new global upload/question API exists.
- **Collection library/detail:** illustrated covers and create tile; a collection identity header with existing edit/delete actions; separate conversation, question, upload and source/document cards. Existing document/question sequence, forms, validation, uploads, downloads and deletion behavior are retained.
- **Conversations/chat:** clearer icon/title composition, a two-column history list where space allows, message identities, source/feedback cards and the existing composer. All saved-chat, retry, history, citation and feedback handlers remain unchanged.
- **Settings:** profile cover/avatar, personal-information form and privacy context card. Existing profile validation/API/save behavior remains unchanged.
- **Source viewer/dialogs:** retain their existing pagination, downloads, focus/escape handling and source data; styling follows the same card, border, focus and typography system. Login/registration share the 2026 navy-and-white theme and brain brand while retaining their original form and authentication logic.

No notification, billing/upgrade, global document search, audit-feed or accuracy feature is invented to fill the reference. The toolbar links to the collection library and is not a fake search input. Existing navigation destinations and the disabled All documents control are retained. Sidebar promotion now describes the existing collection workflow rather than selling an unimplemented tier.

## Accurate dashboard data

`Dashboard.tsx` composes existing owner-scoped endpoints through the unchanged authenticated API client:

- The collection panel reads `/api/collections?page=N&size=3` on overview and retains size 6 in the full library. Server pagination and its `total` remain authoritative. Existing collection mutations and start-chat behavior are unchanged.
- For at most three displayed collections, `/api/collections/{id}/documents?page=0&size=1` provides document totals. The card is explicitly labeled **Documents in view / In the collections shown below**, not a fabricated global count. Page changes refresh the sum. An unavailable count shows `—`, never a guessed zero.
- `/api/chats?page=0&size=4` supplies the conversation total and most recently updated conversations, including their real titles, collection names and dates. No fake upload/deletion/feedback events or growth percentages are shown.
- The existing `/api/health` logic supplies connected/checking/not-verified status for backend/database/vector store. It does not claim embedding-provider or live-LLM health or generate fake uptime graphs.

Counts and recent rows are a loaded view, not a live audit stream or transactional analytics snapshot. Requests are canceled on unmount/page changes, failures are contained to their own summaries, and the existing backend remains responsible for authorization. No backend endpoint, schema, provider, API key, security header or auth implementation is modified.

## Asset provenance

The earlier decorative hero is retained at `frontend/public/images/knowledge-hero.png` (1536 × 1024 RGBA, about 1.7 MB); the current reference uses `knowledge-folder.png` as described in the reference-theme guide. It is generated with the built-in **imagegen** skill/tool in transparent-background mode, then copied into this project. It is a static local asset; startup has no image-generation dependency or paid-service requirement. Internal screens use the [shared Plus Jakarta Sans typography, button and Lucide system](design-system.md); authentication shares the same typography and 2026 palette while its underlying validation/API behavior is unchanged. Category covers and icons remain code-native/Lucide.

Final generation prompt (verbatim):

> Use case: stylized-concept. Asset type: original transparent hero illustration for DocuMind AI, an AI document question-answering dashboard. Create a polished premium 3D isometric open laptop in deep indigo with a luminous cyan-violet abstract neural/brain outline floating on its screen. Two small white document sheets with abstract purple lines float beside the laptop, a few translucent glass panels and tiny sparkles. Three-quarter perspective, soft studio rendering, clean smooth rounded forms, subtle realistic shadows, electric blue and lavender accents, professional and elegant rather than cartoonish. Single compact grouped composition, fully visible laptop and papers, centered with generous transparent space around edges. No text, no letters, no logos, no UI screenshot, no frame, no colored background. True transparent background. This is a standalone decorative website asset, not a complete dashboard.

## Verification and commands

Run from the repository root against a local/test stack:

```bash
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml build frontend
docker compose --env-file .env -f infra/compose.yaml up -d --no-deps frontend
python3 infra/tests/workspace_ui_smoke.py
python3 infra/tests/phase2_smoke.py
python3 infra/tests/phase3_smoke.py
python3 infra/tests/phase4_smoke.py
python3 infra/tests/phase6_smoke.py
python3 infra/tests/auth_ui_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
curl --fail http://localhost:58080/api/health
curl --fail http://localhost:5173/api/health
```

The presentation script uses isolated browser API fixtures, creates no real accounts/documents, visits six screens at 320/390/768/1440/1920 px and captures 46 views including collection dialogs, feedback and source viewer. It checks the light background, local typography, overflow/modal bounds, source navigation, empty/error/retry/answer/abstention states, dashboard totals/pagination/failure placeholders and working entry links. It checks normal/reduced-motion transitions and absence of external requests, JavaScript/CSP errors and persistent auth state. Regression assertions cover profile/mobile menu dismissal and stale status, accessible brand and create-tile names, the collection detail `h1` with ordered headings, semantic status failure/recovery, extracted-text inspection failure/retry, collection-filter visibility and chat polling interruption/recovery. Its sample account/collection/policy/answer/source image is fixture data, not a real-model result.

Existing Phase 2/3/4/6 regressions use the real local backend for authentication, private collection/profile CRUD, actual PDF/DOCX/TXT uploads, previews/downloads, citations/abstention, saved chat, feedback, source pages and deletion/redaction. Phase 4’s exact-answer assertion targets development/mock answers, so with a live answer provider it can differ from an otherwise valid grounded response; the newer QA pass classified that and the roundtrip development-mode assertion as environment mismatches rather than app defects. They create synthetic accounts/collections, and only their known disposable accounts are eligible for cleanup after checking owned collections. `CHROME_PATH`, `DOCUMIND_TEST_URL` and `DOCUMIND_SCREENSHOT_DIR` override browser/origin/output; Python Playwright and Chrome/Chromium are required.

Actual run results and the preservation check are in [phase status](phase-status.md). Private current logs/screenshots are under ignored `infra/reports/reel-ui/`. Current backend results are in phase status; earlier Python evaluation results remain historical; no new live-provider quality or public deployment claim is made by these UI checks.

The reusable document uploader follows the reel’s glossy cloud interaction, with byte progress, a real processing/ready distinction and explicit retry. [Current implementation and limits](reel-ui.md).
