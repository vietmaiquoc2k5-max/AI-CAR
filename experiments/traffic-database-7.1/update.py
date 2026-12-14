"""Verified immutable releases with one atomic current/previous state file."""
import argparse
from contextlib import contextmanager
import datetime
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sqlite3
import tempfile
import urllib.parse
import urllib.request
from compact import ROOT,SCHEMA,sha256


def atomic_json(path,value):
    temp=path.with_name(path.name+'.pending')
    with temp.open('w',encoding='utf-8',newline='\n') as stream:
        json.dump(value,stream,indent=2);stream.flush();os.fsync(stream.fileno())
    os.replace(temp,path)


def validate_package(path,manifest):
    if manifest.get('schema_version')!=SCHEMA or manifest.get('min_reader_version',SCHEMA)>SCHEMA:raise ValueError('Unsupported schema/reader version')
    if manifest.get('alerts_enabled') is not False:raise ValueError('Experimental package must disable alerts')
    if path.stat().st_size!=manifest['bytes'] or sha256(path)!=manifest['sha256']:raise ValueError('Checksum/size mismatch')
    stamp=datetime.datetime.fromisoformat(manifest['source_snapshot_utc'].replace('Z','+00:00'))
    if stamp.tzinfo is None or stamp>datetime.datetime.now(datetime.timezone.utc):raise ValueError('Invalid/future source timestamp')
    db=sqlite3.connect(path.resolve().as_uri()+'?mode=ro',uri=True)
    try:
        if db.execute('PRAGMA user_version').fetchone()[0]!=SCHEMA:raise ValueError('SQLite version mismatch')
        if db.execute('PRAGMA integrity_check').fetchone()[0]!='ok':raise ValueError('Database integrity failure')
        meta={k:json.loads(v) for k,v in db.execute('SELECT key,value FROM metadata')}
        for key in ('database_version','source_snapshot_utc','source_sha256','region','license','alerts_enabled'):
            if meta.get(key)!=manifest.get(key):raise ValueError('Manifest metadata mismatch: '+key)
        if db.execute('SELECT count(*) FROM roads').fetchone()[0]==0:raise ValueError('Empty road package')
        db.execute('SELECT id FROM road_index WHERE min_lon<=110 AND max_lon>=105 LIMIT 1').fetchall()
        db.execute('SELECT id FROM feature_index LIMIT 1').fetchall()
    finally:db.close()


def release_path(root,record):
    path=(root/record['file']).resolve()
    if not path.is_relative_to((root/'releases').resolve()):raise ValueError('Release path traversal')
    return path


def current(root):
    state=json.loads((root/'state.json').read_text(encoding='utf-8'))
    record=state['current'];validate_package(release_path(root,record),record['manifest'])
    return state


@contextmanager
def exclusive(root):
    root=Path(root);root.mkdir(parents=True,exist_ok=True)
    lock=root/'update.lock'
    fd=os.open(lock,os.O_CREAT|os.O_EXCL|os.O_WRONLY)
    try:yield
    finally:os.close(fd);lock.unlink()


def install(package,manifest,root):
    with exclusive(root):return _install(package,manifest,root)


def _install(package,manifest,root):
    root=Path(root);root.mkdir(exist_ok=True,parents=True);(root/'releases').mkdir(exist_ok=True)
    validate_package(Path(package),manifest)
    old=current(root) if (root/'state.json').exists() else None
    if old:
        old_meta=old['current']['manifest']
        if manifest['region']!=old_meta['region']:raise ValueError('Region mismatch')
        if manifest['source_snapshot_utc']<old_meta['source_snapshot_utc']:raise ValueError('Stale update refused; use rollback')
        if manifest['database_version']==old_meta['database_version'] and manifest['sha256']!=old_meta['sha256']:raise ValueError('Version reused with different contents')
    final=root/'releases'/(manifest['sha256']+'.sqlite')
    if not final.exists():
        pending=final.with_suffix('.pending')
        with Path(package).open('rb') as src,pending.open('wb') as dst:
            shutil.copyfileobj(src,dst,1024*1024);dst.flush();os.fsync(dst.fileno())
        validate_package(pending,manifest);os.replace(pending,final)
    else:validate_package(final,manifest)
    record={'file':str(final.relative_to(root)),'manifest':manifest}
    previous=old['current'] if old and old['current']!=record else old.get('previous') if old else None
    atomic_json(root/'state.json',{'current':record,'previous':previous})
    return current(root)


def rollback(root):
    with exclusive(root):return _rollback(root)


def _rollback(root):
    root=Path(root);state=json.loads((root/'state.json').read_text(encoding='utf-8'))
    previous=state.get('previous')
    if not previous:raise ValueError('No previous release')
    validate_package(release_path(root,previous),previous['manifest'])
    atomic_json(root/'state.json',{'current':previous,'previous':state['current']})
    return current(root)


def fetch_osm(check_only=False):
    # Same public Geofabrik range downloader as Phase7.0, isolated output paths.
    folder=ROOT/'data/osm-updates';folder.mkdir(parents=True,exist_ok=True)
    url='https://download.geofabrik.de/asia/vietnam-latest.osm.pbf'
    with urllib.request.urlopen(url+'.md5',timeout=30) as response:published=response.read().decode().strip()
    if check_only:return {'url':url,'published_md5_line':published,'checked_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'action':'metadata only; Phase7.0 untouched'}
    spec=importlib.util.spec_from_file_location('phase70_downloader',ROOT.parent/'traffic-database-7.0/download.py')
    mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod)
    mod.ROOT=folder
    # Fresh staging is required; never reuse unbound chunks across snapshots.
    if any(folder.glob('chunk-*')):raise ValueError('Stale download staging; inspect/archive before retry')
    import sys
    saved=sys.argv
    try:sys.argv=['download.py','--url',url];mod.main()
    finally:sys.argv=saved
    return json.loads((folder/'download.json').read_text(encoding='utf-8'))


if __name__=='__main__':
    parser=argparse.ArgumentParser();sub=parser.add_subparsers(dest='action',required=True)
    i=sub.add_parser('install');i.add_argument('package',type=Path);i.add_argument('manifest',type=Path);i.add_argument('--state',type=Path,default=ROOT/'output/releases')
    r=sub.add_parser('rollback');r.add_argument('--state',type=Path,default=ROOT/'output/releases')
    f=sub.add_parser('fetch-osm');f.add_argument('--check-only',action='store_true')
    args=parser.parse_args()
    if args.action=='install':result=install(args.package,json.loads(args.manifest.read_text(encoding='utf-8')),args.state)
    elif args.action=='rollback':result=rollback(args.state)
    else:result=fetch_osm(args.check_only)
    print(json.dumps(result,indent=2))
