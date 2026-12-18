"""Quiesced backup of this local Compose database and document volume. No credentials enter arguments.
Requires stopping this project's backend briefly. Other writers/replicas must also be quiesced.
"""
import argparse
from datetime import datetime,timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

ROOT=Path(__file__).resolve().parents[1]


def sha256(path):
    digest=hashlib.sha256()
    with Path(path).open('rb') as stream:
        for block in iter(lambda:stream.read(65536),b''):digest.update(block)
    return digest.hexdigest()


def backup(env_file, project, output):
    if not re.fullmatch('[a-z0-9][a-z0-9_-]*',project):raise ValueError('Invalid Compose project name.')
    output=Path(output).resolve();output.mkdir(mode=0o700,parents=True,exist_ok=False)
    command=['docker','compose','--env-file',str(Path(env_file).resolve()),'-p',project,'-f',str(ROOT/'infra/compose.yaml')]
    files=['database.dump','documents.tar']
    descriptor=os.open(output/'operations.log',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(descriptor,'wb') as log:
        stopped=False
        try:
            subprocess.run(command+['stop','backend'],check=True,stdout=log,stderr=log);stopped=True
            operations=[['exec','-T','db','sh','-c','exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc'],
                        ['run','--rm','--no-deps','--entrypoint','tar','backend','-C','/app/storage','-cf','-','uploads']]
            for name,operation in zip(files,operations):
                descriptor=os.open(output/name,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
                with os.fdopen(descriptor,'wb') as stream:subprocess.run(command+operation,check=True,stdout=stream,stderr=log)
            manifest={'schemaVersion':1,'status':'COMPLETE','createdAt':datetime.now(timezone.utc).isoformat(),
                'scope':'Compose database plus document volume; backend quiesced; env/provider secrets excluded',
                'files':{name:{'sha256':sha256(output/name),'bytes':(output/name).stat().st_size} for name in files}}
            descriptor=os.open(output/'manifest.json',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
            with os.fdopen(descriptor,'w') as stream:json.dump(manifest,stream,indent=2);stream.write('\n')
        finally:
            if stopped:subprocess.run(command+['start','backend'],check=True,stdout=log,stderr=log)
    return manifest


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--env-file',type=Path,required=True);parser.add_argument('--project',required=True);parser.add_argument('--output',type=Path,required=True);args=parser.parse_args()
    try:backup(args.env_file,args.project,args.output)
    except Exception as error:parser.exit(2,f'Backup failed ({type(error).__name__}); inspect the private operations log. Incomplete outputs have no COMPLETE manifest.\n')
    print('Quiesced backup completed; files are private and checksummed. No secrets were printed.')


if __name__=='__main__':main()
