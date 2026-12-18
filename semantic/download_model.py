"""Download only pinned, checksum-verified data files. Never executes remote model code."""
import hashlib
from pathlib import Path
import urllib.request
REVISION='1110a243fdf4706b3f48f1d95db1a4f5529b4d41'
MODEL='all-MiniLM-L6-v2-1110a243-windowed-v1'
FILES={'onnx/model_quint8_avx2.onnx':('model.onnx','b941bf19f1f1283680f449fa6a7336bb5600bdcd5f84d10ddc5cd72218a0fd21'),
       'tokenizer.json':('tokenizer.json','be50c3628f2bf5bb5e3a7f17b1f74611b2561a3a27eeab05e5aa30f411572037')}
def verify(directory):
 for local,expected in FILES.values():
  if hashlib.sha256((Path(directory)/local).read_bytes()).hexdigest()!=expected:raise RuntimeError('Pinned embedding asset checksum mismatch')
def download(directory):
 target=Path(directory);target.mkdir(parents=True,exist_ok=True)
 for remote,(local,expected) in FILES.items():
  path=target/local
  if path.exists() and hashlib.sha256(path.read_bytes()).hexdigest()==expected:continue
  request=urllib.request.Request(f'https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/{REVISION}/{remote}')
  with urllib.request.urlopen(request,timeout=120) as response:path.write_bytes(response.read(100_000_001))
  if hashlib.sha256(path.read_bytes()).hexdigest()!=expected:path.unlink();raise RuntimeError('Downloaded embedding asset checksum mismatch')
 verify(target)
if __name__=='__main__':
 import sys
 download(sys.argv[1])
