"""Phase 3 local-only browser smoke: creates synthetic files/accounts; no provider keys.
Requires Playwright and Chrome. DOCUMIND_TEST_URL defaults to http://localhost:5173.
"""
import io
import os
import secrets
import shutil
import tempfile
import zipfile
import zlib
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

BASE = os.environ.get('DOCUMIND_TEST_URL', 'http://localhost:5173')
SUFFIX = secrets.token_hex(8)
PASSWORD = secrets.token_urlsafe(24)
EMAILS = [f'documind-ingestion-smoke-{SUFFIX}-{name}@example.com' for name in ('alice', 'bob')]

def pdf_fixture(scanned=False):
    stream = b'q 100 0 0 100 50 650 cm /Im1 Do Q' if scanned else b'BT /F1 12 Tf 50 700 Td (PDF first page evidence.) Tj ET'
    second = b'BT /F1 12 Tf 50 700 Td (PDF second page: astronomy telescope evidence.) Tj ET'
    objects = [b'<< /Type /Catalog /Pages 2 0 R >>', b'<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 7 0 R >> /XObject << /Im1 8 0 R >> >> /Contents 4 0 R >>',
        b'<< /Length ' + str(len(stream)).encode() + b' >>\nstream\n' + stream + b'\nendstream',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 7 0 R >> >> /Contents 6 0 R >>',
        b'<< /Length ' + str(len(second)).encode() + b' >>\nstream\n' + second + b'\nendstream',
        b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>']
    image = zlib.compress(b'\0\0\0')
    objects.append(b'<< /Type /XObject /Subtype /Image /Width 1 /Height 1 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length ' + str(len(image)).encode() + b' >>\nstream\n' + image + b'\nendstream')
    output = b'%PDF-1.4\n'; offsets = [0]
    for index, obj in enumerate(objects, 1):
        offsets.append(len(output)); output += str(index).encode() + b' 0 obj\n' + obj + b'\nendobj\n'
    xref = len(output)
    output += f'xref\n0 {len(objects)+1}\n0000000000 65535 f \n'.encode()
    for offset in offsets[1:]: output += f'{offset:010d} 00000 n \n'.encode()
    output += f'trailer\n<< /Size {len(objects)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode()
    return output

def docx_fixture():
    output = io.BytesIO()
    with zipfile.ZipFile(output, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('[Content_Types].xml', '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
        archive.writestr('_rels/.rels', '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        archive.writestr('word/document.xml', '<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Policy evidence: annual leave is twenty days.</w:t></w:r></w:p></w:body></w:document>')
    return output.getvalue()

def register(page, email, name):
    page.goto(BASE + '/register', wait_until='domcontentloaded')
    page.get_by_label('Display name').fill(name)
    page.get_by_label('Email address').fill(email)
    page.get_by_label('Password', exact=True).fill(PASSWORD)
    with page.expect_response(lambda r: '/api/auth/register' in r.url and r.request.method == 'POST') as response:
        page.get_by_role('button', name='Create account', exact=True).click()
    assert response.value.status == 201
    expect(page.get_by_role('heading', name='Your collections', exact=True)).to_be_visible()
    return response.value.json()['accessToken']

def authorized(context, access, method, path, **kwargs):
    headers = {'Authorization': 'Bearer ' + access}
    if method != 'get':
        csrf = context.request.get(BASE + '/api/auth/csrf').json()
        headers[csrf['headerName']] = csrf['token']
    return getattr(context.request, method)(BASE + path, headers=headers, **kwargs)

with tempfile.TemporaryDirectory(prefix='documind-browser-fixtures-') as fixture_dir, sync_playwright() as p:
    fixtures = Path(fixture_dir)
    (fixtures / 'evidence.pdf').write_bytes(pdf_fixture())
    (fixtures / 'scan.pdf').write_bytes(pdf_fixture(scanned=True))
    (fixtures / 'policy.docx').write_bytes(docx_fixture())
    (fixtures / 'notes.txt').write_text('Text preview evidence: oceans and weather.\n' * 100, encoding='utf-8')
    (fixtures / 'broken.pdf').write_bytes(b'Not a PDF')
    executable = os.environ.get('CHROME_PATH') or shutil.which('google-chrome') or shutil.which('chromium')
    browser = p.chromium.launch(headless=True, **({'executable_path': executable} if executable else {}), args=['--no-sandbox'])
    owner = browser.new_context(viewport={'width':1440,'height':1100})
    other = browser.new_context(viewport={'width':390,'height':844})
    page = owner.new_page(); errors=[]
    page.on('pageerror', lambda error: errors.append(str(error)))
    access = register(page, EMAILS[0], 'Ingestion Alice'); collection = None
    try:
        page.get_by_role('button', name='New collection', exact=True).click()
        page.get_by_label('Name', exact=True).fill('Ingestion verification')
        page.get_by_role('button', name='Save collection').click()
        page.get_by_role('heading', name='Ingestion verification', exact=True).click()
        expect(page.get_by_role('heading', name='Documents', exact=True)).to_be_visible()
        collection = page.url.rsplit('/',1)[1]
        page.locator('input[type=file]').set_input_files([str(fixtures/name) for name in ('evidence.pdf','policy.docx','notes.txt')])
        expect(page.locator('.document-status').filter(has_text='READY')).to_have_count(3, timeout=60000)
        assert not page.get_by_role('alert').count()
        evidence = page.locator('.document-list > article').filter(has=page.get_by_role('heading', name='evidence.pdf', exact=True))
        evidence.get_by_role('button', name='Inspect text', exact=True).click()
        expect(page.get_by_text('Original PDF page 2', exact=True)).to_be_visible()
        expect(page.locator('.text-inspector')).to_contain_text('astronomy telescope evidence')
        with page.expect_download() as download:
            evidence.get_by_role('button', name='Download original', exact=True).click()
        assert Path(download.value.path()).read_bytes() == (fixtures/'evidence.pdf').read_bytes()
        notes = page.locator('.document-list > article').filter(has=page.get_by_role('heading', name='notes.txt', exact=True))
        notes.get_by_role('button', name='Inspect text', exact=True).click()
        expect(page.get_by_text('Text preview page 1', exact=True).first).to_be_visible()
        with page.expect_download() as download:
            notes.get_by_role('button', name='Download text preview', exact=True).click()
        assert Path(download.value.path()).read_bytes().startswith(b'%PDF-')
        documents = authorized(owner, access, 'get', f'/api/collections/{collection}/documents').json()['items']
        document_ids = {item['name']: item['id'] for item in documents}
        second = other.new_page(); other_access=register(second, EMAILS[1], 'Ingestion Bob')
        for suffix in ('','/file','/file?preview=true','/chunks'):
            assert authorized(other, other_access, 'get', '/api/documents/'+document_ids['evidence.pdf']+suffix).status == 404
        assert authorized(other, other_access, 'delete', '/api/documents/'+document_ids['evidence.pdf']).status == 404
        page.locator('input[type=file]').set_input_files([str(fixtures/'scan.pdf'),str(fixtures/'broken.pdf')])
        expect(page.locator('.document-status').filter(has_text='OCR REQUIRED')).to_have_count(1,timeout=60000)
        expect(page.locator('.document-status').filter(has_text='FAILED')).to_have_count(1,timeout=60000)
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        screenshots = Path(os.environ.get('DOCUMIND_SCREENSHOT_DIR','/tmp'))
        page.screenshot(path=str(screenshots/'documind-phase3-desktop.png'),full_page=True)
        page.set_viewport_size({'width':390,'height':844})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path=str(screenshots/'documind-phase3-mobile.png'),full_page=True)
        page.get_by_role('button',name='Delete document notes.txt',exact=True).click()
        page.get_by_role('button',name='Delete document permanently',exact=True).click()
        expect(page.get_by_role('heading',name='notes.txt',exact=True)).to_have_count(0)
        assert authorized(owner,access,'get','/api/documents/'+document_ids['notes.txt']+'/file').status == 404
        assert authorized(owner,access,'get','/api/documents/'+document_ids['notes.txt']+'/chunks').status == 404
        page.get_by_role('button',name='Delete collection',exact=True).click()
        page.get_by_role('button',name='Delete permanently',exact=True).click()
        expect(page.get_by_role('heading',name='Your collections',exact=True)).to_be_visible()
        assert authorized(owner,access,'get',f'/api/collections/{collection}/documents').status == 404
        assert not errors, errors
        print('PASS: PDF/DOCX/TXT ingestion, original/preview page metadata, original/preview downloads, cross-user denial, FAILED/OCR_REQUIRED statuses, desktop/mobile layout, document and collection deletion.')
    finally:
        if collection:
            cleanup = authorized(owner,access,'delete',f'/api/collections/{collection}')
            assert cleanup.status in (204,404), 'Synthetic collection cleanup failed'
        browser.close()
        print('Synthetic test accounts: ' + ', '.join(EMAILS))
