"""Create an ignored local-service credential without touching existing .env or user documents."""
from pathlib import Path
import os,secrets
ROOT=Path(__file__).resolve().parents[1]
def create(path=ROOT/'.env.semantic'):
 path=Path(path)
 text='SEMANTIC_EMBEDDING_PROVIDER=local\nSEMANTIC_EMBEDDING_BASE_URL=http://semantic:8081\nSEMANTIC_EMBEDDING_MODEL=all-MiniLM-L6-v2-1110a243-windowed-v1\nSEMANTIC_EMBEDDING_DIMENSIONS=384\nSEMANTIC_EMBEDDING_API_KEY='+secrets.token_urlsafe(48)+'\n'
 try:
  fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
 except FileExistsError:return False
 with os.fdopen(fd,'w') as file:file.write(text)
 return True
if __name__=='__main__':print('Created private .env.semantic.' if create() else '.env.semantic already exists; left unchanged.')
