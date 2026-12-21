"""Auth presentation regression: responsive layouts, validation, keyboard, error/loading and reduced motion.
Uses local response fixtures for failure states; real auth/session integration is covered by phase2_smoke.py.
"""
import json
import os
from pathlib import Path
import shutil
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect

BASE=os.environ.get('DOCUMIND_TEST_URL','http://localhost:5173')
OUT=Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR','infra/reports/auth-redesign'))
OUT.mkdir(parents=True,exist_ok=True)

with sync_playwright() as p:
    browser=p.chromium.launch(headless=True,executable_path=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium'),args=['--no-sandbox'])
    context=browser.new_context(reduced_motion='reduce');page=context.new_page();errors=[];csp=[];posts=[]
    page.on('pageerror',lambda error:errors.append(str(error)))
    page.on('console',lambda message:csp.append(message.text) if message.type=='error' and ('Content Security Policy' in message.text or 'Refused to' in message.text) else None)
    page.on('request',lambda request:posts.append(request.url) if request.method=='POST' and request.url.endswith(('/api/auth/login','/api/auth/register')) else None)
    for width,height in [(320,568),(390,844),(768,1024),(1440,1000),(1920,1080)]:
        page.set_viewport_size({'width':width,'height':height})
        for mode in ['login','register']:
            page.goto(BASE+'/'+mode,wait_until='networkidle');expect(page.locator('#auth-title')).to_be_visible()
            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'),(mode,width)
            assert page.locator('.auth-layout').evaluate('(element)=>getComputedStyle(element).animationName')=='none'
            assert 'Plus Jakarta Sans' in page.locator('.auth-scene').evaluate('(element)=>getComputedStyle(element).fontFamily')
            expect(page.locator('.brand-brain')).to_be_visible()
            assert page.locator('.auth-scene button:not(.ui-button)').count()==0
            assert page.locator('.auth-hero-visual').evaluate('(image)=>image.complete && image.naturalWidth>0')
            fields=['Email address','Password']+(['Display name'] if mode=='register' else [])
            for label in fields:expect(page.get_by_label(label,exact=True)).to_be_visible()
            assert page.get_by_label('Password',exact=True).get_attribute('autocomplete')==('new-password' if mode=='register' else 'current-password')
            if width>=1000:
                assert len(page.locator('.auth-layout').evaluate('(element)=>getComputedStyle(element).gridTemplateColumns').split())==2
            page.screenshot(path=str(OUT/f'{mode}-{width}.png'),full_page=True)
    page.set_viewport_size({'width':1440,'height':1000});page.goto(BASE+'/register',wait_until='networkidle')
    password=page.get_by_label('Password',exact=True)
    password.fill('temporary-local-fixture');page.get_by_role('button',name='Show password',exact=True).click()
    expect(password).to_have_attribute('type','text');page.get_by_role('button',name='Hide password',exact=True).click();expect(password).to_have_attribute('type','password')
    page.get_by_label('Display name').fill('UI fixture');page.get_by_label('Email address').fill('fixture@example.test');password.fill('é'*37)
    before=len(posts);page.get_by_role('button',name='Create account',exact=True).click()
    expect(page.get_by_role('alert')).to_have_text('Use a password of at most 72 UTF-8 bytes.');assert len(posts)==before
    page.get_by_role('link',name='Sign in',exact=True).click();expect(page.get_by_label('Password',exact=True)).to_have_value('');expect(page.get_by_role('alert')).to_have_count(0)
    page.get_by_label('Email address').fill('not-an-email');page.get_by_label('Password',exact=True).fill('fixture-password');before=len(posts)
    page.get_by_role('button',name='Sign in',exact=True).click();assert len(posts)==before;assert not page.get_by_label('Email address').evaluate('(input)=>input.validity.valid')
    page.get_by_label('Email address').fill('fixture@example.test');held=[]
    page.route('**/api/auth/login',lambda route:held.append(route))
    page.get_by_role('button',name='Sign in',exact=True).click()
    expect(page.get_by_role('button',name='Please wait…',exact=True)).to_be_disabled()
    for attempt in range(100):
        if held:break
        page.wait_for_timeout(50)
    assert len(held)==1
    held.pop().fulfill(status=503,content_type='application/json',body='{"code":"SERVICE_UNAVAILABLE","message":"A required service is unavailable."}')
    expect(page.get_by_role('alert')).to_have_text('A required service is unavailable.');expect(page.get_by_role('button',name='Sign in',exact=True)).to_be_enabled()
    page.screenshot(path=str(OUT/'login-error.png'),full_page=True)
    page.unroute('**/api/auth/login')
    # Network failures produce actionable messages instead of raw browser errors.
    page.route('**/api/auth/login',lambda route:route.abort())
    page.get_by_role('button',name='Sign in',exact=True).click()
    expect(page.get_by_role('alert')).to_have_text('Unable to reach DocuMind. Check your connection and try again.')
    page.unroute('**/api/auth/login')
    page.route('**/api/auth/csrf',lambda route:route.abort())
    page.get_by_role('button',name='Sign in',exact=True).click()
    expect(page.get_by_role('alert')).to_have_text('Unable to start a secure request. Check your connection and try again.')
    page.unroute('**/api/auth/csrf')
    expect(page.get_by_role('button',name='Sign in',exact=True)).to_be_enabled()
    page.get_by_label('Email address').focus();page.keyboard.press('Tab');assert page.get_by_label('Password',exact=True).evaluate('(input)=>document.activeElement===input')
    page.keyboard.press('Tab');expect(page.get_by_role('button',name='Show password',exact=True)).to_be_focused()
    page.emulate_media(reduced_motion='no-preference')
    assert page.locator('.auth-hero-visual').evaluate('(element)=>getComputedStyle(element).animationName')=='ui-art-float'
    page.emulate_media(reduced_motion='reduce')
    for selector in ['.auth-layout','.auth-hero-visual','.brain-mark']:
        assert page.locator(selector).evaluate('(element)=>getComputedStyle(element).animationName')=='none'
    # The bootstrap failure screen uses the same brand and controls, without real auth mutation.
    refresh_held=[]
    page.route('**/api/auth/refresh',lambda route:refresh_held.append(route))
    page.set_viewport_size({'width':390,'height':844})
    page.reload(wait_until='domcontentloaded')
    expect(page.get_by_role('status')).to_contain_text('Opening your workspace…')
    expect(page.locator('.brand-brain')).to_be_visible()
    assert 'Plus Jakarta Sans' in page.locator('.session-loading').evaluate('(element)=>getComputedStyle(element).fontFamily')
    page.screenshot(path=str(OUT/'system-loading-390.png'),full_page=True)
    for attempt in range(100):
        if refresh_held:break
        page.wait_for_timeout(50)
    assert len(refresh_held)==1
    refresh_held.pop().fulfill(status=503,content_type='application/json',body='{"message":"A required service is unavailable."}')
    expect(page.get_by_role('heading',name='Connection unavailable',exact=True)).to_be_visible()
    expect(page.locator('.brand-brain')).to_be_visible()
    expect(page.get_by_role('button',name='Try again',exact=True)).to_have_class('ui-button primary')
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.screenshot(path=str(OUT/'connection-error-390.png'),full_page=True)
    assert not errors,errors;assert not csp,csp
    assert page.evaluate('localStorage.length===0 && sessionStorage.length===0')
    # Protected conversation deep links survive the login redirect without dropping path or query.
    deep=browser.new_context(reduced_motion='reduce');dp=deep.new_page();stamp='2026-01-15T10:00:00Z'
    session=dict(accessToken='deep-fixture',expiresAt='2099-01-01T00:00:00Z',user=dict(id='deep-user',email='deep@example.test',displayName='Deep Link'))
    collection=dict(id='abc',name='Deep collection',description='Preserved deep link.',createdAt=stamp,updatedAt=stamp)
    def deep_fixture(route):
        path=urlparse(route.request.url).path
        if path=='/api/auth/refresh':status,body=401,dict(message='Sign in required.')
        elif path=='/api/auth/csrf':status,body=200,dict(headerName='X-CSRF-TOKEN',token='deep-csrf')
        elif path=='/api/auth/login':status,body=200,session
        elif path=='/api/health':status,body=200,dict(status='UP',database='UP',vectorExtension='UP')
        elif path=='/api/chats':status,body=200,dict(items=[],page=0,size=12,total=0)
        elif path=='/api/collections/abc':status,body=200,collection
        else:raise AssertionError(f'Unexpected deep-link request: {route.request.method} {path}')
        route.fulfill(status=status,content_type='application/json',body=json.dumps(body))
    dp.route('**/api/**',deep_fixture)
    dp.goto(BASE+'/chats?collectionId=abc',wait_until='networkidle')
    expect(dp).to_have_url(BASE+'/login')
    dp.get_by_label('Email address').fill('deep@example.test');dp.get_by_label('Password',exact=True).fill('fixture-password')
    dp.get_by_role('button',name='Sign in',exact=True).click()
    expect(dp).to_have_url(BASE+'/chats?collectionId=abc',timeout=10000)
    expect(dp.get_by_role('heading',name='Conversations',exact=True)).to_be_visible()
    expect(dp.locator('.chat-filter-note')).to_contain_text('Deep collection')
    assert dp.evaluate('localStorage.length===0 && sessionStorage.length===0')
    deep.close()
    browser.close()
    print('PASS: login/register at five viewport sizes, no overflow, exact labels/autocomplete, password visibility, unchanged byte/native validation, friendly network/CSRF failure messages, protected conversation deep-link preservation, safe loading/error recovery, keyboard access, reduced motion, no CSP/JS errors or persistent auth state.')
