# Curated source review, dataset 1.1.0

The earlier 18-case set was below the requested 50-case minimum. The current baseline has **60 cases**: **40 answerable, 20 requiring abstention**. These agent-authored fixtures have not received independent human subject-matter review. Questions and expected answers were explicitly authored from the small synthetic corpus and reviewed against its full content. They were not accepted as truth because an LLM generated them or because a mock answered them.

| Primary category | Cases | Expected behavior |
| --- | ---: | --- |
| Direct factual | 23 | Answer the stated fact; includes 12 distinct technical/version/number questions |
| Paraphrase | 2 | Resolve wording without inferring pay status or actual recovery duration |
| Multiple chunks / sections | 9 | Combine two required facts from different canonical pages or documents |
| Correctable false premise | 6 | Correct the claim using explicit contradictory evidence |
| Insufficient / partial support | 8 | Abstain because part of the complete requested answer is missing |
| Absent answer | 11 | Abstain; includes an unsupported Saturday-exception premise |
| Empty scope | 1 | Abstain because this collection has no documents |

Tags overlap categories. Technical/version cases cover Java 21, Spring Boot 3.5.16, PostgreSQL 16.4, pgvector 0.8.1, 10 MiB, 20 seconds, `/api/health`, V6, port 8443, batch size 32, SHA-256 and 02:00 UTC on Sundays. These are **synthetic staging document statements**, not assertions about production deployment requirements. Mock expectations remain distinct from answerability.

| Source | Canonical pages | Reviewed sections |
| --- | ---: | --- |
| beacon-handbook.pdf | 4 original PDF pages | People/payroll, remote work/expenses/support, incident policy/instruction example, staging platform compatibility |
| operations.docx | 1 extracted-text preview page | Deployment identifier, retention/recovery, on-call contact, size/timeout/health/migration, deployment checks, provider error and retry semantics |
| service-notes.txt | 2 extracted-text preview pages | Port/batch/checksum/maintenance checklist, later calibration and certificate-recording section |

All four PDF pages were rendered and visually inspected. DOCX/TXT references use backend-generated canonical preview page numbers, not invented original office-document page numbers. The TXT calibration section occupies page 2; the checklist on page 1 supplies distinct required evidence for the checksum/calibration multi-chunk case. Source reconstruction uses stable metadata and pinned ReportLab; a test regenerates fixtures in a temporary directory and verifies byte-identical hashes.

Each dataset case includes:

- A question, explicit category/answerability and exact expected answer.
- Supporting source document/page/quote for each required answer fact. Multi-chunk cases supply both references.
- A scoped review rationale that explains why the sources establish the answer, contradict a premise, or leave required information missing.
- Separate review-only contexts for partially supported questions; these do not become answer citations or ground-truth references for Ragas.
- The expected behavior of the lexical mock, recorded separately from real answerability.

For example, a question asserting a 100 MiB upload limit is answerable with a correction because the runbook explicitly says 10 MiB. A question asking the known upload size **and** an undocumented subscription file allowance must abstain under the complete-question policy. A recovery objective cannot establish observed recovery time, and a generic on-call alias cannot identify an undocumented person's email. The documents name Fridays as the permitted remote-work day; the dataset does not infer that every other weekday is forbidden. A legacy paid-leave phrasing was changed to yearly vacation allowance because the source does not establish compensation status.

The preparation step fetches every canonical page and all stored chunks of the freshly uploaded corpus. It verifies source identity/readiness/page kind and exact normalized quote membership, rejects truncated/foreign pages or chunks, and verifies that no single chunk covers all references of a multi-chunk case. The actual [source-validation.json](examples/source-validation.json) records all 60 case IDs, all seven canonical page fingerprints, **57** supporting/review excerpts and **nine** checked multi-chunk cases. Negative cases carry their full-corpus review rationale with empty expected citation contexts; the empty-scope case reviews zero pages.

These source membership checks are repeatable and deterministic. They do not independently prove semantic entailment, exhaust all possible interpretations of an absence, or measure model quality. The manual rationales make those judgments inspectable. The actual mock report separately records answer coverage, abstentions, literal reference matching and citation contracts. **Every Ragas score remains null / NOT_RUN without live judge credentials.**
