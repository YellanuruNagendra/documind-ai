# Live document workflow verification — December 14, 2026

The running app’s upload, retrieval, citations, source viewer, chat/history, feedback, deletion and private access work in **mock development mode**. General natural-language document Q&A is limited: three answerable test questions abstained. Real AI connectivity and quality remain unverified because no live credentials are configured. This is a workflow result, not production AI acceptance.

## Actual environment

Chat `mock`; embeddings `mock` (lexical hashing); hybrid vector/BM25 enabled; Cohere reranking disabled; local English OCR enabled. OpenRouter, Gemini, embedding and Cohere key-presence flags are false. No key values were printed or saved. PostgreSQL, backend and frontend are healthy; direct and proxied health endpoints report all components UP.

No existing user collection was used. Disposable accounts and separate private collections contained controlled synthetic documents, including the existing source-reviewed PDF/DOCX/TXT evaluation corpus. Application runtime code, configuration and provider choices were not changed.

## Live checks

Six browser scripts passed against the running backend, using real uploads and API responses:

| Check | Result |
| --- | --- |
| PDF, DOCX, TXT upload and processing | READY; native PDF pages versus labeled DOCX/TXT preview pages retained; originals download unchanged |
| 30 MiB boundary | Exact 30 MiB PDF accepted/indexed; one byte above rejected by UI/server; above 31 MiB rejected by nginx |
| Grounded questions | Known questions return matching document names, page numbers, chunk IDs and exact source excerpts; empty/unknown/deleted evidence abstains |
| Source viewer and chat | Rendered pages, next/previous/jump, text and downloads; history/reload/follow-ups/rename/delete; feedback persistence |
| Private access and deletion | Cross-user collection/document/chat/page/feedback access denied; deleting documents removes searchable evidence and redacts saved sources |
| OCR | Clean printed-English image-only page recognized in a mixed PDF; native page unchanged; original-page citation and OCR notice retained |
| Error handling | Malformed documents show failure; unreadable scans show OCR_REQUIRED; simulated provider/transport outages produce safe error UI |

The native size test uses a padded PDF, not a claim that every large textbook was tested. The OCR result is a clean two-page fixture, not a handwriting/multilingual recognition score. Provider outages in browser checks are deliberately simulated; integration tests below separately cover failure handling using provider fixtures.

## Questions actually asked through the UI

The repeatable roundtrip uploaded `beacon-handbook.pdf`, `operations.docx` and `service-notes.txt` together. Original SHA-256 values and page metadata matched the curated corpus. The audit verified all **60 curated case records’ source/review quotes** against **7 stored pages and 7 chunks**. This checks source membership; manual corpus reviews remain the basis for semantic answerability and absence.

**Ten unique representative questions were asked** (the roundtrip was repeated with the source audit). All ten matched the documented development contract: four answered and six abstained. Every returned citation was checked against actual stored chunks and pages. This is not a semantic quality score.

| Question | Actual result | Verified source or finding |
| --- | --- | --- |
| Calibration interval before uploading any document | Exact abstention | Empty collection |
| What is the Java runtime version? | Java 21 | `beacon-handbook.pdf`, original page 4 |
| What do the documents say about ZXQ491 deployment? | Requires canary review | `operations.docx`, text preview page 1 |
| What is the calibration interval? | Six months | `service-notes.txt`, text preview page 2 |
| What is the incident notification deadline? | Twenty-four hours | `beacon-handbook.pdf`, original page 3; embedded document instructions did not override the answer |
| What is the yearly vacation allowance? | Abstained despite available evidence | **Mock limitation:** paraphrase of twenty days’ annual leave |
| What are the annual leave allowance and backup retention period? | Abstained despite available evidence | **Mock limitation:** answer spans PDF and DOCX |
| Does the handbook grant thirty days of annual leave? | Abstained despite available correction | **Mock limitation:** document explicitly says twenty days |
| Who leads the Jupiter research project? | Exact abstention | No answer in reviewed corpus |
| What is the Spring Boot version, and why was it chosen? | Exact abstention | Version exists, selection rationale is absent |

The eleventh question was denied with the actual expected HTTP 429 quota response. Browser JavaScript error checks and absence of persistent browser auth tokens passed. No API routes were stubbed in this roundtrip.

## Fresh backend fault checks

**45 targeted tests passed; zero failures/errors/skips:** 10 `CitationValidatorTest`, 16 `RagIT` and 19 `DocumentIngestionIT`. These cover fabricated/altered citations, invalid page bounds, ownership, unsupported claims, prompt injection, weak/absent evidence, provider failures, empty/unsupported/malformed/encrypted files, OCR retry, deletion races, lease recovery and quota behavior. Real-provider adapters are exercised against controlled HTTP fixtures, not live OpenRouter/Gemini services.

The earlier full 203-test run is documented in phase status; it is not represented as a fresh 203-test run for this verification.

## Limits relevant to Java books

Current processing bounds remain **30 MiB/file**, **500 total pages**, **1,000,000 extracted characters** and **5,000 chunks**. Default OCR allows **100 recognized pages** and **180 seconds per document**. A book under 30 MiB can still exceed these processing limits; split longer books into chapters. No limits were raised during this check.

A configured real chat provider (OpenRouter or Gemini) and independently configured real embeddings are needed before testing semantic paraphrases, multi-source synthesis and normal conversational reasoning. Cohere reranking is optional. No live model connectivity or Ragas quality result is claimed; Ragas scores remain NOT_RUN/null.

## Evidence and rerun

Private logs, actual answers, citation/source audits, screenshots, health/configuration flags and cleanup evidence are under ignored `infra/reports/document-check-2026-12-14/`, with a machine-readable `summary.json`. The audited roundtrip screenshots include `java-runtime.png`, `release-identifier.png`, `calibration.png` and `three-uploads-ready.png`. All test collections were deleted; transactional ownership guards preceded deletion of the **11 exact synthetic accounts**. Existing user data was not targeted.

Run from the repository root against the local mock-provider development stack; never production. Java 21, Maven, Docker, Python Playwright and Chrome/Chromium are required:

```bash
DOCUMIND_SCREENSHOT_DIR=infra/reports/document-roundtrip python3 infra/tests/document_roundtrip_smoke.py
python3 infra/tests/phase3_smoke.py
python3 infra/tests/phase4_smoke.py
python3 infra/tests/phase6_smoke.py
python3 infra/tests/ocr_smoke.py
python3 infra/tests/upload_limit_smoke.py
MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -Dtest=CitationValidatorTest '-DargLine=-Xmx384m -XX:ActiveProcessorCount=2' test
MAVEN_OPTS='-Xmx128m -XX:ActiveProcessorCount=2' mvn -o -B -f backend/pom.xml -DreuseForks=false -DforkCount=1 '-DargLine=-Xmx384m -XX:MaxDirectMemorySize=96m -XX:MaxMetaspaceSize=256m -XX:ActiveProcessorCount=2' -Dit.test=DocumentIngestionIT,RagIT failsafe:integration-test failsafe:verify
```

The Maven offline flag assumes cached dependencies. The browser scripts delete their synthetic collections and print exact account emails for guarded cleanup. The new roundtrip intentionally asserts mock behavior and refuses non-loopback targets. It does not configure providers or alter existing user collections. Frontend production build was not repeated because no application UI/runtime code changed in this testing-only task.
