from __future__ import annotations
import argparse
import asyncio
import json
from pathlib import Path
import sys
from .core import EvaluationError,load_dataset,read_json,write_json
from .client import from_environment,prepare,collect,cleanup
from .report import score,compare

DEFAULT=Path(__file__).resolve().parents[1]/'datasets'/'curated-v1.json'
def main(argv=None):
    parser=argparse.ArgumentParser(description='DocuMind offline evaluation. Mock checks never invoke a semantic judge.')
    parser.add_argument('--dataset',type=Path,default=DEFAULT)
    sub=parser.add_subparsers(dest='command',required=True)
    sub.add_parser('validate',help='Validate references, corpus hashes and schema without network/providers')
    setup=sub.add_parser('prepare',help='Create only new managed synthetic collections and verify canonical reference pages')
    setup.add_argument('--api-base',default='http://localhost:58080');setup.add_argument('--manifest',type=Path,required=True);setup.add_argument('--target',choices=['mock','real'],required=True)
    capture=sub.add_parser('collect',help='Capture the exact generation context and answer from the opt-in API')
    capture.add_argument('--api-base',default='http://localhost:58080');capture.add_argument('--manifest',type=Path,required=True);capture.add_argument('--target',choices=['mock','real'],required=True)
    capture.add_argument('--output',type=Path,required=True);capture.add_argument('--label',default='evaluation');capture.add_argument('--pace-seconds',type=float,default=6.2)
    evaluate=sub.add_parser('score',help='Replay a snapshot into JSON/CSV/Markdown; real mode requires independent judge/embedding configuration')
    evaluate.add_argument('--snapshot',type=Path,required=True);evaluate.add_argument('--mode',choices=['mock','real'],required=True);evaluate.add_argument('--output',type=Path,required=True)
    remove=sub.add_parser('cleanup',help='Delete only manifest-matched managed synthetic collections')
    remove.add_argument('--api-base',default='http://localhost:58080');remove.add_argument('--manifest',type=Path,required=True)
    difference=sub.add_parser('compare',help='Compare compatible report cohorts; missing/incomparable scores stay null')
    difference.add_argument('--left',type=Path,required=True);difference.add_argument('--right',type=Path,required=True);difference.add_argument('--output',type=Path,required=True)
    args=parser.parse_args(argv)
    try:
        if args.command=='compare':write_json(args.output,compare(read_json(args.left),read_json(args.right)));print('Compatible report comparison written.');return 0
        dataset,path=load_dataset(args.dataset)
        if args.command=='validate':print(f'Dataset {dataset["id"]} {dataset["version"]}: {len(dataset["documents"])} verified files, {len(dataset["cases"])} curated cases.');return 0
        if args.command=='score':
            report=asyncio.run(score(dataset,read_json(args.snapshot),args.mode,args.output));print(f'{report["mode"]}: {report["status"]}; {report["counts"]["cases"]} cases. Ragas metrics are '+('NOT RUN.' if args.mode=='mock' else 'reported with explicit coverage/errors.'))
            return 0 if report['status']=='COMPLETE' else 1 if report['status']=='CHECKS_FAILED' else 2
        client=from_environment(args.api_base)
        if args.command=='prepare':prepare(client,dataset,path,args.manifest,target=args.target);print('Managed fixture manifest written; no user collections were overwritten.')
        elif args.command=='collect':collect(client,dataset,read_json(args.manifest),args.target,args.output,args.label,args.pace_seconds)
        elif args.command=='cleanup':cleanup(client,dataset,read_json(args.manifest));print('Managed synthetic collections deleted.')
        return 0
    except EvaluationError as error:print(str(error),file=sys.stderr);return 2
    except KeyboardInterrupt:print('Interrupted. Partial snapshots remain explicit; use the manifest to clean up synthetic collections.',file=sys.stderr);return 130
    except Exception as error:print(f'Evaluation failed ({type(error).__name__}). Credentials, prompts and provider bodies are withheld.',file=sys.stderr);return 2

if __name__=='__main__':raise SystemExit(main())
