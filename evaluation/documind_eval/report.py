"""Replayable JSON/CSV/Markdown reports with explicit metric coverage and run provenance."""
from __future__ import annotations
import asyncio
import csv
import html
import importlib.metadata
import io
import json
import os
from collections import Counter
from pathlib import Path
from datetime import datetime,timezone
from .core import EvaluationError,METRICS,digest,deterministic,trace_errors,validate_target,uuid,write_json

DETERMINISTIC=('reference_evidence_recall','reference_context_precision','reference_context_mrr','exact_unknown_abstention','answered_known_case','mock_expected_status_match','forbidden_answer_text_absent')

def validate_snapshot(dataset,snapshot,mode):
    if snapshot.get('schemaVersion')!=1 or snapshot.get('target')!=mode or snapshot.get('datasetSha256')!=digest(dataset):raise EvaluationError('Snapshot target/dataset does not match this report; mock and real runs cannot be relabeled.')
    for key in ('ownerId','collectionId','emptyCollectionId'):
        if not uuid(snapshot.get(key)):raise EvaluationError('Missing canonical snapshot ownership/scope.')
    if snapshot['collectionId']==snapshot['emptyCollectionId']:raise EvaluationError('Corpus and empty collection must differ.')
    docs=snapshot.get('documents')
    if not isinstance(docs,dict) or len(docs)!=len(dataset['documents']):raise EvaluationError('Snapshot document manifest is incomplete.')
    expected={doc['name']:doc for doc in dataset['documents']}
    for id,doc in docs.items():
        if not uuid(id) or not isinstance(doc,dict) or doc.get('name') not in expected or doc!=expected[doc['name']]:raise EvaluationError('Snapshot fixture identity/checksum differs from the dataset.')
    if {doc['name'] for doc in docs.values()}!=set(expected):raise EvaluationError('Snapshot corpus differs from curated fixtures.')
    known={case['id']:case for case in dataset['cases']};seen=set()
    if not isinstance(snapshot.get('cases'),list):raise EvaluationError('Snapshot has no case observations.')
    for row in snapshot['cases']:
        if not isinstance(row,dict) or row.get('id') not in known or row['id'] in seen or row.get('question')!=known[row['id']]['question']:raise EvaluationError('Unknown/duplicate/altered snapshot case.')
        seen.add(row['id']);collection=snapshot['collectionId'] if known[row['id']]['scope']=='corpus' else snapshot['emptyCollectionId']
        if row.get('collectionId')!=collection:raise EvaluationError('Case collection scope does not match its manifest.')
        if row.get('trace') is not None:
            validate_target(row['trace'],mode)
    return known

def versions():
    values={}
    for name in ['ragas','openai','instructor','numpy','reportlab']:
        try:values[name]=importlib.metadata.version(name)
        except importlib.metadata.PackageNotFoundError:values[name]=None
    return values

def summarize(values,eligible=None):
    scored=[float(value) for value in values if value is not None]
    return {'mean':sum(scored)/len(scored) if scored else None,'scored':len(scored),'eligible':len(values) if eligible is None else eligible}

async def make_report(dataset,snapshot,mode,scorer=None):
    validate_snapshot(dataset,snapshot,mode)
    if mode=='mock' and scorer is not None:raise EvaluationError('Mock checks cannot invoke or report a Ragas judge.')
    if mode=='real' and (scorer is None or scorer.provenance.get('kind')!='configured_judge'):raise EvaluationError('Real scoring requires the explicitly configured judge; fixture scores cannot be published as real results.')
    by_id={row['id']:row for row in snapshot['cases']};cases=[]
    for case in dataset['cases']:
        row=by_id.get(case['id']);trace=row.get('trace') if row else None;errors=[]
        if trace is None:errors=['application_error' if row and row.get('error') else 'missing_observation']
        else:
            errors=trace_errors(trace,snapshot['ownerId'],row['collectionId'],snapshot['documents'])
            if trace.get('configuration')!=snapshot.get('configuration'):errors.append('pipeline_configuration_drift')
            if case['scope']=='empty' and trace.get('contexts'):errors.append('nonempty_empty_collection')
        checks=deterministic(case,trace) if trace is not None and not errors else {name:None for name in DETERMINISTIC}
        if mode=='real':checks['mock_expected_status_match']=None
        metrics={name:{'value':None,'status':'NOT_RUN','reason':'mock_checks_no_semantic_judge' if mode=='mock' else 'invalid_or_missing_observation'} for name in METRICS}
        if mode=='real' and trace is not None and not errors:metrics=await scorer.score_case(case,trace)
        cases.append({'id':case['id'],'question':case['question'],'answerable':case['answerable'],'tags':case['tags'],
                      'category':case['category'],'expectedAnswer':case['expectedAnswer'],'expectedSources':case['referenceEvidence'],
                      'review':case['review'],'requiresMultipleChunks':case['requiresMultipleChunks'],
                      'observedStatus':trace['answer']['status'] if trace and not errors else None,
                      'response':trace['answer']['answer'] if trace and not errors else None,
                      'contractErrors':sorted(set(errors)),'deterministic':checks,'ragas':metrics})
    deterministic_metrics={}
    for name in DETERMINISTIC:
        eligible=[case for case in cases if (name.startswith('reference_') or name=='answered_known_case') and case['answerable']
                  or name=='exact_unknown_abstention' and not case['answerable']
                  or name=='mock_expected_status_match' and mode=='mock'
                  or name=='forbidden_answer_text_absent']
        deterministic_metrics[name]=summarize([case['deterministic'][name] for case in eligible],len(eligible))
    semantic={}
    for name in METRICS:
        eligible=sum(case['answerable'] if name.startswith('context_') else case['observedStatus']=='ANSWERED' for case in cases)
        semantic[name]=summarize([case['ragas'][name]['value'] for case in cases],eligible)
        semantic[name]['errors']=sum(case['ragas'][name]['status']=='ERROR' for case in cases)
        semantic[name]['status']='NOT_RUN' if mode=='mock' else 'PARTIAL' if semantic[name]['errors'] or semantic[name]['scored']<eligible else 'COMPLETE'
    contract_errors=sum(bool(case['contractErrors']) for case in cases)
    checks_failed=any(case['deterministic']['exact_unknown_abstention'] is False or case['deterministic']['forbidden_answer_text_absent'] is False
                      or (mode=='mock' and case['deterministic']['mock_expected_status_match'] is False) for case in cases)
    incomplete=not snapshot.get('complete') or contract_errors or any(value['status']=='PARTIAL' for value in semantic.values())
    report={'schemaVersion':1,'mode':'mock_checks' if mode=='mock' else 'real_models','status':'CHECKS_FAILED' if checks_failed else 'PARTIAL' if incomplete else 'COMPLETE',
            'createdAt':datetime.now(timezone.utc).isoformat(),'dataset':{'id':dataset['id'],'version':dataset['version'],'sha256':digest(dataset),'caseCount':len(cases),
                'categories':dict(sorted(Counter(case['category'] for case in cases).items()))},
            'snapshotSha256':digest(snapshot),'pipeline':snapshot.get('pipeline'),'configuration':snapshot.get('configuration'),
            'judge':{'status':'NOT_REQUESTED','reason':'mock checks are not semantic evaluation'} if mode=='mock' else scorer.provenance,
            'counts':{'cases':len(cases),'observed':sum(case['observedStatus'] is not None for case in cases),'contractErrors':contract_errors,
                      'answerable':sum(case['answerable'] for case in cases),'unanswerable':sum(not case['answerable'] for case in cases),
                      'answered':sum(case['observedStatus']=='ANSWERED' for case in cases),'abstained':sum(case['observedStatus']=='ABSTAINED' for case in cases)},
            'deterministic':deterministic_metrics,'ragas':semantic,'cases':cases,'dependencies':versions(),
            'limitations':['Generation-input context evaluation, not raw vector/BM25 candidate recall.','Deterministic evidence matches are lexical reference checks, not semantic correctness.',
                           'Ragas means include only scored cases; inspect eligible/scored/errors and answer coverage.','Abstentions are not assigned perfect faithfulness or answer relevance.',
                           'Model judges can be wrong and remain nondeterministic even at temperature zero.']}
    if mode=='mock':report['limitations']+=['Mock generation/embeddings are fixtures; no real-model semantic quality or Ragas score is claimed.']
    return report

def escaped(value):return html.escape(str(value)).replace('|','\\|').replace('\n',' ')
def display(value):return 'not scored' if value is None else f'{value:.6f}'
def markdown(report):
    lines=[f'# DocuMind evaluation: {report["mode"]}',f'\nStatus: **{report["status"]}**. Dataset: {escaped(report["dataset"]["id"])} {escaped(report["dataset"]["version"])}.',
           f'\nDataset SHA-256: `{report["dataset"]["sha256"]}`\n\nSnapshot SHA-256: `{report["snapshotSha256"]}`',
           '\nMock checks and Ragas semantic metrics are separate. Missing scores are not zero or success.',
           '\n| Metric | Mean | Scored | Eligible | Errors |\n| --- | ---: | ---: | ---: | ---: |']
    for group in ('deterministic','ragas'):
        for name,metric in report[group].items():lines.append(f'| {group}.{name} | {display(metric["mean"])} | {metric["scored"]} | {metric["eligible"]} | {metric.get("errors",0)} |')
    lines+=['\n| Case | Category | Expected answerable | Observed status | Evidence recall | Contract errors |\n| --- | --- | --- | --- | ---: | --- |']
    for case in report['cases']:lines.append(f'| {escaped(case["id"])} | {escaped(case["category"])} | {case["answerable"]} | {escaped(case["observedStatus"])} | {display(case["deterministic"]["reference_evidence_recall"])} | {escaped(", ".join(case["contractErrors"]))} |')
    lines+=['\n## Limits']+['\n- '+escaped(value) for value in report['limitations']]
    return '\n'.join(lines)+'\n'

def write_report(directory,report):
    directory=Path(directory);directory.mkdir(parents=True,exist_ok=True);os.chmod(directory,0o700)
    write_json(directory/'report.json',report)
    rows=io.StringIO();writer=csv.writer(rows);writer.writerow(['case_id','category','answerable','expected_answer','expected_sources','observed_status','contract_errors',*DETERMINISTIC,*METRICS])
    def cell(value):
        value='' if value is None else str(value)
        return "'"+value if value.startswith(('=','+','-','@','\t','\r')) else value
    for case in report['cases']:writer.writerow([cell(case['id']),cell(case['category']),case['answerable'],cell(case['expectedAnswer']),cell(json.dumps(case['expectedSources'],ensure_ascii=False)),case['observedStatus'],','.join(case['contractErrors']),
                                               *[cell(case['deterministic'][key]) for key in DETERMINISTIC],*[cell(case['ragas'][key]['value']) for key in METRICS]])
    for name,text in [('report.md',markdown(report)),('cases.csv',rows.getvalue())]:
        file=directory/name;fd=os.open(file,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
        with os.fdopen(fd,'w',encoding='utf-8',newline='') as stream:stream.write(text)
        os.chmod(file,0o600)

async def score(dataset,snapshot,mode,output):
    validate_snapshot(dataset,snapshot,mode) # Refuse mode relabeling before importing a judge or reading judge credentials.
    scorer=None
    try:
        if mode=='real':
            from .ragas_adapter import JudgeSettings,RagasScorer
            scorer=RagasScorer.from_settings(JudgeSettings.from_environment())
        report=await make_report(dataset,snapshot,mode,scorer);write_report(output,report);return report
    finally:
        if scorer:await scorer.close()

def compare(left,right):
    if left.get('schemaVersion')!=1 or right.get('schemaVersion')!=1 or left['mode']!=right['mode'] or left['dataset']['sha256']!=right['dataset']['sha256']:raise EvaluationError('Only reports with the same dataset and mock/real mode can be compared.')
    if left['judge']!=right['judge']:raise EvaluationError('Judge settings differ; semantic deltas would not be comparable.')
    deltas={}
    for group in ('deterministic','ragas'):
        for name,a in left[group].items():
            b=right[group][name];comparable=a['mean'] is not None and b['mean'] is not None and a['scored']==b['scored'] and a['eligible']==b['eligible'] and a.get('errors',0)==b.get('errors',0)==0
            def cohort(report):
                return {case['id'] for case in report['cases'] if (case[group][name] is not None if group=='deterministic' else case[group][name]['status']=='SCORED')}
            comparable=comparable and cohort(left)==cohort(right)
            deltas[f'{group}.{name}']={'delta':b['mean']-a['mean'] if comparable else None,'comparable':comparable,'leftScored':a['scored'],'rightScored':b['scored']}
    return {'schemaVersion':1,'mode':left['mode'],'datasetSha256':left['dataset']['sha256'],'leftSnapshot':left['snapshotSha256'],'rightSnapshot':right['snapshotSha256'],'deltas':deltas}
