"""Create a dedicated synthetic account, run the corpus in mock mode, and remove its collections.
Account removal is deliberately left to an operator; this script has no administrative access.
No credential is printed or serialized. Reports remain ignored/private local artifacts.
"""
import argparse
import asyncio
import csv
from pathlib import Path
import secrets
from uuid import uuid4
from documind_eval.client import ApiClient, prepare, collect, cleanup
from documind_eval.core import EvaluationError, load_dataset, read_json, write_json
from documind_eval.report import score, compare


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--api-base',default='http://localhost:58080')
    parser.add_argument('--output',type=Path,default=Path(__file__).parent/'reports/phase7-local-mock')
    args=parser.parse_args(); dataset,path=load_dataset(Path(__file__).parent/'datasets/curated-v1.json')
    client=ApiClient(args.api_base); email=f'phase7-eval-{uuid4().hex}@example.test'
    client.register_fixture(email,'Phase7!'+secrets.token_urlsafe(24))
    print('Dedicated synthetic account: '+email,flush=True)
    manifest=None
    try:
        manifest=prepare(client,dataset,path,args.output/'manifest.json',target='mock')
        snapshot=collect(client,dataset,manifest,'mock',args.output/'snapshot.json',label='Phase 7 local mock; no semantic quality claim')
        report=asyncio.run(score(dataset,snapshot,'mock',args.output))
        replay=asyncio.run(score(dataset,snapshot,'mock',args.output/'replay'))
        comparison=compare(report,replay); write_json(args.output/'comparison.json',comparison)
        assert report['deterministic']==replay['deterministic'] and report['ragas']==replay['ragas']
        assert report['snapshotSha256']==replay['snapshotSha256']
        ids={case['id'] for case in dataset['cases']}
        stored=read_json(args.output/'report.json')
        audit=read_json(args.output/'source-validation.json')
        with (args.output/'cases.csv').open(newline='') as stream:rows=list(csv.DictReader(stream))
        assert len(rows)==len(ids) and {row['case_id'] for row in rows}==ids
        assert len(audit['cases'])==len(ids) and {row['id'] for row in audit['cases']}==ids
        assert len(stored['cases'])==len(ids) and {row['id'] for row in stored['cases']}==ids
        assert all(case_id in (args.output/'report.md').read_text() for case_id in ids)
        assert all(value['mean'] is None and value['status']=='NOT_RUN' and value['scored']==0 for value in stored['ragas'].values())
        print(f'Verified {len(ids)} source-audit/JSON/CSV/Markdown cases and snapshot replay.',flush=True)
        print('Report status: '+report['status']+'; Ragas NOT RUN; identical replay metrics.',flush=True)
        return 0 if report['status']=='COMPLETE' else 1
    finally:
        if manifest:
            cleanup(client,dataset,manifest); print('Both synthetic collections deleted.',flush=True)
        client.request('POST','/api/auth/logout',{},authenticate=False)


if __name__=='__main__':raise SystemExit(main())
