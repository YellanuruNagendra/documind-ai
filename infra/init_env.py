"""Generate local secrets into a new private env file; never replace existing user configuration."""
import argparse
import os
from pathlib import Path
import secrets

ROOT=Path(__file__).resolve().parents[1]


def create_env(output, database_port=5432, backend_port=8080, frontend_port=5173):
    ports=(database_port,backend_port,frontend_port)
    if len(set(ports))!=3 or any(type(port) is not int or not 1<=port<=65535 for port in ports):
        raise ValueError('Select three distinct valid local ports.')
    values={'DATABASE_PASSWORD':secrets.token_hex(32),'JWT_SECRET':secrets.token_hex(32),
            'DATABASE_PORT':str(database_port),'BACKEND_PORT':str(backend_port),'FRONTEND_PORT':str(frontend_port),
            'DATABASE_URL':f'jdbc:postgresql://localhost:{database_port}/documind','VITE_API_PROXY_TARGET':f'http://localhost:{backend_port}'}
    lines=[]
    for line in (ROOT/'.env.example').read_text().splitlines():
        key=line.partition('=')[0]
        lines.append(key+'='+values[key] if key in values else line)
    path=Path(output);path.parent.mkdir(parents=True,exist_ok=True)
    descriptor=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(descriptor,'w') as stream:stream.write('\n'.join(lines)+'\n')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,default=ROOT/'.env')
    parser.add_argument('--database-port',type=int,default=5432);parser.add_argument('--backend-port',type=int,default=8080);parser.add_argument('--frontend-port',type=int,default=5173)
    args=parser.parse_args()
    try:create_env(args.output,args.database_port,args.backend_port,args.frontend_port)
    except FileExistsError:parser.exit(2,'Output already exists; existing configuration was preserved.\n')
    except ValueError as error:parser.exit(2,str(error)+'\n')
    print('Private local configuration created. No secrets were printed.')


if __name__=='__main__':main()
