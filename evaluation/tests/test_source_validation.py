"""Audit logic fixtures; actual canonical-source validation is recorded by the smoke run."""
import copy
from uuid import uuid4
import unittest
from test_evaluation import DATASET
from documind_eval.core import EvaluationError
from documind_eval.validation import audit_sources


def fake_sources():
    documents={str(uuid4()):doc for doc in DATASET['documents']}
    collection=str(uuid4());pages={};chunks={}
    for doc_id,doc in documents.items():
        passages={page:[] for page in range(1,doc['pageCount']+1)}
        for case in DATASET['cases']:
            for evidence in case['referenceEvidence']+case['reviewEvidence']:
                if evidence['document']==doc['name'] and evidence['quote'] not in passages[evidence['page']]:
                    passages[evidence['page']].append(evidence['quote'])
        for page,quotes in passages.items():
            text='\n'.join(quotes) or 'Fixture text'
            pages[(doc_id,page)]={'documentId':doc_id,'page':page,'pageCount':doc['pageCount'],'pageKind':doc['pageKind'],'text':text,'textTruncated':False}
        chunks[doc_id]=[{'id':str(uuid4()),'documentId':doc_id,'collectionId':collection,'pageStart':page,'pageEnd':page,'text':view['text']} for (id,page),view in pages.items() if id==doc_id]
    class Client:
        def request(self,method,path):
            parts=path.split('/');id=parts[3]
            if parts[4]=='pages':return pages[(id,int(parts[5]))]
            return {'items':chunks[id],'total':len(chunks[id])}
    return Client(),{'collectionId':collection,'documents':documents},pages,chunks


class SourceValidationTests(unittest.TestCase):
    def test_every_case_and_all_formats_have_auditable_grounding(self):
        client,manifest,pages,chunks=fake_sources();audit=audit_sources(client,DATASET,manifest)
        self.assertEqual(60,audit['caseCount']);self.assertEqual(7,audit['pageCount'])
        self.assertEqual(9,sum(row['multipleChunksVerified'] for row in audit['cases']))
        self.assertEqual(57,sum(len(row['verifiedEvidence']) for row in audit['cases']))
        self.assertTrue(all(row['status']=='SOURCE_CHECKED' and row['expectedAnswer'] for row in audit['cases']))
        self.assertTrue(all(row['reviewedPageCount']==(0 if row['category']=='empty' else 7) for row in audit['cases']))

    def test_invented_quote_fails_before_evaluation(self):
        client,manifest,pages,chunks=fake_sources();dataset=copy.deepcopy(DATASET)
        dataset['cases'][0]['referenceEvidence'][0]['quote']='Annual leave is nine hundred days.'
        with self.assertRaisesRegex(EvaluationError,'canonical document/page'):audit_sources(client,dataset,manifest)

    def test_incomplete_source_pages_and_foreign_chunks_are_rejected(self):
        for kind in ['truncated','foreign']:
            client,manifest,pages,chunks=fake_sources()
            if kind=='truncated':next(iter(pages.values()))['textTruncated']=True
            else:next(iter(chunks.values()))[0]['collectionId']=str(uuid4())
            with self.subTest(kind=kind),self.assertRaises(EvaluationError):audit_sources(client,DATASET,manifest)

    def test_claimed_multiple_chunks_rejected_when_one_chunk_contains_all_evidence(self):
        client,manifest,pages,chunks=fake_sources()
        doc_id=next(id for id,doc in manifest['documents'].items() if doc['name']=='service-notes.txt')
        original=chunks[doc_id];merged=dict(original[0],pageEnd=2,text='\n'.join(c['text'] for c in original));chunks[doc_id]=[merged]
        with self.assertRaisesRegex(EvaluationError,'one stored chunk'):audit_sources(client,DATASET,manifest)


if __name__=='__main__':unittest.main()
