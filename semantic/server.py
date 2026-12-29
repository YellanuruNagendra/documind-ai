"""Private CPU embedding service. No document storage, request logging or remote inference."""
import base64,hmac,json,os,threading,re
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer
from download_model import MODEL,verify

class Encoder:
 def __init__(self,directory):
  verify(directory)
  self.tokenizer=Tokenizer.from_file(str(Path(directory)/'tokenizer.json'))
  self.tokenizer.no_truncation();self.tokenizer.no_padding()
  options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1
  self.session=ort.InferenceSession(str(Path(directory)/'model.onnx'),sess_options=options,providers=['CPUExecutionProvider'])
 def embed(self,texts):
  output=[];tokens=0
  for text in texts:
   ids=self.tokenizer.encode(text,add_special_tokens=False).ids
   if not ids or len(ids)>8192:raise ValueError('Unsupported token count')
   tokens+=len(ids);pooled=np.zeros(384,dtype=np.float64);weight=0
   # Cover the entire chunk in bounded windows instead of silently truncating after 256 tokens.
   for offset in range(0,len(ids),254):
    window=[self.tokenizer.token_to_id('[CLS]')]+ids[offset:offset+254]+[self.tokenizer.token_to_id('[SEP]')]
    inputs={'input_ids':np.array([window],dtype=np.int64),'attention_mask':np.ones((1,len(window)),dtype=np.int64),'token_type_ids':np.zeros((1,len(window)),dtype=np.int64)}
    hidden=self.session.run(None,{i.name:inputs[i.name] for i in self.session.get_inputs()})[0]
    pooled+=hidden[0].sum(axis=0);weight+=len(window)
   pooled/=weight;norm=np.linalg.norm(pooled)
   if not np.isfinite(pooled).all() or not np.isfinite(norm) or norm==0:raise RuntimeError('Invalid model output')
   output.append((pooled/norm).astype(np.float32).tolist())
  return output,tokens

class Server(ThreadingHTTPServer):
 daemon_threads=True
 request_queue_size=4
 def __init__(self,address,encoder,token):
  super().__init__(address,Handler);self.encoder=encoder;self.token=token;self.capacity=threading.BoundedSemaphore(1)
class BodyTooLarge(ValueError):pass
class Handler(BaseHTTPRequestHandler):
 def setup(self):super().setup();self.connection.settimeout(15)
 def log_message(self,*args):pass
 def read_body(self):
  limit=2*1024*1024
  lengths=self.headers.get_all('Content-Length',[]);transfers=self.headers.get_all('Transfer-Encoding',[])
  if len(lengths)>1 or len(transfers)>1 or (lengths and transfers):raise ValueError('Ambiguous request framing')
  if transfers:
   if transfers[0].strip().lower()!='chunked':raise ValueError('Unsupported transfer encoding')
   blocks=[];total=0
   for _ in range(4096):
    line=self.rfile.readline(128)
    if not re.fullmatch(rb'[0-9a-fA-F]{1,8}\r\n',line):raise ValueError('Invalid chunk framing')
    size=int(line.strip(),16)
    if size==0:
     trailer_bytes=0
     while True:
      trailer=self.rfile.readline(4097);trailer_bytes+=len(trailer)
      if trailer_bytes>4096 or not trailer.endswith(b'\r\n'):raise ValueError('Invalid trailers')
      if trailer==b'\r\n':return b''.join(blocks)
    if size>limit-total:raise BodyTooLarge()
    block=self.rfile.read(size)
    if len(block)!=size or self.rfile.read(2)!=b'\r\n':raise ValueError('Incomplete chunk')
    blocks.append(block);total+=size
   raise ValueError('Too many chunks')
  length=int(lengths[0]) if lengths else 0
  if length>limit:raise BodyTooLarge()
  if length<1:raise ValueError('Empty request')
  body=self.rfile.read(length)
  if len(body)!=length:raise ValueError('Incomplete body')
  return body
 def respond(self,status,body):
  encoded=json.dumps(body,allow_nan=False).encode();self.send_response(status);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(encoded)));self.send_header('Cache-Control','no-store');self.end_headers();self.wfile.write(encoded)
 def do_GET(self):
  if self.path=='/health':self.respond(200,{'status':'UP','model':MODEL,'dimensions':384})
  else:self.respond(404,{'error':'Not found'})
 def do_POST(self):
  if self.path!='/v1/embeddings':self.respond(404,{'error':'Not found'});return
  if not hmac.compare_digest(self.headers.get('Authorization',''),'Bearer '+self.server.token):self.respond(401,{'error':'Unauthorized'});return
  if not self.server.capacity.acquire(blocking=False):self.respond(503,{'error':'Embedding service busy'});return
  try:
   body=json.loads(self.read_body());texts=body.get('input');texts=[texts] if isinstance(texts,str) else texts
   if body.get('model')!=MODEL or body.get('dimensions',384)!=384:raise ValueError('Model mismatch')
   if not isinstance(texts,list) or not 1<=len(texts)<=32 or any(not isinstance(t,str) or not t.strip() or len(t)>32000 for t in texts) or sum(len(t) for t in texts)>256000:raise ValueError('Invalid input')
   fmt=body.get('encoding_format','float')
   if fmt not in ('float','base64'):raise ValueError('Invalid encoding')
   vectors,tokens=self.server.encoder.embed(texts)
   if fmt=='base64':vectors=[base64.b64encode(np.array(v,dtype='<f4').tobytes()).decode() for v in vectors]
   self.respond(200,{'object':'list','model':MODEL,'data':[{'object':'embedding','index':i,'embedding':v} for i,v in enumerate(vectors)],'usage':{'prompt_tokens':tokens,'total_tokens':tokens}})
  except BodyTooLarge:self.respond(413,{'error':'Request too large'})
  except (ValueError,TypeError,AttributeError,KeyError):self.respond(400,{'error':'Invalid embedding request'})
  except Exception:self.respond(503,{'error':'Embedding service unavailable'})
  finally:self.server.capacity.release()
if __name__=='__main__':
 token=os.environ.get('SEMANTIC_SERVICE_TOKEN','')
 if len(token)<32:raise RuntimeError('Configure a private local service token with at least 32 characters')
 encoder=Encoder(os.environ.get('MODEL_DIR','/models'))
 Server(('0.0.0.0',int(os.environ.get('PORT','8081'))),encoder,token).serve_forever()
