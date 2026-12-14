"""Recover clipped Khanh Hoa boundary from public OSM, refusing newer objects."""
import datetime
import hashlib
import json
from pathlib import Path
import sqlite3
import time
import urllib.request
import xml.etree.ElementTree as ET
from shapely.geometry import shape, Point, LineString
from shapely import prepare, STRtree
from research import ROOT, Boundaries


def main():
    start=time.perf_counter()
    db=sqlite3.connect(ROOT/'output/traffic.sqlite')
    cutoff=json.loads(db.execute("SELECT value FROM metadata WHERE key='pbf_header'").fetchone()[0])['osmosis_replication_timestamp']
    url='https://api.openstreetmap.org/api/0.6/relation/1887959/full'
    path=Path('data/khanh-hoa-full.osm')
    if not path.exists():
        with urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'AI-CAR-TrafficDatabase-Research/7.0'}),timeout=30) as r:
            path.write_bytes(r.read())
    root=ET.parse(path).getroot()
    stamps=[e.attrib['timestamp'] for e in root if 'timestamp' in e.attrib]
    if not stamps or max(stamps)>cutoff:
        raise SystemExit('Recovery refused: objects newer than the PBF cutoff or missing timestamps')
    local=sqlite3.connect(':memory:')
    local.execute('CREATE TABLE provinces(id INTEGER PRIMARY KEY,name TEXT,tags TEXT,geometry TEXT)')
    handler=Boundaries(local);handler.apply_file(str(path),locations=True,idx='flex_mem')
    row=local.execute('SELECT * FROM provinces WHERE id=1887959').fetchone()
    if not row: raise SystemExit('Full public relation still cannot be assembled; leave original DB unchanged')
    geometry=shape(json.loads(row[3]))
    if not geometry.is_valid: raise SystemExit('Invalid boundary; no buffer or invented geometry repair applied')
    db.execute('INSERT OR REPLACE INTO provinces VALUES(?,?,?,?)',row)
    provinces=db.execute('SELECT name,geometry FROM provinces ORDER BY id').fetchall()
    geoms=[shape(json.loads(g)) for _,g in provinces];prepare(geoms);prepare(geometry)
    tree=STRtree(geoms)
    def province(point):
        hits=[int(i) for i in tree.query(point) if geoms[int(i)].covers(point)]
        return provinces[hits[0]][0] if len(hits)==1 else 'AMBIGUOUS' if hits else 'UNASSIGNED'
    x1,y1,x2,y2=geometry.bounds
    changed_roads=changed_features=0
    candidates=db.execute('SELECT r.id,r.geometry,r.province FROM roads r JOIN road_index i ON r.id=i.id WHERE i.min_lon<=? AND i.max_lon>=? AND i.min_lat<=? AND i.max_lat>=?',(x2,x1,y2,y1)).fetchall()
    for rid,geo,old in candidates:
        point=LineString(json.loads(geo)).interpolate(.5,normalized=True)
        if geometry.covers(point):
            new=province(point)
            if old!=new:
                db.execute('UPDATE roads SET province=? WHERE id=?',(new,rid));changed_roads+=1
    features=db.execute('SELECT id,lon,lat,province FROM features WHERE lon BETWEEN ? AND ? AND lat BETWEEN ? AND ?',(x1,x2,y1,y2)).fetchall()
    for fid,x,y,old in features:
        point=Point(x,y)
        if geometry.covers(point):
            new=province(point)
            if old!=new:
                db.execute('UPDATE features SET province=? WHERE id=?',(new,fid));changed_features+=1
    result={'url':url,'retrieved_or_reused_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),
            'sha256':hashlib.file_digest(path.open('rb'),'sha256').hexdigest(),'bytes':path.stat().st_size,
            'objects':len(list(root)),'maximum_object_timestamp':max(stamps),'snapshot_cutoff':cutoff,
            'all_objects_not_newer_than_snapshot':True,'assembled_areas':[row[0]],'geometry_valid':True,
            'updated_roads':changed_roads,'updated_features':changed_features,'seconds':time.perf_counter()-start,
            'original_gap':'Khanh Hoa relation present in PBF but not assembled from clipped members'}
    db.execute('INSERT OR REPLACE INTO metadata VALUES(?,?)',('boundary_recovery',json.dumps(result)))
    db.commit()
    (ROOT/'output/boundary-recovery.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(result,ensure_ascii=False))


if __name__=='__main__': main()
