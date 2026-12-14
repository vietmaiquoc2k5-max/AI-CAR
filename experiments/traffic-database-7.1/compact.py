"""Lossless regional SQLite packer. Source database is always opened read-only."""
import argparse
import datetime
import hashlib
import json
from pathlib import Path
import sqlite3
import struct
import time
import zlib

ROOT=Path(__file__).resolve().parent
SOURCE=ROOT.parent/'traffic-database-7.0/output/traffic.sqlite'
SOURCE_SHA='892f3329137791c325f4cf3578f848f73dd22453611d828c91ebe4dad16b2bae'
SCHEMA=71


def sha256(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()


def source():
    db=sqlite3.connect(SOURCE.resolve().as_uri()+'?mode=ro',uri=True)
    db.execute('PRAGMA temp_store=MEMORY')
    return db


def pack_coords(coords):
    flat=[v for xy in coords for v in xy]
    return zlib.compress(struct.pack('<I',len(coords))+struct.pack('<'+'d'*len(flat),*flat),6)


def unpack_coords(blob):
    raw=zlib.decompress(blob);count=struct.unpack_from('<I',raw)[0]
    if len(raw)!=4+count*16:raise ValueError('Geometry length mismatch')
    flat=struct.unpack_from('<'+'d'*(count*2),raw,4)
    return list(zip(flat[::2],flat[1::2]))


def pack_json(obj):return zlib.compress(json.dumps(obj,separators=(',',':'),ensure_ascii=False).encode('utf-8'),6)
def unpack_json(blob):return json.loads(zlib.decompress(blob))


def traffic_tags(tags):
    # Fail closed on unknown keys: discard only known editor/import bookkeeping.
    # A whitelist can silently lose restrictions for uncommon vehicle categories.
    discard={'created_by','attribution','odbl','import_uuid','source:geometry','source:imagery'}
    return {k:v for k,v in tags.items() if k not in discard}


def build(name='pilot',release_version=None):
    start=time.perf_counter()
    before=sha256(SOURCE)
    if before!=SOURCE_SHA:raise ValueError('Phase 7.0 baseline checksum mismatch')
    src=source();path=ROOT/'output'/f'{name}.sqlite'
    if path.exists():raise FileExistsError(path)
    db=sqlite3.connect(path);db.execute('PRAGMA temp_store=MEMORY')
    db.executescript('''
    PRAGMA page_size=4096; PRAGMA journal_mode=DELETE; PRAGMA user_version=71;
    CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT NOT NULL);
    CREATE TABLE roads(id INTEGER PRIMARY KEY,highway TEXT,name TEXT,ref TEXT,length_m REAL,speed_tagged INTEGER,oneway TEXT,layer TEXT,bridge TEXT,tunnel TEXT,province INTEGER,updated TEXT,geom BLOB NOT NULL,nodes BLOB NOT NULL,rules BLOB NOT NULL,core INTEGER NOT NULL);
    CREATE VIRTUAL TABLE road_index USING rtree(id,min_lon,max_lon,min_lat,max_lat);
    CREATE TABLE objects(osm_type TEXT,osm_id INTEGER,updated TEXT,tags BLOB,PRIMARY KEY(osm_type,osm_id)) WITHOUT ROWID;
    CREATE TABLE features(id INTEGER PRIMARY KEY,osm_type TEXT,osm_id INTEGER,kind TEXT,tag_key TEXT,value TEXT,direction TEXT,road_id INTEGER,lon REAL,lat REAL,updated TEXT,province INTEGER);
    CREATE VIRTUAL TABLE feature_index USING rtree(id,min_lon,max_lon,min_lat,max_lat);
    CREATE TABLE relations(id INTEGER PRIMARY KEY,members BLOB,tags BLOB,updated TEXT,complete INTEGER);
    CREATE TABLE node_road_links(node_id INTEGER,road_id INTEGER,PRIMARY KEY(node_id,road_id)) WITHOUT ROWID;
    CREATE TABLE provinces(id INTEGER PRIMARY KEY,name TEXT);
    CREATE TABLE expansion(id INTEGER PRIMARY KEY,osm_type TEXT,osm_id INTEGER,kind TEXT,tag_key TEXT,value TEXT,road_id INTEGER,lon REAL,lat REAL,updated TEXT,provenance TEXT,review_status TEXT);
    ''')
    provinces=dict(src.execute('SELECT id,name FROM provinces'))
    db.executemany('INSERT INTO provinces VALUES(?,?)',provinces.items())
    province_ids={n:i for i,n in provinces.items()}
    if name=='national':selected={r[0] for r in src.execute('SELECT id FROM roads')}
    elif name=='khanhhoa':selected={r[0] for r in src.execute('SELECT id FROM roads WHERE province=?',(provinces[1887959],))}
    elif name=='hcm':selected={r[0] for r in src.execute('SELECT id FROM roads WHERE province=?',(provinces[1973756],))}
    elif name=='pilot':selected={r[0] for r in src.execute("SELECT id FROM roads WHERE province IN (?,?) OR highway IN ('motorway','motorway_link')",(provinces[1887959],provinces[1973756]))}
    else:raise ValueError(name)
    initial=len(selected);core=set(selected)
    # One fixed 100 m bbox halo around CORE ways, not a recursive flood.
    # Conservative longitude scale for Vietnam; no coordinate quantization.
    halo=set();halo_count=0
    for rid,x1,x2,y1,y2 in src.execute('SELECT * FROM road_index'):
        if rid in core:
            dx=100/(111000*.90);dy=100/111000
            halo.update(r[0] for r in src.execute('SELECT id FROM road_index WHERE min_lon<=? AND max_lon>=? AND min_lat<=? AND max_lat>=?',(x2+dx,x1-dx,y2+dy,y1-dy)))
            halo_count+=1
            if halo_count%100000==0:print('halo core ways',halo_count,flush=True)
    selected.update(halo)
    # Include all ways referenced by a selected restriction/enforcement relation.
    relations=[];changed=True
    raw_relations=src.execute('SELECT id,members,tags,updated FROM relations').fetchall()
    while changed:
        changed=False
        for _,members,_,_ in raw_relations:
            ways={ref for typ,ref,role in json.loads(members) if typ=='w'}
            if ways & selected and not ways<=selected:
                existing={r for r in ways if src.execute('SELECT 1 FROM roads WHERE id=?',(r,)).fetchone()}
                added=existing-selected
                if added:selected.update(added);changed=True
    selected_nodes=set();geometry_verified=0;expansions=0
    counters={};lengths={}
    for row in src.execute('SELECT * FROM roads ORDER BY id'):
        rid,highway,title,ref,length,speed,numeric,oneway,updated,province,geometry,nodes,tags=row
        if rid not in selected:continue
        coords=json.loads(geometry);node_ids=json.loads(nodes);raw_tags=json.loads(tags);rules=traffic_tags(raw_tags)
        blob=pack_coords(coords)
        assert unpack_coords(blob)==[tuple(c) for c in coords]
        node_blob=pack_json(node_ids);assert unpack_json(node_blob)==node_ids
        geometry_verified+=1;selected_nodes.update(node_ids)
        db.execute('INSERT INTO roads VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',(rid,highway,title,ref,length,speed,oneway,raw_tags.get('layer'),raw_tags.get('bridge'),raw_tags.get('tunnel'),province_ids.get(province),updated,blob,node_blob,pack_json(rules),int(rid in core)))
        counters[highway]=counters.get(highway,0)+1
        length_row=lengths.setdefault(highway,[0.,0.]);length_row[0]+=length;length_row[1]+=length*speed
        # Newly indexed existing OSM evidence, NOT new observations or new sources.
        for key in ('minspeed','maxaxleload','maxweightrating','toll','oneway:conditional','access:lanes','vehicle:lanes'):
            if key in raw_tags:
                if src.execute("SELECT 1 FROM features WHERE osm_type='way' AND osm_id=? AND tag_key=? LIMIT 1",(rid,key)).fetchone():continue
                point=coords[len(coords)//2]
                db.execute('INSERT INTO expansion(osm_type,osm_id,kind,tag_key,value,road_id,lon,lat,updated,provenance,review_status) VALUES(?,?,?,?,?,?,?,?,?,?,?)',('way',rid,'additional_osm_rule',key,raw_tags[key],rid,*point,updated,'Phase7.0 raw OSM road tags; representative vertex','unverified'))
                expansions+=1
        if geometry_verified%100000==0:print('packed roads',geometry_verified,flush=True)
    for row in src.execute('SELECT * FROM road_index'):
        if row[0] in selected:db.execute('INSERT INTO road_index VALUES(?,?,?,?,?)',row)
    # Keep all regional node evidence, features on selected roads, and metadata for included relations.
    feature_count=0
    for row in src.execute('SELECT * FROM features'):
        fid,typ,oid,kind,key,value,direction,road_id,x,y,updated,province,origin,tags=row
        include=road_id in selected or province_ids.get(province) in (1887959,1973756) if name=='pilot' else road_id in selected or (name in ('hcm','khanhhoa') and province_ids.get(province)==(1973756 if name=='hcm' else 1887959)) or name=='national'
        if typ=='node' and oid in selected_nodes:include=True
        if not include:continue
        db.execute('INSERT INTO features VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',(fid,typ,oid,kind,key,value,direction,road_id if road_id in selected else None,x,y,updated,province_ids.get(province)))
        db.execute('INSERT OR IGNORE INTO objects VALUES(?,?,?,?)',(typ,oid,updated,pack_json(traffic_tags(json.loads(tags)))))
        if x is not None:db.execute('INSERT INTO feature_index VALUES(?,?,?,?,?)',(fid,x,x,y,y))
        feature_count+=1
    relation_count=0
    for rid,members,tags,updated in raw_relations:
        member_list=json.loads(members)
        ways={ref for typ,ref,role in member_list if typ=='w'}
        nodes={ref for typ,ref,role in member_list if typ=='n'}
        if ways & selected or nodes & selected_nodes:
            complete=int(ways<=selected and nodes<=selected_nodes)
            db.execute('INSERT INTO relations VALUES(?,?,?,?,?)',(rid,pack_json(member_list),pack_json(json.loads(tags)),updated,complete));relation_count+=1
    for nid,rid in src.execute('SELECT node_id,road_id FROM node_road_links'):
        if rid in selected:db.execute('INSERT INTO node_road_links VALUES(?,?)',(nid,rid))
    snapshot=json.loads(dict(src.execute('SELECT key,value FROM metadata'))['pbf_header'])['osmosis_replication_timestamp']
    metadata={'schema_version':SCHEMA,'database_version':'7.1-'+snapshot.replace(':',''),'source_sha256':before,'source_snapshot_utc':snapshot,'generated_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'region':name,'license':'ODbL-1.0; © OpenStreetMap contributors','geometry_codec':'zlib + little-endian uint32 vertex count + float64 lon/lat; exact Phase7.0 doubles','nodes_codec':'zlib UTF-8 JSON; ordered OSM IDs','alerts_enabled':False,'legal_inference_enabled':False,'selection_initial_roads':initial,'selection_final_roads':len(selected),'core_roads':len(core),'halo_m':100}
    if release_version:metadata['database_version']=release_version
    db.executemany('INSERT INTO metadata VALUES(?,?)',[(k,json.dumps(v,ensure_ascii=False)) for k,v in metadata.items()])
    db.executescript('CREATE UNIQUE INDEX feature_identity ON features(osm_type,osm_id,tag_key); CREATE INDEX feature_kind ON features(kind); CREATE INDEX feature_road ON features(road_id); CREATE INDEX road_province ON roads(province); ANALYZE;')
    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
    result={'region':name,'initial_roads':initial,'roads':geometry_verified,'features':feature_count,'relations':relation_count,'additional_osm_rule_rows':expansions,'new_external_observations':0,'bytes':path.stat().st_size,'source_bytes':SOURCE.stat().st_size,'source_sha256_before':before,'source_sha256_after':sha256(SOURCE),'database_sha256':sha256(path),'seconds':time.perf_counter()-start,'lossless_geometry_checks':geometry_verified,'lossless_node_sequence_checks':geometry_verified,'road_class_counts':counters,'length_m_by_class':lengths,'metadata':metadata}
    assert result['source_sha256_after']==before
    (ROOT/'output'/f'{name}-build.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(result,indent=2,ensure_ascii=False),flush=True)


if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--region',choices=['pilot','hcm','khanhhoa','national'],default='pilot');parser.add_argument('--release-version');args=parser.parse_args();build(args.region,args.release_version)
