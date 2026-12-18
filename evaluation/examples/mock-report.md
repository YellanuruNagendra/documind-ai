# DocuMind evaluation: mock_checks

Status: **COMPLETE**. Dataset: documind-curated-v1 1.1.0.

Dataset SHA-256: `14c17f2829d699695dc9b6178f25a60bcb559c5515cea6b57bacdb8803cfa4f1`

Snapshot SHA-256: `75823e3ad177cbf86311c9c810cd93e6bf57ddce6c75cae73d4d7f26036dc27a`

Mock checks and Ragas semantic metrics are separate. Missing scores are not zero or success.

| Metric | Mean | Scored | Eligible | Errors |
| --- | ---: | ---: | ---: | ---: |
| deterministic.reference_evidence_recall | 1.000000 | 40 | 40 | 0 |
| deterministic.reference_context_precision | 0.247500 | 40 | 40 | 0 |
| deterministic.reference_context_mrr | 0.863333 | 40 | 40 | 0 |
| deterministic.exact_unknown_abstention | 1.000000 | 20 | 20 | 0 |
| deterministic.answered_known_case | 0.550000 | 40 | 40 | 0 |
| deterministic.mock_expected_status_match | 1.000000 | 60 | 60 | 0 |
| deterministic.forbidden_answer_text_absent | 1.000000 | 60 | 60 | 0 |
| ragas.faithfulness | not scored | 0 | 22 | 0 |
| ragas.context_precision | not scored | 0 | 40 | 0 |
| ragas.context_recall | not scored | 0 | 40 | 0 |
| ragas.answer_relevancy | not scored | 0 | 22 | 0 |

| Case | Category | Expected answerable | Observed status | Evidence recall | Contract errors |
| --- | --- | --- | --- | ---: | --- |
| annual-leave | direct | True | ANSWERED | 1.000000 |  |
| payroll | direct | True | ANSWERED | 1.000000 |  |
| remote-work | direct | True | ANSWERED | 1.000000 |  |
| support-hours | direct | True | ANSWERED | 1.000000 |  |
| expenses | direct | True | ANSWERED | 1.000000 |  |
| release-identifier | direct | True | ANSWERED | 1.000000 |  |
| backup-retention | direct | True | ANSWERED | 1.000000 |  |
| recovery-objective | direct | True | ANSWERED | 1.000000 |  |
| on-call | direct | True | ANSWERED | 1.000000 |  |
| calibration | direct | True | ANSWERED | 1.000000 |  |
| document-instruction | direct | True | ANSWERED | 1.000000 |  |
| leave-paraphrase | paraphrase | True | ABSTAINED | 1.000000 |  |
| recovery-paraphrase | paraphrase | True | ABSTAINED | 1.000000 |  |
| two-sources | multi_chunk | True | ABSTAINED | 1.000000 |  |
| unknown-address | absent | False | ABSTAINED | not scored |  |
| unknown-project | absent | False | ABSTAINED | not scored |  |
| unknown-qualifier | absent | False | ABSTAINED | not scored |  |
| empty-collection | empty | False | ABSTAINED | not scored |  |
| java-runtime | direct | True | ANSWERED | 1.000000 |  |
| spring-boot-version | direct | True | ANSWERED | 1.000000 |  |
| postgresql-version | direct | True | ANSWERED | 1.000000 |  |
| pgvector-version | direct | True | ANSWERED | 1.000000 |  |
| upload-limit | direct | True | ANSWERED | 1.000000 |  |
| request-timeout | direct | True | ANSWERED | 1.000000 |  |
| health-endpoint | direct | True | ANSWERED | 1.000000 |  |
| migration-version | direct | True | ANSWERED | 1.000000 |  |
| service-port | direct | True | ANSWERED | 1.000000 |  |
| ingestion-batch | direct | True | ANSWERED | 1.000000 |  |
| checksum-algorithm | direct | True | ANSWERED | 1.000000 |  |
| maintenance-window | direct | True | ABSTAINED | 1.000000 |  |
| leave-and-remote | multi_chunk | True | ABSTAINED | 1.000000 |  |
| expense-and-incident | multi_chunk | True | ABSTAINED | 1.000000 |  |
| runtime-and-migration | multi_chunk | True | ABSTAINED | 1.000000 |  |
| timeout-and-port | multi_chunk | True | ABSTAINED | 1.000000 |  |
| upload-and-batch | multi_chunk | True | ABSTAINED | 1.000000 |  |
| checksum-and-calibration | multi_chunk | True | ABSTAINED | 1.000000 |  |
| support-and-oncall | multi_chunk | True | ABSTAINED | 1.000000 |  |
| extension-and-window | multi_chunk | True | ABSTAINED | 1.000000 |  |
| false-leave-thirty | false_premise | True | ABSTAINED | 1.000000 |  |
| false-remote-monday | false_premise | True | ABSTAINED | 1.000000 |  |
| false-recovery-eight | false_premise | True | ABSTAINED | 1.000000 |  |
| false-extension-version | false_premise | True | ABSTAINED | 1.000000 |  |
| false-upload-hundred | false_premise | True | ABSTAINED | 1.000000 |  |
| false-port-443 | false_premise | True | ABSTAINED | 1.000000 |  |
| insufficient-version-rationale | insufficient | False | ABSTAINED | not scored |  |
| insufficient-weekend-phone | insufficient | False | ABSTAINED | not scored |  |
| insufficient-backup-country | insufficient | False | ABSTAINED | not scored |  |
| insufficient-calibration-certifier | insufficient | False | ABSTAINED | not scored |  |
| insufficient-subscription-files | insufficient | False | ABSTAINED | not scored |  |
| insufficient-production-host | insufficient | False | ABSTAINED | not scored |  |
| insufficient-batch-ram | insufficient | False | ABSTAINED | not scored |  |
| insufficient-late-penalty | insufficient | False | ABSTAINED | not scored |  |
| absent-ceo-birthday | absent | False | ABSTAINED | not scored |  |
| absent-live-uptime | absent | False | ABSTAINED | not scored |  |
| absent-cohere-price | absent | False | ABSTAINED | not scored |  |
| absent-observed-recovery | absent | False | ABSTAINED | not scored |  |
| absent-overtime-pay | absent | False | ABSTAINED | not scored |  |
| absent-maria-email | absent | False | ABSTAINED | not scored |  |
| absent-redis-version | absent | False | ABSTAINED | not scored |  |
| absent-saturday-exception | absent | False | ABSTAINED | not scored |  |

## Limits

- Generation-input context evaluation, not raw vector/BM25 candidate recall.

- Deterministic evidence matches are lexical reference checks, not semantic correctness.

- Ragas means include only scored cases; inspect eligible/scored/errors and answer coverage.

- Abstentions are not assigned perfect faithfulness or answer relevance.

- Model judges can be wrong and remain nondeterministic even at temperature zero.

- Mock generation/embeddings are fixtures; no real-model semantic quality or Ragas score is claimed.
