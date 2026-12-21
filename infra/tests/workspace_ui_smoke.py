"""Responsive workspace presentation checks with isolated browser API fixtures.

No accounts or documents are created. Real workflows are covered by phase2/3/4/6_smoke.py.
"""
import json
import os
from pathlib import Path
import shutil
from urllib.parse import parse_qs, urlparse
from playwright.sync_api import expect, sync_playwright

BASE = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
OUT = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR', 'infra/reports/workspace-redesign'))
OUT.mkdir(parents=True, exist_ok=True)
STAMP = '2026-01-15T10:00:00Z'
FACT = 'Annual leave is twenty days.'
UNKNOWN = 'I don’t know. The uploaded documents do not contain sufficient information to answer this question.'
COLLECTION = dict(id='ui-collection', name='People & policies', description='A private home for employee handbooks, benefits and team policies.', createdAt=STAMP, updatedAt=STAMP)
COLLECTIONS = [COLLECTION] + [dict(COLLECTION, id=f'ui-{i}', name=name, description=description) for i, (name, description) in enumerate([
    ('Research library', 'Ideas, references and findings for the next chapter.'),
    ('Product knowledge', 'Specifications and decisions, kept together.'),
])]
SESSION = dict(id='ui-chat', collectionId=COLLECTION['id'], collectionName=COLLECTION['name'], title='Understanding our leave policy', processing=False, createdAt=STAMP, updatedAt=STAMP)
CITATION = dict(number=1, sourceId='source-1', documentId='ui-document', documentName='employee-handbook.pdf', chunkId='ui-chunk', pageStart=2, pageEnd=2, pageKind='ORIGINAL_PDF', excerpt=FACT)
ANSWER = dict(status='ANSWERED', answer='Employees receive twenty days of annual leave. [1]', citations=[CITATION], developmentMode=True)
MESSAGES = [dict(id=f'message-{index}', sessionId=SESSION['id'], clientRequestId='ui-turn', sequence=index, role=role, status='COMPLETE', content=content, answer=answer, failureCode=None, feedback=None, createdAt=STAMP) for index, (role, content, answer) in enumerate([
    ('USER', 'How much annual leave do employees receive?', None),
    ('ASSISTANT', ANSWER['answer'], ANSWER),
], 1)]
DOCUMENTS = [dict(id='ui-document', name='employee-handbook.pdf', mimeType='application/pdf', size=218112, status='READY', pageKind='ORIGINAL_PDF', pageCount=2, chunkCount=7, embeddingProvider='mock', errorMessage=None, createdAt=STAMP)]

with sync_playwright() as p:
    browser = p.chromium.launch(headless=True, executable_path=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium'), args=['--no-sandbox'])
    context = browser.new_context(reduced_motion='reduce')
    state = dict(empty=False, error=False, chat_error=False, document_error=False, hold_question=False, retried=False, semantic_fail_once=False, chunk_fail_once=False, chat_pending=False, poll_fail=False)
    held_questions = []
    errors, csp, external = [], [], []
    context.on('request', lambda request: external.append(request.url) if request.url.startswith(('http:', 'https:')) and urlparse(request.url).netloc != urlparse(BASE).netloc else None)

    def fixture(route):
        path = urlparse(route.request.url).path
        status = 200
        if path == '/api/auth/csrf':
            body = dict(headerName='X-CSRF-TOKEN', token='browser-fixture')
        elif path == '/api/auth/refresh':
            body = dict(accessToken='browser-fixture', expiresAt='2099-01-01T00:00:00Z', user=dict(id='ui-user', email='ui@example.test', displayName='Alex Morgan'))
        elif path == '/api/auth/me' and route.request.method == 'PATCH':
            body = dict(id='ui-user', email='ui@example.test', displayName=route.request.post_data_json['displayName'])
        elif path.endswith('/search/status'):
            if state['semantic_fail_once']:
                state['semantic_fail_once'] = False
                status, body = 503, dict(message='Transient status outage.')
            else:
                body = dict(configured=False,enabled=False,state='DISABLED',searchMode='LEGACY',indexedChunks=0,totalChunks=0,model=None,answerProvider='mock',developmentAnswers=True,error=None)
        elif path == '/api/health':
            body = dict(status='UP', database='UP', vectorExtension='UP')
        elif path == '/api/collections' and state['error']:
            status, body = 503, dict(message='A required service is unavailable.')
        elif path == '/api/collections':
            items = [] if state['empty'] else COLLECTIONS
            query = parse_qs(urlparse(route.request.url).query)
            size = int(query.get('size', ['6'])[0])
            number = int(query.get('page', ['0'])[0])
            body = dict(items=items[number * size:(number + 1) * size], page=number, size=size, total=len(items))
        elif path == '/api/collections/ui-collection':
            body = COLLECTION
        elif path.endswith('/documents') and state['document_error']:
            status, body = 503, dict(message='A required service is unavailable.')
        elif path.endswith('/documents'):
            body = dict(items=DOCUMENTS, page=0, size=10, total=len(DOCUMENTS))
        elif path == '/api/documents/ui-document/retry':
            state['retried'] = True
            DOCUMENTS[0].update(status='READY', errorMessage=None, ocrPageCount=1)
            body = DOCUMENTS[0]
        elif path == '/api/documents/ui-document/chunks':
            if state['chunk_fail_once']:
                state['chunk_fail_once'] = False
                status, body = 503, dict(message='Transient inspector outage.')
            else:
                body = dict(items=[dict(id='ui-chunk-1', text=FACT, pageStart=2, pageEnd=2, tokenCount=9)], page=0, size=10, total=1)
        elif path.endswith('/questions'):
            if state['hold_question']:
                held_questions.append(route)
                return
            body = ANSWER if 'annual leave' in route.request.post_data_json['question'] else dict(status='ABSTAINED', answer=UNKNOWN, citations=[], developmentMode=True)
        elif path == '/api/chats' and state['chat_error']:
            status, body = 503, dict(message='A required service is unavailable.')
        elif path == '/api/chats':
            items = [] if state['empty'] else [SESSION]
            body = dict(items=items, page=0, size=12, total=len(items))
        elif path == '/api/chats/ui-chat':
            body = SESSION
        elif path.endswith('/messages'):
            if state['chat_pending'] and state['poll_fail']:
                status, body = 503, dict(message='Connection interrupted while checking for the answer.')
            else:
                items = list(MESSAGES)
                if state['chat_pending']:
                    items[1] = dict(MESSAGES[1], status='PROCESSING', content='', answer=None)
                body = dict(items=items, nextBefore=None, hasMore=False)
        elif '/pages/' in path:
            number = int(path.split('/pages/')[1].split('/')[0])
            if path.endswith('/image'):
                svg = f'<svg xmlns="http://www.w3.org/2000/svg" width="612" height="792"><rect width="612" height="792" fill="white"/><text x="60" y="70" fill="#40304c" font-family="sans-serif" font-size="18">Employee handbook — UI fixture</text><text x="60" y="120" fill="#544561" font-family="sans-serif" font-size="14">{FACT if number == 2 else "Document overview"}</text><text x="60" y="740" fill="#666" font-size="12">Page {number}</text></svg>'
                route.fulfill(content_type='image/svg+xml', body=svg)
                return
            body = dict(documentId='ui-document', name='employee-handbook.pdf', page=number, pageCount=2, pageKind='ORIGINAL_PDF', text=FACT if number == 2 else 'Document overview', textTruncated=False)
        else:
            raise AssertionError(f'Unexpected fixture request: {route.request.method} {path}')
        route.fulfill(status=status, content_type='application/json', body=json.dumps(body))

    context.route('**/api/**', fixture)
    page = context.new_page()
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('console', lambda message: csp.append(message.text) if message.type == 'error' and ('Content Security Policy' in message.text or 'Refused to' in message.text) else None)

    def fit():
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), page.url
        assert 'Plus Jakarta Sans' in page.locator('.app').evaluate('(element)=>getComputedStyle(element).fontFamily')
        assert page.evaluate('document.fonts.check("14px \'Plus Jakarta Sans\'")')
        assert page.locator('.app button:not(.ui-button)').count() == 0
        assert page.locator('.app svg:not(.ui-icon):not(.ui-illustration)').count() == 0
        expect(page.locator('.brand-brain')).to_be_visible()
        assert page.locator('.app').evaluate('(element)=>getComputedStyle(element).backgroundColor') == 'rgba(0, 0, 0, 0)'
        assert page.locator('html').evaluate('(element)=>getComputedStyle(element).backgroundColor') == 'rgb(234, 241, 252)'
        for dialog in page.locator('dialog[open]').all():
            box = dialog.bounding_box()
            assert box and box['x'] >= 0 and box['x'] + box['width'] <= page.viewport_size['width'] + 1

    for width, height in [(320, 700), (390, 844), (768, 1024), (1440, 1000), (1920, 1080)]:
        page.set_viewport_size(dict(width=width, height=height))
        for name, path, heading in [
            ('overview', '/', 'Your collections'), ('collections', '/collections', 'Your collections'),
            ('collection', '/collections/ui-collection', COLLECTION['name']), ('conversations', '/chats', 'Conversations'),
            ('chat', '/chats/ui-chat', SESSION['title']), ('settings', '/settings', 'Profile settings'),
        ]:
            page.goto(BASE + path, wait_until='networkidle')
            expect(page.get_by_role('heading', name=heading, exact=True)).to_be_visible()
            fit()
            if name == 'overview':
                expect(page.locator('.summary-blue strong')).to_have_text('3')
                expect(page.locator('.summary-peach strong')).to_have_text('3')
                expect(page.locator('.summary-purple strong')).to_have_text('1')
                expect(page.locator('.dashboard-hero-art img')).to_be_visible()
                assert page.locator('.dashboard-hero-art img').evaluate('(image)=>image.complete && image.naturalWidth > 0')
                assert page.get_by_role('link', name='Upload documents', exact=False).get_attribute('href') == '/collections'
                if width >= 1200:
                    welcome = page.locator('.dashboard-welcome').bounding_box()
                    summary = page.locator('.dashboard-summary').bounding_box()
                    assert summary['y'] >= welcome['y'] + welcome['height']
                    assert abs(summary['x'] - welcome['x']) < 1
                    assert abs(summary['width'] - welcome['width']) < 1
                if width <= 700:
                    assert page.locator('.sidebar').evaluate('(element)=>getComputedStyle(element).position') == 'static'
                if width <= 700:
                    page.get_by_label('Toggle navigation', exact=True).click()
                    expect(page.get_by_role('navigation', name='Mobile navigation').get_by_role('link', name='Settings', exact=True)).to_be_visible()
                    page.get_by_label('Toggle navigation', exact=True).click()
                page.locator('.profile-dropdown > summary').click()
                expect(page.locator('.profile-dropdown-panel').get_by_role('link', name='Profile settings', exact=True)).to_be_visible()
                page.locator('.profile-dropdown > summary').click()
                primary = page.get_by_role('button', name='New collection', exact=True)
                assert primary.get_attribute('data-variant') == 'primary'
                assert primary.evaluate('(element)=>getComputedStyle(element).borderRadius') == '999px'
                assert primary.locator('svg').get_attribute('width') == '16'
                assert primary.evaluate('(element)=>getComputedStyle(element).borderColor') == 'rgb(70, 110, 199)'
                previous = page.get_by_role('button', name='Previous', exact=True)
                expect(previous).to_be_disabled()
                assert previous.evaluate('(element)=>getComputedStyle(element).minHeight') == ('44px' if width <= 700 else '34px')
                assert float(previous.evaluate('(element)=>getComputedStyle(element).opacity')) < 0.6
            page.screenshot(path=str(OUT / f'{name}-{width}.png'), full_page=True)
            if name == 'collections':
                page.get_by_role('searchbox', name='Search collections', exact=True).fill('no matching collection')
                expect(page.locator('.collection-cards article')).to_have_count(0)
                expect(page.locator('.collection-panel').get_by_role('status')).to_contain_text('No matching collections on this page.')
                page.get_by_role('searchbox', name='Search collections', exact=True).fill('')
                expect(page.locator('.collection-cards article')).to_have_count(3)
                page.get_by_role('button', name='New collection', exact=True).click()
                expect(page.get_by_role('dialog', name='New collection')).to_be_visible()
                close = page.get_by_role('button', name='Close dialog', exact=True)
                assert close.evaluate('(element)=>getComputedStyle(element).width') == ('44px' if width <= 700 else '36px')
                assert close.locator('svg').get_attribute('width') == '18'
                fit()
                page.screenshot(path=str(OUT / f'collection-dialog-{width}.png'), full_page=True)
                page.keyboard.press('Escape')
                expect(page.get_by_role('dialog')).to_have_count(0)
            elif name == 'collection':
                page.get_by_role('searchbox', name='Search documents', exact=True).fill('absent document')
                expect(page.locator('.document-list > article')).to_have_count(0)
                page.get_by_role('searchbox', name='Search documents', exact=True).fill('')
                page.get_by_label('Processing status', exact=True).select_option('FAILED')
                expect(page.locator('.document-list > article')).to_have_count(0)
                page.get_by_label('Processing status', exact=True).select_option('ALL')
                expect(page.locator('.document-list > article')).to_have_count(1)
            elif name == 'chat':
                page.locator('.chat-sources summary').first.click()
                page.get_by_role('button', name='Open cited page', exact=True).click()
                expect(page.get_by_alt_text('Original PDF page 2 of 2')).to_be_visible()
                fit()
                page.screenshot(path=str(OUT / f'source-viewer-{width}.png'), full_page=True)
                page.get_by_role('button', name='Previous source page', exact=True).click()
                expect(page.get_by_label('Original PDF page', exact=True)).to_have_value('1')
                page.get_by_role('button', name='Close source viewer', exact=True).click()
                page.get_by_role('button', name='Helpful answer', exact=True).click()
                expect(page.get_by_label('Reason (optional)', exact=True)).to_be_visible()
                fit()
                page.screenshot(path=str(OUT / f'feedback-{width}.png'), full_page=True)

    # Tester regressions: menu dismissal, heading/name semantics, transient recovery, filter visibility and profile status.
    page.set_viewport_size(dict(width=1440, height=1000))
    profile_summary = page.locator('.profile-dropdown > summary')
    page.goto(BASE + '/', wait_until='networkidle')
    profile_summary.click()
    expect(page.locator('.profile-dropdown-panel')).to_be_visible()
    page.locator('.profile-dropdown-panel').get_by_role('link', name='Profile settings', exact=True).click()
    expect(page).to_have_url(BASE + '/settings')
    assert page.locator('.profile-dropdown').evaluate('(el) => !el.open')
    expect(page.get_by_role('heading', name='Profile settings', exact=True)).to_be_visible()
    profile_summary.click()
    page.mouse.click(5, 5)
    assert page.locator('.profile-dropdown').evaluate('(el) => !el.open')
    profile_summary.click()
    page.keyboard.press('Escape')
    assert page.locator('.profile-dropdown').evaluate('(el) => !el.open')
    page.get_by_label('Display name', exact=True).fill('Alex Morgan QA')
    page.get_by_role('button', name='Save changes', exact=True).click()
    expect(page.get_by_role('status').filter(has_text='Profile updated.')).to_be_visible()
    page.get_by_label('Display name', exact=True).fill('Alex Morgan QA 2')
    expect(page.get_by_role('status').filter(has_text='Profile updated.')).to_have_count(0)
    page.get_by_label('Display name', exact=True).fill('Alex Morgan')
    page.get_by_role('button', name='Save changes', exact=True).click()
    expect(page.get_by_role('status').filter(has_text='Profile updated.')).to_be_visible()

    page.set_viewport_size(dict(width=390, height=844))
    page.goto(BASE + '/', wait_until='networkidle')
    page.get_by_label('Toggle navigation', exact=True).click()
    expect(page.get_by_role('navigation', name='Mobile navigation')).to_be_visible()
    page.get_by_role('navigation', name='Mobile navigation').get_by_role('link', name='Settings', exact=True).click()
    expect(page).to_have_url(BASE + '/settings')
    assert page.locator('.mobile-navigation').evaluate('(el) => !el.open')
    page.get_by_label('Toggle navigation', exact=True).click()
    page.locator('main').click(position=dict(x=2, y=2))
    assert page.locator('.mobile-navigation').evaluate('(el) => !el.open')

    page.set_viewport_size(dict(width=1440, height=1000))
    page.goto(BASE + '/collections', wait_until='networkidle')
    expect(page.locator('.sidebar .brand-brain')).to_have_accessible_name('DocuMind AI Private document intelligence home')
    expect(page.locator('.collection-create-tile')).to_have_accessible_name('New collection A fresh space for your next idea Create another collection')
    page.goto(BASE + '/collections/ui-collection', wait_until='networkidle')
    expect(page.get_by_text('Collection details', exact=True)).to_be_visible()
    expect(page.get_by_role('heading', name='People & policies', exact=True, level=1)).to_be_visible()
    expect(page.locator('h1')).to_have_count(1)
    levels = page.locator('main :is(h1, h2, h3, h4, h5, h6)').evaluate_all('(elements) => elements.filter((element) => element.getClientRects().length > 0).map((element) => Number(element.tagName[1]))')
    assert levels and levels[0] == 1, levels
    assert all(current <= previous + 1 for previous, current in zip(levels, levels[1:])), levels

    state['semantic_fail_once'] = True
    page.goto(BASE + '/collections/ui-collection', wait_until='domcontentloaded')
    expect(page.locator('.semantic-panel [role="alert"]')).to_contain_text('Transient status outage.', timeout=5000)
    expect(page.locator('.semantic-panel [role="alert"]')).to_have_count(0, timeout=12000)
    expect(page.locator('.semantic-panel')).to_contain_text('Existing document search available')

    state['chunk_fail_once'] = True
    page.get_by_role('button', name='Inspect text', exact=True).click()
    expect(page.locator('.text-inspector')).to_be_visible()
    expect(page.locator('.text-inspector [role="alert"]')).to_contain_text('Transient inspector outage.')
    expect(page.locator('.text-inspector')).not_to_contain_text('Loading extracted passages…')
    page.get_by_role('button', name='Retry loading passages', exact=True).click()
    expect(page.locator('.text-inspector article')).to_contain_text(FACT)
    expect(page.locator('.text-inspector [role="alert"]')).to_have_count(0)
    page.get_by_label('Close text inspection', exact=True).click()

    page.goto(BASE + '/chats?collectionId=ui-collection', wait_until='networkidle')
    expect(page.locator('.chat-filter-note')).to_contain_text('People & policies')
    page.get_by_role('link', name='Show all conversations', exact=True).click()
    expect(page).to_have_url(BASE + '/chats')
    expect(page.locator('.chat-filter-note')).to_have_count(0)

    state['chat_pending'] = True
    page.goto(BASE + '/chats/ui-chat', wait_until='networkidle')
    expect(page.get_by_role('status').filter(has_text='Reading your documents and checking sources…')).to_be_visible()
    state['poll_fail'] = True
    expect(page.locator('.chat-poll-note')).to_contain_text('Connection interrupted while checking for the answer.', timeout=6000)
    state['chat_pending'] = False
    state['poll_fail'] = False
    page.get_by_role('button', name='Check now', exact=True).click()
    expect(page.locator('.chat-poll-note')).to_have_count(0)
    expect(page.locator('.message-assistant .message-content')).to_contain_text(ANSWER['answer'])

    # Legacy OCR_REQUIRED documents expose the same owner-only retry action.
    DOCUMENTS[0].update(status='OCR_REQUIRED', errorMessage='Enable OCR and retry ingestion.')
    page.goto(BASE + '/collections/ui-collection', wait_until='networkidle')
    expect(page.get_by_role('button', name='Retry ingestion', exact=True)).to_be_visible()
    page.get_by_role('button', name='Retry ingestion', exact=True).click()
    expect(page.locator('.document-status')).to_have_text('READY')
    expect(page.locator('.document-list')).to_contain_text('1 OCR-recognized page')
    assert state['retried']
    fit()
    page.screenshot(path=str(OUT / 'ocr-retry-ui.png'), full_page=True)
    DOCUMENTS[0].update(status='READY', errorMessage=None, ocrPageCount=0)

    # A paginated dashboard must count only the collections it actually displays.
    COLLECTIONS.append(dict(COLLECTION, id='ui-extra', name='Extra collection'))
    page.goto(BASE + '/', wait_until='networkidle')
    expect(page.locator('.collection-cards article')).to_have_count(3)
    expect(page.locator('.summary-peach strong')).to_have_text('4')
    expect(page.locator('.summary-blue strong')).to_have_text('3')
    page.get_by_role('button', name='Next', exact=True).click()
    expect(page.get_by_role('heading', name='Extra collection', exact=True)).to_be_visible()
    expect(page.locator('.summary-blue strong')).to_have_text('1')
    expect(page.locator('.summary-peach strong')).to_have_text('4')
    page.locator('.collection-header-actions').get_by_role('link', name='View all', exact=False).click()
    expect(page.locator('.collection-cards article')).to_have_count(4)
    COLLECTIONS.pop()
    page.set_viewport_size(dict(width=390, height=844))
    state['empty'] = True
    page.goto(BASE + '/', wait_until='networkidle')
    expect(page.locator('.summary-blue strong')).to_have_text('0')
    expect(page.locator('.summary-peach strong')).to_have_text('0')
    expect(page.locator('.summary-purple strong')).to_have_text('0')
    expect(page.get_by_role('heading', name='A home for every idea', exact=True)).to_be_visible()
    fit()
    for path, heading in [('/collections', 'A home for every idea'), ('/chats', 'Your conversations start with a collection')]:
        page.goto(BASE + path, wait_until='networkidle')
        expect(page.get_by_role('heading', name=heading, exact=True)).to_be_visible()
        fit()
    state.update(empty=False, error=True)
    page.goto(BASE + '/collections', wait_until='networkidle')
    expect(page.get_by_role('alert')).to_contain_text('A required service is unavailable.')
    fit()
    state['error'] = False
    page.get_by_role('button', name='Retry', exact=True).click()
    expect(page.get_by_role('heading', name=COLLECTION['name'], exact=True)).to_be_visible()
    state.update(chat_error=True, document_error=True)
    page.goto(BASE + '/', wait_until='networkidle')
    expect(page.locator('.summary-blue strong')).to_have_text('—')
    expect(page.locator('.summary-purple strong')).to_have_text('—')
    expect(page.get_by_text('Count unavailable', exact=True)).to_have_count(2)
    state.update(chat_error=False, document_error=False)
    page.get_by_role('button', name='Retry conversations', exact=True).click()
    expect(page.locator('.summary-purple strong')).to_have_text('1')
    assert '97%' not in page.locator('body').inner_text()
    page.goto(BASE + '/collections/ui-collection', wait_until='networkidle')
    page.get_by_label('Question', exact=True).fill('What is the annual leave policy?')
    state['hold_question'] = True
    page.get_by_role('button', name='Ask question', exact=True).click()
    pending = page.get_by_role('button', name='Finding evidence…', exact=True)
    expect(pending).to_be_disabled()
    expect(pending).to_have_attribute('aria-busy', 'true')
    expect(pending.locator('.ui-button-spinner')).to_be_visible()
    for attempt in range(100):
        if held_questions:
            break
        page.wait_for_timeout(50)
    assert len(held_questions) == 1
    held_questions.pop().fulfill(content_type='application/json', body=json.dumps(ANSWER))
    state['hold_question'] = False
    expect(page.get_by_label('Document answer', exact=True)).to_contain_text(ANSWER['answer'])
    expect(page.get_by_role('button', name='Ask question', exact=True)).to_be_enabled()
    expect(page.locator('.ui-button-spinner')).to_have_count(0)
    page.get_by_label('Question', exact=True).fill('Who leads Jupiter research?')
    page.get_by_role('button', name='Ask question', exact=True).click()
    expect(page.get_by_label('Document answer', exact=True)).to_contain_text(UNKNOWN)
    expect(page.get_by_label('Validated sources', exact=True)).to_have_count(0)
    fit()
    assert page.locator('.primary').first.evaluate('(element)=>getComputedStyle(element).transitionDuration') == '0s'
    page.emulate_media(reduced_motion='no-preference')
    assert page.locator('.primary').first.evaluate('(element)=>getComputedStyle(element).transitionDuration') != '0s'
    page.goto(BASE + '/collections', wait_until='networkidle')
    primary = page.get_by_role('button', name='New collection', exact=True)
    primary.hover()
    page.wait_for_function('() => getComputedStyle(document.querySelector(".collection-header-actions .primary")).transform !== "none"')
    primary.focus()
    page.keyboard.press('Enter')
    expect(page.get_by_role('dialog', name='New collection')).to_be_visible()
    page.keyboard.press('Escape')
    page.emulate_media(reduced_motion='reduce')
    primary.hover()
    assert primary.evaluate('(element)=>getComputedStyle(element).transform') == 'none'
    page.goto(BASE + '/', wait_until='networkidle')
    page.emulate_media(reduced_motion='no-preference')
    assert page.locator('.dashboard-hero-art img').evaluate('(element)=>getComputedStyle(element).animationName') == 'ui-art-float'
    assert page.locator('.brain-mark').evaluate('(element)=>getComputedStyle(element).animationName') == 'ui-brand-glow'
    page.locator('.collection-cards article').first.hover()
    page.wait_for_function('() => new DOMMatrix(getComputedStyle(document.querySelector(".collection-cards article")).transform).m42 < -0.1')
    page.emulate_media(reduced_motion='reduce')
    for selector in ['.dashboard-hero-art img', '.brain-mark', '.collection-cards article']:
        assert page.locator(selector).first.evaluate('(element)=>getComputedStyle(element).animationName') == 'none'
    assert not errors, errors
    assert not csp, csp
    assert not external, external
    assert page.evaluate('localStorage.length === 0 && sessionStorage.length === 0')
    browser.close()
    print('PASS: six workspace screens at five viewport sizes; 46 screenshots; shared brain brand/Plus Jakarta Sans/buttons/Lucide primitives, premium navy-sidebar/surface styling, uniform control icons, loading/keyboard/hover/reduced motion, art float/brand glow/card lift; collection dialogs, source navigation, feedback, empty/error/retry/answer/abstention states; dashboard totals/pagination/unavailable counts and working entry links; responsive workspace layout; menu dismissal, single collection h1, accessible brand/tile names, transient semantic-status/inspector recovery, filtered conversation context and chat polling interruption/recovery; no overflow, JS/CSP errors or persistent auth state. Browser fixture checks do not measure backend or AI quality.')
