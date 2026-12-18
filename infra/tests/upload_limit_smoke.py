"""Local-stack regression for the real 30 MiB upload boundary, including nginx.

Creates one synthetic account/collection. Always deletes its collection; prints the
exact disposable account email for guarded cleanup after successful verification.
"""
import os
from pathlib import Path
import secrets
import shutil
import tempfile

from playwright.sync_api import expect, sync_playwright

BASE = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
OUT = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR', 'infra/reports/upload-30mib'))
OUT.mkdir(parents=True, exist_ok=True)
LIMIT = 30 * 1024 * 1024
EMAIL = f'documind-upload-limit-{secrets.token_hex(8)}@example.com'


def boundary_pdf():
    text = b'BT /F1 12 Tf 50 700 Td (Java inheritance lets a subclass extend a superclass.) Tj ET'
    objects = [b'<< /Type /Catalog /Pages 2 0 R >>',
               b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
               b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>',
               b'<< /Length ' + str(len(text)).encode() + b' >>\nstream\n' + text + b'\nendstream',
               b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>']
    result = b'%PDF-1.4\n'
    offsets = [0]
    for index, obj in enumerate(objects, 1):
        offsets.append(len(result))
        result += f'{index} 0 obj\n'.encode() + obj + b'\nendobj\n'
    xref = len(result)
    result += b'xref\n0 6\n0000000000 65535 f \n'
    result += b''.join(f'{offset:010d} 00000 n \n'.encode() for offset in offsets[1:])
    result += f'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode()
    marker = result.rfind(b'\nstartxref')
    padding = LIMIT - len(result)
    # Legal comment before startxref; original object/xref offsets and page text remain valid.
    result = result[:marker] + b'\n%' + b' ' * (padding - 3) + b'\n' + result[marker:]
    assert len(result) == LIMIT
    return result


with tempfile.TemporaryDirectory(prefix='documind-upload-limit-') as folder, sync_playwright() as p:
    book = boundary_pdf()
    path = Path(folder, 'java-boundary.pdf')
    path.write_bytes(book)
    over = Path(folder, 'java-over-limit.pdf')
    over.write_bytes(book + b'\n')
    browser = p.chromium.launch(headless=True,
        executable_path=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium'),
        args=['--no-sandbox'])
    context = browser.new_context(viewport={'width': 1440, 'height': 1000})
    page = context.new_page()
    errors, uploads = [], []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('request', lambda request: uploads.append(request.url)
            if request.method == 'POST' and request.url.endswith('/documents') else None)
    collection = None
    headers = {}
    try:
        page.goto(BASE + '/register')
        page.get_by_label('Display name').fill('Upload Boundary Test')
        page.get_by_label('Email address').fill(EMAIL)
        page.get_by_label('Password', exact=True).fill(secrets.token_urlsafe(24))
        with page.expect_response(lambda r: r.url.endswith('/api/auth/register') and r.request.method == 'POST') as response:
            page.get_by_role('button', name='Create account', exact=True).click()
        assert response.value.status == 201
        csrf = context.request.get(BASE + '/api/auth/csrf').json()
        headers = {'Authorization': 'Bearer ' + response.value.json()['accessToken'], csrf['headerName']: csrf['token']}
        created = context.request.post(BASE + '/api/collections', headers=headers,
                                       data={'name': 'Java upload boundary test', 'description': 'Synthetic size regression'})
        assert created.status == 201, created.text()
        collection = created.json()['id']
        endpoint = BASE + f'/api/collections/{collection}/documents'
        page.goto(BASE + f'/collections/{collection}')
        expect(page.locator('.upload-zone')).to_contain_text('30 MiB per file')
        with page.expect_response(lambda r: r.url == endpoint and r.request.method == 'POST', timeout=60000) as accepted:
            page.locator('input[type=file]').set_input_files(str(path))
        assert accepted.value.status == 202, accepted.value.text()
        document = accepted.value.json()
        assert document['size'] == LIMIT
        expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(1, timeout=90000)
        page.get_by_role('button', name='Inspect text', exact=True).click()
        expect(page.locator('.text-inspector')).to_contain_text('Java inheritance')
        with page.expect_download() as download:
            page.get_by_role('button', name='Download original', exact=True).click()
        assert Path(download.value.path()).read_bytes() == book
        # Frontend must reject one byte over without sending an upload request.
        previous = len(uploads)
        page.locator('input[type=file]').set_input_files(str(over))
        expect(page.get_by_role('alert')).to_contain_text('exceeds the 30 MiB limit')
        assert len(uploads) == previous
        # Bypassing the frontend must still fail at Spring's actual multipart boundary.
        rejected = context.request.post(endpoint, headers=headers, timeout=60000,
            multipart={'file': {'name': 'too-large.pdf', 'mimeType': 'application/pdf', 'buffer': book + b'\n'}})
        assert rejected.status == 413, rejected.text()
        assert rejected.json() == {'code': 'FILE_TOO_LARGE', 'message': 'Files are limited to 30 MiB.'}
        # A request above nginx's 31 MiB total-body allowance has the same safe response.
        edge = context.request.post(endpoint, headers=headers, timeout=60000,
            multipart={'file': {'name': 'edge-too-large.pdf', 'mimeType': 'application/pdf', 'buffer': b' ' * (32 * 1024 * 1024)}})
        assert edge.status == 413, edge.text()
        assert edge.json() == rejected.json()
        listing = context.request.get(endpoint, headers=headers).json()
        assert listing['total'] == 1
        page.screenshot(path=str(OUT / 'upload-limit-desktop.png'), full_page=True)
        page.set_viewport_size({'width': 390, 'height': 844})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path=str(OUT / 'upload-limit-mobile.png'), full_page=True)
        assert not errors, errors
        print('PASS: exact 30 MiB PDF uploaded through UI/nginx/Spring, indexed READY, text extracted, original download identical; UI and real server reject 30 MiB + 1 byte; nginx rejects >31 MiB; no rejected document stored; desktop/mobile and no JS errors.')
    finally:
        if collection:
            result = context.request.delete(BASE + '/api/collections/' + collection, headers=headers)
            assert result.status in (204, 404), result.text()
        browser.close()
        print('Synthetic test account: ' + EMAIL)
