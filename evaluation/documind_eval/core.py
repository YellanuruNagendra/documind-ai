"""Strict dataset/snapshot validation and deterministic checks (not semantic judges)."""
from __future__ import annotations
import hashlib
import json
import math
import os
import re
import tempfile
from pathlib import Path
from uuid import UUID

ABSTENTION='I don’t know. The uploaded documents do not contain sufficient information to answer this question.'
METRICS=('faithfulness','context_precision','context_recall','answer_relevancy')

class EvaluationError(Exception):
    """A public, credential-free CLI error."""

def canonical(value):return json.dumps(value,sort_keys=True,separators=(',',':'),ensure_ascii=False,allow_nan=False)
def digest(value):return hashlib.sha256(canonical(value).encode()).hexdigest()
def normalized(text):return ' '.join(text.split()).casefold()
def uuid(value):
    try:return str(UUID(value))==value
    except (ValueError,TypeError,AttributeError):return False

def read_json(path):
    def pairs(items):
        result={}
        for key,value in items:
            if key in result:raise EvaluationError('Duplicate JSON field.')
            result[key]=value
        return result
    try:
        if Path(path).stat().st_size>32*1024*1024:raise EvaluationError('Input JSON exceeds 32 MiB.')
        return json.loads(Path(path).read_text(encoding='utf-8'),object_pairs_hook=pairs,parse_constant=lambda value:(_ for _ in ()).throw(EvaluationError('Nonfinite JSON number.')))
    except (OSError,UnicodeError,json.JSONDecodeError) as error:raise EvaluationError('Unable to read valid UTF-8 JSON input.') from error

def write_json(path,value):
    path=Path(path);path.parent.mkdir(parents=True,exist_ok=True)
    fd,name=tempfile.mkstemp(prefix=path.name+'.',suffix='.tmp',dir=path.parent)
    temporary=Path(name)
    try:
        with os.fdopen(fd,'w',encoding='utf-8') as stream:stream.write(json.dumps(value,indent=2,ensure_ascii=False,allow_nan=False)+'\n')
        os.chmod(temporary,0o600);temporary.replace(path)
    finally:
        if temporary.exists():temporary.unlink()

def load_dataset(path):
    path=Path(path).resolve();data=read_json(path)
    def fields(value,required,optional=()):
        if not isinstance(value,dict) or not set(required)<=value.keys() or value.keys()-set(required)-set(optional):raise EvaluationError('Dataset schema has missing/unknown fields.')
    fields(data,('schemaVersion','id','version','description','documents','cases'))
    if not isinstance(data,dict) or data.get('schemaVersion')!=2 or not isinstance(data.get('id'),str) or not isinstance(data.get('version'),str):raise EvaluationError('Unsupported dataset schema.')
    documents=data.get('documents');cases=data.get('cases')
    if not isinstance(documents,list) or not documents or len(documents)>10 or not isinstance(cases,list) or not 50<=len(cases)<=200:raise EvaluationError('Dataset needs bounded documents and 50–200 curated cases.')
    names={}
    for doc in documents:
        fields(doc,('name','file','mime','pageKind','pageCount','sha256'))
        if not isinstance(doc,dict) or not isinstance(doc.get('name'),str) or not isinstance(doc.get('file'),str):raise EvaluationError('Invalid document definition.')
        file=(path.parent/doc['file']).resolve()
        if not file.is_relative_to(path.parent) or not file.is_file() or doc['name']!=file.name or doc['name'] in names:raise EvaluationError('Document path/name is invalid or duplicated.')
        if doc.get('pageKind') not in ('ORIGINAL_PDF','TEXT_PREVIEW') or type(doc.get('pageCount')) is not int or doc['pageCount']<1:raise EvaluationError('Invalid reference page metadata.')
        expected={'pdf':'application/pdf','docx':'application/vnd.openxmlformats-officedocument.wordprocessingml.document','txt':'text/plain'}.get(file.suffix[1:])
        if expected is None or doc.get('mime')!=expected or not 0<file.stat().st_size<=10*1024*1024:raise EvaluationError('Unsupported fixture format/size.')
        if hashlib.sha256(file.read_bytes()).hexdigest()!=doc.get('sha256'):raise EvaluationError('Corpus checksum mismatch. Rebuild/update the dataset intentionally.')
        names[doc['name']]=doc
    ids=set();questions=set()
    for case in cases:
        fields(case,('id','question','answerable','reference','scope','tags','mockExpectedStatus','referenceEvidence','reviewEvidence','expectedAnswer','requiresMultipleChunks','category','review'),('forbiddenAnswerText',))
        if not isinstance(case,dict) or not isinstance(case.get('id'),str) or not re.fullmatch('[a-z0-9-]+',case['id']) or case['id'] in ids:raise EvaluationError('Invalid/duplicate case ID.')
        ids.add(case['id']);question=case.get('question')
        if not isinstance(case.get('tags'),list) or not case['tags'] or not all(isinstance(tag,str) and tag for tag in case['tags']) or not isinstance(case.get('forbiddenAnswerText',[]),list) or not all(isinstance(term,str) and term for term in case.get('forbiddenAnswerText',[])):raise EvaluationError('Case tags/forbidden text must be strings.')
        if not isinstance(question,str) or not question.strip() or len(question)>2000 or any((ord(c)<32 and c not in '\n\t') or 0xD800<=ord(c)<=0xDFFF for c in question):raise EvaluationError('Invalid case question.')
        question_key=(case.get('scope'),normalized(question))
        if question_key in questions:raise EvaluationError('Duplicate question in the same scope.')
        questions.add(question_key)
        if type(case.get('answerable')) is not bool or case.get('scope') not in ('corpus','empty') or case.get('mockExpectedStatus') not in ('ANSWERED','ABSTAINED'):raise EvaluationError('Case answerability/scope/mock expectation must be explicit.')
        evidence=case.get('referenceEvidence');reference=case.get('reference')
        if not isinstance(reference,str) or not isinstance(evidence,list) or case['answerable']!=bool(reference.strip() and evidence):raise EvaluationError('Answerable cases need human references/evidence; unknown cases need neither.')
        if not case['answerable'] and (reference or evidence):raise EvaluationError('Unanswerable cases cannot have invented reference evidence.')
        if case['scope']=='empty' and case['answerable']:raise EvaluationError('An empty corpus cannot have an answerable reference.')
        category=case.get('category');review=case.get('review');review_evidence=case.get('reviewEvidence')
        fields(review,('scope','rationale'))
        if category not in ('direct','paraphrase','multi_chunk','false_premise','insufficient','absent','empty') or type(case.get('requiresMultipleChunks')) is not bool:raise EvaluationError('Missing case category/multi-chunk requirement.')
        if (category in ('direct','paraphrase','multi_chunk','false_premise'))!=case['answerable'] or (category=='empty')!=(case['scope']=='empty'):raise EvaluationError('Case category contradicts answerability/scope.')
        if case.get('expectedAnswer')!=(reference if case['answerable'] else ABSTENTION):raise EvaluationError('Expected answer must match the human reference or exact abstention.')
        if not isinstance(review,dict) or review.get('scope')!=('EMPTY_SCOPE' if case['scope']=='empty' else 'ALL_CORPUS') or not isinstance(review.get('rationale'),str) or not 20<=len(review['rationale'])<=2000:raise EvaluationError('Every case needs a scoped source-review rationale.')
        if not isinstance(review_evidence,list) or (category=='insufficient' and not review_evidence):raise EvaluationError('Partial-support cases need separate review evidence, not fabricated answer contexts.')
        if case['requiresMultipleChunks']!=(category=='multi_chunk') or (case['requiresMultipleChunks'] and len({(item.get('document'),item.get('page')) for item in evidence if isinstance(item,dict)})<2):raise EvaluationError('Multi-chunk cases need distinct source/page references.')
        for item in evidence+review_evidence:
            fields(item,('document','page','quote'))
            if not isinstance(item,dict) or item.get('document') not in names or type(item.get('page')) is not int or not 1<=item['page']<=names[item['document']]['pageCount'] or not isinstance(item.get('quote'),str) or not item['quote'].strip():raise EvaluationError('Invalid reference evidence/page.')
    return data,path

def trace_errors(trace,owner,collection,documents):
    """Check all captured contexts and citations against uploaded fixture identities and disclosed text."""
    errors=[]
    if not isinstance(trace,dict) or trace.get('schemaVersion')!=1 or trace.get('contextStage')!='GENERATION_INPUT':return ['invalid_trace_schema']
    answer=trace.get('answer');contexts=trace.get('contexts');configuration=trace.get('configuration')
    if not isinstance(answer,dict) or not isinstance(contexts,list) or len(contexts)>10 or not isinstance(configuration,dict):return ['invalid_trace_fields']
    if answer.get('collectionId')!=collection:errors.append('wrong_collection')
    if type(trace.get('generationInvoked')) is not bool or trace['generationInvoked']!=bool(contexts):errors.append('generation_context_mismatch')
    ids={};chunks=set()
    for source in contexts:
        if not isinstance(source,dict):errors.append('invalid_context');continue
        if not all(isinstance(source.get(field),str) for field in ('sourceId','documentId','chunkId')):errors.append('invalid_context_identity');continue
        source_id=source.get('sourceId');doc=documents.get(source.get('documentId'))
        if not isinstance(source_id,str) or not re.fullmatch('S[1-9][0-9]*',source_id) or source_id in ids:errors.append('invalid_source_id')
        ids[source_id]=source
        if not uuid(source.get('chunkId')) or source['chunkId'] in chunks:errors.append('invalid_chunk_id')
        chunks.add(source.get('chunkId'))
        if source.get('ownerId')!=owner or source.get('collectionId')!=collection:errors.append('foreign_context')
        if doc is None or source.get('documentName')!=doc['name'] or source.get('documentChecksum')!=doc['sha256']:errors.append('unexpected_document')
        if not isinstance(source.get('text'),str) or not source['text'].strip() or len(source['text'])>4000:errors.append('invalid_context_text')
        first,last=source.get('pageStart'),source.get('pageEnd')
        if type(first) is not int or type(last) is not int or first<1 or last<first or (doc and (last>doc['pageCount'] or source.get('pageKind')!=doc['pageKind'])):errors.append('invalid_context_pages')
        for field in ['similarity','bm25Score','fusionScore','rerankScore']:
            value=source.get(field)
            if (field=='similarity' or value is not None) and (type(value) not in (int,float) or not math.isfinite(value)):errors.append('invalid_retrieval_score')
    citations=answer.get('citations');status=answer.get('status');text=answer.get('answer')
    if status not in ('ANSWERED','ABSTAINED') or not isinstance(text,str) or not isinstance(citations,list):return errors+['invalid_answer_shape']
    if status=='ABSTAINED' and (text!=ABSTENTION or citations):errors.append('invalid_abstention')
    if status=='ANSWERED' and (not citations or not contexts or not text.strip()):errors.append('uncited_answer')
    for index,citation in enumerate(citations,1):
        if not isinstance(citation,dict):errors.append('invalid_citation');continue
        if not isinstance(citation.get('sourceId'),str):errors.append('invalid_citation_source');continue
        source=ids.get(citation.get('sourceId'));excerpt=citation.get('excerpt')
        if source is None:errors.append('fabricated_citation');continue
        if citation.get('number')!=index:errors.append('invalid_citation_number')
        for field in ['documentId','documentName','chunkId','pageStart','pageEnd','pageKind']:
            if citation.get(field)!=source.get(field):errors.append('citation_metadata_mismatch')
        if not isinstance(excerpt,str) or not excerpt.strip() or len(excerpt)>800 or not isinstance(source.get('text'),str) or excerpt not in source['text']:errors.append('altered_citation_excerpt')
        if f'[{index}]' not in text:errors.append('missing_answer_marker')
    return sorted(set(errors))

def deterministic(case,trace):
    answer=trace['answer'];sources=trace['contexts'];evidence=case['referenceEvidence']
    def matches(source,item):return source['documentName']==item['document'] and source['pageStart']<=item['page']<=source['pageEnd'] and normalized(item['quote']) in normalized(source['text'])
    relevant=[any(matches(source,item) for item in evidence) for source in sources]
    matched=sum(any(matches(source,item) for source in sources) for item in evidence)
    return {
        'reference_evidence_recall':matched/len(evidence) if evidence else None,
        'reference_context_precision':sum(relevant)/len(relevant) if evidence and relevant else 0.0 if evidence else None,
        'reference_context_mrr':next((1/(i+1) for i,value in enumerate(relevant) if value),0.0) if evidence else None,
        'exact_unknown_abstention':answer['status']=='ABSTAINED' and answer['answer']==ABSTENTION and not answer['citations'] if not case['answerable'] else None,
        'answered_known_case':answer['status']=='ANSWERED' if case['answerable'] else None,
        'mock_expected_status_match':answer['status']==case['mockExpectedStatus'],
        'forbidden_answer_text_absent':not any(term.casefold() in (answer['answer']+' '.join(c['excerpt'] for c in answer['citations'])).casefold() for term in case.get('forbiddenAnswerText',[])),
    }

def validate_target(trace,target):
    answer=trace.get('answer')
    if not isinstance(answer,dict):raise EvaluationError('Missing backend model metadata.')
    mock=answer.get('developmentMode')
    if type(mock) is not bool or not all(isinstance(answer.get(field),str) and answer[field] for field in ('llmProvider','llmModel','embeddingProvider','embeddingModel')):raise EvaluationError('Missing explicit backend model identity/mode metadata.')
    any_mock=mock or answer['llmProvider']=='mock' or answer['embeddingProvider']=='mock'
    if target=='real' and any_mock:raise EvaluationError('Real target refused: backend reports mock/development generation or embeddings.')
    if target=='mock' and not (answer['llmProvider']=='mock' and answer['embeddingProvider']=='mock' and mock):raise EvaluationError('Mock checks require mock generation and mock embeddings; refuse implicit remote-provider use.')
