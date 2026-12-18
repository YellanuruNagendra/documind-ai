"""Deterministic UI/transport fixtures; these do not simulate real AI or wire throughput.

Native multipart/CSRF integration is separately covered by upload_limit_smoke.py.
"""
import json
import os
from pathlib import Path
import shutil
from urllib.parse import urlparse
from playwright.sync_api import expect, sync_playwright

BASE = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
OUT = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR', 'infra/reports/reel-ui/uploads'))
OUT.mkdir(parents=True, exist_ok=True)
with sync_playwright() as p:
    browser = p.chromium.launch(headless=True, executable_path=shutil.which('google-chrome') or shutil.which('chromium'), args=['--no-sandbox'])
    context = browser.new_context(viewport=dict(width=1440, height=1100), reduced_motion='reduce')
    context.add_init_script('''
      window.transfers=[];
      window.XMLHttpRequest=class {
        constructor(){this.upload=new EventTarget();this.headers={};this.status=0;this.timeout=0;}
        open(method,path){this.method=method;this.path=path;}
        setRequestHeader(key,value){this.headers[key]=value;}
        getAllResponseHeaders(){return 'content-type: application/json';}
        send(body){this.body=body;window.transfers.push(this);}
        abort(){this.aborted=true;this.onabort?.();}
        reply(status,body){this.status=status;this.responseText=JSON.stringify(body);this.onload();}
      };
    ''')
    state=dict(status='QUEUED',refreshes=0,ingestion_retries=0,uploaded=False)
    document=dict(id='motion-doc',name='java.txt',mimeType='text/plain',size=9,pageKind='TEXT_PREVIEW',pageCount=1,chunkCount=1,createdAt='2026-12-14T00:00:00Z')
    collection=dict(id='motion',name='Java',description='Your private Java knowledge.',createdAt='2026-12-14T00:00:00Z',updatedAt='2026-12-14T00:00:00Z')
    def fixture(route):
        path=urlparse(route.request.url).path
        if path=='/api/auth/csrf':body=dict(headerName='X-CSRF-TOKEN',token='csrf-fixture')
        elif path=='/api/auth/refresh':
            state['refreshes']+=1
            body=dict(accessToken=f'access-{state["refreshes"]}',expiresAt='2099-01-01T00:00:00Z',user=dict(id='motion-user',displayName='Alex',email='alex@example.test'))
        elif path.endswith('/search/status'):body=dict(configured=False,enabled=False,state='DISABLED',searchMode='LEGACY',indexedChunks=0,totalChunks=0,model=None,answerProvider='mock',developmentAnswers=True,error=None)
        elif path=='/api/health':body=dict(status='UP',database='UP',vectorExtension='UP')
        elif path=='/api/collections/motion':body=collection
        elif path=='/api/collections':body=dict(items=[collection],page=0,size=6,total=1)
        elif path=='/api/collections/motion/documents':
            items=[dict(document,status=state['status'])] if state['uploaded'] else []
            body=dict(items=items,page=0,size=10,total=len(items))
        elif path=='/api/documents/motion-doc':body=dict(document,status=state['status'],errorMessage='Fixture parser error.' if state['status']=='FAILED' else None)
        elif path=='/api/documents/motion-doc/retry':
            assert route.request.headers['x-csrf-token']=='csrf-fixture'
            state['ingestion_retries']+=1;state['status']='QUEUED';body=dict(document,status='QUEUED')
        else:raise AssertionError(f'Unexpected request: {path}')
        route.fulfill(content_type='application/json',body=json.dumps(body))
    context.route('**/api/**',fixture)
    page=context.new_page();errors=[];csp=[]
    page.on('pageerror',lambda error:errors.append(str(error)))
    page.on('console',lambda message:csp.append(message.text) if message.type=='error' and ('Content Security Policy' in message.text or 'Refused to' in message.text) else None)
    def goto():
        page.goto(BASE+'/collections/motion',wait_until='networkidle')
        expect(page.locator('.upload-studio')).to_have_attribute('data-state','idle')
    def choose(count):
        page.get_by_label('Choose documents',exact=True).set_input_files(dict(name='java.txt',mimeType='text/plain',buffer=b'Java book'))
        page.wait_for_function('(n)=>window.transfers.length===n',arg=count)
    def progress(loaded,total,computable=True):
        page.evaluate('(a)=>window.transfers.at(-1).upload.dispatchEvent(new ProgressEvent("progress",{loaded:a[0],total:a[1],lengthComputable:a[2]}))',[loaded,total,computable])
    def reply(status,body):page.evaluate('(a)=>window.transfers.at(-1).reply(a[0],a[1])',[status,body])
    goto();page.screenshot(path=str(OUT/'upload-idle-desktop.png'),full_page=True)
    page.locator('.upload-studio').screenshot(path=str(OUT/'upload-studio.png'))
    page.evaluate('''()=>{const data=new DataTransfer();data.items.add(new File(['Java book'],'java.txt',{type:'text/plain'}));document.querySelector('.upload-zone').dispatchEvent(new DragEvent('dragenter',{bubbles:true,dataTransfer:data}));}''')
    expect(page.locator('.upload-zone')).to_have_attribute('data-dragging','true')
    page.locator('.upload-zone').dispatch_event('dragleave')
    expect(page.locator('.upload-zone')).not_to_have_attribute('data-dragging')
    choose(1)
    assert page.evaluate('window.transfers[0].withCredentials && window.transfers[0].timeout===0 && window.transfers[0].headers.authorization==="Bearer access-1" && window.transfers[0].headers["x-csrf-token"]==="csrf-fixture" && !window.transfers[0].headers["content-type"] && window.transfers[0].body.get("file") instanceof File')
    progress(0,0,False)
    expect(page.get_by_role('progressbar')).not_to_have_attribute('value')
    progress(40,100)
    expect(page.get_by_role('progressbar')).to_have_attribute('value','40')
    expect(page.locator('.upload-cloud')).to_have_attribute('style','--transfer: 40;')
    page.screenshot(path=str(OUT/'upload-progress.png'),full_page=True)
    # Receiving the server acknowledgement and indexing readiness are separate states.
    progress(100,100);expect(page.locator('.upload-studio')).to_have_attribute('data-state','sending')
    state['uploaded']=True
    reply(202,dict(id='motion-doc',status='QUEUED'))
    expect(page.locator('.upload-studio')).to_have_attribute('data-state','processing')
    expect(page.locator('.document-status')).to_have_text('QUEUED')
    expect(page.get_by_text('Ready to ask',exact=True)).to_have_count(0)
    page.screenshot(path=str(OUT/'upload-processing.png'),full_page=True)
    state['status']='READY'
    expect(page.locator('.upload-studio')).to_have_attribute('data-state','success',timeout=10000)
    expect(page.get_by_text('Ready to ask',exact=True)).to_be_visible()
    page.screenshot(path=str(OUT/'upload-success.png'),full_page=True)
    choose(2);reply(503,dict(message='Fixture upload unavailable.'))
    expect(page.locator('.upload-studio')).to_have_attribute('data-state','error')
    page.screenshot(path=str(OUT/'upload-retry.png'),full_page=True)
    page.wait_for_timeout(300);assert page.evaluate('window.transfers.length')==2
    page.get_by_role('button',name='Retry upload java.txt',exact=True).click()
    page.wait_for_function('()=>window.transfers.length===3')
    reply(401,dict(message='Expired fixture token.'))
    page.wait_for_function('()=>window.transfers.length===4')
    assert state['refreshes']==2
    assert page.evaluate('window.transfers.at(-1).headers.authorization==="Bearer access-2" && window.transfers.at(-1).headers["x-csrf-token"]==="csrf-fixture"')
    state['status']='FAILED';reply(202,dict(id='motion-doc',status='QUEUED'))
    expect(page.get_by_role('button',name='Retry ingestion java.txt',exact=True)).to_be_visible(timeout=10000)
    assert page.locator('.upload-studio').get_attribute('data-state')=='error'
    page.get_by_role('button',name='Retry ingestion java.txt',exact=True).click()
    expect(page.locator('.upload-studio')).to_have_attribute('data-state','processing')
    assert state['ingestion_retries']==1 and page.evaluate('window.transfers.length')==4
    state['status']='READY';expect(page.locator('.upload-studio')).to_have_attribute('data-state','success',timeout=10000)
    choose(5)
    page.evaluate('window.transfers.at(-1).onerror()')
    expect(page.get_by_role('alert')).to_contain_text('Check your documents before retrying.')
    page.get_by_role('button',name='Retry upload java.txt',exact=True).click()
    page.wait_for_function('()=>window.transfers.length===6')
    page.get_by_role('link',name='Settings',exact=True).first.click()
    expect(page.get_by_role('heading',name='Profile settings',exact=True)).to_be_visible()
    assert page.evaluate('window.transfers.at(-1).aborted')
    goto()
    page.set_viewport_size(dict(width=320,height=900))
    assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
    assert page.locator('.upload-cloud').evaluate('(e)=>getComputedStyle(e).animationName')=='none'
    page.screenshot(path=str(OUT/'upload-idle-mobile.png'),full_page=True)
    page.emulate_media(reduced_motion='no-preference')
    assert page.locator('.upload-cloud').evaluate('(e)=>getComputedStyle(e).animationName')=='cloud-hover'
    page.emulate_media(reduced_motion='reduce')
    assert page.evaluate('localStorage.length===0 && sessionStorage.length===0')
    assert not errors,errors;assert not csp,csp
    browser.close()
print('PASS: controlled upload progress/unknown totals, secure multipart headers, 401 refresh, queued versus ready, processing retry without duplicate upload, manual network retry, navigation abort, mobile bounds and reduced motion. Fixture checks only; no throughput or AI quality claim.')
