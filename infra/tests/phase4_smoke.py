"""Phase 4 local browser smoke; uses synthetic TXT evidence and development adapters.
Requires Playwright/Chrome and the running stack. Leaves uniquely named test accounts;
its synthetic collection/documents are removed in finally.
"""
import os
import secrets
import shutil
import tempfile
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

BASE=os.environ.get('DOCUMIND_TEST_URL','http://localhost:5173')
SUFFIX=secrets.token_hex(8)
EMAILS=[f'documind-rag-smoke-{SUFFIX}-{user}@example.com' for user in ('alice','bob')]
PASSWORD=secrets.token_urlsafe(24)
FACT='Annual leave is twenty days.'
QUESTION='How many days is annual leave?'
ABSTENTION='I don’t know. The uploaded documents do not contain sufficient information to answer this question.'

def register(page,email,name):
    page.goto(BASE+'/register',wait_until='domcontentloaded')
    page.get_by_label('Display name').fill(name)
    page.get_by_label('Email address').fill(email)
    page.get_by_label('Password',exact=True).fill(PASSWORD)
    with page.expect_response(lambda response:'/api/auth/register' in response.url and response.request.method=='POST') as response:
        page.get_by_role('button',name='Create account',exact=True).click()
    assert response.value.status==201
    expect(page.get_by_role('heading',name='Your collections',exact=True)).to_be_visible()
    return response.value.json()['accessToken']

def api(context,access,method,path,**kwargs):
    headers={'Authorization':'Bearer '+access}
    if method!='get':
        csrf=context.request.get(BASE+'/api/auth/csrf').json()
        headers[csrf['headerName']]=csrf['token']
    return getattr(context.request,method)(BASE+path,headers=headers,**kwargs)

def ask(page,question):
    page.get_by_label('Question',exact=True).fill(question)
    with page.expect_response(lambda response:response.url.endswith('/questions') and response.request.method=='POST') as response:
        page.get_by_role('button',name='Ask question',exact=True).click()
    assert response.value.status==200
    value=response.value.json()
    expect(page.locator('.answer-text')).to_have_text(value['answer'])
    return value

with tempfile.TemporaryDirectory(prefix='documind-rag-browser-') as directory, sync_playwright() as p:
    fixture=Path(directory)/'leave-notes.txt'
    fixture.write_text('Unrelated shipping notes.\n'*48+FACT,encoding='utf-8')
    executable=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium')
    browser=p.chromium.launch(headless=True,**({'executable_path':executable} if executable else {}),args=['--no-sandbox'])
    owner=browser.new_context(viewport={'width':1440,'height':1100})
    other=browser.new_context(viewport={'width':390,'height':844})
    page=owner.new_page(); errors=[]
    page.on('pageerror',lambda error:errors.append(str(error)))
    access=register(page,EMAILS[0],'RAG Alice'); collection=None
    try:
        page.get_by_role('button',name='New collection',exact=True).click()
        page.get_by_label('Name',exact=True).fill('Grounded answers')
        page.get_by_role('button',name='Save collection',exact=True).click()
        page.get_by_role('heading',name='Grounded answers',exact=True).click()
        expect(page.get_by_role('heading',name='Ask this collection',exact=True)).to_be_visible()
        collection=page.url.rsplit('/',1)[1]
        empty=ask(page,QUESTION)
        assert empty['status']=='ABSTAINED' and empty['answer']==ABSTENTION and empty['citations']==[]
        page.locator('input[type=file]').set_input_files(str(fixture))
        expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(1,timeout=60000)
        expect(page.locator('.grounded-answer')).to_have_count(0)
        answer=ask(page,QUESTION)
        assert answer['status']=='ANSWERED' and answer['developmentMode']
        assert answer['reason']=='GROUNDED_ANSWER'
        assert answer['answer']=='According to the documents, '+FACT+' [1]'
        assert answer['answer']!=FACT
        assert len(answer['citations'])==1
        citation=answer['citations'][0]
        assert citation['documentName']=='leave-notes.txt' and citation['pageKind']=='TEXT_PREVIEW'
        assert citation['pageStart']==2 and citation['pageEnd']==2 and citation['excerpt']==FACT
        document=citation['documentId']
        chunks=api(owner,access,'get',f'/api/documents/{document}/chunks').json()['items']
        chunk=next(item for item in chunks if item['id']==citation['chunkId'])
        assert citation['excerpt'] in chunk['text'] and chunk['pageStart']==2
        expect(page.get_by_role('region',name='Validated sources')).to_contain_text('leave-notes.txt')
        expect(page.get_by_text('Text preview page 2',exact=True)).to_be_visible()
        with page.expect_download() as download:
            page.get_by_role('button',name='Download source',exact=True).click()
        assert Path(download.value.path()).read_bytes().startswith(b'%PDF-')
        page.evaluate('window.scrollTo(0,0)')
        screenshots=Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR','/tmp'))
        page.screenshot(path=str(screenshots/'documind-phase4-desktop.png'),full_page=True)
        page.set_viewport_size({'width':390,'height':844})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path=str(screenshots/'documind-phase4-mobile.png'),full_page=True)
        unknown=ask(page,'Who leads Jupiter research?')
        assert unknown['status']=='ABSTAINED' and unknown['answer']==ABSTENTION and unknown['citations']==[]
        expect(page.locator('.answer-sources')).to_have_count(0)
        second=other.new_page(); other_access=register(second,EMAILS[1],'RAG Bob')
        denied=api(other,other_access,'post',f'/api/collections/{collection}/questions',data={'question':QUESTION})
        assert denied.status==404 and FACT not in denied.text()
        page.reload(wait_until='domcontentloaded')
        expect(page.get_by_role('heading',name='Ask this collection',exact=True)).to_be_visible()
        expect(page.locator('.grounded-answer')).to_have_count(0)
        assert ask(page,QUESTION)['status']=='ANSWERED'
        page.get_by_role('button',name='Delete document leave-notes.txt',exact=True).click()
        page.get_by_role('button',name='Delete document permanently',exact=True).click()
        expect(page.get_by_role('heading',name='leave-notes.txt',exact=True)).to_have_count(0)
        expect(page.locator('.grounded-answer')).to_have_count(0)
        deleted=ask(page,QUESTION)
        assert deleted['answer']==ABSTENTION and deleted['citations']==[]
        page.route('**/questions',lambda route:route.fulfill(status=503,content_type='application/json',body='{"code":"ANSWER_PROVIDER_UNAVAILABLE","message":"An AI provider is unavailable. Please try again later."}'))
        page.get_by_label('Question',exact=True).fill(QUESTION)
        page.get_by_role('button',name='Ask question',exact=True).click()
        expect(page.get_by_role('alert')).to_contain_text('An AI provider is unavailable')
        expect(page.locator('.grounded-answer')).to_have_count(0)
        page.unroute('**/questions')
        assert not errors,errors
        assert page.evaluate('localStorage.length')==0 and page.evaluate('sessionStorage.length')==0
        print('PASS: known/unknown/empty questions, actual preview-page citations and excerpts, source download, private scope, stateless reload, local-deletion clearing, future abstention, simulated outage UI, mobile layout, no JavaScript errors.')
    except Exception:
        Path('/tmp/documind-phase4-browser-failure.txt').write_text(page.locator('body').inner_text(),encoding='utf-8')
        page.screenshot(path='/tmp/documind-phase4-browser-failure.png',full_page=True)
        raise
    finally:
        if collection:
            cleanup=api(owner,access,'delete',f'/api/collections/{collection}')
            assert cleanup.status in (204,404),'Synthetic collection cleanup failed'
        browser.close()
        print('Synthetic test accounts: '+', '.join(EMAILS))
