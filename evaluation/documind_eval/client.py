"""Small owner-authenticated HTTP collector; no API/judge credentials are serialized."""
from __future__ import annotations
import http.cookiejar
import json
import math
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from uuid import uuid4
from .core import EvaluationError,canonical,digest,normalized,trace_errors,uuid,validate_target,write_json

class ApiFailure(EvaluationError):
    def __init__(self,status,code='HTTP_ERROR'):
        self.status=status;self.code=code if isinstance(code,str) and re.fullmatch('[A-Z_0-9]+',code) else 'HTTP_ERROR'
        super().__init__(f'Application request failed: HTTP {status}, {self.code}. No response body or credentials are logged.')

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None

def checked_url(value):
    parsed=urllib.parse.urlsplit(value)
    if not parsed.hostname or parsed.username or parsed.password or parsed.query or parsed.fragment or parsed.scheme not in ('http','https'):raise EvaluationError('Use a credential-free HTTP(S) base URL without query/fragment.')
    if parsed.scheme=='http' and parsed.hostname not in ('localhost','127.0.0.1','::1'):raise EvaluationError('HTTP is allowed only for loopback; use HTTPS remotely.')
    return value.rstrip('/')

class ApiClient:
    def __init__(self,base,token=None,timeout=240):
        self.base=checked_url(base);self.token=token;self.timeout=timeout;self.can_refresh=False
        self.opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),NoRedirect())
    def request(self,method,path,body=None,content_type='application/json',authenticate=True,retry_auth=True):
        payload=None if body is None else body if isinstance(body,bytes) else canonical(body).encode()
        headers={'Accept':'application/json'}
        if payload is not None:headers['Content-Type']=content_type
        if authenticate and self.token:headers['Authorization']='Bearer '+self.token
        if path in ('/api/auth/login','/api/auth/register','/api/auth/refresh','/api/auth/logout') and method=='POST':
            csrf=self.request('GET','/api/auth/csrf',authenticate=False);headers[csrf['headerName']]=csrf['token']
        request=urllib.request.Request(self.base+path,data=payload,headers=headers,method=method)
        try:
            with self.opener.open(request,timeout=self.timeout) as response:
                raw=response.read(2*1024*1024+1)
                if len(raw)>2*1024*1024:raise EvaluationError('Application JSON response exceeds 2 MiB.')
                return None if response.status==204 else json.loads(raw)
        except urllib.error.HTTPError as error:
            if error.code==401 and authenticate and retry_auth and self.can_refresh:
                self.token=self.request('POST','/api/auth/refresh',{},authenticate=False)['accessToken']
                return self.request(method,path,body,content_type,authenticate,retry_auth=False)
            try:code=json.loads(error.read(8192)).get('code','HTTP_ERROR')
            except (ValueError,AttributeError):code='HTTP_ERROR'
            raise ApiFailure(error.code,code) from None
        except (urllib.error.URLError,TimeoutError,OSError,UnicodeError,json.JSONDecodeError) as error:raise EvaluationError(f'Application transport/JSON failure ({type(error).__name__}); credentials and bodies withheld.') from None
    def login(self,email,password):
        self.token=self.request('POST','/api/auth/login',{'email':email,'password':password},authenticate=False)['accessToken'];self.can_refresh=True
    def register_fixture(self,email,password):
        self.token=self.request('POST','/api/auth/register',{'email':email,'password':password,'displayName':'Evaluation fixture'},authenticate=False)['accessToken'];self.can_refresh=True
    def upload(self,collection,file,mime):
        boundary='documind-eval-'+uuid4().hex
        data=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{file.name}"\r\nContent-Type: {mime}\r\n\r\n').encode()+file.read_bytes()+f'\r\n--{boundary}--\r\n'.encode()
        return self.request('POST',f'/api/collections/{collection}/documents',data,f'multipart/form-data; boundary={boundary}')

def from_environment(base):
    client=ApiClient(base,os.environ.get('DOCUMIND_EVAL_ACCESS_TOKEN'))
    if not client.token:
        email=os.environ.get('DOCUMIND_EVAL_EMAIL');password=os.environ.get('DOCUMIND_EVAL_PASSWORD')
        if not email or not password:raise EvaluationError('Set DOCUMIND_EVAL_ACCESS_TOKEN or a dedicated DOCUMIND_EVAL_EMAIL/DOCUMIND_EVAL_PASSWORD.')
        client.login(email,password)
    return client

def verify_manifest(client,dataset,manifest):
    if manifest.get('schemaVersion')!=1 or not manifest.get('managed') or manifest.get('datasetSha256')!=digest(dataset) or not uuid(manifest.get('ownerId')):raise EvaluationError('Manifest does not match this managed dataset.')
    me=client.request('GET','/api/auth/me')
    if me['id']!=manifest['ownerId']:raise EvaluationError('Manifest belongs to a different user.')
    for key in ('collectionId','emptyCollectionId'):
        if not uuid(manifest.get(key)):raise EvaluationError('Invalid manifest collection ID.')
        collection=client.request('GET','/api/collections/'+manifest[key])
        if collection['name']!=manifest['collectionNames'][key]:raise EvaluationError('Collection identity changed; refusing to touch unrelated work.')
    actual=client.request('GET',f'/api/collections/{manifest["collectionId"]}/documents?size=100')['items']
    expected=manifest['documents']
    if set(item['id'] for item in actual)!=set(expected) or len(actual)!=len(dataset['documents']):raise EvaluationError('Evaluation collection changed or contains unexpected documents.')
    for item in actual:
        doc=expected[item['id']]
        if item['status']!='READY' or item['name']!=doc['name'] or item['pageCount']!=doc['pageCount'] or item['pageKind']!=doc['pageKind']:raise EvaluationError('Evaluation source identity/readiness/pages changed.')
    if client.request('GET',f'/api/collections/{manifest["emptyCollectionId"]}/documents')['total']!=0:raise EvaluationError('The managed empty collection is no longer empty.')

def prepare(client,dataset,dataset_path,output,timeout=180,target='mock'):
    metadata=client.request('GET','/api/evaluation/configuration');validate_target({'answer':metadata},target)
    me=client.request('GET','/api/auth/me');tag=uuid4().hex;created=[]
    manifest={'schemaVersion':1,'managed':True,'ownerId':me['id'],'datasetSha256':digest(dataset),'collectionNames':{},'documents':{}}
    try:
        for key,suffix in [('collectionId','corpus'),('emptyCollectionId','empty')]:
            name=f'DocuMind evaluation {tag} {suffix}'
            collection=client.request('POST','/api/collections',{'name':name,'description':'Synthetic managed evaluation corpus. Delete using its matching manifest.'})
            created.append(collection['id']);manifest[key]=collection['id'];manifest['collectionNames'][key]=name
        for doc in dataset['documents']:
            uploaded=client.upload(manifest['collectionId'],dataset_path.parent/doc['file'],doc['mime']);deadline=time.monotonic()+timeout
            while True:
                view=client.request('GET','/api/documents/'+uploaded['id'])
                if view['status']=='READY':break
                if view['status'] not in ('QUEUED','PROCESSING'):raise EvaluationError('Fixture ingestion did not reach READY; no evaluation results were generated.')
                if time.monotonic()>deadline:raise EvaluationError('Fixture ingestion deadline exceeded.')
                time.sleep(0.5)
            if view['pageKind']!=doc['pageKind'] or view['pageCount']!=doc['pageCount']:raise EvaluationError('Canonical fixture page metadata differs from curated references.')
            manifest['documents'][view['id']]=dict(doc)
        from .validation import audit_sources
        verify_manifest(client,dataset,manifest)
        audit=audit_sources(client,dataset,manifest)
        write_json(Path(output).with_name('source-validation.json'),audit)
        write_json(output,manifest);return manifest
    except Exception:
        failed=[]
        for collection in created:
            try:client.request('DELETE','/api/collections/'+collection)
            except EvaluationError:failed.append(collection)
        if failed:write_json(Path(output).with_name('prepare-cleanup-needed.json'),{'collections':failed,'reason':'Preparation failed; owned synthetic collection cleanup needs retry.'})
        raise

def collect(client,dataset,manifest,target,output,label='evaluation',pace=6.2):
    if target not in ('mock','real') or not math.isfinite(pace) or pace<0 or pace>60:raise EvaluationError('Select mock/real collection target and a bounded pacing interval.')
    metadata=client.request('GET','/api/evaluation/configuration');validate_target({'answer':metadata},target)
    pace=max(pace,60/metadata['configuration']['rag']['requestsPerMinute']+0.2)
    verify_manifest(client,dataset,manifest)
    snapshot={'schemaVersion':1,'target':target,'label':label,'datasetSha256':digest(dataset),'ownerId':manifest['ownerId'],
              'collectionId':manifest['collectionId'],'emptyCollectionId':manifest['emptyCollectionId'],'documents':manifest['documents'],'cases':[],'complete':False}
    configuration=metadata['configuration'];identity={field:metadata[field] for field in ('llmProvider','llmModel','embeddingProvider','embeddingModel','developmentMode','strategy','rerankProvider','rerankModel')}
    for index,case in enumerate(dataset['cases']):
        if index and pace:time.sleep(pace)
        collection=manifest['collectionId'] if case['scope']=='corpus' else manifest['emptyCollectionId']
        row={'id':case['id'],'question':case['question'],'collectionId':collection,'trace':None,'error':None}
        try:
            trace=client.request('POST',f'/api/collections/{collection}/evaluation/questions',{'question':case['question']})
            errors=trace_errors(trace,manifest['ownerId'],collection,manifest['documents'])
            if errors:raise EvaluationError('Evaluation trace contract failed: '+','.join(errors))
            validate_target(trace,target)
            current=trace['configuration'];answer=trace['answer']
            current_identity={field:answer[field] for field in ('llmProvider','llmModel','embeddingProvider','embeddingModel','developmentMode')}
            current_identity.update({field:answer['retrieval'][field] for field in ('strategy','rerankProvider','rerankModel')})
            if configuration is not None and (current!=configuration or current_identity!=identity):raise EvaluationError('Pipeline configuration/model identity changed during the run.')
            configuration=current;identity=current_identity;row['trace']=trace
        except ApiFailure as error:row['error']={'kind':'application_error','status':error.status,'code':error.code}
        except EvaluationError:
            snapshot['cases'].append(row);write_json(output,snapshot);raise
        snapshot['cases'].append(row);snapshot['configuration']=configuration;snapshot['pipeline']=identity
        write_json(output,snapshot)
        print(f'{index+1}/{len(dataset["cases"])} {case["id"]}: '+('API_ERROR' if row['error'] else row['trace']['answer']['status']),flush=True)
    snapshot['complete']=True;write_json(output,snapshot);return snapshot

def cleanup(client,dataset,manifest):
    verify_manifest(client,dataset,manifest)
    for key in ('collectionId','emptyCollectionId'):client.request('DELETE','/api/collections/'+manifest[key])
