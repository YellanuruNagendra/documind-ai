"""Local model, protocol, bounds and whole-chunk window coverage checks."""
import base64,json,threading,unittest,urllib.error,urllib.request,http.client
import numpy as np
from server import Encoder,Server,MODEL

class ServiceTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.encoder=Encoder('/models');cls.token='test-only-local-token-with-adequate-length'
  cls.server=Server(('127.0.0.1',0),cls.encoder,cls.token);cls.thread=threading.Thread(target=cls.server.serve_forever,daemon=True);cls.thread.start();cls.base='http://127.0.0.1:'+str(cls.server.server_port)
 @classmethod
 def tearDownClass(cls):cls.server.shutdown();cls.server.server_close();cls.thread.join()
 def call(self,body,token=True):
  req=urllib.request.Request(self.base+'/v1/embeddings',data=json.dumps(body).encode(),headers={'Authorization':'Bearer '+self.token if token else '', 'Content-Type':'application/json'})
  try:
   with urllib.request.urlopen(req,timeout=30) as r:return r.status,json.load(r)
  except urllib.error.HTTPError as error:return error.code,json.load(error)
 def test_real_model_ranks_semantic_paraphrase_above_unrelated_text(self):
  code,r=self.call({'model':MODEL,'input':['Employees receive twenty days of annual leave.','yearly vacation allowance','A telescope observes distant galaxies.']});self.assertEqual(code,200)
  v=np.array([x['embedding'] for x in r['data']]);self.assertEqual(v.shape,(3,384));self.assertTrue(np.allclose(np.linalg.norm(v,axis=1),1,atol=1e-5));self.assertGreater(float(v[0]@v[1]),float(v[2]@v[1])+.2)
 def test_long_chunks_are_not_truncated_to_the_first_window(self):
  class Tokenizer:
   def encode(self,text,add_special_tokens=False):return type('Encoding',(),{'ids':[7]*600+[9]})()
   def token_to_id(self,value):return 1
  class Session:
   calls=[]
   def get_inputs(self):return [type('Input',(),{'name':name})() for name in ['input_ids','attention_mask','token_type_ids']]
   def run(self,outputs,inputs):
    self.calls.append(inputs['input_ids'][0].tolist());out=np.zeros((1,inputs['input_ids'].shape[1],384),dtype=np.float32);out[:,:,0]=1;out[:,:,1]=(inputs['input_ids']==9).astype(float);return [out]
  encoder=object.__new__(Encoder);encoder.tokenizer=Tokenizer();encoder.session=Session();v,count=encoder.embed(['whole chunk'])
  self.assertEqual(count,601);self.assertEqual(len(encoder.session.calls),3);self.assertIn(9,encoder.session.calls[-1]);self.assertGreater(v[0][1],0)
 def test_authentication_model_dimension_and_input_validation(self):
  self.assertEqual(self.call({'model':MODEL,'input':'hello'},False)[0],401)
  for body in [{'model':'other','input':'hello'},{'model':MODEL,'input':[]},{'model':MODEL,'input':['']},{'model':MODEL,'input':[1]},{'model':MODEL,'input':['x']*33},{'model':MODEL,'input':'x','dimensions':64},{'model':MODEL,'input':'x','encoding_format':'unsupported'}]:
   self.assertEqual(self.call(body)[0],400,body)
 def test_base64_response_and_batch_order_are_consistent(self):
  texts=['Annual leave is twenty days.','Astronomy research.'];_,a=self.call({'model':MODEL,'input':texts});_,b=self.call({'model':MODEL,'input':texts,'encoding_format':'base64'})
  for index,(x,y) in enumerate(zip(a['data'],b['data'])):
   self.assertEqual(x['index'],index);self.assertEqual(y['index'],index);self.assertTrue(np.allclose(x['embedding'],np.frombuffer(base64.b64decode(y['embedding']),dtype='<f4')))
 def test_busy_service_returns_safe_503(self):
  self.server.capacity.acquire()
  try:self.assertEqual(self.call({'model':MODEL,'input':'hello'})[0],503)
  finally:self.server.capacity.release()
 def test_chunked_spring_style_requests_are_supported_and_ambiguous_frames_rejected(self):
  connection=http.client.HTTPConnection('127.0.0.1',self.server.server_port,timeout=10)
  data=json.dumps({'model':MODEL,'input':['annual leave']}).encode()
  connection.request('POST','/v1/embeddings',body=iter([data[:20],data[20:]]),headers={'Authorization':'Bearer '+self.token,'Content-Type':'application/json'},encode_chunked=True)
  response=connection.getresponse();self.assertEqual(response.status,200);self.assertEqual(len(json.loads(response.read())['data'][0]['embedding']),384);connection.close()
  connection=http.client.HTTPConnection('127.0.0.1',self.server.server_port,timeout=10)
  connection.request('POST','/v1/embeddings',body=b'0\r\n\r\n',headers={'Authorization':'Bearer '+self.token,'Content-Length':'5','Transfer-Encoding':'chunked'})
  response=connection.getresponse();self.assertEqual(response.status,400);response.read();connection.close()
if __name__=='__main__':unittest.main()
