# Grounded answers: Phases 4–5

Phase 4 adds stateless, single-collection question answering. It uses pgvector cosine retrieval, Spring AI embeddings and ChatClient, a configurable answer provider, and backend citation validation. Phase 5 now adds [scoped BM25/hybrid retrieval and optional Cohere reranking](retrieval.md). Phase 6 now adds [chat sessions/history, grounded follow-ups, page viewing and feedback](chat.md). Token streaming and Ragas remain unimplemented.

## Answer contract

POST `/api/collections/{collection}/questions` with a bearer access JWT and JSON `{"question":"How many days is annual leave?"}`. Questions are trimmed, nonblank and at most 2000 characters. Unknown DTO properties and unsupported control characters are rejected. The backend derives the user from the verified JWT; the client cannot choose an owner or ask across an unverified collection set.

The response is either:

- `ANSWERED`: concise **LLM-generated natural-language statements** with server-numbered citations. Each generated statement supplies a source ID and an exact supporting quote. The backend validates citation identity, scope and quotes, then runs a separate semantic grounding check before returning the generated wording. The `answer` is not reconstructed from the quote; each statement keeps its generated text and receives a server citation marker. The mock is only a deterministic development fixture.
- `ABSTAINED`: exactly `I don’t know. The uploaded documents do not contain sufficient information to answer this question.` with an empty citations list. No fallback answer is taken from model memory.

Provider outages are HTTP 503, and unusable/non-JSON provider output is HTTP 502. Neither is disguised as a successful answer or a claim that the collection is empty. Forged or unsupported model citations fail closed to abstention. Responses include an operational request UUID, collection UUID, reason code, actual retrieval counts/threshold/strategy, configured model identities, and a development-mode flag. Request IDs are quota-event IDs, not stored chat/answer history.

## Retrieval and evidence boundary

1. Verify the authenticated owner and selected private collection before any provider call. Reserve the per-user request quota in a short database transaction.
2. If no matching READY document chunks exist, abstain without embedding or LLM calls. FAILED, QUEUED, PROCESSING, OCR_REQUIRED and DELETING documents cannot contribute evidence.
3. Embed the query with the same configured embedding provider/model/dimensions used for indexing. Validate the returned query vector before database distance calculation.
4. Materialize owner, collection, document readiness and embedding-profile filters **before** evaluating pgvector cosine distance. This prevents cross-user retrieval and incompatible vector dimensions from entering candidate scoring. Retrieve top 20 by default, with stable UUID tie-breaking. This is exact vector search using existing scope indexes; no ANN index is claimed. Phase 5 also computes BM25 within the same owner/collection/READY/profile scope.
5. In hybrid mode, keep vector candidates meeting the cosine cutoff and BM25 candidates meeting their independent keyword cutoff. Deduplicate chunk IDs, merge by reciprocal rank fusion and optionally rerank with Cohere; see [retrieval settings](retrieval.md). Vector-only mode remains configurable. Select at most five context chunks after ranking/evidence thresholds. Disclose at most 4000 characters per chunk and 20000 context characters overall, preserving Unicode boundaries. Excerpts retain original or text-preview page metadata locally. A model cannot cite undisclosed text from a truncated chunk.
6. Require the configured minimum number of evidence sources before generation. If insufficient, return the exact abstention immediately.
7. Pass the question and selected `{sourceId,text}` records as serialized JSON in a **user-role data message**, separate from the fixed system instructions. Metadata/filenames/owner IDs and credentials are not interpolated into the system prompt. Message objects bypass prompt-template interpolation, including document braces and closing delimiters.
8. Invoke the configured Spring AI ChatClient to generate strict JSON containing `answerable` and `claims: [{text,sourceId,quote}]`. The fixed system prompt requests natural-language paraphrases/explanations supported by the context, not a list of excerpts. Allow up to five statements (1200 characters each) and quotes (800 characters each). Reject extra fields, duplicate keys, trailing JSON, scalar coercion, missing text, forged citation markers and oversized output. There are no tool callbacks or document-controlled actions; internal tool execution is disabled on live adapters.
9. Before a second provider call, validate all citation IDs/quotes against the disclosed retrieved snapshot and its owner/profile/page metadata. Quote matching is word-for-word and contiguous; only differences in line-wrap whitespace are tolerated, and the stored excerpt is always the exact source substring. Distinct statements may cite the same verified quote, while exact duplicate statements are rejected. Then invoke the same configured ChatClient with a separate fixed grounding-verifier system prompt and serialized untrusted question, full disclosed context and proposed statements. Require a strict boolean `{ "supported": true }` verdict covering **all** assertions and the entire question. A negative verdict returns exact abstention (`UNSUPPORTED_ANSWER`); a verifier outage/invalid verdict returns safe 503/502. No partial answer escapes a failed check.
10. Recheck cited evidence after generation and verification in a short transaction: lock the collection, then documents in deterministic order, and reread current chunks. Require identical source identity/text/pages/profile and current ownership/readiness. Validate every quote as a literal substring of both the disclosed excerpt and the current canonical chunk, within the quote bound and on valid Unicode/page boundaries. Reject the whole answer if any claim fails; do not silently keep only its valid-looking claims.
11. Construct document name, UUIDs, actual page/range/kind, excerpt and citation number from canonical database records. Citation cosine similarity comes from the actual retrieval query, not the LLM. Optional BM25/fusion/rerank scores come from their executed stages and remain separate scales. Return the accepted generated statement text plus server citation markers, with `reason=GROUNDED_ANSWER`. Source cards separately retain literal supporting quotes.

Citation integrity is checked deterministically by backend code; semantic entailment and question coverage are checked by a separate model call. A genuine quote alone is not accepted as proof for an arbitrary generated claim. The verifier can still make false-positive or false-negative judgments, especially because it uses the same configured model, and prompt separation is not a guarantee against every injection attack. This is not a proof of semantic correctness or of the uploaded source’s factual accuracy. No real-provider answer-quality, grounding accuracy or adversarial robustness result is claimed. Domain-specific calibration and Ragas evaluation remain future work.

## Provider configuration

No paid services are needed for startup. The default is:

```dotenv
LLM_PROVIDER=mock
EMBEDDING_PROVIDER=mock
```

The local answer adapter implements Spring AI ChatModel/ChatClient and uses a deterministic sentence fixture only when it contains the meaningful query terms. It wraps that evidence with “According to the documents,” and its verifier accepts only this fixture form with literal evidence/query-term membership. It performs no real language-model inference and is not a paraphrasing or semantic-entailment implementation. It has no general knowledge, no remote calls, and no multi-turn memory. The embedding adapter remains the Phase 3 lexical-hashing fixture. The response/UI explicitly labels development adapters. A successful local test is not a semantic AI evaluation.

To use OpenRouter:

```dotenv
LLM_PROVIDER=openrouter
OPENROUTER_API_KEY=
OPENROUTER_MODEL=
```

Set the selected key and a compatible model privately in `.env`; no default paid model or key is invented. Requests go to `https://openrouter.ai/api/v1/chat/completions` through Spring AI's OpenAI-compatible chat adapter.

To use Gemini:

```dotenv
LLM_PROVIDER=gemini
GEMINI_API_KEY=
GEMINI_MODEL=
```

Requests use Gemini's OpenAI-compatible endpoint `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions` with its independently selected key/model. Neither LLM adapter changes or supplies the embedding model. An optional [semantic second index](semantic-search.md) can use local embeddings without altering existing source chunks; RAG resolves the collection’s published index and reports its actual provider/model. Real semantic retrieval requires the separately configured embedding provider described in [ingestion](ingestion.md).

To use Groq:

```dotenv
LLM_PROVIDER=groq
GROQ_API_KEY=
GROQ_MODEL=
GROQ_BASE_URL=https://api.groq.com/openai
```

Requests use Groq's OpenAI-compatible endpoint `https://api.groq.com/openai/v1/chat/completions` with its independently selected key/model. `GROQ_BASE_URL` is optional and defaults to `https://api.groq.com/openai`; like all provider endpoints it requires HTTPS, except loopback HTTP, and cannot contain credentials, query parameters or fragments.

### Automatic fallback

A primary provider can be paired with one automatic fallback provider:

```dotenv
LLM_PROVIDER=gemini
GEMINI_API_KEY=
GEMINI_MODEL=
LLM_FALLBACK_PROVIDER=groq
GROQ_API_KEY=
GROQ_MODEL=
LLM_FALLBACK_COOLDOWN_SECONDS=60
```

`LLM_FALLBACK_PROVIDER` accepts `none` (default), `openrouter`, `gemini` or `groq`. It must differ from `LLM_PROVIDER` and requires that fallback provider's own API key and model at startup. Fallback is disabled when the primary is `mock`; a real provider never falls back to mock. When a primary gateway call throws (for example HTTP 429/quota exhaustion, 5xx, timeout/network failure or another provider rejection), transient primary failures are retried up to two attempts as usual, then the same call is attempted on the fallback provider. Malformed structured output from the primary (answer, grounding or follow-up rewrite) and answerable drafts whose citations fail deterministic validation are also retried on the fallback as a whole validated operation. The failed primary is skipped for `LLM_FALLBACK_COOLDOWN_SECONDS` (default 60, allowed 1–3600), so subsequent calls in that window use the fallback directly; after expiry, the next request tries the primary again. Only the provider name and exception class are logged—prompts, response bodies and API keys are not.

Citation validation, strict JSON parsing, semantic grounding verdicts, ownership/evidence checks and current-source validation continue unchanged on every attempt. A valid primary model abstention (`answerable=false`) or valid grounding verdict (`supported=false` or `true`) is final and is not sent to the fallback to seek a more favorable answer. If both attempted providers return malformed output, the request returns a safe 502; if both return answerable drafts whose citations fail validation, it returns the exact unvalidated-evidence abstention with no citations. A failed grounding verdict never triggers another provider or a mock answer. The answer response's `llmProvider`/`llmModel` report the provider/model actually used for that request (including the fallback when it was used), and the UI displays that provider/model on the answer; configuration/status endpoints report the configured primary before any request.

Choose a model/endpoint supporting JSON-object output, temperature 0 and the OpenAI-compatible `max_tokens` parameter. Models requiring different reasoning-token options are not claimed as supported by this initial adapter. Optional `LLM_BASE_URL` overrides the base before the provider-specific completion path for both primary and fallback; it is intended for controlled gateways and local protocol fixtures. It requires HTTPS, except loopback HTTP, and cannot contain credentials, query parameters or fragments. There is no user-facing endpoint to change provider URLs or secrets.

`LLM_TIMEOUT_SECONDS` defaults to 20 (allowed 1–30), connect timeout is 5 seconds, and `LLM_OUTPUT_TOKENS` defaults to 1500 (allowed 128–3000). Each of the generation, grounding and follow-up rewrite calls has at most two attempts per provider for HTTP 429, 5xx and network failures, with 250ms backoff. Answered requests therefore normally make two chat calls (up to four transport attempts on one provider), increasing latency and remote-provider cost; a fallback adds attempts on the second provider. Early abstention/invalid citations skip the second call. Other 4xx errors do not retry. Provider response/error bodies, prompts and API keys are not logged by this path. Calls to a configured remote provider disclose selected document excerpts to that provider; application authorization does not implement provider-side retention controls.

The live adapters were verified against local HTTP fixtures for OpenRouter, Gemini and Groq provider paths, selected keys/models, retrieved-context payloads, generated paraphrase transport, separate grounding requests, retries, timeouts, automatic primary-to-fallback switching, cooldown behavior, malformed-output and invalid-citation failover, preservation of valid abstention/unsupported verdicts, both-provider failures and actual provider/model reporting. Live provider connectivity was separately checked for the locally configured Gemini and Groq keys/models, but answer quality remains **unverified** without a real-document evaluation. Fixture responses are scripted and do not demonstrate real AI quality. Selecting a real provider requires its own key/model and never silently falls back to mock.

Official references used for compatibility: [Spring AI ChatClient](https://docs.spring.io/spring-ai/reference/1.1/api/chatclient.html), [Spring AI OpenAI chat](https://docs.spring.io/spring-ai/reference/1.1/api/chat/openai-chat.html), [Gemini OpenAI compatibility](https://ai.google.dev/gemini-api/docs/openai), [Groq OpenAI compatibility](https://console.groq.com/docs/openai), [OpenRouter structured outputs](https://openrouter.ai/docs/guides/features/structured-outputs).

## Evidence settings and operational limits

| Setting | Default | Meaning |
| --- | --- | --- |
| RAG_VECTOR_TOP_K | 20 | Candidate count, 1–100 |
| RAG_CONTEXT_TOP_K | 5 | Disclosed chunks, 1–10 and no more than candidates |
| RAG_MIN_EVIDENCE | 1 | Required distinct disclosed/cited sources |
| RAG_MIN_SIMILARITY | 0.45 | Vector-branch cosine cutoff, 0–1; BM25 has a separate cutoff |
| RAG_MAX_CONTEXT_CHARS | 20000 | Context character budget, 1000–40000 |
| RAG_REQUESTS_PER_MINUTE | 10 | Persistent per-user question quota across collections, 1–100 |
| RAG_CONCURRENT_REQUESTS | 2 | Concurrent requests per backend instance, 1–8 |

The initial threshold was exercised on known/unknown development fixtures; it is **not calibrated for a real semantic model or customer corpus**. Changing it trades recall for precision and must be evaluated with known and unanswerable questions. No LLM confidence/relevance score or evaluation metric is fabricated.

Quota events store only UUID, owner and timestamp. Reservation serializes on the user row, counts all accepted requests (including abstentions/provider failures), and lazily prunes that user's events older than one day. Database quota state applies across collections and backend restarts; the concurrency semaphore is per process, not distributed. The read transaction for exact distance has a 10-second timeout; final source validation has a five-second transaction timeout. Network calls hold no database source locks. The frontend/proxy allows up to 180 seconds to accommodate both chat calls, while each provider attempt is bounded independently.

The original quick-question endpoint introduces no answer cache, question/answer text persistence or chat history. Phase 6 adds separate saved conversations with the deletion/retention rules in [chat.md](chat.md); streaming remains unimplemented. The collection UI displays one current answer and clears it on reload/local document mutations. Answers are authorized request snapshots: deletion during generation causes final validation to abstain, and subsequent questions/downloads cannot use the deleted document. Data already delivered to an authorized client or already sent to a configured provider cannot be retroactively retracted.

## Verification

JUnit tests exercise the authenticated request through both real adapter implementations backed by local HTTP fixtures, returned generated paraphrases distinct from citation excerpts, explicit chat invocation with retrieved evidence, unsupported claims with authentic quotes, verifier failures/strict verdicts, separate mock/live configuration, exact canonical citation names/UUIDs/pages/excerpts/scores, multiple sources, forged IDs, changed quotes, undisclosed context, strict JSON, invalid page/Unicode boundaries, exact abstention, empty/weak evidence without unnecessary calls, prompt/data role separation, selected provider configuration, safe provider failures/timeouts/retries, per-user/cross-collection limits, cross-user/other-collection retrieval even for closer vectors, and source deletion before/during generation. Existing ingestion and corrected refresh-token tests remain in the full suite.

The optional `infra/tests/phase4_smoke.py` verifies the running development stack using only synthetic evidence. It checks known/unknown/empty questions, actual text-preview page 2 citations, source download, private scope, stateless reload, deletion clearing and subsequent abstention, mobile layout, and a simulated outage UI. It removes its synthetic collection/files and leaves uniquely named test accounts for inspection. Implementation-run accounts are cleaned separately.

Phase 5 BM25/hybrid retrieval and optional Cohere reranking are implemented; see [configuration, score semantics and verification limits](retrieval.md). Phase 6 adds saved conversations/viewing/feedback through separate endpoints. Phase 7 provides the [offline evaluation utility and curated report](../evaluation/README.md); real-model quality remains unverified.
