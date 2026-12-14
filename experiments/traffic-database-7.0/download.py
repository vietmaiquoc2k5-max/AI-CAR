"""Resumable public Geofabrik download using ordinary HTTP range requests."""
import concurrent.futures
import argparse
import datetime
import hashlib
import json
from pathlib import Path
import time
import urllib.request

ROOT=Path(__file__).resolve().parent/'data'
URL='https://download.geofabrik.de/asia/vietnam-latest.osm.pbf'


def main():
    global URL
    parser=argparse.ArgumentParser()
    parser.add_argument('--url',default=URL,help='Use a dated Geofabrik extract to reproduce a snapshot')
    URL=parser.parse_args().url
    ROOT.mkdir(exist_ok=True)
    with urllib.request.urlopen(urllib.request.Request(URL,method='HEAD'),timeout=30) as r:
        headers=dict(r.headers)
        size=int(r.headers['Content-Length'])
    chunk=1024*1024
    def fetch(i):
        start=i*chunk; end=min(size,start+chunk)-1
        path=ROOT/f'chunk-{i:04d}'
        if path.exists() and path.stat().st_size==end-start+1: return
        for attempt in range(4):
            try:
                req=urllib.request.Request(URL,headers={'Range':f'bytes={start}-{end}','If-Range':headers['ETag']})
                with urllib.request.urlopen(req,timeout=30) as r:
                    if r.status!=206 or r.headers.get('Content-Range')!=f'bytes {start}-{end}/{size}':
                        raise ValueError('Unexpected range response / source changed')
                    body=r.read()
                if len(body)!=end-start+1: raise ValueError('Truncated range')
                path.write_bytes(body)
                return
            except Exception:
                if attempt==3: raise
                time.sleep(1)
    count=(size+chunk-1)//chunk
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        for i,_ in enumerate(pool.map(fetch,range(count)),1):
            if i%20==0: print(f'{i}/{count} chunks',flush=True)
    final=ROOT/'vietnam-latest.osm.pbf'
    with final.open('wb') as dst:
        for i in range(count): dst.write((ROOT/f'chunk-{i:04d}').read_bytes())
    md5=hashlib.file_digest(final.open('rb'),'md5').hexdigest()
    with urllib.request.urlopen(URL+'.md5',timeout=30) as r: expected=r.read().decode().split()[0]
    if md5!=expected: raise ValueError('MD5 mismatch; latest may have changed; fetch dated extract')
    metadata={'url':URL,'retrieved_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'headers':headers,'bytes':size,'md5':md5,'published_md5':expected,'sha256':hashlib.file_digest(final.open('rb'),'sha256').hexdigest()}
    (ROOT/'download.json').write_text(json.dumps(metadata,indent=2),encoding='utf-8')
    output=ROOT.parent/'output'
    output.mkdir(exist_ok=True)
    (output/'download.json').write_text(json.dumps(metadata,indent=2),encoding='utf-8')
    for i in range(count): (ROOT/f'chunk-{i:04d}').unlink()
    print(json.dumps(metadata),flush=True)


if __name__=='__main__': main()
