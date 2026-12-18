"""Real local OCR workflow; requires Playwright, Chrome and Pillow, no paid AI key.

Creates a two-page synthetic PDF with native text on page 1 and raster text on
page 2. Creates two disposable accounts; always deletes the synthetic collection.
"""
import os
from pathlib import Path
import secrets
import shutil
import zlib
from PIL import Image, ImageDraw, ImageFont
from playwright.sync_api import sync_playwright, expect

BASE = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
OUT = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR', 'infra/reports/ocr'))
OUT.mkdir(parents=True, exist_ok=True)
FACT = 'Annual leave is twenty days.'
SUFFIX = secrets.token_hex(8)
EMAILS = [f'documind-ocr-smoke-{SUFFIX}-{person}@example.com' for person in ['alice', 'bob']]


def scan_fixture():
    image = Image.new('RGB', (1600, 2200), 'white')
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf', 48)
    draw.text((130, 220), FACT, fill='black', font=font)
    raster = zlib.compress(image.tobytes())
    native = b'BT /F1 12 Tf 50 700 Td (Java introduction. This page has native PDF text.) Tj ET'
    scanned = b'q 612 0 0 792 0 0 cm /Scan Do Q'
    objects = [b'<< /Type /Catalog /Pages 2 0 R >>',
        b'<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 7 0 R >> >> /Contents 4 0 R >>',
        b'<< /Length ' + str(len(native)).encode() + b' >>\nstream\n' + native + b'\nendstream',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /XObject << /Scan 8 0 R >> >> /Contents 6 0 R >>',
        b'<< /Length ' + str(len(scanned)).encode() + b' >>\nstream\n' + scanned + b'\nendstream',
        b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
        b'<< /Type /XObject /Subtype /Image /Width 1600 /Height 2200 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length ' + str(len(raster)).encode() + b' >>\nstream\n' + raster + b'\nendstream']
    output = b'%PDF-1.4\n'
    offsets = [0]
    for index, item in enumerate(objects, 1):
        offsets.append(len(output))
        output += f'{index} 0 obj\n'.encode() + item + b'\nendobj\n'
    xref = len(output)
    output += f'xref\n0 {len(objects)+1}\n0000000000 65535 f \n'.encode()
    output += b''.join(f'{offset:010d} 00000 n \n'.encode() for offset in offsets[1:])
    output += f'trailer\n<< /Size {len(objects)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode()
    return output


def register(context, email):
    page = context.new_page()
    page.goto(BASE + '/register')
    page.get_by_label('Display name').fill('OCR verification')
    page.get_by_label('Email address').fill(email)
    page.get_by_label('Password', exact=True).fill(secrets.token_urlsafe(24))
    with page.expect_response(lambda response: response.url.endswith('/api/auth/register') and response.request.method == 'POST') as response:
        page.get_by_role('button', name='Create account', exact=True).click()
    assert response.value.status == 201
    csrf = context.request.get(BASE + '/api/auth/csrf').json()
    return page, {'Authorization': 'Bearer ' + response.value.json()['accessToken'], csrf['headerName']: csrf['token']}


with sync_playwright() as p:
    browser = p.chromium.launch(headless=True, executable_path=os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium'), args=['--no-sandbox'])
    owner = browser.new_context(viewport={'width': 1440, 'height': 1000})
    other = browser.new_context()
    page, headers = register(owner, EMAILS[0])
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    collection = None
    try:
        created = owner.request.post(BASE + '/api/collections', headers=headers, data={'name': 'Synthetic scanned Java notes'})
        assert created.status == 201
        collection = created.json()['id']
        original = scan_fixture()
        page.goto(BASE + f'/collections/{collection}')
        page.locator('input[type=file]').set_input_files({'name': 'scanned-policy.pdf', 'mimeType': 'application/pdf', 'buffer': original})
        expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(1, timeout=90000)
        expect(page.locator('.document-list')).to_contain_text('1 OCR-recognized page')
        docs = owner.request.get(BASE + f'/api/collections/{collection}/documents', headers=headers).json()
        document = docs['items'][0]
        assert document['pageCount'] == 2 and document['ocrPageCount'] == 1 and document['pageKind'] == 'ORIGINAL_PDF'
        doc_id = document['id']
        native = owner.request.get(BASE + f'/api/documents/{doc_id}/pages/1', headers=headers).json()
        recognized = owner.request.get(BASE + f'/api/documents/{doc_id}/pages/2', headers=headers).json()
        assert native['textSource'] == 'PDF_TEXT' and 'Java introduction' in native['text']
        assert recognized['textSource'] == 'OCR' and FACT in recognized['text']
        assert 50 <= recognized['ocrConfidence'] <= 100
        page.get_by_label('Question', exact=True).fill('How many days of annual leave?')
        page.get_by_role('button', name='Ask question', exact=True).click()
        expect(page.get_by_label('Validated sources', exact=True)).to_contain_text('scanned-policy.pdf')
        page.get_by_role('button', name='Open cited page', exact=True).click()
        viewer = page.get_by_role('dialog', name='Source viewer')
        expect(viewer.locator('input[type=number]')).to_have_value('2')
        expect(viewer.get_by_role('note')).to_contain_text('OCR-recognized text may contain errors')
        viewer.locator('.source-page-text summary').click()
        expect(viewer.locator('.source-page-text')).to_contain_text(FACT)
        page.screenshot(path=str(OUT / 'ocr-source-desktop.png'), full_page=True)
        page.set_viewport_size({'width': 390, 'height': 844})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path=str(OUT / 'ocr-source-mobile.png'), full_page=True)
        viewer.get_by_role('button', name='Close source viewer', exact=True).click()
        with page.expect_download() as download:
            page.get_by_role('button', name='Download original', exact=True).click()
        assert Path(download.value.path()).read_bytes() == original
        _, other_headers = register(other, EMAILS[1])
        for suffix in ['', '/chunks', '/pages/2', '/pages/2/image']:
            assert other.request.get(BASE + f'/api/documents/{doc_id}' + suffix, headers=other_headers).status == 404
        assert other.request.post(BASE + f'/api/documents/{doc_id}/retry', headers=other_headers).status == 404
        assert not errors, errors
        print('PASS: real local Tesseract OCR on image-only page 2 of mixed PDF; native page 1 unchanged; READY/indexed OCR count; stored recognized text/confidence; grounded mock answer with valid original-page citation; source image/transcript/OCR warning; original download unchanged; cross-user denial; desktop/mobile without overflow or JS errors. This is a clean printed-English fixture, not a general OCR or live-model quality score.')
    finally:
        if collection:
            cleanup = owner.request.delete(BASE + f'/api/collections/{collection}', headers=headers)
            assert cleanup.status in (204, 404), cleanup.text()
        browser.close()
        print('Synthetic test accounts: ' + ', '.join(EMAILS))
