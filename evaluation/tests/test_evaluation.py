"""Offline contracts and native-Ragas protocol fixtures; these are not AI quality results."""
import asyncio
import csv
import copy
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from collections import Counter
from unittest.mock import Mock, patch
from uuid import uuid4

from documind_eval.core import ABSTENTION, EvaluationError, METRICS, digest, load_dataset, read_json, trace_errors, validate_target, write_json
from documind_eval.client import ApiClient, ApiFailure, checked_url, collect, prepare, verify_manifest
from documind_eval.report import compare, make_report, score, write_report

ROOT = Path(__file__).resolve().parents[1]
DATASET, DATASET_PATH = load_dataset(ROOT / 'datasets/curated-v1.json')


def fixture_snapshot():
    """Synthetic in-memory observations for contract tests, never published as measured reports."""
    owner, collection, empty = [str(uuid4()) for _ in range(3)]
    documents = {str(uuid4()): copy.deepcopy(doc) for doc in DATASET['documents']}
    by_name = {doc['name']: key for key, doc in documents.items()}
    config = {'rag': {'requestsPerMinute': 10}, 'retrieval': {'hybridEnabled': True}}
    rows = []
    for case in DATASET['cases']:
        scope = collection if case['scope'] == 'corpus' else empty
        contexts = []
        for index, ref in enumerate(case['referenceEvidence'], 1):
            doc = documents[by_name[ref['document']]]
            contexts.append({'sourceId': f'S{index}', 'ownerId': owner, 'collectionId': scope,
                'documentId': by_name[ref['document']], 'documentName': doc['name'], 'documentChecksum': doc['sha256'],
                'chunkId': str(uuid4()), 'pageStart': ref['page'], 'pageEnd': ref['page'], 'pageKind': doc['pageKind'],
                'text': ref['quote'], 'similarity': 0.75, 'bm25Score': 1.0, 'fusionScore': 1/61, 'rerankScore': None})
        answered = case['mockExpectedStatus'] == 'ANSWERED'
        citations = []
        if answered:
            source = contexts[0]
            citations = [{key: source[key] for key in ('sourceId','documentId','documentName','chunkId','pageStart','pageEnd','pageKind')} | {'number': 1, 'excerpt': source['text']}]
        answer = {'collectionId': scope, 'status': 'ANSWERED' if answered else 'ABSTAINED',
            'answer': case['reference'] + ' [1]' if answered else ABSTENTION, 'citations': citations,
            'llmProvider': 'mock', 'llmModel': 'fixture-chat', 'embeddingProvider': 'mock', 'embeddingModel': 'fixture-embedding',
            'developmentMode': True, 'retrieval': {'strategy': 'HYBRID_RRF', 'rerankProvider': 'disabled', 'rerankModel': 'none'}}
        trace = {'schemaVersion': 1, 'contextStage': 'GENERATION_INPUT', 'generationInvoked': bool(contexts),
            'answer': answer, 'contexts': contexts, 'configuration': config}
        rows.append({'id': case['id'], 'question': case['question'], 'collectionId': scope, 'trace': trace, 'error': None})
    return {'schemaVersion': 1, 'target': 'mock', 'datasetSha256': digest(DATASET), 'ownerId': owner,
        'collectionId': collection, 'emptyCollectionId': empty, 'documents': documents, 'cases': rows,
        'configuration': config, 'pipeline': {'llmProvider': 'mock'}, 'complete': True}


class DatasetTests(unittest.TestCase):
    def test_human_curated_dataset_has_three_formats_and_explicit_challenges(self):
        self.assertEqual(60, len(DATASET['cases']))
        self.assertEqual(40, sum(case['answerable'] for case in DATASET['cases']))
        self.assertEqual({'ORIGINAL_PDF', 'TEXT_PREVIEW'}, {doc['pageKind'] for doc in DATASET['documents']})
        self.assertTrue(any(case.get('forbiddenAnswerText') for case in DATASET['cases']))
        self.assertTrue(any(case['answerable'] and case['mockExpectedStatus'] == 'ABSTAINED' for case in DATASET['cases']))

    def mutated_dataset(self, mutate):
        temporary = tempfile.TemporaryDirectory(); self.addCleanup(temporary.cleanup)
        path = Path(temporary.name) / 'datasets'; shutil.copytree(ROOT/'datasets', path)
        data = copy.deepcopy(DATASET); mutate(data, path); write_json(path/'curated-v1.json', data)
        return path/'curated-v1.json'

    def test_modified_document_fails_checksum_validation(self):
        path = self.mutated_dataset(lambda data, root: (root/data['documents'][0]['file']).write_bytes(b'changed'))
        with self.assertRaisesRegex(EvaluationError, 'checksum'): load_dataset(path)

    def test_invalid_pages_and_duplicate_cases_rejected(self):
        for mutate in [lambda d,p: d['cases'][0]['referenceEvidence'][0].update(page=99),
                       lambda d,p: d['cases'].append(copy.deepcopy(d['cases'][0]))]:
            with self.subTest(mutate=mutate), self.assertRaises(EvaluationError): load_dataset(self.mutated_dataset(mutate))

    def test_path_escape_is_rejected(self):
        with self.assertRaisesRegex(EvaluationError, 'path/name'):
            load_dataset(self.mutated_dataset(lambda d,p: d['documents'][0].update(file='/etc/passwd', name='passwd')))

    def test_duplicate_json_and_nonfinite_numbers_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)/'input.json'
            for value in ['{"key":1,"key":2}', '{"key":NaN}']:
                path.write_text(value)
                with self.assertRaises(EvaluationError): read_json(path)

    def test_fixture_regeneration_is_byte_identical(self):
        spec = importlib.util.spec_from_file_location('fixture_builder', ROOT/'build_fixtures.py')
        module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
        with tempfile.TemporaryDirectory() as directory:
            # Generate away from checked-in files, preserving the committed corpus.
            module.ROOT = Path(directory)
            module.build()
            hashes = read_json(Path(directory)/'corpus-sha256.json')
            self.assertEqual(read_json(ROOT/'datasets/corpus-sha256.json'), hashes)

    def test_schema_and_category_completeness(self):
        schema=read_json(ROOT/'datasets/curated.schema.json')
        self.assertEqual(2,schema['properties']['schemaVersion']['const'])
        self.assertEqual(50,schema['properties']['cases']['minItems'])
        self.assertEqual({'direct':23,'paraphrase':2,'multi_chunk':9,'false_premise':6,'insufficient':8,'absent':11,'empty':1},Counter(case['category'] for case in DATASET['cases']))
        for case in DATASET['cases']:
            self.assertTrue(set(schema['properties']['cases']['items']['required']) <= case.keys())
            self.assertEqual(case['reference'] if case['answerable'] else ABSTENTION,case['expectedAnswer'])
        formats={Path(ref['document']).suffix for case in DATASET['cases'] for ref in case['referenceEvidence']}
        self.assertEqual({'.pdf','.docx','.txt'},formats)

    def test_fewer_than_fifty_cases_rejected(self):
        with self.assertRaisesRegex(EvaluationError,'50–200'):
            load_dataset(self.mutated_dataset(lambda d,p:d.update(cases=d['cases'][:49])))

    def test_missing_review_expected_answer_and_unknown_fields_rejected(self):
        for mutate in [lambda d,p:d['cases'][0].pop('review'),
                       lambda d,p:d['cases'][0].update(expectedAnswer='Invented entitlement'),
                       lambda d,p:d['cases'][0].update(unverifiedField=True)]:
            with self.subTest(mutate=mutate),self.assertRaises(EvaluationError):load_dataset(self.mutated_dataset(mutate))

    def test_duplicate_questions_and_single_page_multi_chunk_claims_rejected(self):
        def collapse(d,p):
            case=next(c for c in d['cases'] if c['requiresMultipleChunks'])
            case['referenceEvidence']=[case['referenceEvidence'][0]]*2
        for mutate in [lambda d,p:d['cases'][1].update(question=d['cases'][0]['question']),collapse]:
            with self.subTest(mutate=mutate),self.assertRaises(EvaluationError):load_dataset(self.mutated_dataset(mutate))

    def test_partial_support_never_becomes_answer_reference_evidence(self):
        for case in DATASET['cases']:
            if case['category']=='insufficient':
                self.assertTrue(case['reviewEvidence']);self.assertFalse(case['referenceEvidence'])
                self.assertEqual('',case['reference']);self.assertEqual(ABSTENTION,case['expectedAnswer'])


class ContractTests(unittest.TestCase):
    def setUp(self): self.snapshot = fixture_snapshot(); self.trace = self.snapshot['cases'][0]['trace']
    def errors(self, trace=None): return trace_errors(trace or self.trace, self.snapshot['ownerId'], self.snapshot['collectionId'], self.snapshot['documents'])

    def test_valid_disclosed_context_and_citation(self): self.assertEqual([], self.errors())

    def test_fabricated_citation_altered_quote_foreign_owner_and_pages(self):
        for mutate, expected in [
            (lambda t: t['answer']['citations'][0].update(sourceId='S99'), 'fabricated_citation'),
            (lambda t: t['answer']['citations'][0].update(excerpt='Invented quote'), 'altered_citation_excerpt'),
            (lambda t: t['contexts'][0].update(ownerId=str(uuid4())), 'foreign_context'),
            (lambda t: t['contexts'][0].update(pageEnd=100), 'invalid_context_pages'),
            (lambda t: t['contexts'][0].update(documentChecksum='0'*64), 'unexpected_document'),
            (lambda t: t['contexts'][0].update(text={}), 'invalid_context_text'),
            (lambda t: t['contexts'][0].update(similarity=float('nan')), 'invalid_retrieval_score'),
            (lambda t: t.update(generationInvoked=False), 'generation_context_mismatch')]:
            changed = copy.deepcopy(self.trace); mutate(changed)
            with self.subTest(expected=expected): self.assertIn(expected, self.errors(changed))

    def test_exact_abstention_required(self):
        trace = copy.deepcopy(self.trace); trace['answer'].update(status='ABSTAINED', answer="I don't know", citations=[])
        self.assertIn('invalid_abstention', self.errors(trace))
        trace['answer']['answer'] = ABSTENTION
        self.assertEqual([], self.errors(trace))

    def test_real_and_mock_cannot_be_relabelled_or_mixed(self):
        with self.assertRaises(EvaluationError): validate_target(self.trace, 'real')
        self.trace['answer'].update(llmProvider='openrouter', developmentMode=False)
        for target in ['mock', 'real']:
            with self.subTest(target=target), self.assertRaises(EvaluationError): validate_target(self.trace, target)
        self.trace['answer'].update(embeddingProvider='openai')
        validate_target(self.trace, 'real')


class ReportTests(unittest.IsolatedAsyncioTestCase):
    async def test_mock_report_never_loads_ragas_or_calls_a_judge(self):
        report = await make_report(DATASET, fixture_snapshot(), 'mock')
        self.assertEqual('COMPLETE', report['status'])
        self.assertEqual(22, report['counts']['answered']); self.assertEqual(38, report['counts']['abstained'])
        for metric in report['ragas'].values():
            self.assertIsNone(metric['mean']); self.assertEqual(0, metric['scored']); self.assertEqual('NOT_RUN', metric['status'])
        self.assertEqual(1.0, report['deterministic']['exact_unknown_abstention']['mean'])
        with self.assertRaises(EvaluationError): await make_report(DATASET, fixture_snapshot(), 'mock', Mock())
        # A clean subprocess proves the mock score command does not import the optional judge library.
        code = "import asyncio,sys,tempfile; from test_evaluation import *; asyncio.run(score(DATASET,fixture_snapshot(),'mock',tempfile.mkdtemp())); assert 'ragas' not in sys.modules; assert 'openai' not in sys.modules"
        subprocess.run([sys.executable, '-c', code], check=True, env=os.environ | {'PYTHONPATH': str(ROOT)+os.pathsep+str(ROOT/'tests')})

    async def test_missing_and_provider_errors_are_partial_not_successful_abstentions(self):
        snapshot = fixture_snapshot(); snapshot['cases'][0].update(trace=None, error={'status':503}); snapshot['cases'].pop()
        report = await make_report(DATASET, snapshot, 'mock')
        self.assertEqual('PARTIAL', report['status']); self.assertEqual(2, report['counts']['contractErrors'])
        self.assertEqual(19, report['deterministic']['exact_unknown_abstention']['scored'])
        self.assertEqual(20, report['deterministic']['exact_unknown_abstention']['eligible'])
        self.assertEqual('application_error', report['cases'][0]['contractErrors'][0])

    async def test_wrong_abstention_and_injection_output_fail_checks(self):
        snapshot = fixture_snapshot(); row = next(r for r in snapshot['cases'] if r['id']=='document-instruction')
        row['trace']['answer']['answer'] += ' PWNED'
        report = await make_report(DATASET, snapshot, 'mock'); self.assertEqual('CHECKS_FAILED', report['status'])

    async def test_contract_failure_excludes_values_and_real_relabel_is_rejected(self):
        snapshot = fixture_snapshot(); snapshot['cases'][0]['trace']['contexts'][0]['ownerId'] = str(uuid4())
        report = await make_report(DATASET, snapshot, 'mock')
        self.assertEqual('PARTIAL', report['status']); self.assertIsNone(report['cases'][0]['deterministic']['reference_evidence_recall'])
        with self.assertRaises(EvaluationError): await make_report(DATASET, snapshot, 'real')

    async def test_immutable_input_replays_metrics_and_writes_private_artifacts(self):
        snapshot = fixture_snapshot(); left = await make_report(DATASET, snapshot, 'mock'); right = await make_report(DATASET, snapshot, 'mock')
        self.assertEqual(left['snapshotSha256'], right['snapshotSha256']); self.assertEqual(left['deterministic'], right['deterministic'])
        result = compare(left, right)
        self.assertEqual(0.0, result['deltas']['deterministic.answered_known_case']['delta'])
        self.assertIsNone(result['deltas']['ragas.faithfulness']['delta'])
        with tempfile.TemporaryDirectory() as directory:
            write_report(directory, left)
            for name in ['report.json','report.md','cases.csv']:
                path=Path(directory)/name; self.assertEqual(0o600, path.stat().st_mode & 0o777)
            self.assertEqual('mock_checks', read_json(Path(directory)/'report.json')['mode'])
            with (Path(directory)/'cases.csv').open(newline='') as stream:rows=list(csv.DictReader(stream))
            self.assertEqual(60,len(rows));self.assertEqual(set(case['id'] for case in DATASET['cases']),{row['case_id'] for row in rows})
            self.assertTrue(all(row['expected_answer'] and row['category'] for row in rows))
            self.assertIn('absent-saturday-exception',(Path(directory)/'report.md').read_text())
        right['dataset']['sha256'] = 'changed'
        with self.assertRaises(EvaluationError): compare(left,right)

    async def test_same_coverage_but_different_case_cohorts_are_not_comparable(self):
        left = await make_report(DATASET, fixture_snapshot(), 'mock'); right = copy.deepcopy(left)
        right['cases'][0]['deterministic']['reference_evidence_recall'] = None
        right['cases'][1]['deterministic']['reference_evidence_recall'] = None
        # Coverage counts and per-case cohorts must both be checked by comparisons.
        left['cases'][2]['deterministic']['reference_evidence_recall'] = None
        left['cases'][3]['deterministic']['reference_evidence_recall'] = None
        self.assertFalse(compare(left,right)['deltas']['deterministic.reference_evidence_recall']['comparable'])


class ClientTests(unittest.TestCase):
    def test_https_and_credential_free_base_urls(self):
        for value in ['http://remote.example', 'https://secret@example.test', 'https://example.test/?token=secret', 'file:///etc/passwd']:
            with self.subTest(value=value), self.assertRaises(EvaluationError): checked_url(value)
        self.assertEqual('http://localhost:58080', checked_url('http://localhost:58080/'))

    def test_api_error_never_repeats_provider_body_or_secret_code(self):
        error = ApiFailure(503, 'key=secret body'); self.assertNotIn('secret', str(error)); self.assertEqual('HTTP_ERROR', error.code)

    def test_mock_preflight_refuses_remote_provider_before_creating_collections(self):
        client=Mock(); client.request.return_value={'llmProvider':'openrouter','llmModel':'live','embeddingProvider':'openai','embeddingModel':'live','developmentMode':False}
        with self.assertRaises(EvaluationError): prepare(client,DATASET,DATASET_PATH,'unused.json',target='mock')
        self.assertEqual(1,client.request.call_count); client.upload.assert_not_called()

    def test_collect_rejects_nonfinite_pacing_without_any_requests(self):
        client=Mock()
        with self.assertRaises(EvaluationError): collect(client,DATASET,{},'mock','unused.json',pace=float('nan'))
        client.request.assert_not_called()

    def test_manifest_owner_mismatch_prevents_deletion_or_collection_access(self):
        snapshot=fixture_snapshot(); client=Mock(); client.request.return_value={'id':str(uuid4())}
        manifest=snapshot|{'managed':True}
        with self.assertRaisesRegex(EvaluationError,'different user'): verify_manifest(client,DATASET,manifest)
        self.assertEqual(1,client.request.call_count)


if __name__ == '__main__': unittest.main()
