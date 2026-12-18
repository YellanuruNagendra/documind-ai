"""Optional browser verification. Requires Python Playwright and Chrome/Chromium.
Run against the already-started local stack: python3 infra/tests/phase2_smoke.py
Creates two isolated test accounts. Their collections are deleted by this flow.
"""
import os
import secrets
import shutil
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

base = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
suffix = secrets.token_hex(8)
password = secrets.token_urlsafe(24)
emails = [f'documind-smoke-{suffix}-{name}@example.com' for name in ('alice', 'bob')]

def register(page, email, name):
    page.goto(base + '/collections', wait_until='domcontentloaded')
    expect(page).to_have_url(base + '/login')
    page.get_by_role('link', name='Create an account').click()
    page.get_by_label('Display name').fill(name)
    page.get_by_label('Email address').fill(email)
    page.get_by_label('Password', exact=True).fill(password)
    with page.expect_response(lambda r: '/api/auth/register' in r.url and r.request.method == 'POST') as captured:
        page.get_by_role('button', name='Create account', exact=True).click()
    assert captured.value.status == 201
    access = captured.value.json()['accessToken']
    expect(page.get_by_role('heading', name='Your collections', exact=True)).to_be_visible()
    return access

with sync_playwright() as p:
    executable = os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium')
    browser = p.chromium.launch(headless=True, **({'executable_path': executable} if executable else {}), args=['--no-sandbox'])
    alice = browser.new_context(viewport={'width': 1440, 'height': 1000})
    bob = browser.new_context(viewport={'width': 390, 'height': 844})
    page = alice.new_page()
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    register(page, emails[0], 'Alice Smoke')
    page.get_by_role('button', name='New collection', exact=True).click()
    page.get_by_label('Name', exact=True).fill('Smoke research')
    page.get_by_label('Description', exact=True).fill('Private collection browser verification')
    page.get_by_role('button', name='Save collection').click()
    page.get_by_role('heading', name='Smoke research', exact=True).click()
    expect(page.get_by_role('heading', name='Collection details')).to_be_visible()
    collection_id = page.url.rsplit('/', 1)[1]
    page.get_by_role('button', name='Edit collection', exact=True).click()
    page.get_by_label('Name', exact=True).fill('Renamed research')
    page.get_by_role('button', name='Save collection').click()
    expect(page.get_by_role('heading', name='Renamed research', exact=True)).to_be_visible()
    page.reload(wait_until='domcontentloaded')
    expect(page.get_by_role('heading', name='Renamed research', exact=True)).to_be_visible()
    assert page.evaluate('localStorage.length') == 0
    assert page.evaluate('sessionStorage.length') == 0
    refresh = next(cookie for cookie in alice.cookies() if cookie['name'] == 'documind_refresh')
    assert refresh['httpOnly'] and refresh['sameSite'] == 'Strict'
    second = bob.new_page()
    bob_access = register(second, emails[1], 'Bob Smoke')
    expect(second.get_by_text('0 private collections', exact=True)).to_be_visible()
    assert second.evaluate('document.documentElement.scrollWidth <= innerWidth')
    response = bob.request.get(base + '/api/collections/' + collection_id, headers={'Authorization': 'Bearer ' + bob_access})
    assert response.status == 404
    csrf = bob.request.get(base + '/api/auth/csrf').json()
    headers = {'Authorization': 'Bearer ' + bob_access, csrf['headerName']: csrf['token']}
    assert bob.request.patch(base + '/api/collections/' + collection_id, data={'name':'Forbidden'}, headers=headers).status == 404
    assert bob.request.delete(base + '/api/collections/' + collection_id, headers=headers).status == 404
    second.goto(base + '/collections/' + collection_id, wait_until='domcontentloaded')
    expect(second.get_by_role('alert')).to_contain_text('Resource not found')
    page.goto(base + '/settings', wait_until='domcontentloaded')
    page.get_by_label('Display name').fill('Alice Updated')
    page.get_by_role('button', name='Save changes').click()
    expect(page.get_by_role('status').filter(has_text='Profile updated.')).to_be_visible()
    page.goto(base + '/collections/' + collection_id, wait_until='domcontentloaded')
    expect(page.get_by_role('heading', name='Renamed research', exact=True)).to_be_visible()
    # Force one access failure, then verify the client refreshes and retries automatically.
    intercepted = [False]
    def expire_once(route):
        if not intercepted[0]:
            intercepted[0] = True
            route.fulfill(status=401, content_type='application/json', body='{"message":"Expired test access"}')
        else:
            route.continue_()
    page.route('**/api/collections*', expire_once)
    with page.expect_response(lambda response: '/api/collections' in response.url and response.status == 401):
        page.get_by_role('link', name='All collections', exact=False).click()
    expect(page.get_by_role('heading', name='Renamed research', exact=True)).to_be_visible()
    assert intercepted[0]
    page.unroute('**/api/collections*')
    page.get_by_role('button', name='Delete Renamed research').click()
    page.get_by_role('button', name='Delete permanently').click()
    expect(page.get_by_role('heading', name='A home for every idea')).to_be_visible()
    page.get_by_role('button', name='Sign out', exact=True).click()
    expect(page).to_have_url(base + '/login')
    page.goto(base + '/collections', wait_until='domcontentloaded')
    expect(page).to_have_url(base + '/login')
    page.get_by_label('Email address').fill(emails[0])
    page.get_by_label('Password', exact=True).fill(password)
    page.get_by_role('button', name='Sign in', exact=True).click()
    expect(page.get_by_role('heading', name='Your collections', exact=True)).to_be_visible()
    assert not errors, errors
    screenshots = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR', '/tmp'))
    page.screenshot(path=str(screenshots / 'documind-phase2-desktop.png'), full_page=True)
    second.goto(base + '/collections', wait_until='domcontentloaded')
    expect(second.get_by_role('heading', name='Your collections', exact=True)).to_be_visible()
    second.screenshot(path=str(screenshots / 'documind-phase2-mobile.png'), full_page=True)
    page.get_by_role('button', name='Sign out', exact=True).click()
    second.get_by_role('button', name='Sign out', exact=True).click()
    browser.close()
    print('PASS: protected routes, registration/login/logout, session restoration, automatic refresh, private collection CRUD, profile, mobile layout, no persistent access tokens, no JavaScript errors.')
    print('Synthetic test accounts (no real documents): ' + ', '.join(emails))
