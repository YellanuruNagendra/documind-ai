"""Phase 6 browser regression against the local mock-provider stack.
Creates synthetic accounts; removes its collection/chat/files in finally.
"""
import os
import secrets
import shutil
import tempfile
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

BASE=os.environ.get('DOCUMIND_TEST_URL','http://localhost:5173')
SUFFIX=secrets.token_hex(8)
EMAILS=[f'documind-chat-smoke-{SUFFIX}-{name}@example.com' for name in ('alice','bob')]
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
    return getattr(context.request,method)(BASE+path,headers={'Authorization':'Bearer '+access},**kwargs)

def send(page,question):
    page.get_by_label('Message your collection',exact=True).fill(question)
    with page.expect_response(lambda response:response.url.endswith('/messages') and response.request.method=='POST',timeout=60000) as response:
        page.get_by_role('button',name='Send message',exact=True).click()
    assert response.value.status==200,response.value.text()
    value=response.value.json()
    expect(page.get_by_role('article',name='DocuMind answer').last).to_contain_text(value['assistant']['content'])
    expect(page.get_by_role('article',name='DocuMind answer').last).to_be_in_viewport(ratio=0.2)
    expect(page.get_by_role('button',name='Send message',exact=True)).to_be_visible()
    return value

with tempfile.TemporaryDirectory(prefix='documind-chat-browser-') as directory, sync_playwright() as p:
    fixture=Path(directory)/'leave-policy.txt'
    fixture.write_text('Unrelated shipping notes.\n'*48+FACT,encoding='utf-8')
    executable=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium')
    browser=p.chromium.launch(headless=True,**({'executable_path':executable} if executable else {}),args=['--no-sandbox'])
    owner=browser.new_context(viewport={'width':1440,'height':1100})
    other=browser.new_context(viewport={'width':390,'height':844})
    page=owner.new_page();errors=[];page.on('pageerror',lambda error:errors.append(str(error)))
    access=register(page,EMAILS[0],'Chat Alice');collection=None
    try:
        page.get_by_role('button',name='New collection',exact=True).click()
        page.get_by_label('Name',exact=True).fill('Chat source collection')
        page.get_by_role('button',name='Save collection',exact=True).click()
        page.get_by_role('heading',name='Chat source collection',exact=True).click()
        collection=page.url.rsplit('/',1)[1]
        page.locator('input[type=file]').set_input_files(str(fixture))
        expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(1,timeout=60000)
        page.get_by_role('button',name='Chat with this collection',exact=True).click()
        expect(page.get_by_label('Message your collection',exact=True)).to_be_visible()
        chat=page.url.rsplit('/',1)[1]
        first=send(page,QUESTION);assistant=first['assistant'];document=assistant['answer']['citations'][0]['documentId']
        assert assistant['answer']['status']=='ANSWERED' and assistant['answer']['developmentMode']
        assert assistant['answer']['citations'][0]['pageStart']==2
        expect(page.get_by_role('article',name='Your message')).to_have_count(1)
        page.locator('.chat-sources summary').first.click()
        page.get_by_role('button',name='Open cited page',exact=True).first.click()
        viewer=page.get_by_role('dialog',name='Source viewer')
        expect(viewer.get_by_alt_text('Text preview page 2 of 2')).to_be_visible()
        assert viewer.get_by_alt_text('Text preview page 2 of 2').evaluate('(image)=>image.complete && image.naturalWidth>0')
        expect(viewer.get_by_label('Text preview page',exact=True)).to_have_value('2')
        viewer.get_by_text('Read page text',exact=True).click()
        expect(viewer.locator('.source-page-text')).to_contain_text(FACT)
        viewer.get_by_role('button',name='Previous source page',exact=True).click()
        expect(viewer.get_by_alt_text('Text preview page 1 of 2')).to_be_visible()
        expect(viewer.locator('.source-page-text')).not_to_contain_text(FACT)
        viewer.get_by_label('Text preview page',exact=True).fill('2')
        viewer.get_by_role('button',name='Go',exact=True).click()
        expect(viewer.get_by_alt_text('Text preview page 2 of 2')).to_be_visible()
        with page.expect_download() as download:viewer.get_by_role('button',name='Download source',exact=True).click()
        assert Path(download.value.path()).read_bytes().startswith(b'%PDF-')
        viewer.get_by_role('button',name='Close source viewer',exact=True).click()
        answer=page.get_by_role('article',name='DocuMind answer').first
        answer.get_by_role('button',name='Helpful answer',exact=True).click()
        answer.get_by_label('Reason (optional)',exact=True).fill('The cited page was useful.')
        answer.get_by_role('button',name='Save feedback',exact=True).click()
        expect(answer.get_by_text('Feedback saved',exact=True)).to_be_visible()
        page.reload(wait_until='domcontentloaded')
        expect(page.get_by_role('article',name='DocuMind answer')).to_have_count(1)
        expect(page.get_by_role('button',name='Helpful answer',exact=True)).to_have_attribute('aria-pressed','true')
        expect(page.get_by_role('article',name='Your message')).to_have_count(1)
        second=send(page,'How many days is that?');assert second['assistant']['answer']['status']=='ANSWERED'
        assert api(owner,access,'get',f'/api/chats/{chat}/messages').json()['items'][3]['answer']['citations'][0]['documentId']==document
        page.get_by_role('button',name='Rename',exact=True).click()
        page.get_by_label('Conversation title',exact=True).fill('Leave policy discussion')
        page.get_by_role('button',name='Save title',exact=True).click()
        expect(page.get_by_role('heading',name='Leave policy discussion',exact=True)).to_be_visible()
        page.get_by_role('link',name='Conversations',exact=True).click()
        expect(page.get_by_role('heading',name='Conversations',exact=True)).to_be_visible()
        page.locator('.conversation-list').get_by_role('heading',name='Leave policy discussion',exact=True).click()
        expect(page.get_by_role('article',name='DocuMind answer')).to_have_count(2)
        page.screenshot(path='/tmp/documind-phase6-desktop.png',full_page=True)
        page.set_viewport_size({'width':390,'height':844})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path='/tmp/documind-phase6-mobile.png',full_page=True)
        unknown=send(page,'Who leads Jupiter research?');assert unknown['assistant']['content']==ABSTENTION and unknown['assistant']['answer']['citations']==[]
        second_page=other.new_page();other_access=register(second_page,EMAILS[1],'Chat Bob')
        for path in (f'/api/chats/{chat}',f'/api/chats/{chat}/messages',f'/api/documents/{document}/pages/2',f'/api/documents/{document}/pages/2/image'):
            response=api(other,other_access,'get',path);assert response.status==404 and FACT not in response.text()
        response=api(other,other_access,'post',f'/api/messages/{assistant["id"]}/feedback',data={'rating':-1})
        assert response.status==404
        # Simulate a transport outage before the request reaches the backend. No answer may be invented.
        page.route('**/messages',lambda route:route.fulfill(status=503,content_type='application/json',body='{"code":"SERVICE_UNAVAILABLE","message":"A required service is unavailable."}') if route.request.method=='POST' else route.continue_())
        page.get_by_label('Message your collection',exact=True).fill(QUESTION)
        page.get_by_role('button',name='Send message',exact=True).click()
        expect(page.get_by_role('alert')).to_contain_text('A required service is unavailable')
        expect(page.get_by_role('article',name='DocuMind answer')).to_have_count(3)
        page.unroute('**/messages')
        deleted=api(owner,access,'delete',f'/api/documents/{document}');assert deleted.status==204
        page.reload(wait_until='domcontentloaded')
        expect(page.get_by_role('article',name='DocuMind answer').first).to_contain_text('source document changed or was deleted')
        expect(page.locator('.chat-sources')).to_have_count(0)
        history=api(owner,access,'get',f'/api/chats/{chat}/messages').json()
        assert FACT not in str(history) and 'The cited page was useful.' not in str(history)
        empty=send(page,QUESTION);assert empty['assistant']['content']==ABSTENTION
        page.get_by_role('button',name='Delete',exact=True).click()
        page.get_by_role('button',name='Delete conversation permanently',exact=True).click()
        expect(page.get_by_role('heading',name='Conversations',exact=True)).to_be_visible()
        assert api(owner,access,'get',f'/api/chats/{chat}').status==404
        assert not errors,errors
        assert page.evaluate('localStorage.length')==0 and page.evaluate('sessionStorage.length')==0
        print('PASS: saved chat/reload/list/rename/delete, grounded follow-up, actual page navigation/text/PNG/download, feedback persistence, private scope, abstention, outage UI, deletion redaction, desktop/mobile and no JavaScript errors.')
    except Exception:
        Path('/tmp/documind-phase6-browser-failure.txt').write_text(page.url+'\n'+page.locator('body').inner_text(),encoding='utf-8')
        page.screenshot(path='/tmp/documind-phase6-browser-failure.png',full_page=True)
        raise
    finally:
        if collection:assert api(owner,access,'delete',f'/api/collections/{collection}').status in (204,404)
        browser.close()
        print('Synthetic test accounts: '+', '.join(EMAILS))
