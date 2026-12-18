"""Audit every curated case against actual canonical pages and stored chunks.
Literal source membership is verified mechanically. Semantic answerability/absence remains
an explicitly documented manual corpus review, not a claim made by a string matcher.
"""
from .core import EvaluationError, digest, normalized


def audit_sources(client, dataset, manifest):
    pages = {}
    chunks = []
    page_fingerprints = []
    for document_id, doc in manifest['documents'].items():
        for page in range(1, doc['pageCount'] + 1):
            view = client.request('GET', f'/api/documents/{document_id}/pages/{page}')
            if (view.get('documentId') != document_id or view.get('page') != page
                    or view.get('pageKind') != doc['pageKind'] or view.get('pageCount') != doc['pageCount']
                    or view.get('textTruncated') or not isinstance(view.get('text'), str)):
                raise EvaluationError('Canonical source page is incomplete or has unexpected metadata.')
            pages[(doc['name'], page)] = normalized(view['text'])
            page_fingerprints.append({'document': doc['name'], 'page': page,
                'documentSha256': doc['sha256'], 'pageTextSha256': digest(view['text'])})
        offset = 0
        while True:
            view = client.request('GET', f'/api/documents/{document_id}/chunks?page={offset}&size=100')
            if not isinstance(view.get('items'), list) or type(view.get('total')) is not int or view['total'] > 5000:
                raise EvaluationError('Invalid bounded source chunk listing.')
            for chunk in view['items']:
                if chunk.get('documentId') != document_id or chunk.get('collectionId') != manifest['collectionId']:
                    raise EvaluationError('Source review encountered a foreign chunk.')
                chunks.append(dict(chunk, documentName=doc['name']))
            if (offset + 1) * 100 >= view['total']:
                break
            if not view['items']:
                raise EvaluationError('Incomplete source chunk pagination.')
            offset += 1

    rows = []
    for case in dataset['cases']:
        verified = []
        supporting_chunks = []
        for field in ('referenceEvidence', 'reviewEvidence'):
            for reference in case[field]:
                quote = normalized(reference['quote'])
                if quote not in pages[(reference['document'], reference['page'])]:
                    raise EvaluationError('Curated source quote does not match its canonical document/page: ' + case['id'])
                matches = {chunk['id'] for chunk in chunks
                    if chunk['documentName'] == reference['document']
                    and chunk['pageStart'] <= reference['page'] <= chunk['pageEnd']
                    and quote in normalized(chunk['text'])}
                if not matches:
                    raise EvaluationError('Curated source quote is absent from stored chunks: ' + case['id'])
                verified.append({'kind': field, **reference, 'matchingChunkCount': len(matches)})
                if field == 'referenceEvidence':
                    supporting_chunks.append(matches)
        if case['requiresMultipleChunks'] and (len(supporting_chunks) < 2 or set.intersection(*supporting_chunks)):
            raise EvaluationError('Claimed multi-chunk case can be answered by one stored chunk: ' + case['id'])
        rows.append({'id': case['id'], 'category': case['category'], 'answerable': case['answerable'],
            'expectedAnswer': case['expectedAnswer'], 'review': case['review'], 'verifiedEvidence': verified,
            'reviewedPageCount': len(pages) if case['scope'] == 'corpus' else 0,
            'multipleChunksVerified': case['requiresMultipleChunks'], 'status': 'SOURCE_CHECKED'})
    return {'schemaVersion': 1, 'datasetSha256': digest(dataset), 'caseCount': len(rows),
        'pageCount': len(pages), 'chunkCount': len(chunks), 'pages': page_fingerprints, 'cases': rows,
        'limitations': ['Quote/page/chunk membership is mechanically verified.',
            'Semantic synthesis, contradiction and absence are documented manual source reviews, not automatically proven ground truth.',
            'No real-model answer or Ragas quality is measured by this source audit.']}
