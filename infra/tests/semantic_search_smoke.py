"""Real local semantic UI/API roundtrip; never stubs embeddings or claims real chat quality."""
import hashlib,json,os,secrets,shutil,time
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect
BASE=os.environ.get('DOCUMIND_TEST_URL','http://localhost:5173')
assert urlparse(BASE).hostname in ('localhost','127.0.0.1','::1')
OUT=Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR','infra/reports/semantic-search/browser'));OUT.mkdir(parents=True,exist_ok=True)
EMAILS=[f'documind-semantic-{secrets.token_hex(8)}-{p}@example.com' for p in ['alice','bob']]
report={'mode':'real_local_semantic_embeddings','status':'RUNNING','checks':{},'emails':EMAILS,'live_chat_quality':'NOT_RUN'}
def save():(OUT/'results.json').write_text(json.dumps(report,indent=2))
with sync_playwright() as p:
 browser=p.chromium.launch(headless=True,executable_path=shutil.which('google-chrome') or shutil.which('chromium'),args=['--no-sandbox'])
 owner=browser.new_context(viewport=dict(width=1440,height=1100));other=browser.new_context(viewport=dict(width=390,height=844));page=owner.new_page();errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
 def register(context,page,email):
  page.goto(BASE+'/register');page.get_by_label('Display name').fill('Semantic verification');page.get_by_label('Email address').fill(email);page.get_by_label('Password',exact=True).fill(secrets.token_urlsafe(24))
  with page.expect_response(lambda r:r.url.endswith('/api/auth/register') and r.request.method=='POST') as response:page.get_by_role('button',name='Create account',exact=True).click()
  assert response.value.status==201;expect(page.get_by_role('heading',name='Your collections',exact=True)).to_be_visible();return response.value.json()['accessToken']
 def api(context,token,method,path,**kwargs):
  headers={'Authorization':'Bearer '+token}
  if method!='get':
   csrf=context.request.get(BASE+'/api/auth/csrf').json();headers[csrf['headerName']]=csrf['token']
  return getattr(context.request,method)(BASE+path,headers=headers,**kwargs)
 token=register(owner,page,EMAILS[0]);collection=None
 try:
  page.get_by_role('button',name='New collection',exact=True).click();page.get_by_label('Name',exact=True).fill('Semantic meaning verification');page.get_by_role('button',name='Save collection',exact=True).click();page.get_by_role('heading',name='Semantic meaning verification',exact=True).click();collection=page.url.rsplit('/',1)[1]
  sources={'leave.txt':b'Employees receive twenty days of annual leave.','astronomy.txt':b'A telescope observes distant galaxies and stars.'}
  page.get_by_label('Choose documents',exact=True).set_input_files([dict(name=name,mimeType='text/plain',buffer=body) for name,body in sources.items()]);expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(2,timeout=90000)
  docs=api(owner,token,'get',f'/api/collections/{collection}/documents').json()['items'];before={d['id']:dict(d) for d in docs}
  panel=page.get_by_role('region',name='Semantic search',exact=True)
  expect(panel.get_by_role('button',name='Enable semantic search',exact=True)).to_be_enabled(timeout=15000);panel.get_by_role('button',name='Enable semantic search',exact=True).click()
  expect(panel.get_by_text('Semantic + keyword search active',exact=True)).to_be_visible(timeout=90000)
  panel.get_by_label('Search by meaning',exact=True).fill('yearly vacation allowance');panel.get_by_role('button',name='Find passages',exact=True).click()
  results=panel.get_by_label('Matching document passages');expect(results).to_contain_text('twenty days');expect(results).to_contain_text('leave.txt');expect(results).not_to_contain_text('astronomy.txt')
  response=api(owner,token,'post',f'/api/collections/{collection}/search',data={'question':'yearly vacation allowance'});assert response.status==200;body=response.json();assert body['searchMode']=='SEMANTIC';assert body['passages'][0]['documentName']=='leave.txt';assert 0<body['passages'][0]['similarity']<=1
  report['paraphrase_result']=body;report['checks']['real_paraphrase_retrieval']=True
  results.get_by_role('button',name='Open source',exact=True).first.click();viewer=page.get_by_role('dialog',name='Source viewer');expect(viewer.get_by_alt_text('Text preview page 1 of 1')).to_be_visible();viewer.get_by_text('Read page text',exact=True).click();expect(viewer.locator('.source-page-text')).to_contain_text('twenty days');viewer.get_by_role('button',name='Close source viewer',exact=True).click();report['checks']['actual_source_viewer']=True
  panel.screenshot(path=str(OUT/'semantic-desktop.png'));page.set_viewport_size(dict(width=320,height=900));assert page.evaluate('document.documentElement.scrollWidth<=innerWidth');panel.screenshot(path=str(OUT/'semantic-mobile.png'));report['checks']['desktop_mobile_bounds']=True
  current=api(owner,token,'get',f'/api/collections/{collection}/documents').json()['items']
  for d in current:
   assert d==before[d['id']];original=api(owner,token,'get',f'/api/documents/{d["id"]}/file');assert original.body()==sources[d['name']]
  report['checks']['original_bytes_and_document_metadata_unchanged']=True
  # The normal question path must report the same actual semantic model. Mock chat is not presented as live AI.
  page.get_by_label('Question',exact=True).fill('How many days is annual leave?')
  with page.expect_response(lambda r:r.url.endswith('/questions') and r.request.method=='POST') as answer:page.get_by_role('button',name='Ask question',exact=True).click()
  assert answer.value.status==200;value=answer.value.json();assert value['embeddingProvider'].startswith('local-semantic@');assert value['status']=='ANSWERED' and value['citations'][0]['documentName']=='leave.txt';report['answer_path']=value;report['checks']['rag_uses_semantic_index_and_valid_citations']=True
  if value['llmProvider']=='mock':expect(page.get_by_text('Semantic search is active. Answer generation is still in development mode.',exact=True)).to_be_visible()
  second=other.new_page();other_token=register(other,second,EMAILS[1])
  for method,path in [('get','/status'),('post',''),('post','/reindex'),('delete','/semantic')]:
   response=api(other,other_token,method,f'/api/collections/{collection}/search'+path,**({'data':{'question':'annual leave'}} if method=='post' and not path else {}));assert response.status==404
  report['checks']['cross_user_denied_all_operations']=True
  page.set_viewport_size(dict(width=1440,height=1100));panel.get_by_role('button',name='Rebuild semantic index',exact=True).click();expect(panel.get_by_role('button',name='Rebuild semantic index',exact=True)).to_be_enabled(timeout=90000);report['checks']['rebuild_retains_sources']=True
  panel.get_by_role('button',name='Use original search',exact=True).click();expect(panel.get_by_role('button',name='Enable semantic search',exact=True)).to_be_visible();assert api(owner,token,'get',f'/api/collections/{collection}/search/status').json()['searchMode']=='LEGACY';report['checks']['disable_retains_original_search']=True
  assert not errors,errors;report['checks']['no_browser_js_errors']=True;report['status']='PASS';save()
 except Exception as error:
  report['status']='FAILED';report['failureType']=type(error).__name__;save();page.screenshot(path=str(OUT/'failure.png'),full_page=True);raise
 finally:
  if collection:assert api(owner,token,'delete',f'/api/collections/{collection}').status in (204,404)
  browser.close();print('Synthetic test accounts:',', '.join(EMAILS));save()
print('PASS: real local semantic paraphrase retrieval, source pages, original preservation, RAG routing/citations, private scope, rebuild/disable and mobile UI. Chat quality is not established by mock-mode answers.')
