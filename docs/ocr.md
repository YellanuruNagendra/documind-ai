# Local PDF OCR

DocuMind can recognize printed text in scanned/image-only PDF pages using local Tesseract. Docker includes the engine and English language data; no provider API key or remote OCR service is used. Existing native PDF text is retained. DOCX/TXT parsing and the 30 MiB upload limit are unchanged.

## User workflow

1. Open a private collection and upload a PDF normally.
2. Wait for PROCESSING to become READY. OCR can take longer than native extraction.
3. The document shows its actual OCR-recognized page count. Ask questions or start a saved conversation as before.
4. Open a cited page. It is the original PDF page image; **Read page text** shows the stored transcript, with an OCR warning when applicable.
5. For an older **OCR REQUIRED** document, click **Retry ingestion** after OCR is enabled. Existing documents are not automatically reprocessed or modified.

Downloads retain the original uploaded bytes. This feature does not rewrite PDFs with an invisible searchable text layer. Blank pages keep their positions, and original PDF page numbers remain authoritative.

## Pipeline and ownership

PDFBox first extracts each page's native text. If a page has no extractable text and contains an image, it is rasterized in grayscale with bounded dimensions/pixels, then passed to the `OcrEngine` interface's `TesseractOcrEngine` adapter. Recognition uses LSTM mode, automatic page segmentation, configured language data, and text/TSV output. These options follow the [official Tesseract command-line documentation](https://tesseract-ocr.github.io/tessdoc/Command-Line-Usage.html). Target raster resolution and scan quality affect recognition; [Tesseract's quality guide](https://tesseract-ocr.github.io/tessdoc/ImproveQuality.html) explains those limits.

The adapter calls an argument-list `ProcessBuilder`, never a shell. It uses generated private temporary paths, discards native stdout/stderr, limits OpenMP to one thread and allows one OCR process per backend instance. Temporary PNG/text/TSV files are removed after success/failure; a timed-out/interrupted process and its descendants are terminated. Output size is checked during execution and before reading. Word confidence is aggregated with character weighting from real TSV results; empty/unreadable/low-confidence results fail closed.

Recognized text is chunked/embedded/retrieved like other document evidence. Every chunk retains owner, collection, document/chunk ID and original page metadata, plus OCR method/engine/language/confidence. V8 adds `document_ocr_pages` and `documents.ocr_page_count`. The page table has a composite document/collection/owner foreign key with cascading deletion. OCR pages and chunks are published together only after embedding succeeds and the job token is revalidated. Failed/cancelled work cannot publish partial evidence. Document/collection deletion removes recognized text immediately even if original-file cleanup must retry.

The source API reads the stored canonical OCR transcript rather than rerunning recognition per request. All existing owner authorization and deletion locks remain. Responses add `ocrPageCount` to documents and `textSource`/nullable `ocrConfidence` to source pages. Citation validation, canonical-source/ownership checks, source-deletion redaction, untrusted-document prompts, abstention, BM25/RRF/reranking and LLM generation are unchanged. Recognized document instructions have no additional authority.

## Configuration

Defaults are in `application.yml`, exposed through Compose and `.env.example`:

| Variable | Default | Meaning |
| --- | --- | --- |
| `OCR_ENABLED` | `true` | Disable explicitly to retain OCR_REQUIRED behavior |
| `OCR_COMMAND` | `tesseract` | Trusted executable name/path; not a shell command string |
| `OCR_LANGUAGES` | `eng` | Installed Tesseract codes, e.g. `eng+deu`; English is bundled |
| `OCR_DPI` | `300` | Target raster DPI, 100–400; pixel/dimension bounds may lower it |
| `OCR_MAX_PIXELS` | `8000000` | Per-page raster cap, configurable 1–12 million pixels; dimension also capped at 6000 px |
| `OCR_PAGE_TIMEOUT_SECONDS` | `20` | Native OCR process budget, 1–60 seconds |
| `OCR_DOCUMENT_TIMEOUT_SECONDS` | `180` | Budget from the first OCR page, configurable 1–600 seconds |
| `OCR_MAX_PAGES` | `100` | Recognized pages per document, configurable 1–500 |
| `OCR_MIN_CONFIDENCE` | `50` | Minimum measured word-confidence aggregate, 0–100; not factual accuracy |

The existing 500 total pages, 1,000,000 extracted characters, 5,000 chunks and upload quotas remain. OCR adds stricter default page/time budgets; split long scanned books into chapters. Leases renew before PDF pages, during long native OCR waits and between embedding batches. Losing the job lease/deleting the document prevents publication.

Host-run backend/tests require Tesseract plus English and the existing preview font. For Ubuntu/Debian, install `tesseract-ocr`, `tesseract-ocr-eng` and `fonts-dejavu-core` through the system package manager. Verify `tesseract --version` and `tesseract --list-langs`. For other languages, install their matching data in the Docker image/host before changing `OCR_LANGUAGES`. An absent executable or language model yields an actionable FAILED document, not mock recognition or silent partial indexing.

## Failure states and limits

- **OCR_REQUIRED:** OCR disabled, no readable alphanumeric text, or confidence below threshold. Improve scan/settings and retry.
- **FAILED:** missing engine/language data, process error/timeout, page/text/image/output budget exhaustion or another ingestion/provider failure. Correct the cause and retry.
- **READY:** every page requiring OCR completed within safeguards and all chunks were successfully published.

This is fallback OCR for pages with **no native text**. It does not automatically recognize images inside DOCX or image text on PDF pages already containing native text. It does not support JPG/PNG uploads, guaranteed handwriting/math/table/code recognition, automatic orientation/deskewing, or geometric excerpt highlighting. Poor, rotated, blurred or unusual-language scans may fail or contain mistakes. Verify names, numbers and code punctuation against the original image. Confidence is an engine heuristic, not a calibrated accuracy percentage or proof that a claim is true.

PDF parsing/rasterization still runs in the Java process. Pixel/page/text limits and checks between stages do not constitute a hard whole-CPU deadline for PDFBox or a malware sandbox. Only the external Tesseract process has enforced termination. Existing container/authorization/security controls remain; public hostile-file deployments still need stronger isolation.

## Verification

```bash
MAVEN_OPTS='-Xmx192m -XX:ActiveProcessorCount=2' mvn -B -f backend/pom.xml '-DargLine=-Xmx640m -XX:ActiveProcessorCount=2' verify
npm --prefix frontend run build
docker compose --env-file .env -f infra/compose.yaml build backend
docker compose --env-file .env -f infra/compose.yaml build frontend
docker compose --env-file .env -f infra/compose.yaml up -d --no-deps backend frontend
mkdir -p infra/reports/ocr
DOCUMIND_SCREENSHOT_DIR=infra/reports/ocr python3 infra/tests/ocr_smoke.py
docker compose --env-file .env -f infra/compose.yaml exec -T backend tesseract --list-langs
docker compose --env-file .env -f infra/compose.yaml ps
```

The new smoke check requires Python Playwright, Pillow, Chrome/Chromium and DejaVu Sans. It generates a known printed-English scan and verifies actual OCR, native-page preservation, original page-2 citations, transcript/warning/image/download, cross-user denial and mobile layout. It creates two synthetic accounts and deletes their collection; only exact known test accounts are eligible for later cleanup. Existing Phase 3/4/6 and responsive UI/auth regressions are also run. Do not run workflow scripts against production.

Actual results and file scope are in [phase status](phase-status.md). Private logs and clean-fixture screenshots live in ignored `infra/reports/ocr/`. These fixtures prove the tested local workflow, not general scanned-book accuracy or live-model semantic quality.
