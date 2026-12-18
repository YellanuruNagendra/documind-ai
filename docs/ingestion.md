# Document ingestion and embedding configuration

Phase 3 adds storage, parsing, chunking, embeddings and deletion. Phase 4 consumes these chunks through the [basic RAG path](rag.md); Phase 5 adds [BM25/hybrid retrieval and optional reranking](retrieval.md). Phase 6 adds [chat/history and authenticated source-page viewing](chat.md); Ragas remains future work.

## Local use

Start the existing Compose stack, create an account, create/open a collection, and choose or drop files. The UI polls queued/processing/deleting items and exposes status errors, retry for failed documents, original/preview downloads, and paginated extracted-text inspection. Stateless questions are available in each collection; conversation history remains unavailable. All APIs enforce ownership on the backend.

The default `EMBEDDING_PROVIDER=mock` uses the Spring AI EmbeddingModel interface with a deterministic, normalized 64-dimensional lexical hash vector. Its identity is `mock / documind-dev-hash-v1 / 64`. This is a development fixture, not semantic AI and not an evaluation result. It calls no external provider and needs no key. Stored pgvector vectors can be queried directly (the integration test verifies scoped cosine SQL); Phase 4 now exposes scoped questions through /api/collections/{collection}/questions. No ANN index or retrieval-score UI is claimed in this phase.

## Real embedding provider

Configure an independent OpenAI-compatible embeddings endpoint; it need not match the future chat provider:

```dotenv
EMBEDDING_PROVIDER=openai-compatible
EMBEDDING_BASE_URL=https://api.openai.com
EMBEDDING_API_KEY=
EMBEDDING_MODEL=text-embedding-3-small
EMBEDDING_DIMENSIONS=1536
```

Set a real key privately in `.env`; never commit it. The example model is illustrative, not a tested live-service result. The base URL is the origin/path prefix before `/v1/embeddings`, not the full request URL. HTTPS is required except loopback HTTP for local adapters/tests. The endpoint must accept the OpenAI request/response schema, including the `dimensions` option. Incompatible outputs fail ingestion rather than being silently padded/truncated. Supported configured dimensions: 1–2000. Some providers/models do not support reducing dimensions; configure a model/endpoint that does.

`EmbeddingGateway` isolates provider configuration and the Spring AI adapter. The HTTP client has a 5-second connect timeout and 10-second read timeout; transient 429/5xx/network failures have at most 3 attempts with 250ms backoff. Other HTTP 4xx errors do not retry. Provider response bodies are not propagated to logs/errors. Batches contain up to 32 chunk texts; metadata and account IDs remain local. Returned vectors must have the expected count, unique indexes, matching dimensions, finite values and nonzero norms. Out-of-order provider indexes are restored before associating vectors with chunks.

The active provider/model/dimension profile is persisted and checked at startup and before indexing commits. Real-provider identities also include a SHA-256 endpoint fingerprint, so pointing the same model name at a different endpoint cannot silently mix vector spaces. Every document/chunk records the actual configured identity and dimension; pgvector has a per-row vector-dimension check. Model strings identify the configured model; no unknown provider model revision is invented. Use versioned model IDs when the provider offers them.

Changing an embedding profile while chunks exist fails clearly. For now, delete indexed documents through their authorized APIs before changing settings, then upload again. The legacy profile guard remains. The optional [semantic second index](semantic-search.md) now provides staged collection reindexing without deleting source files or replacing this legacy profile. Back up data before a deliberate migration. Never alter a Flyway migration to change dimensions. Chat keys, Gemini/OpenRouter settings, and reranking options are unused by Phase 3.

## Parsing and page identity

- **PDF:** PDFBox 3 extracts each original page separately, preserving blank-page gaps in numbering. Encrypted/extraction-restricted files, catalog automatic actions and embedded attachments are unsupported. An image-only page with no extracted text is rasterized and passed to local Tesseract OCR. Recognized text retains the original page number, engine/language/confidence and chunk ownership metadata. Disabled OCR or unreadable/low-confidence pages leave the whole document OCR_REQUIRED, without partial evidence. See [OCR setup and scope](ocr.md).
- **DOCX:** Tika's OOXML parser extracts text, including text available through its document parser. Nested embedded documents are not parsed. ZIP preflight rejects traversal-like names, duplicate entries, VBA/embedded objects, more than 2000 entries, or more than 50 MB decompressed data.
- **TXT:** strict UTF-8, optional BOM, normalized line endings/tabs, no unsupported control characters. Known binary/PDF content disguised as TXT is rejected during ingestion. Extension and declared MIME are validated at upload; actual parsing is authoritative and malformed content produces a FAILED record.
- **DOCX/TXT page convention:** PDFBox generates a deterministic PDF from extracted text, with a labeled header and 48 wrapped body lines/page. `pageKind=TEXT_PREVIEW` explicitly means preview pages, not original Word pagination or original layout. Chunk text is created from exactly the generated page text. Unsupported preview-font glyphs fail clearly rather than being replaced with invented characters. Original files remain available to their owner.
- **PDF downloads:** the preview download returns the original PDF with `pageKind=ORIGINAL_PDF`; numbering refers to that original. Files are downloaded as attachments with nosniff and CSP sandbox. There is no inline active-document viewer in this phase.

The Docker image installs DejaVu Sans; a host backend needs the same font or `PREVIEW_FONT_PATH` pointing to a readable compatible TrueType font. The default is `/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf`. The text-preview mode preserves extracted meaning/text, not tables, images, typography, original coordinates, or full complex-script layout. Local PDF OCR is implemented; antivirus scanning and process-isolated PDF parsing are not. Upload policy/limits and a 768 MiB container memory limit reduce resource exposure but do not constitute a malware scanner.

## Chunks and indexing

`RAG_CHUNK_SIZE=700` and `RAG_CHUNK_OVERLAP=100` are configurable CL100K_BASE token budgets (not arbitrary character counts). Allowed chunk size is 16–2000; overlap must be nonnegative and smaller than size. Chunking stays within one page, preserves Unicode code points, prefers a nearby word boundary, overlaps subsequent windows, and keeps stable document/index-derived chunk UUIDs across a retry with unchanged input/settings.

Each chunk stores owner/collection/document/chunk IDs, chunk index, text, actual token count, page start/end, page kind, tokenizer, model/provider identity and vector dimensions. Ownership-consistent composite foreign keys prevent attaching a chunk to a different owner's document/collection. Vector values are stored in PostgreSQL with pgvector. Token counts are for CL100K_BASE and are not falsely presented as every provider's billing token count.

Job processing is a durable database queue: QUEUED → PROCESSING → READY, or FAILED/OCR_REQUIRED. Claims use row locking and SKIP LOCKED; a five-minute lease and unique job token guard completion. Leases refresh before PDF pages, during long OCR process waits and between embedding batches; expired processing jobs can recover after a crash, up to three interrupted attempts, after which an explicit retry is required. The scheduled worker handles one job at a time per instance. FAILED and OCR_REQUIRED documents can be retried explicitly from the UI; transient requests retry within their current batch first.

Parsing, chunking and embeddings complete before a transaction stores all chunk/vector rows and READY metadata. A failure in an earlier batch leaves zero partially indexed chunks. A stale/deleted job cannot publish results. The embedding profile is locked/validated for the commit. No question generation occurs, and document text is never treated as executable instructions.

Limits: 30 MiB source (31,457,280 bytes), 500 PDF/preview pages, 1,000,000 extracted characters, 5000 chunks, 200 documents/collection. The UI, Java service and Spring multipart parser enforce the same per-file limit; nginx and the multipart request allowance are 31 MiB to include form overhead. The frontend container tmpfs is 96 MiB to accommodate temporary buffering for the existing two-upload concurrency bound. No parser/page/text/chunk limit is increased. Long books may still need splitting into chapters; scanned pages use bounded OCR when enabled (default 100 recognized pages and 180 seconds per document). Accepted uploads have a persistent 10/user/minute quota serialized by the user's row lock; deleting files does not reset it. Old quota events are pruned after one day.

## Storage and deletion

`DocumentStorage` abstracts files. Local storage uses generated UUID directories, never original filenames as paths. Each directory contains `source` and, for DOCX/TXT, `preview.pdf`. Files are kept outside static web roots; directory permissions are private on POSIX systems. A SHA-256 source checksum is stored. Docker mounts the named `document_data` volume at `/app/storage`; back it up together with PostgreSQL. Host development honors `FILE_STORAGE_PATH`.

Document deletion first commits DELETING and removes all chunks/vectors, invalidating the job token. It then removes original/preview files and deletes the database document row. If physical cleanup fails, the record stays DELETING with no retrievable vectors, downloads are denied, and the scheduled worker retries. HTTP 204 means file cleanup completed; HTTP 503 reports pending cleanup. The worker only writes a preview while holding a current document/job lock, so an embedding request completing after deletion cannot recreate it.

Collection deletion marks the collection hidden/deleting, marks its documents deleting, removes all their chunks, and applies the same file cleanup. The collection row is removed only when its document rows are gone. A concurrent upload takes the collection lock and cannot add a document after deletion begins. Ready, failed, queued, and processing documents all follow this lifecycle.

Source writes are compensated if upload persistence fails. Crashes or failed compensation may leave a UUID directory without a record; every 60 worker polls, directories older than one hour with no database document are removed. New directories and directories referenced by documents are retained. Database/storage backups must be coordinated; restoring only one side is not a consistent restore.

## Verification and boundaries

The JUnit/Testcontainers suite checks PDF/DOCX/TXT parsing, original/preview page metadata, actual vector storage/queryability, SHA-256 source checksums, empty/malformed/unsupported/encrypted/scanned inputs, archive limits, Unicode overlap, provider retries/errors, index ordering/dimensions, atomic failures, profile mismatch, private access for every operation, rate limits that survive deletion, expired leases, orphan cleanup, document/collection deletion, pending file cleanup, and deletion during embedding. Existing auth and corrected refresh replay tests remain in the suite.

The optional `infra/tests/phase3_smoke.py` checks the live browser/Docker pipeline using only synthetic fixture files. No paid-provider call or semantic retrieval quality measurement has been run. Source citation validation and abstention tests are implemented in Phase 4; Ragas remains Phase 7.
