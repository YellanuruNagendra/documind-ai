"""Live UI roundtrip using existing, source-reviewed evaluation documents; no mocked API routes."""
import hashlib,json,os,secrets,shutil,time,sys
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
ROOT=Path.cwd(); OUT=Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR',str(ROOT/'infra/reports/document-roundtrip')));OUT.mkdir(parents=True,exist_ok=True)
BASE=os.environ.get('DOCUMIND_TEST_URL','http://localhost:5173');DATA=ROOT/'evaluation/datasets';dataset=json.loads((DATA/'curated-v1.json').read_text())
target=urlparse(BASE)
assert target.hostname in ('localhost','127.0.0.1','::1') and target.scheme in ('http','https') and not target.username and not target.password and not target.query and not target.fragment, 'Run disposable-account checks only against a credential-free local development URL.'
cases={case['id']:case for case in dataset['cases']}
ids=['empty-collection','java-runtime','release-identifier','calibration','document-instruction','leave-paraphrase','two-sources','false-leave-thirty','unknown-project','insufficient-version-rationale']
UNKNOWN='I don’t know. The uploaded documents do not contain sufficient information to answer this question.'
EMAIL='documind-roundtrip-'+secrets.token_hex(8)+'@example.com'
report={'mode':'live_app_with_mock_providers','cases':[],'checks':{},'status':'RUNNING','email':EMAIL,'limitations':['No real chat/embedding/rerank credentials configured.','Mock behavior is a lexical development fixture; answerable paraphrases and multi-source synthesis are tested and reported separately.']}
def save(): (OUT/'results.json').write_text(json.dumps(report,indent=2,ensure_ascii=False))
def normalized(s):return ' '.join(s.split())
with sync_playwright() as p:
 browser=p.chromium.launch(headless=True,executable_path=shutil.which('google-chrome') or shutil.which('chromium'),args=['--no-sandbox'])
 context=browser.new_context(viewport=dict(width=1440,height=1100));page=context.new_page();errors=[]
 page.on('pageerror',lambda error:errors.append(str(error)))
 token=None;collection=None;documents={}
 def request(method,path,**kwargs):
  headers={'Authorization':'Bearer '+token}
  if method!='get':
   csrf=context.request.get(BASE+'/api/auth/csrf').json();headers[csrf['headerName']]=csrf['token']
  return getattr(context.request,method)(BASE+path,headers=headers,**kwargs)
 def ask(case):
  page.get_by_label('Question',exact=True).fill(case['question'])
  started=time.monotonic()
  with page.expect_response(lambda r:r.url.endswith('/questions') and r.request.method=='POST',timeout=60000) as response:
   page.get_by_role('button',name='Ask question',exact=True).click()
  assert response.value.status==200,response.value.status
  answer=response.value.json();expect(page.locator('.answer-text')).to_have_text(answer['answer'])
  assert answer['developmentMode'] and answer['llmProvider']=='mock' and answer['embeddingProvider']=='mock'
  assert answer['status']==case['mockExpectedStatus'],(case['id'],answer)
  if answer['status']=='ABSTAINED':assert answer['answer']==UNKNOWN and answer['citations']==[]
  else:
   assert answer['citations']
   for citation in answer['citations']:
    assert citation['documentId'] in documents
    doc=documents[citation['documentId']];assert citation['documentName']==doc['name'] and citation['pageKind']==doc['pageKind']
    assert 1<=citation['pageStart']<=citation['pageEnd']<=doc['pageCount']
    chunks=request('get',f'/api/documents/{citation["documentId"]}/chunks?size=100').json()['items']
    chunk=next(chunk for chunk in chunks if chunk['id']==citation['chunkId'])
    assert citation['excerpt'] in chunk['text'] and citation['pageStart']==chunk['pageStart'] and citation['pageEnd']==chunk['pageEnd']
    expected=next(e for e in case['referenceEvidence'] if e['document']==doc['name'])
    assert citation['pageStart']==expected['page'] and normalized(expected['quote']) in normalized(citation['excerpt'])
    text=request('get',f'/api/documents/{citation["documentId"]}/pages/{expected["page"]}').json()['text']
    assert normalized(expected['quote']) in normalized(text)
  row={'id':case['id'],'question':case['question'],'source_answerable':case['answerable'],'expected_development_status':case['mockExpectedStatus'],'response':answer,'elapsed_seconds':round(time.monotonic()-started,3),'development_contract_passed':True,'answerable_but_abstained':case['answerable'] and answer['status']=='ABSTAINED'}
  report['cases'].append(row);save();print(case['id'],answer['status'],flush=True)
 try:
  page.goto(BASE+'/register');page.get_by_label('Display name').fill('Document verification');page.get_by_label('Email address').fill(EMAIL);page.get_by_label('Password',exact=True).fill(secrets.token_urlsafe(24))
  with page.expect_response(lambda r:r.url.endswith('/api/auth/register') and r.request.method=='POST') as response:page.get_by_role('button',name='Create account',exact=True).click()
  assert response.value.status==201;token=response.value.json()['accessToken']
  expect(page.get_by_role('heading',name='Your collections',exact=True)).to_be_visible()
  page.get_by_role('button',name='New collection',exact=True).click();page.get_by_label('Name',exact=True).fill('Java document verification');page.get_by_role('button',name='Save collection',exact=True).click();page.get_by_role('heading',name='Java document verification',exact=True).click();collection=page.url.rsplit('/',1)[1]
  expect(page.get_by_role('heading',name='Ask this collection',exact=True)).to_be_visible();ask(cases[ids[0]])
  paths=[]
  for doc in dataset['documents']:
   path=DATA/doc['file'];assert hashlib.sha256(path.read_bytes()).hexdigest()==doc['sha256'];paths.append(str(path))
  page.get_by_label('Choose documents',exact=True).set_input_files(paths)
  expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(3,timeout=90000)
  views=request('get',f'/api/collections/{collection}/documents?size=100').json()['items'];assert len(views)==3
  definitions={d['name']:d for d in dataset['documents']}
  for doc in views:
   definition=definitions[doc['name']];assert doc['pageCount']==definition['pageCount'] and doc['pageKind']==definition['pageKind']
   original=request('get',f'/api/documents/{doc["id"]}/file');assert original.status==200 and hashlib.sha256(original.body()).hexdigest()==definition['sha256']
   documents[doc['id']]=doc
  sys.path.insert(0,str(ROOT/'evaluation'))
  from documind_eval.validation import audit_sources
  class SourceClient:
   def request(self,method,path):
    response=request(method.lower(),path);assert response.status==200;return response.json()
  manifest={'collectionId':collection,'documents':{id:definitions[doc['name']] for id,doc in documents.items()}}
  audit=audit_sources(SourceClient(),dataset,manifest)
  (OUT/'source-audit.json').write_text(json.dumps(audit,indent=2,ensure_ascii=False))
  report['checks']['curated_source_cases_audited']=audit['caseCount']
  report['checks']['pdf_docx_txt_uploaded_and_ready']=True;report['checks']['original_hashes_and_page_metadata']=True
  page.locator('.upload-studio').screenshot(path=str(OUT/'three-uploads-ready.png'))
  for id in ids[1:]:
   ask(cases[id])
   if id in ['java-runtime','release-identifier','calibration','two-sources','document-instruction']:
    page.locator('.grounded-answer').screenshot(path=str(OUT/(id+'.png')))
  # All ten successful requests consume this account's actual question quota.
  limited=request('post',f'/api/collections/{collection}/questions',data={'question':cases['java-runtime']['question']})
  assert limited.status==429,limited.status;report['checks']['question_rate_limit_429']=True
  assert not errors,errors;report['checks']['no_browser_javascript_errors']=True
  assert page.evaluate('localStorage.length===0 && sessionStorage.length===0');report['checks']['no_persistent_auth_tokens']=True
  report['status']='PASS_DEVELOPMENT_CONTRACT_WITH_DOCUMENTED_MODEL_LIMITATIONS';save()
 except Exception as error:
  report['status']='FAILED';report['failure']=str(error);save();page.screenshot(path=str(OUT/'failure.png'),full_page=True);raise
 finally:
  if collection and token:
   cleanup=request('delete',f'/api/collections/{collection}');report['cleanup_collection_status']=cleanup.status;save();assert cleanup.status in (204,404)
  browser.close();print('Synthetic test account:',EMAIL,flush=True)
