# Final acceptance boundaries

Phase 8 implementation completes the requested local application hardening and operations work. Acceptance separates executable local/protocol checks from unmeasured real-model quality and external deployment requirements. A pass below is not a blanket production/security certification.

| Specification criterion | Actual verification | Result |
| --- | --- | --- |
| Auth and tenant isolation | Complete backend suite plus account/collection/document/chat/feedback/page browser and fresh-install API checks | Passed for tested paths |
| Upload/parsing | PDF/DOCX/TXT ingestion, original/preview pages, malformed/unsupported/empty/scanned inputs, quotas and deletion tests | Passed; local printed-English OCR added, with explicit recognition/budget limits |
| Page citations | Known questions checked against actual PDF page 4, DOCX preview page 1 and TXT preview page 2; exact excerpts validated | Passed in mock/protocol tests; no invented page metadata |
| Generated-answer flow | Spring AI selected-provider protocol fixtures, evidence invocation, generated paraphrase handling, grounding/citation rejection and safe provider failures | Passed as implementation/protocol tests; live answer quality unverified |
| Unknown answer | Exact required abstention, no citations, empty/weak/unsupported evidence; provider errors remain errors | Passed |
| Hybrid ranking | Analytical BM25 and one-based configurable RRF calculations, deduplication/dual votes/ties and scoped statistics | Passed; real semantic/paraphrase advantage unmeasured |
| Reranking | Disabled default, explicit Cohere configuration, strict index/score/output checks and no silent fallback | Protocol/configuration passed; real reranking improves/preserves quality **unverified** |
| Model/document injection | Fixed untrusted-data prompts, backend source/ownership checks and model-grounding fixtures | Passed fixture contracts; no universal injection/semantic guarantee |
| History/viewer/feedback | Saved/reloaded/idempotent turns, grounded follow-up, source PNG/page navigation/download, feedback, redaction and cross-user denial | Passed desktop/mobile browser + backend checks |
| Error handling/logging | Safe generic unexpected/dependency/method/media/input errors; server request IDs; logs exclude private request data; outage/recovery | Passed targeted tests and isolated DB outage |
| Auth hardening | Shared atomic privacy-keyed budgets, bounded CPU work, expiry/retention/replay, encoded-route and spoofed-header tests | Passed targeted tests; gateway client identity/rate controls remain operational prerequisites |
| Browser/runtime hardening | Enforced CSP/no framing/no-referrer/nosniff/permissions, origin rejection, non-root/read-only/capability/resource-limited containers | Passed built-stack/browser checks; no claim of parser process isolation |
| Reproducible installation | New unique Compose project, generated private secrets, free ports, empty volumes, all migrations and source builds | Passed; no usable Git repository exists here, so a Git clone operation is not claimed |
| Backup/restore | App quiesced; DB restored in a separate disposable DB; source archive checked against every original hash; documents/vectors/history/feedback/schema checked | Passed tested integrity/DB-restore scope; not a remote DR failover |
| Evaluation | 60 source-reviewed cases, all canonical reference audits, JSON/CSV/Markdown and exact deterministic snapshot replay; Python metric protocol suite | Passed deterministic/protocol checks; all published Ragas scores remain null / NOT_RUN |
| HTTPS/production deployment | Guard rejects unsafe profile settings; exact external HTTPS origin tested across internal HTTP; rendered production config separates app/migration/bootstrap credentials | Configuration/guard tests passed; live TLS/DNS/certificate/external DB-role deployment **not performed** |
| Dependency advisories | Recorded npm production dependency audit returned zero advisories | Limited observation; no Java/full image vulnerability-feed certification |

Fresh acceptance creates only an isolated uniquely named project and deletes its own containers/volumes afterward. Main-stack browser scripts delete their synthetic collections/files; their known synthetic accounts are cleaned separately. Existing user documents/collections and the private local `.env` are preserved.

The Phase 7 measured mock report remains [the 60-case report](../evaluation/examples/mock-report.md): 22 answers, 38 abstentions, including 18 answerable abstentions, and 55% answerable-case coverage. Literal reference matching is not semantic quality. No live OpenRouter/Gemini/Cohere/application-embedding or Ragas judge credential was introduced or used. The original real-quality acceptance criteria remain explicitly unverified rather than receiving invented passing scores.

Remaining deployment limits: in-process parsing/rendering without a whole-CPU deadline or malware scanner; no original DOCX layout pagination; OCR is bounded and limited to PDF pages without native text; no password reset/email verification, automatic JWT key ring, remote backup failover, gateway provisioning or tamper-resistant audit log. Public hostile-file operation requires additional isolation and abuse controls. Follow [deployment.md](deployment.md), [security-review.md](security-review.md) and [SECURITY.md](../SECURITY.md).

Exact commands, final observed counts, files changed, corrections and artifact locations are recorded in [phase-status.md](phase-status.md). No further phase or external publication/deployment is started.
