# Offline RAG evaluation (Phase 7)

This utility evaluates captured **actual generation inputs and generated answers**, including uncited context chunks. Python/Ragas never runs in the Java request path. Spring AI remains the application orchestrator. The optional authenticated collection endpoint invokes the existing owner-scoped hybrid RAG pipeline once; it does not generate a second evaluation answer.

The checked-in corpus is synthetic, explicitly authored and versioned: three documents (four-page PDF, one-page canonical DOCX preview, two-page canonical TXT preview), 60 cases, 40 answerable and 20 unanswerable/empty cases. References specify document, actual/canonical page and quote. Coverage includes 23 direct facts (12 dedicated technical/version/number cases), two paraphrases, nine multi-chunk/cross-section questions, six answerable false-premise corrections, eight partially supported questions, 11 absent-answer questions and one empty-scope question. All three source formats contribute expected references. A quoted document-instruction attack remains included. Paraphrases and multi-source cases retain their real answerability even when the lexical mock abstains. This small dataset is a reproducible baseline, not broad production acceptance evidence. Saved conversation/follow-up and feedback quality are outside this stateless evaluation dataset.

## Install and validate

Use Python 3.10+ and an isolated environment. The verified versions are Ragas 0.4.4, OpenAI SDK 2.29.0 and ReportLab 4.4.10. The complete optional dependency lock is version pinned; it is not a cryptographic package-integrity lock or a promise of cross-platform bitwise model reproducibility.

```bash
python3 -m venv evaluation/.venv
evaluation/.venv/bin/python -m pip install -r evaluation/requirements-lock.txt
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval validate
PYTHONPATH=evaluation evaluation/.venv/bin/python -m unittest discover -s evaluation/tests -v
```

Validation, capture, mock checks and report replay use the standard library; fixture rebuilding needs ReportLab, and the native metric tests/real scoring need the optional dependencies. Mock scoring does **not** import Ragas or OpenAI. Ragas transitively installs LangChain/LangGraph packages in this offline environment; our runner uses native Ragas 0.4 metric collections and an Instructor/OpenAI-compatible adapter, not LangChain/LangGraph orchestration. No second framework or Python service was added to the Java application or Compose startup.

`python evaluation/build_fixtures.py` deliberately rebuilds only these synthetic corpus files with stable PDF/ZIP metadata and writes corpus SHA-256 hashes. Dataset hashes must be updated intentionally if content changes. Tests regenerate into a temporary directory and compare bytes. Reference and partial-support review quotes are additionally checked against actual canonical page text and stored chunks during preparation. All seven canonical pages are fetched; truncated or foreign data is rejected. Every multi-chunk case is checked to ensure no single stored chunk contains all of its required evidence.

## Capture an application run

Default startup requires no AI key. Export the opt-in flag only while collecting; the private application `.env` need not change:

```bash
DOCUMIND_EVALUATION_ENABLED=true docker compose --env-file .env -f infra/compose.yaml up --build -d backend
docker compose --env-file .env -f infra/compose.yaml ps
```

Wait for backend health, then use an existing **dedicated evaluation account**. Set `DOCUMIND_EVAL_EMAIL`/`DOCUMIND_EVAL_PASSWORD` or a short-lived `DOCUMIND_EVAL_ACCESS_TOKEN` in your shell without putting secrets into command history. See [.env.example](.env.example) for names; it is a template and is not automatically loaded. These are application credentials, separate from application provider keys and from the judge keys below. Password login supports refresh rotation for long runs; a supplied access token cannot refresh itself. No credentials are serialized.

From the repository root:

```bash
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval prepare --target mock --manifest evaluation/reports/run/manifest.json
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval collect --target mock --manifest evaluation/reports/run/manifest.json --output evaluation/reports/run/snapshot.json --label hybrid-mock
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval score --mode mock --snapshot evaluation/reports/run/snapshot.json --output evaluation/reports/run
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval cleanup --manifest evaluation/reports/run/manifest.json
```

Preparation writes `source-validation.json` with all case IDs/rationales, verified quotes, chunk membership counts, document/page fingerprints and multi-chunk checks. It creates **two new collections** with UUID-tagged names, uploads only the three fixtures, waits for READY and validates canonical pages. It never reuses/overwrites your collections. Manifest owner, collection names, exact document IDs/readiness and empty scope are rechecked before collection/cleanup; modified fixtures or scopes fail closed. Failed preparation attempts to remove only its newly created collections. If cleanup is interrupted or the manifest no longer matches, inspect the dedicated account and remove the remaining synthetic collections explicitly. The tool has no administrative account-deletion privilege.

Before any fixture upload, a metadata-only preflight rejects mock/real provider mismatches, avoiding unintended paid embedding calls in mock mode. `--target mock` requires both application chat and embeddings to be mock; `--target real` rejects either mock/development component. Real and mock snapshots cannot be relabeled by the report command. Application provider/model settings still come from the existing Java configuration. Real preparation/collection can incur embedding, generation, verification and optional reranking charges; only use `--target real` after configuring those providers intentionally.

Collection is sequential, respects the application per-user request limit (default 6.2 seconds between cases) and writes an incremental snapshot after each result. HTTP errors are recorded as errors, never successful abstentions. A transport/contract/mode/configuration change stops the run, retaining an explicit partial artifact. Do not run competing requests on this dedicated account during collection. There is no automatic resume or paid-provider fallback. Relogin/refresh or lower rate requirements may be needed for long remote runs.

A self-contained **mock-only** smoke script creates a new random synthetic account, runs all cases, replays the snapshot and removes its two collections:

```bash
PYTHONPATH=evaluation evaluation/.venv/bin/python evaluation/run_mock_smoke.py
```

The script validates all 60 source-audit, JSON, CSV and Markdown case rows, checks null/NOT_RUN semantic scores, and asserts identical snapshot fingerprints and deterministic replay metrics. With the default 10-request/minute limit it takes about six minutes. It prints only the synthetic email, case statuses and results, never its password/token. The now-empty account remains for optional operator cleanup. A failed preparation can also leave this empty account. Reports/manifest/snapshots are ignored by Git, with 0600 files (report directories 0700). They contain document excerpts/identifiers/questions and should be treated as private data. Cleanup removes application sources, not already exported reports, provider copies or backups.

After collection, restore the default closed endpoint without changing the private `.env`:

```bash
DOCUMIND_EVALUATION_ENABLED=false docker compose --env-file .env -f infra/compose.yaml up -d backend
```

If nginx retained an old backend container address after recreation, restart this project's frontend. This does not change the frontend application. Authenticated evaluation GET/POST requests return 404 when disabled; anonymous calls return 401. Ordinary questions/history/feedback continue to work.

## Real Ragas scoring

Use `--target real` for preparation/collection after selecting **real chat and real application embedding providers**. Then configure all six explicit variables in [.env.example](.env.example):

- `DOCUMIND_EVAL_JUDGE_BASE_URL`, `DOCUMIND_EVAL_JUDGE_API_KEY`, `DOCUMIND_EVAL_JUDGE_MODEL`: an OpenAI-compatible judge chat endpoint/model supporting structured JSON via Instructor.
- `DOCUMIND_EVAL_EMBEDDING_BASE_URL`, `DOCUMIND_EVAL_EMBEDDING_API_KEY`, `DOCUMIND_EVAL_EMBEDDING_MODEL`: a separately configured OpenAI-compatible evaluation embedding endpoint/model, required for answer relevance. It need not match application embeddings.

No model, paid service or key is silently selected. Gemini application generation uses its existing Java adapter; for judging, use a separately selected compatible endpoint (which may be a provider's OpenAI-compatible interface). Native Gemini judge transport is not implemented. Provider endpoints/models are operator supplied and live compatibility remains unverified without credentials. HTTPS is required remotely; HTTP is allowed only on loopback for fixtures/local models. Credentials embedded in URLs, query strings and fragments are rejected.

```bash
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval score --mode real --snapshot evaluation/reports/real-run/snapshot.json --output evaluation/reports/real-run
```

Metrics use **native Ragas 0.4.4** `Faithfulness`, reference-based `ContextPrecision`, `ContextRecall`, and `AnswerRelevancy` with three generated questions. Ragas receives the actual disclosed context list, human reference, question and generated answer; backend numeric citation markers are removed from the answer before semantic judging. Context metrics measure final generation-input evidence, **not** recall of all raw vector/BM25 candidates. Evaluation provider calls use a fixed system instruction treating references/answers/documents as untrusted data; this mitigates judge injection, not a guarantee of judge correctness. Upstream analytics/LangSmith tracing are disabled before importing Ragas. The judge has no tools/web access through this adapter.

Each metric is bounded by `DOCUMIND_EVAL_METRIC_TIMEOUT` (default 90s, allowed 1–180s), with bounded SDK/structured-output retries. Errors/timeouts/nonfinite/out-of-range values become null `ERROR` entries with exception category only; provider error bodies/prompts/keys are not persisted. Native Ragas/SDK fixtures exercise real metric code and HTTP serialization with deterministic loopback responses; they **do not** measure a real AI model.

## Reports and comparisons

Each run writes `report.json`, `cases.csv`, and `report.md`. A snapshot stores exact generation text plus owner/collection/document/chunk IDs, checksums, original/preview page ranges, separate actual retrieval-stage scores, configured application model identities and exposed retrieval settings. Reports identify dataset version/hash, snapshot hash, application settings, dependency versions, judge model/embedding identifiers, endpoint fingerprints and timeout/strictness. No key, password or bearer token appears. Source identity/scope/page/excerpt contracts are revalidated offline; the backend additionally rechecks current source records before export. Source changes during collection fail with `409 EVALUATION_SOURCE_CHANGED` instead of stale context.

- **Mock checks:** literal reference evidence recall, context precision/MRR, exact unknown abstention, answerable-case coverage, explicit mock-status expectations and forbidden output text checks. These are lexical/contract checks. All Ragas means are null, scored count zero and status NOT_RUN. Never call a mock reference match a semantic quality score.
- **Real scores:** model-judged faithfulness/relevance apply only to actual ANSWERED outputs; abstentions get no perfect scores. Reference context metrics apply only to answerable cases, including abstentions with generation context. Unknown cases without a reference are NOT_APPLICABLE. Missing generation context is NOT_SCORED, not zero or success. Every aggregate includes eligible/scored/error counts; inspect answer coverage and per-case failures alongside means. Answer relevance can legitimately be negative (cosine similarity); it is not clamped to an invented score.
- **Status:** COMPLETE means the applicable checks/scoring finished, not that quality is sufficient. CHECKS_FAILED denotes wrong unknown abstention, forbidden attack output or a failed mock expectation. PARTIAL denotes missing observations, contract errors, provider failures or incomplete eligible semantic metrics. CLI exit codes are 0/1/2 respectively. No production-quality threshold or acceptance claim is invented.

Replaying a captured mock snapshot reproduces deterministic metrics/fingerprints without a running app. A new collection run can change request/chunk IDs and snapshot hash. Real answers, embeddings and model judges may vary, even at temperature zero; rerunning real scoring can incur charges and produce different scores. Pin dataset/code/dependencies and record chosen providers/settings for comparisons. The report is a transparent measurement artifact, not a signed provenance attestation.

```bash
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval score --mode mock --snapshot evaluation/reports/run/snapshot.json --output evaluation/reports/replay
PYTHONPATH=evaluation evaluation/.venv/bin/python -m documind_eval compare --left evaluation/reports/run/report.json --right evaluation/reports/replay/report.json --output evaluation/reports/comparison.json
```

Comparison rejects different dataset/mode/judge settings. Deltas are null for missing/error scores or different scored case cohorts/coverage. To compare vector-only/hybrid/reranked variants, configure and restart the backend explicitly using the existing retrieval variables, collect a new labeled snapshot for each variant and keep application/judge models and dataset fixed. The runner never silently reconfigures providers or deploys application variants. No live Cohere or real-model comparison was run without credentials.

See [examples/mock-report.md](examples/mock-report.md), [JSON](examples/mock-report.json), [CSV](examples/mock-cases.csv), and the [actual source audit](examples/source-validation.json) for the final 60-case local mock run, with null Ragas scores. Live application-provider connectivity, real answer quality and real Ragas judge scores remain **unverified**. Phase 8 hardening/deployment is not implemented here.

## Dataset review and acceptance correction

The original 18-case baseline did not meet the 50-case acceptance requirement. Dataset version **1.1.0**, schema **2**, now contains **60** explicitly authored and reviewed questions. The stable CLI path remains `datasets/curated-v1.json`; old snapshots are rejected by dataset hash and cannot be silently compared with this changed corpus. The [published schema](datasets/curated.schema.json) and standard-library loader require 50–200 cases, unique IDs and questions within each scope, categories, answerability, expected answers, source contexts, review rationale/scope, and explicit multi-chunk requirements. Validation also checks safe paths, source hashes/page bounds and metadata consistency. Tests cover missing fields, unknown fields, fewer than 50 cases, duplicate questions, incorrect expected answers and false multi-chunk labels. The complete Python suite contains **37 tests**.

Every answerable case has `expectedAnswer`, curated `reference`, and `referenceEvidence` entries containing document/page/exact quote. `requiresMultipleChunks=true` is checked against the actual canonical chunks rather than inferred from a question's length. Unsupported cases have the exact abstention as `expectedAnswer`, an empty Ragas reference/evidence list, and a specific all-corpus review rationale explaining the missing information. Partially supported cases retain their nearby known facts in **reviewEvidence**, never as a fabricated complete answer reference. The complete question must abstain; returning its known portion alone does not satisfy these cases. An empty case explicitly reviews only the empty scope.

Six false-premise questions can be corrected using explicit conflicting facts, so they remain **answerable** (for example, the source's 10 MiB limit contradicts an asserted 100 MiB limit). The unsupported Saturday-exception premise has no documented exception/signatory and remains **unanswerable**. We do not infer prohibition on all other weekdays from the sentence permitting Fridays, production settings from the staging compatibility list, actual recovery duration from a recovery objective, or pay status from annual leave. Two legacy paraphrases were clarified to remove such unsupported qualifiers/guarantees.

See [source-review.md](source-review.md) for the review method and category/source coverage. Literal quote membership is mechanically checked; semantic answerability, contradiction and absence were reviewed against the entire short authored corpus. These checks are not automated proof of general ground truth or real AI quality. Actual source-audit output covers all 60 cases, 57 quoted supporting/review references, seven pages and nine multi-chunk cases. Mock expectations describe only the unchanged deterministic development adapter; difficult answerable questions remain answerable even when it abstains.

Curation provenance: these are agent-authored synthetic fixtures, reviewed against their canonical source content. They have not received independent human subject-matter review. Source membership, schema and chunk-separation checks are automated; answerability rationales remain inspectable editorial judgments. No live chat/judge output was accepted as ground truth.

Final measured 60-case mock run: **22 answers, 38 abstentions, zero request/citation-context contract errors**. All 20 unanswerable cases use the exact abstention. Known-case answer coverage is **22/40 (55%)**; 18 answerable questions still abstain in the lexical fixture. Literal reference-context recall is 1.000000, precision 0.247500 and MRR 0.863333. These are deterministic checks of this mock capture, not semantic quality scores. Every Ragas mean is null/NOT_RUN. Exact local replay input is `reports/phase7-review-60-complete/snapshot.json`; new checkouts produce their own snapshot using the smoke script.
