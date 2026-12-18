"""Isolated fresh-install acceptance with synthetic documents, backup and restore checks.
Creates its own Compose project, secrets and volumes; always removes only that project.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tarfile
import time
from uuid import uuid4
import urllib.request

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'evaluation'))
from documind_eval.client import ApiClient,ApiFailure
from documind_eval.core import ABSTENTION,normalized,write_json
from init_env import create_env
from backup import backup,sha256


def free_port():
    with socket.socket() as sock:sock.bind(('127.0.0.1',0));return sock.getsockname()[1]


def wait_health(url):
    deadline=time.monotonic()+150
    while True:
        try:
            with urllib.request.urlopen(url+'/api/health',timeout=4) as response:
                data=json.loads(response.read());assert data=={'status':'UP','database':'UP','vectorExtension':'UP'};return
        except (OSError,AssertionError):
            if time.monotonic()>deadline:raise RuntimeError('Service readiness deadline exceeded') from None
            time.sleep(1)


def run(output):
    output=Path(output).resolve();output.mkdir(parents=True,exist_ok=False);os.chmod(output,0o700)
    project='documind-acceptance-'+uuid4().hex[:10];ports=[]
    while len(ports)<3:
        port=free_port()
        if port not in ports:ports.append(port)
    env=output/'fresh.env';create_env(env,*ports)
    command=['docker','compose','--env-file',str(env),'-p',project,'-f',str(ROOT/'infra/compose.yaml')]
    api_base=f'http://localhost:{ports[1]}';web_base=f'http://localhost:{ports[2]}'
    report={'schemaVersion':1,'mode':'mock_acceptance','project':project,'checks':{},'status':'RUNNING',
        'limitations':['Real provider/judge connectivity and semantic quality not measured.','TLS gateway and public hostile-document isolation are not certified.']}
    def check(name):report['checks'][name]='PASS';write_json(output/'acceptance.json',report);print(name+': PASS',flush=True)
    def failure(client,method,path,status,body=None):
        try:client.request(method,path,body)
        except ApiFailure as error:assert error.status==status,(path,error.status);return
        raise AssertionError('Expected safe denial')
    descriptor=os.open(output/'compose.log',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(descriptor,'wb') as log:
        def compose(*args,input=None,capture=False):
            result=subprocess.run(command+list(args),input=input,stdout=subprocess.PIPE if capture else log,stderr=log,check=True)
            return result.stdout
        try:
            compose('up','--build','-d');wait_health(api_base);wait_health(web_base);check('fresh_secret_env_migrations_and_health')
            with urllib.request.urlopen(web_base) as response:
                assert response.headers['X-Frame-Options']=='DENY' and response.headers['Referrer-Policy']=='no-referrer'
                csp=response.headers['Content-Security-Policy'];assert "script-src 'self'" in csp and "'unsafe-inline'" not in csp
            check('built_spa_security_headers')
            owner=ApiClient(api_base);other=ApiClient(api_base);tag=uuid4().hex
            owner.register_fixture('owner-'+tag+'@example.test','Acceptance!'+secrets.token_urlsafe(20))
            other.register_fixture('other-'+tag+'@example.test','Acceptance!'+secrets.token_urlsafe(20))
            collection=owner.request('POST','/api/collections',{'name':'Fresh acceptance sources'})['id']
            failure(other,'GET','/api/collections/'+collection,404)
            failure(other,'POST',f'/api/collections/{collection}/questions',404,{'question':'Private evidence?'})
            assert other.request('GET','/api/collections')['total']==0;check('authentication_and_collection_isolation')
            dataset=json.loads((ROOT/'evaluation/datasets/curated-v1.json').read_text());docs={}
            for definition in dataset['documents']:
                path=ROOT/'evaluation/datasets'/definition['file'];view=owner.upload(collection,path,definition['mime']);id=view['id'];deadline=time.monotonic()+90
                while view['status'] in ('QUEUED','PROCESSING'):
                    if time.monotonic()>deadline:raise RuntimeError('Ingestion deadline')
                    time.sleep(.4);view=owner.request('GET','/api/documents/'+id)
                assert view['status']=='READY' and view['pageCount']==definition['pageCount'] and view['pageKind']==definition['pageKind']
                docs[definition['name']]=id
                failure(other,'GET','/api/documents/'+id,404);failure(other,'DELETE','/api/documents/'+id,404)
                failure(other,'GET',f'/api/documents/{id}/file',404);failure(other,'GET',f'/api/documents/{id}/pages/1',404)
            check('pdf_docx_txt_ingestion_real_pages_and_document_isolation')
            def ask(question):return owner.request('POST',f'/api/collections/{collection}/questions',{'question':question})
            for question,name,page in [('What is the Java runtime version?','beacon-handbook.pdf',4),('What do the documents say about ZXQ491 deployment?','operations.docx',1),('What is the calibration interval?','service-notes.txt',2)]:
                answer=ask(question);assert answer['status']=='ANSWERED' and answer['developmentMode']
                citation=next(c for c in answer['citations'] if c['documentId']==docs[name])
                assert citation['pageStart']==page==citation['pageEnd']
                text=owner.request('GET',f'/api/documents/{docs[name]}/pages/{page}')['text']
                assert normalized(citation['excerpt']) in normalized(text)
                assert citation['rerankScore'] is None and answer['retrieval']['strategy']=='HYBRID_RRF'
            unknown=ask("What is the chief executive officer's birthday?");assert unknown['status']=='ABSTAINED' and unknown['answer']==ABSTENTION and not unknown['citations']
            check('mock_hybrid_generation_canonical_citations_and_exact_abstention')
            for name,page in [('beacon-handbook.pdf',4),('service-notes.txt',2)]:
                request=urllib.request.Request(api_base+f'/api/documents/{docs[name]}/pages/{page}/image',headers={'Authorization':'Bearer '+owner.token})
                with owner.opener.open(request,timeout=30) as response:assert response.headers['Content-Type'].startswith('image/png') and response.read(8)==b'\x89PNG\r\n\x1a\n'
            check('authenticated_actual_source_page_pngs')
            chat=owner.request('POST',f'/api/collections/{collection}/chats',{'title':'Acceptance conversation'})['id']
            turn=owner.request('POST',f'/api/chats/{chat}/messages',{'clientRequestId':str(uuid4()),'content':'How many days is annual leave?'})
            assert turn['assistant']['answer']['status']=='ANSWERED';assistant=turn['assistant']['id']
            owner.request('POST',f'/api/messages/{assistant}/feedback',{'rating':1,'reason':'Synthetic acceptance'})
            messages=owner.request('GET',f'/api/chats/{chat}/messages')['items'];assert len(messages)==2 and messages[-1]['feedback']['rating']==1
            failure(other,'GET',f'/api/chats/{chat}',404);failure(other,'POST',f'/api/messages/{assistant}/feedback',404,{'rating':1});check('saved_history_feedback_and_chat_isolation')
            failure(owner,'GET','/api/evaluation/configuration',404)
            failure(owner,'POST',f'/api/collections/{collection}/evaluation/questions',404,{'question':'Annual leave?'})
            failure(owner,'POST','/api/collections',413,{'name':'x'*65537});check('disabled_evaluation_and_request_size_limit')
            # Raw percent-encoded aliases must hit the same decoded auth budget before DTO/password work.
            csrf=owner.request('GET','/api/auth/csrf',authenticate=False);statuses=[]
            for attempt in range(11):
                request=urllib.request.Request(api_base+'/api/auth/%72egister',data=b'{}',method='POST',headers={'Content-Type':'application/json',csrf['headerName']:csrf['token']})
                try:
                    with owner.opener.open(request,timeout=10) as response:statuses.append(response.status)
                except urllib.error.HTTPError as error:statuses.append(error.code)
            assert 400 in statuses and statuses[-1]==429 and 201 not in statuses
            check('encoded_auth_paths_cannot_bypass_throttling')
            # Quiesce the app; verify both artifacts, then restore the database into a separate disposable DB.
            manifest=backup(env,project,output/'backup');wait_health(api_base);wait_health(web_base)
            for name,metadata in manifest['files'].items():assert sha256(output/'backup'/name)==metadata['sha256']
            compose('exec','-T','db','sh','-c','createdb -U "$POSTGRES_USER" documind_restore')
            with (output/'backup/database.dump').open('rb') as stream:
                subprocess.run(command+['exec','-T','db','sh','-c','pg_restore --no-owner --no-privileges -U "$POSTGRES_USER" -d documind_restore'],stdin=stream,stdout=log,stderr=log,check=True)
            sql="SELECT (SELECT count(*) FROM documents),(SELECT count(*) FROM document_chunks),(SELECT count(*) FROM chat_messages),(SELECT count(*) FROM message_feedback),(SELECT max(version::int) FROM flyway_schema_history WHERE success);"
            restored=compose('exec','-T','db','sh','-c','psql -U "$POSTGRES_USER" -d documind_restore -At -c '+"'"+sql+"'",capture=True).decode().strip().split('|')
            assert [int(n) for n in restored[:1]+restored[2:]]==[3,2,1,7] and int(restored[1])>0
            with tarfile.open(output/'backup/documents.tar') as archive:
                members={member.name:member for member in archive.getmembers() if member.isfile()}
                assert all(member.isdir() or member.isfile() for member in archive.getmembers())
                for definition in dataset['documents']:
                    member=members[f'uploads/{docs[definition["name"]]}/source'];data=archive.extractfile(member).read()
                    assert hashlib.sha256(data).hexdigest()==definition['sha256']
            report['backupRestore']={'restoredDocuments':3,'restoredChunks':int(restored[1]),'restoredMessages':2,'restoredFeedback':1,'schemaVersion':7,'sourceChecksumsVerified':3,
                'scope':'Database restored in isolated DB; complete source archive checked against corpus hashes, not a remote disaster-recovery failover.'}
            check('quiesced_database_and_files_backup_restore_integrity')
            # Verify bounded HTTP-level dependency failure and recovery without touching the main project's DB.
            compose('stop','db')
            failure(ApiClient(api_base,owner.token),'GET','/api/health',503)
            compose('start','db');wait_health(api_base);wait_health(web_base);check('safe_database_outage_and_recovery')
            owner.request('DELETE','/api/documents/'+docs['beacon-handbook.pdf'])
            redacted=owner.request('GET',f'/api/chats/{chat}/messages')['items'][-1]
            assert redacted['status']=='SOURCE_REMOVED' and redacted['feedback'] is None and 'twenty days' not in redacted['content']
            assert ask('How many days is annual leave?')['answer']==ABSTENTION
            owner.request('DELETE','/api/collections/'+collection);failure(owner,'GET',f'/api/chats/{chat}',404)
            check('source_redaction_deletion_and_later_abstention')
            report['status']='PASS'
        except Exception as error:
            report['status']='FAIL';report['failureCategory']=type(error).__name__;raise
        finally:
            # These volumes were created only by this script's unique project name.
            cleanup=subprocess.run(command+['down','-v','--remove-orphans'],stdout=log,stderr=log)
            report['isolatedProjectRemoved']=cleanup.returncode==0
            write_json(output/'acceptance.json',report)
    return report


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--output',type=Path,required=True);args=parser.parse_args()
    try:
        result=run(args.output)
        if result['status']!='PASS' or not result['isolatedProjectRemoved']:raise RuntimeError('Incomplete acceptance cleanup')
        print('Isolated fresh-install acceptance PASS; mock checks only; private artifacts retained.',flush=True)
    except Exception as error:parser.exit(2,f'Acceptance failed ({type(error).__name__}); inspect private reports. No credentials or provider bodies were printed.\n')
