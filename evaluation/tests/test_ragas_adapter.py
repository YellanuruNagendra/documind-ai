"""Run the installed native Ragas metrics against deterministic loopback protocol fixtures.
These scores prove API wiring only and are never emitted as real-model reports.
"""
import asyncio
import copy
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
import unittest
from unittest.mock import patch
from types import SimpleNamespace
from test_evaluation import DATASET, fixture_snapshot
from documind_eval.core import EvaluationError, METRICS
from documind_eval.ragas_adapter import JudgeSettings, RagasScorer, JUDGE_SYSTEM
from documind_eval.report import make_report


class MetricFixture:
    def __init__(self, value=None, error=None): self.value=value; self.error=error; self.calls=[]
    async def ascore(self, **kwargs):
        self.calls.append(kwargs)
        if self.error: raise self.error
        return SimpleNamespace(value=self.value)


class AdapterTests(unittest.IsolatedAsyncioTestCase):
    def case_trace(self): return DATASET['cases'][0], fixture_snapshot()['cases'][0]['trace']

    async def test_explicit_independent_judge_and_embedding_settings_required(self):
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(EvaluationError): JudgeSettings.from_environment()
        env={'DOCUMIND_EVAL_JUDGE_MODEL':'judge-fixture','DOCUMIND_EVAL_JUDGE_API_KEY':'test-judge-secret',
             'DOCUMIND_EVAL_JUDGE_BASE_URL':'http://localhost:1234/v1','DOCUMIND_EVAL_EMBEDDING_MODEL':'embedding-fixture',
             'DOCUMIND_EVAL_EMBEDDING_API_KEY':'test-embedding-secret','DOCUMIND_EVAL_EMBEDDING_BASE_URL':'http://localhost:4321/v1'}
        with patch.dict(os.environ, env, clear=True):
            settings=JudgeSettings.from_environment(); public=json.dumps(settings.public())
            self.assertNotIn('secret', public); self.assertNotIn('1234', public); self.assertNotIn('secret', repr(settings))
            os.environ['DOCUMIND_EVAL_METRIC_TIMEOUT']='NaN'
            with self.assertRaises(EvaluationError): JudgeSettings.from_environment()

    async def test_metrics_use_exact_context_reference_and_generated_response(self):
        metrics={name:MetricFixture(0.5) for name in METRICS}; scorer=RagasScorer(metrics,{},timeout=1)
        case,trace=self.case_trace(); result=await scorer.score_case(case,trace)
        self.assertTrue(all(value['value']==0.5 for value in result.values()))
        self.assertEqual([source['text'] for source in trace['contexts']],metrics['context_precision'].calls[0]['retrieved_contexts'])
        self.assertEqual(case['reference'],metrics['context_recall'].calls[0]['reference'])
        self.assertNotIn('[1]',metrics['faithfulness'].calls[0]['response'])
        self.assertNotIn('reference',metrics['answer_relevancy'].calls[0])

    async def test_abstention_and_unknown_are_not_given_perfect_semantic_scores(self):
        metrics={name:MetricFixture(1) for name in METRICS}; scorer=RagasScorer(metrics,{})
        snapshot=fixture_snapshot(); unknown=next(case for case in DATASET['cases'] if not case['answerable'])
        trace=next(row['trace'] for row in snapshot['cases'] if row['id']==unknown['id'])
        result=await scorer.score_case(unknown,trace)
        self.assertTrue(all(value['value'] is None and value['status']=='NOT_APPLICABLE' for value in result.values()))
        self.assertTrue(all(not metric.calls for metric in metrics.values()))

    async def test_provider_error_nonfinite_out_of_range_and_timeout_remain_null(self):
        metrics={'faithfulness':MetricFixture(error=RuntimeError('secret provider body')), 'context_precision':MetricFixture(float('nan')),
                 'context_recall':MetricFixture(2), 'answer_relevancy':MetricFixture(-0.5)}
        case,trace=self.case_trace(); result=await RagasScorer(metrics,{}).score_case(case,trace)
        for name in ['faithfulness','context_precision','context_recall']:
            self.assertIsNone(result[name]['value']); self.assertEqual('ERROR',result[name]['status'])
        self.assertNotIn('secret',json.dumps(result)); self.assertEqual(-0.5,result['answer_relevancy']['value'])
        async def slow(**kwargs): await asyncio.sleep(1)
        metrics['faithfulness'].ascore=slow
        result=await RagasScorer(metrics,{},timeout=0.001).score_case(case,trace)
        self.assertEqual('TimeoutError',result['faithfulness']['reason'])

    async def test_real_report_errors_keep_coverage_and_null_scores(self):
        # In-memory contract fixture only; never written to the measured examples directory.
        snapshot=fixture_snapshot(); snapshot['target']='real'
        for row in snapshot['cases']:
            row['trace']['answer'].update(llmProvider='openrouter',embeddingProvider='openai',developmentMode=False)
        metrics={name:MetricFixture(error=RuntimeError('private failure')) for name in METRICS}
        scorer=RagasScorer(metrics,{'kind':'configured_judge','model':'protocol-test-only'})
        report=await make_report(DATASET,snapshot,'real',scorer)
        self.assertEqual('PARTIAL',report['status'])
        self.assertEqual(40,report['ragas']['context_recall']['eligible'])
        self.assertEqual(40,report['ragas']['context_recall']['errors'])
        self.assertIsNone(report['ragas']['faithfulness']['mean'])
        self.assertEqual(0,report['deterministic']['mock_expected_status_match']['eligible'])
        self.assertNotIn('private failure',json.dumps(report))

    async def test_known_abstention_without_context_is_not_scored_as_zero_or_one(self):
        metrics={name:MetricFixture(1) for name in METRICS}; scorer=RagasScorer(metrics,{})
        case,trace=self.case_trace(); trace.update(contexts=[],generationInvoked=False)
        trace['answer'].update(status='ABSTAINED',answer='fixture abstention',citations=[])
        result=await scorer.score_case(case,trace)
        self.assertEqual('NOT_SCORED',result['context_recall']['status'])
        self.assertEqual('NOT_APPLICABLE',result['faithfulness']['status'])
        self.assertTrue(all(value['value'] is None for value in result.values()))
        self.assertTrue(all(not metric.calls for metric in metrics.values()))

    async def test_native_ragas_and_openai_wire_protocol_with_separate_clients(self):
        requests=[]
        class Handler(BaseHTTPRequestHandler):
            def log_message(self,*args): pass
            def do_POST(self):
                body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
                requests.append((self.path,self.headers.get('Authorization'),body))
                if self.path.endswith('/embeddings'):
                    inputs=body['input']; inputs=inputs if isinstance(inputs,list) else [inputs]
                    response={'object':'list','data':[{'object':'embedding','index':i,'embedding':[1.0,0.0]} for i,_ in enumerate(inputs)],'model':body['model'],'usage':{'prompt_tokens':1,'total_tokens':1}}
                else:
                    prompt=json.dumps(body['messages'])
                    if 'classifications' in prompt: value={'classifications':[{'statement':'Annual leave is twenty days.','reason':'Fixture only','attributed':1}]}
                    elif 'noncommittal' in prompt: value={'question':DATASET['cases'][0]['question'],'noncommittal':0}
                    elif 'verdict' in prompt and 'statements' in prompt: value={'statements':[{'statement':'Annual leave is twenty days.','reason':'Fixture only','verdict':1}]}
                    elif 'verdict' in prompt: value={'reason':'Fixture only','verdict':1}
                    else: value={'statements':['Annual leave is twenty days.']}
                    response={'id':'fixture','object':'chat.completion','created':0,'model':body['model'],'choices':[{'index':0,'finish_reason':'stop','message':{'role':'assistant','content':json.dumps(value)}}],'usage':{'prompt_tokens':1,'completion_tokens':1,'total_tokens':2}}
                payload=json.dumps(response).encode(); self.send_response(200); self.send_header('Content-Type','application/json'); self.send_header('Content-Length',str(len(payload))); self.end_headers(); self.wfile.write(payload)
        server=ThreadingHTTPServer(('127.0.0.1',0),Handler); worker=Thread(target=server.serve_forever,daemon=True); worker.start()
        base=f'http://127.0.0.1:{server.server_port}/v1'
        settings=JudgeSettings('judge-fixture','fixture-judge-key',base,'embedding-fixture','fixture-embedding-key',base,10)
        scorer=RagasScorer.from_settings(settings)
        try:
            case,trace=self.case_trace(); result=await scorer.score_case(case,trace)
            self.assertTrue(all(value['status']=='SCORED' for value in result.values()), result)
            self.assertTrue(all(abs(value['value']-1)<1e-8 for value in result.values()), result)
            chat=[row for row in requests if row[0].endswith('/chat/completions')]; embeddings=[row for row in requests if row[0].endswith('/embeddings')]
            self.assertGreaterEqual(len(chat),6); self.assertGreaterEqual(len(embeddings),2)
            self.assertTrue(all(row[1]=='Bearer fixture-judge-key' and row[2]['model']=='judge-fixture' for row in chat))
            self.assertTrue(all(row[1]=='Bearer fixture-embedding-key' and row[2]['model']=='embedding-fixture' for row in embeddings))
            for _,_,body in chat:
                self.assertEqual('system',body['messages'][0]['role']); self.assertIn(JUDGE_SYSTEM.strip(),body['messages'][0]['content'])
                self.assertEqual('user',body['messages'][-1]['role'])
        finally:
            await scorer.close(); server.shutdown(); server.server_close(); worker.join(timeout=2)


if __name__=='__main__':unittest.main()
