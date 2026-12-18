# Conversations, source pages and feedback (Phase 6)

Phase 6 adds saved, single-collection conversations to the approved hybrid RAG pipeline. Open a collection and choose **Chat with this collection**; Conversations lists your private sessions. The older quick-question endpoint remains stateless and is not backfilled into history. Phase 7 provides [offline evaluation](../evaluation/README.md); it does not evaluate conversation quality.

## Private session and message APIs

All endpoints require bearer authentication and an active auth session. The owner comes from the JWT, never request JSON. Collection/session/message queries join the owner and nondeleting collection. Unknown/foreign IDs return the same 404. JSON input rejects unknown fields; titles/questions/reasons reject unsupported controls and malformed Unicode.

| Method and endpoint | Behavior |
| --- | --- |
| POST /api/collections/{collection}/chats | Create a session with optional title; `{}` uses “New conversation” |
| GET /api/chats?collectionId=…&page=0&size=20 | Paginated owned sessions; optional owned collection filter |
| GET /api/chats/{id} | Session, fixed collection scope, title and processing state |
| PATCH /api/chats/{id} | Rename with `{title}`, 1–120 characters |
| DELETE /api/chats/{id} | Delete session, messages, source references and feedback |
| GET /api/chats/{id}/messages?before=…&size=40 | Latest messages in ascending sequence order; cursor loads earlier messages |
| POST /api/chats/{id}/messages | Ask with `{clientRequestId: UUID, content: string}`; returns `{user,assistant}` |
| POST /api/messages/{id}/feedback | Save/update private `{rating: 1 or -1, reason?: string}` |
| DELETE /api/messages/{id}/feedback | Remove your feedback |

Questions are trimmed, nonblank, at most 2000 characters. Titles are at most 120 characters; an untouched default title becomes a bounded first-question title. Session lists allow sizes 1–100; message pages allow sizes 1–100 and return `items`, `nextBefore`, `hasMore`. `nextBefore` is an exclusive sequence cursor. There are fixed limits of 500 sessions per owner and 500 turns per session. The existing per-user RAG quota/concurrency bounds still apply across sessions and stateless questions.

Each message has stable UUID, session/request UUIDs, sequence, role, status, content, optional answer/feedback, public failure code and creation time. Answer records retain validated canonical citations, actual retrieval/stage scores and configured provider metadata. Roles are USER/ASSISTANT. Assistant statuses are:

- COMPLETE: a grounded generated answer or exact evidence abstention, with the approved answer DTO.
- PROCESSING: the accepted question is still being answered.
- FAILED: a public error/interruption message, without fabricated answer/citations.
- SOURCE_REMOVED: the saved answer/excerpts were removed after a source changed or was deleted.

Backend passwords, API credentials, refresh tokens and raw provider error bodies are not added to chat metadata. User-authored text and uploaded excerpts can themselves contain sensitive information; there is no secret-detection/redaction classifier for arbitrary user content. Questions, generated answers, excerpts and feedback are private user data now persisted in PostgreSQL; backups retain them until their own retention policy removes them. Operational RAG quota events still contain no question/answer text.

## Durable turns, concurrency and retries

A short transaction locks the owned collection/session, reserves a paired USER/ASSISTANT turn, commits PROCESSING, and releases locks before providers run. One turn per session can run at a time; another request gets `409 CHAT_BUSY`. Other sessions remain independently usable within global RAG limits.

`clientRequestId` is mandatory and unique per session/turn. Reusing it with the same content returns the existing completed/failed/redacted pair without invoking providers or consuming another question quota event. Changing its question gives `409 REQUEST_CONFLICT`; replay while processing gives `409 CHAT_BUSY`. A deliberate retry after failure uses a new request UUID. Frontend auth retries preserve the original request body/UUID.

A five-minute persisted lease fences late results. On a subsequent session/history/send request, an expired turn becomes FAILED/TURN_INTERRUPTED and the session can accept a new turn. Completion checks the original request/lease under the session lock. Expired/deleted sessions cannot be resurrected by a late provider response. Recovery is lazy on session access, not a background heartbeat/reconciler. The list's processing indicator may remain stale until a session is opened/refreshed.

The approved RAG call performs authorization, reserves its quota and obtains the existing concurrency permit before any follow-up rewriting. Empty collections skip rewriting/embedding/generation. Provider failures preserve the original question and safe failed message; malformed provider output remains a safe 502, outages 503, quota/concurrency 429. Failures are not disguised as evidence abstention. If saving a failure itself encounters a database outage, the lease/history recovery path remains; the API does not claim that an unsaved result was saved.

After RAG's own citation validation, a second short persistence transaction locks collection, cited documents, then session. It rechecks source identity, owner/scope, actual page metadata and exact excerpts before saving the answer and relational citation references. This closes the gap between RAG returning and history commit. Missing/deleted sources produce exact abstention rather than storing stale generated text. No source locks or open transaction span model/network calls.

The browser uses loading states rather than token streaming. Navigating away aborts the browser fetch, but an accepted server request can finish and appear in history. Refresh history to recover after a lost response; repeated requests with the same UUID remain idempotent. The chat fetch timeout is 240 seconds and nginx proxy timeout is 300 seconds; provider/SQL timeouts and the five-minute lease are independently bounded. Very slow/custom retry settings can exhaust these budgets; no unlimited-completion guarantee is made.

## Grounded follow-ups

The last at most eight COMPLETE messages, each truncated to 1200 characters without cutting surrogate pairs, are supplied to a dedicated Spring AI question-rewriting prompt. History and current input are serialized as untrusted user-role JSON under fixed system instructions. The rewriter may resolve references into one standalone question, returned through strict JSON/text/size/control validation. Ambiguous/self-contained questions should retain their meaning. Rewriting is model-based and may misunderstand intent.

History is **not evidence**. The resolved question still runs through current, owner-scoped vector/BM25 retrieval, optional reranking, generated statements, a separate grounding check, and deterministic citation validation. Neither prior assistant prose nor feedback is inserted as an authoritative source. FAILED/SOURCE_REMOVED assistant content is excluded. No multi-collection scope switch or model tools are exposed.

Mock mode has one explicitly deterministic follow-up fixture: “How many days is that?” after an annual-leave question resolves to “How many days is annual leave?”. Other mock questions remain unchanged. This is not real conversational inference. OpenRouter/Gemini rewriting payloads are tested with local HTTP fixtures; live follow-up quality and connectivity remain unverified without credentials.

## Source viewer

Click **Open cited page** under an expandable source card, or **View pages** on a READY document. The modal provides previous/next controls, direct page entry, extracted page text and an authenticated PDF download. It opens on the citation's real starting page. Original PDFs retain original page numbers; DOCX/TXT use clearly labeled canonical text-preview PDF pages, not claimed original layout pagination.

- `GET /api/documents/{id}/pages/{page}` returns `{documentId,name,page,pageCount,pageKind,text,textTruncated}`.
- `GET /api/documents/{id}/pages/{page}/image` returns PNG.

The backend checks ownership/readiness/page bounds before reading files, holds source-protection shared locks during the read, and verifies the actual PDF page count matches metadata. Invalid bounds return 400 PAGE_OUT_OF_RANGE; nonready sources 409 NOT_READY; foreign/deleted sources 404; storage/render failures safe 503 SOURCE_UNAVAILABLE. At most two page operations run per backend instance (429 VIEWER_BUSY otherwise).

PDFBox renders the original PDF or the canonical preview PDF, using the existing 3.0.8 dependency and the [PDFBox 3 Loader API](https://pdfbox.apache.org/3.0/migration.html). Render scale bounds pixel area to approximately 1.8 million pixels and page dimensions before rotation to 1600×2200; PNG output is limited to 8 MiB. Accessible page text is capped at 20,000 characters with an explicit truncation flag. Rendering and text use the requested actual page, rather than a chunk list pretending to be a page viewer.

The browser fetches both resources with bearer authentication, displays an image via a temporary blob URL, and revokes URLs on navigation/close. Raw uploaded HTML/scripts/PDF JavaScript are not embedded in the page. Text is rendered as escaped React text; downloads retain existing attachment protections. Viewer dialogs support keyboard focus/Escape, and mobile layouts fit the viewport.

The database transaction uses a ten-second statement timeout. PDFBox CPU/parsing work is not process-isolated or forcibly terminated by that database timeout. Local OCR for image-only PDF pages is implemented with stored page transcripts and an OCR warning in the viewer. Pathological PDF handling, malware scanning and full parser/render isolation remain hardening work; no universal recognition/renderability is claimed. See [OCR](ocr.md).

## Feedback and deletion semantics

Only the owner can rate a COMPLETE assistant answer (including abstentions), once per message with update/remove support. Rating is a strict JSON integer `1` or `-1`; fractional numbers/numeric strings, oversized reasons (>1000), invalid roles/states and forged ownership fail. Feedback is stored privately, not sent to models, used for training, or evaluated by Ragas in this phase.

Flyway V6 creates sessions, messages, relational citation references and feedback, with composite ownership FKs and cascades. Source deletion/redaction is enforced in the database as well as service checks:

- Before a cited chunk is deleted or its text/page range changes, a trigger replaces the entire affected assistant content with SOURCE_REMOVED, clears answer JSON (including excerpts), and removes all that answer's citations and feedback. It does not leave uncited portions of a formerly grounded answer visible.
- User-authored questions remain in their private conversation; deleting a source does not rewrite what the user typed. Old source facts manually quoted in a question therefore remain user content.
- Marking a collection as deleting removes its sessions/messages/feedback immediately, even if physical file cleanup must retry. Session deletion also cascades all its history/feedback. Documents remain managed by the existing collection/document APIs.
- Local document mutations close the viewer and refresh/clear visible results. Other already-open clients have request snapshots and must refresh; this is not a live push/redaction channel. Information already delivered to a client/provider or retained in backups cannot be retroactively retracted by these APIs.

## Verification

JUnit/Testcontainers cover durable ordered turns/metadata, pagination, titles/deletion, same-request idempotency, conflicting/pending requests, late-result fencing, per-user quotas across sessions, exact abstention, safe failed turns, grounded follow-ups, foreign chat/message/feedback/page access, strict ratings, feedback persistence/removal, source redaction including pending physical cleanup, and deletion during generation/between RAG and history persistence. Viewer checks use actual uploaded two-page PDF and DOCX/TXT previews, PNG decoding/dimensions, page text/bounds, readiness and safe storage errors. Existing Phase 2–5 suites remain included.

`infra/tests/phase6_smoke.py` exercises desktop/mobile chat creation, saved reload/list/rename/delete, cited-page navigation/text/PNG/download, feedback persistence, a development follow-up, cross-user denial, exact abstention, a simulated outage UI and deletion redaction. It removes its synthetic collection/files/chat; uniquely named test accounts are cleaned separately during implementation verification.

Run from the repository root:

```bash
mvn -f backend/pom.xml verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml up --build -d
python3 infra/tests/phase6_smoke.py
docker compose --env-file .env -f infra/compose.yaml ps
```

Default startup still needs no AI provider keys. Live embedding/chat/Cohere quality is not demonstrated by local fixture tests. Phase 7 provides the [offline evaluation utility and curated report](../evaluation/README.md); real-model quality remains unverified.
