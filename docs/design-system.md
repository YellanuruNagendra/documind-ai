# Shared DocuMind design system

The December 2026 visual refresh supersedes the earlier frosted palette. Every `.ui-root` surface—including login, registration, loading/error states and native dialogs—uses the same self-hosted Plus Jakarta Sans typography, deep navy sidebar, crisp white surfaces, blue-violet accents, Lucide family and control primitives. [Current scope and screenshots](reference-theme.md) describe supported functionality and verification.

## Ownership

| File | Responsibility |
| --- | --- |
| `frontend/src/ui/theme.css` | Base semantic colors, typography, motion and shared button/field primitives |
| `frontend/src/ui/redesign.css` | Current 2026 visual layer: Plus Jakarta Sans, larger type scale, navy sidebar, refreshed dashboard/auth/chat/upload/settings surfaces and responsive polish |
| `ui/Button.tsx` | Native `Button` and router `LinkButton`; shared variants and sizes; forwarded props/refs/events without request logic |
| `ui/icons.tsx`, `ui/IconSizeContext.ts` | One Lucide family, common stroke and optical scale, decorative accessibility defaults; automatic control icon sizing |
| `ui/Brand.tsx` | Shared gradient vector brain and wordmark |
| `ui/CollectionVisual.tsx` | Decorative collection-name-based Lucide covers, not inferred document metadata |
| `upload/DocumentUploader.tsx`, `upload/UploadCloud.tsx`, `upload/upload.css` | Reusable upload studio, measured byte motion, processing/readiness, retries and original decorative cloud SVG |
| `ui/PageSearch.tsx` | Labeled search field, explicitly limited to the current loaded page |
| `workspace.css`, `auth.css`, `styles.css` | Existing layouts and decorative composition consuming shared tokens |

```tsx
import { Button, LinkButton } from './ui/Button';
import { Upload, ArrowRight } from './ui/icons';

<Button variant="primary" size="md" type="submit" disabled={busy} loading={busy}>
  <Upload />Upload documents
</Button>
<LinkButton variant="secondary" size="sm" to="/collections">
  Collections<ArrowRight />
</LinkButton>
```

Variants are `primary`, `secondary`, `danger`, `ghost`, `navigation` and `tile`. Sizes are `sm`, `md`, `lg` and `icon`. Primary actions use the central blue-to-violet gradient; secondary actions have translucent surfaces; destructive actions use red. Native buttons preserve implicit form behavior, so new callers should specify `type` explicitly. `loading` presents existing busy state, not requests or simulated progress.

Standard controls have 44 px minimum height, large controls 54 px, compact controls 34 px and icon controls 36 px. Compact/icon controls become 44 px high on mobile. Optical icon sizes are 16/18/20 px inside controls and 16/20/28/48 px outside them, with 1.75 stroke and absolute-stroke scaling. Keep labels and focus indicators available; decorative icons are non-focusable.

The palette uses a mist `#eaf1fc` page background, white cards, deep navy `#0b1328`–`#14234a` navigation, dark ink `#111827`, muted slate `#5c6880` and blue-violet accent `#3a5bd9`. Success, warning and error have explicit semantic tokens. The document page canvas deliberately retains white paper. Plus Jakarta Sans uses a balanced medium hierarchy from 11 px captions to 46 px hero headings; body text is 15 px, form controls 14–15 px, answers 15–16 px, and extracted text 14–15 px with comfortable line height.

Artwork float, brand glow, one-time surface reveal, hover lift and button sheen are shared and gated by `prefers-reduced-motion`. Reduced motion suppresses animation/transforms while preserving a visible busy indicator. No new animation or UI library is installed.

## Local font and assets

The primary font is the self-hosted Plus Jakarta Sans variable Latin subset at `frontend/src/assets/fonts/plus-jakarta-sans-latin.woff2` (27,348 bytes), with its SIL OFL at `frontend/public/fonts/PlusJakartaSans-OFL.txt`. Original source: [Google Fonts / Plus Jakarta Sans](https://github.com/google/fonts/tree/main/ofl/plusjakartasans). Inter remains locally bundled at `frontend/src/assets/fonts/inter-variable.woff2` (352,240 bytes, `frontend/public/fonts/Inter-OFL.txt`) as the glyph fallback. Runtime makes no external font request.

The existing local folder artwork is reused. Its provenance and original prompt are in [the reference-theme guide](reference-theme.md). No manifest/lockfile dependency was added or removed, and old user assets remain.

## Verification

The responsive fixture check covers six internal screens at 320/390/768/1440/1920 px with source/dialog/feedback captures. It enforces shared controls/icons, local Plus Jakarta Sans, light background, current workspace composition, live navigation disclosures, current-page filters, modal bounds, loading/error/abstention, pagination/count semantics, motion preferences and no JavaScript/CSP errors or external assets. Regression cases also verify menu dismissal (link, outside pointer and Escape), accessible brand/tile names, a single collection `h1` with no heading-level skips, transient semantic-status/inspector recovery, filtered-conversation context, chat polling recovery and stale profile-status clearing. Authentication checks cover both forms, bootstrap/error screens and preserved protected deep links, including friendly network/CSRF failure messages. Shared text colors keep WCAG AA contrast on white surfaces; Lighthouse checks on dashboard, collections, collection detail, conversations, settings and login currently report accessibility, best practices and SEO at 1.0.

Real local Phase 2/3/4/6 browser regressions cover authentication/refresh, owner-scoped CRUD/profile, document ingestion/previews/downloads, questions/citations/abstention, saved chat/follow-ups, source navigation, feedback and deletion. The complete backend suite is run separately; fixture UI checks do not measure semantic model quality. [Exact commands](reference-theme.md#repeatable-verification) and [actual completed results](phase-status.md) are maintained alongside the implementation. Current private evidence is under ignored `infra/reports/reel-ui/`.

The upload cloud is an original inline SVG with clipped color fill driven by upload events. Only real server `READY` turns it green. The shared API pipeline uses an upload-only XMLHttpRequest adapter for byte events; auth/CSRF/401 refresh remain central. See [reel UI behavior and verification](reel-ui.md).
