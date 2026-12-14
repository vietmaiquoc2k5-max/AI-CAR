"""Copy verified Phase7.1 inputs; all binary assets remain outside Git."""
import hashlib
import argparse
import json
import math
from pathlib import Path
import random
import shutil
import sqlite3
import struct
import zipfile
import zlib

ROOT=Path(__file__).resolve().parent
OLD=ROOT.parent/'traffic-database-7.1'
PACKAGES={
    'hcm':('TP.HCM','dbc1fa5ce892de651262765407d150faf4c80aedee9a0b1094b9bad61807b17f'),
    'khanhhoa':('Khánh Hòa','4bf8aed4a112253ed29548368bdc696d7f7562090616bc84af8383cf60d9d903'),
}
AAR_SHA3='1ce7afbda398698da55c2582a93cfc48b497375312249983adf442559768f41c'


def digest(path,algorithm='sha256'):
    with path.open('rb') as f:return hashlib.file_digest(f,algorithm).hexdigest()


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--region',choices=PACKAGES,default='hcm');parser.add_argument('--package-only',action='store_true');args=parser.parse_args()
    display,DB_SHA=PACKAGES[args.region]
    dbfile=OLD/'output'/f'{args.region}.sqlite';aar=OLD/'data/sqlite-android-3550000.aar'
    assert digest(dbfile)==DB_SHA,'Phase7.1 regional DB checksum mismatch'
    assert digest(aar,'sha3_256')==AAR_SHA3,'Official SQLite AAR checksum mismatch'
    if args.package_only:
        db=sqlite3.connect(dbfile.resolve().as_uri()+'?mode=ro',uri=True)
        meta={k:json.loads(v) for k,v in db.execute('SELECT key,value FROM metadata')}
        info={'region':args.region,'display_name':display,'sha256':DB_SHA,'bytes':dbfile.stat().st_size,'source_snapshot_utc':meta['source_snapshot_utc'],'database_version':meta['database_version'],'schema_version':71,'roads':db.execute('SELECT count(*) FROM roads').fetchone()[0],'license':'ODbL-1.0; © OpenStreetMap contributors','alerts_enabled':False,'logging_default':False}
        with zipfile.ZipFile(ROOT/'output'/f'{args.region}-pilot72.zip','w',compression=zipfile.ZIP_DEFLATED,compresslevel=6) as z:
            z.writestr('manifest.json',json.dumps(info,ensure_ascii=False));z.write(dbfile,'traffic.sqlite')
        print(json.dumps(info,indent=2,ensure_ascii=False));return
    assets=ROOT/'android/app/src/main/assets';assets.mkdir(parents=True,exist_ok=True)
    (ROOT/'data').mkdir(exist_ok=True);(ROOT/'output').mkdir(exist_ok=True)
    legacy=assets/'khanhhoa.sqlite'
    if legacy.exists():
        archive=ROOT/'data'/('legacy-'+digest(legacy)+'.sqlite')
        if not archive.exists():shutil.move(legacy,archive)
        else:assert False,'Legacy generated asset still present; archive it without overwriting'
    shutil.copyfile(dbfile,assets/'traffic.sqlite');shutil.copyfile(aar,ROOT/'data'/aar.name)
    db=sqlite3.connect(dbfile.resolve().as_uri()+'?mode=ro',uri=True)
    meta={k:json.loads(v) for k,v in db.execute('SELECT key,value FROM metadata')}
    info={'region':args.region,'display_name':display,'sha256':DB_SHA,'bytes':dbfile.stat().st_size,'source_snapshot_utc':meta['source_snapshot_utc'],'database_version':meta['database_version'],'schema_version':71,'roads':db.execute('SELECT count(*) FROM roads').fetchone()[0],'license':'ODbL-1.0; © OpenStreetMap contributors','alerts_enabled':False,'logging_default':False}
    (assets/'database.json').write_text(json.dumps(info,indent=2,ensure_ascii=False),encoding='utf-8')
    groups={'urban':"highway IN ('residential','tertiary','secondary','primary') AND coalesce(ref,'') NOT LIKE '%QL%'",
            'national_road':"ref LIKE '%QL%'",'expressway':"highway='motorway'"}
    points=[]
    counts={}
    for group,where in groups.items():
        rows=db.execute('SELECT id,geom,oneway FROM roads WHERE core=1 AND '+where+' ORDER BY id').fetchall()
        counts[group]=len(rows)
        for rid,blob,oneway in random.Random(72).sample(rows,min(40,len(rows))):
            raw=zlib.decompress(blob);n=struct.unpack_from('<I',raw)[0];flat=struct.unpack_from('<'+'d'*(n*2),raw,4);xy=list(zip(flat[::2],flat[1::2]))
            a,b=max(zip(xy,xy[1:]),key=lambda ab:(ab[0][0]-ab[1][0])**2+(ab[0][1]-ab[1][1])**2)
            course=math.degrees(math.atan2((b[0]-a[0])*math.cos(math.radians((a[1]+b[1])/2)),b[1]-a[1]))%360
            if oneway=='-1':course=(course+180)%360
            points.append({'road_id':rid,'lon':(a[0]+b[0])/2,'lat':(a[1]+b[1])/2,'course':course,'group':group})
    (assets/'benchmark_points.json').write_text(json.dumps({'evidence':'OSM geometry replay; not GPS or field evidence','points':points},separators=(',',':')),encoding='utf-8')
    with zipfile.ZipFile(aar) as z:native=z.read('jni/arm64-v8a/libsqliteX.so')
    with zipfile.ZipFile(ROOT/'output'/f'{args.region}-pilot72.zip','w',compression=zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        z.writestr('manifest.json',json.dumps(info,ensure_ascii=False));z.write(dbfile,'traffic.sqlite')
    manifest=dict(info,source_db_unchanged_sha256=digest(dbfile),aar_sha3_256=AAR_SHA3,arm64_library_sha256=hashlib.sha256(native).hexdigest(),benchmark_geometry_points=len(points),core_roads_by_test_group=counts)
    (ROOT/'output/inputs.json').write_text(json.dumps(manifest,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(manifest,indent=2,ensure_ascii=False))


if __name__=='__main__':main()
