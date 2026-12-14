"""Extract real OSM evidence. No implied legal speeds or inferred enforcement cameras."""
import argparse
import collections
import datetime
import hashlib
import json
import math
from pathlib import Path
import sqlite3
import time

import osmium
from shapely.geometry import shape, Point, LineString
from shapely import STRtree, prepare

ROOT = Path(__file__).resolve().parent
ROAD_CLASSES = set('motorway motorway_link trunk trunk_link primary primary_link secondary secondary_link tertiary tertiary_link unclassified residential living_street service road'.split())
SPEED_KEYS = ('maxspeed', 'maxspeed:forward', 'maxspeed:backward')


def distance(a, b):
    lon1, lat1, lon2, lat2 = map(math.radians, (*a, *b))
    x = math.sin((lat2-lat1)/2)**2 + math.cos(lat1)*math.cos(lat2)*math.sin((lon2-lon1)/2)**2
    return 6371008.8 * 2 * math.asin(min(1, math.sqrt(x)))


def classify(tags):
    result = []
    for k, v in tags.items():
        if k.startswith('maxspeed'):
            result.append(('speed_limit' if k in SPEED_KEYS else 'speed_limit_qualified', k, v))
        elif k.startswith('restriction'):
            result.append(('turn_restriction', k, v))
        elif k in ('oneway', 'overtaking', 'overtaking:forward', 'overtaking:backward'):
            result.append((k.split(':')[0], k, v))
        elif k in ('traffic_sign','traffic_sign:forward','traffic_sign:backward','traffic_sign:both'):
            result.append(('traffic_sign', k, v))
        elif k in ('access', 'vehicle', 'motor_vehicle', 'motorcar', 'hgv', 'maxheight', 'maxweight', 'maxwidth', 'maxlength', 'hazmat') or k.endswith(':conditional'):
            result.append(('access_or_dimension', k, v))
    h = tags.get('highway')
    if h in ('stop', 'give_way', 'traffic_signals'):
        result.append((h, 'highway', h))
    if h == 'speed_camera':
        result.append(('speed_camera', 'highway', h))
    if tags.get('type') == 'enforcement' or 'enforcement' in tags:
        v = tags.get('enforcement', 'unknown')
        kind = 'speed_enforcement' if v in ('maxspeed', 'average_speed') else 'red_light_enforcement' if v == 'traffic_signals' else 'enforcement_unknown'
        result.append((kind, 'enforcement', v))
    if tags.get('man_made') == 'surveillance':
        result.append(('surveillance_unknown', 'man_made', 'surveillance'))
    if tags.get('barrier'):
        result.append(('barrier', 'barrier', tags['barrier']))
    return result


def connect(path):
    db = sqlite3.connect(path)
    db.executescript('''
    PRAGMA journal_mode=OFF;
    CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT);
    CREATE TABLE roads(id INTEGER PRIMARY KEY, highway TEXT, name TEXT, ref TEXT,
      length_m REAL, speed_tagged INTEGER, numeric_speed INTEGER, oneway TEXT,
      updated TEXT, province TEXT, geometry TEXT, nodes TEXT, tags TEXT);
    CREATE VIRTUAL TABLE road_index USING rtree(id,min_lon,max_lon,min_lat,max_lat);
    CREATE TABLE features(id INTEGER PRIMARY KEY, osm_type TEXT, osm_id INTEGER,
      kind TEXT, tag_key TEXT, value TEXT, direction TEXT, road_id INTEGER,
      lon REAL, lat REAL, updated TEXT, province TEXT, source TEXT, tags TEXT,
      UNIQUE(osm_type,osm_id,tag_key));
    CREATE VIRTUAL TABLE feature_index USING rtree(id,min_lon,max_lon,min_lat,max_lat);
    CREATE TABLE relations(id INTEGER PRIMARY KEY, members TEXT, tags TEXT, updated TEXT);
    CREATE TABLE provinces(id INTEGER PRIMARY KEY,name TEXT,tags TEXT,geometry TEXT);
    ''')
    return db


class Extract(osmium.SimpleHandler):
    def __init__(self, db):
        super().__init__()
        self.db = db
        self.invalid = collections.Counter()

    def add_features(self, obj, typ, tags, xy, road=None):
        for kind, key, val in classify(tags):
            direction = 'forward' if key.endswith(':forward') else 'backward' if key.endswith(':backward') else tags.get('direction', tags.get('traffic_sign:direction', 'unknown'))
            cur = self.db.execute('INSERT OR IGNORE INTO features(osm_type,osm_id,kind,tag_key,value,direction,road_id,lon,lat,updated,source,tags) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',
                (typ, obj.id, kind, key, val, direction, road, *xy, str(obj.timestamp), 'OpenStreetMap / Geofabrik Vietnam', json.dumps(tags, ensure_ascii=False)))
            if cur.rowcount and xy[0] is not None:
                self.db.execute('INSERT INTO feature_index VALUES(?,?,?,?,?)', (cur.lastrowid, xy[0], xy[0], xy[1], xy[1]))

    def node(self, n):
        tags = dict(n.tags)
        if classify(tags):
            if n.location.valid():
                self.add_features(n, 'node', tags, (n.location.lon, n.location.lat))
            else:
                self.invalid['nodes'] += 1

    def way(self, w):
        tags = dict(w.tags)
        road = tags.get('highway') in ROAD_CLASSES
        if not road and not classify(tags):
            return
        try:
            coords = [(n.lon, n.lat) for n in w.nodes]
        except osmium.InvalidLocationError:
            self.invalid['ways'] += 1
            return
        if len(coords) < 2:
            self.invalid['short_ways'] += 1
            return
        line = LineString(coords)
        mid = line.interpolate(.5, normalized=True)
        if road:
            length = sum(distance(a,b) for a,b in zip(coords,coords[1:]))
            speed = any(k in tags for k in SPEED_KEYS)
            numeric = any(tags.get(k,'').replace('.','',1).isdigit() for k in SPEED_KEYS)
            self.db.execute('INSERT INTO roads VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)', (w.id,tags['highway'],tags.get('name'),tags.get('ref'),length,int(speed),int(numeric),tags.get('oneway'),str(w.timestamp),None,json.dumps(coords),json.dumps([n.ref for n in w.nodes]),json.dumps(tags,ensure_ascii=False)))
            x1,y1,x2,y2=line.bounds
            self.db.execute('INSERT INTO road_index VALUES(?,?,?,?,?)',(w.id,x1,x2,y1,y2))
        self.add_features(w,'way',tags,(mid.x,mid.y),w.id if road else None)

    def relation(self, r):
        tags = dict(r.tags)
        if tags.get('type','').startswith('restriction') or tags.get('type') == 'enforcement':
            self.db.execute('INSERT INTO relations VALUES(?,?,?,?)',(r.id,json.dumps([(m.type,m.ref,m.role) for m in r.members]),json.dumps(tags,ensure_ascii=False),str(r.timestamp)))
            self.add_features(r,'relation',tags,(None,None))


class Boundaries(osmium.SimpleHandler):
    def __init__(self, db):
        super().__init__()
        self.db=db
        self.factory=osmium.geom.GeoJSONFactory()
        self.errors=[]

    def area(self,a):
        t=dict(a.tags)
        if t.get('boundary') != 'administrative' or t.get('admin_level') != '4':
            return
        # Only explicitly identified Vietnamese level-4 boundaries.
        if not t.get('ISO3166-2','').startswith('VN-'):
            return
        try:
            geo=self.factory.create_multipolygon(a)
            self.db.execute('INSERT INTO provinces VALUES(?,?,?,?)',(a.orig_id(),t.get('name',str(a.orig_id())),json.dumps(t,ensure_ascii=False),geo))
        except (RuntimeError, ValueError) as e:
            self.errors.append({'id':a.orig_id(),'error':str(e)})


def assign(db):
    rows=db.execute('SELECT id,name,geometry FROM provinces ORDER BY id').fetchall()
    geoms=[shape(json.loads(r[2])) for r in rows]
    prepare(geoms)
    tree=STRtree(geoms)
    def province(x,y):
        point=Point(x,y)
        hits=[i for i in tree.query(point) if geoms[int(i)].covers(point)]
        return rows[int(hits[0])][1] if len(hits)==1 else 'UNASSIGNED' if not len(hits) else 'AMBIGUOUS'
    for rid,geo in db.execute('SELECT id,geometry FROM roads').fetchall():
        p=LineString(json.loads(geo)).interpolate(.5,normalized=True)
        db.execute('UPDATE roads SET province=? WHERE id=?',(province(p.x,p.y),rid))
    for fid,x,y in db.execute('SELECT id,lon,lat FROM features WHERE lon IS NOT NULL').fetchall():
        db.execute('UPDATE features SET province=? WHERE id=?',(province(x,y),fid))
    # Resolve relations via actual via nodes/ways; do not pretend this is a sign position.
    for rid,members in db.execute('SELECT id,members FROM relations').fetchall():
        for typ,ref,role in json.loads(members):
            if role not in ('via','device','from'):
                continue
            found=db.execute('SELECT lon,lat,province FROM features WHERE osm_type=? AND osm_id=? AND lon IS NOT NULL LIMIT 1',('node' if typ=='n' else 'way',ref)).fetchone()
            if not found and typ=='w':
                road=db.execute('SELECT geometry,province FROM roads WHERE id=?',(ref,)).fetchone()
                if road:
                    p=LineString(json.loads(road[0])).interpolate(.5,normalized=True)
                    found=(p.x,p.y,road[1])
            if found:
                db.execute('UPDATE features SET lon=?,lat=?,province=? WHERE osm_type="relation" AND osm_id=?',(*found,rid))
                break
    db.execute('INSERT OR IGNORE INTO feature_index SELECT id,lon,lon,lat,lat FROM features WHERE lon IS NOT NULL')
    # Link node evidence only by shared OSM node, never nearest parallel road.
    node_roads=collections.defaultdict(list)
    wanted={r[0] for r in db.execute('SELECT osm_id FROM features WHERE osm_type="node"')}
    for rid,nodes in db.execute('SELECT id,nodes FROM roads'):
        for nid in json.loads(nodes):
            if nid in wanted: node_roads[nid].append(rid)
    db.execute('CREATE TABLE node_road_links(node_id INTEGER,road_id INTEGER,PRIMARY KEY(node_id,road_id))')
    for nid,rids in node_roads.items():
        db.executemany('INSERT OR IGNORE INTO node_road_links VALUES(?,?)',[(nid,r) for r in rids])
        if len(set(rids))==1:
            db.execute('UPDATE features SET road_id=? WHERE osm_type="node" AND osm_id=?',(rids[0],nid))
    db.commit()


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--pbf',type=Path,default=Path('data/vietnam-latest.osm.pbf'))
    args=parser.parse_args()
    out=ROOT/'output';out.mkdir(exist_ok=True)
    path=out/'traffic.sqlite'
    if path.exists(): raise SystemExit('Database exists; choose a fresh output directory or archive it first.')
    start=time.perf_counter()
    db=connect(path)
    digest=hashlib.file_digest(args.pbf.open('rb'),'sha256').hexdigest()
    reader=osmium.io.Reader(str(args.pbf))
    header={k:reader.header().get(k) for k in ('generator','osmosis_replication_timestamp','osmosis_replication_sequence_number','osmosis_replication_base_url')}
    reader.close()
    for k,v in {'pbf_sha256':digest,'pbf_header':header,'generated_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'license':'ODbL-1.0; © OpenStreetMap contributors','schema_version':1}.items():
        db.execute('INSERT INTO metadata VALUES(?,?)',(k,json.dumps(v,ensure_ascii=False)))
    handler=Extract(db)
    # Cache every node in native code, but avoid Python callbacks for millions
    # of irrelevant untagged nodes. Preserve arbitrary conditional/speed tags
    # on roads; nodes with unusual restriction-only keys are covered below.
    keys=('highway','traffic_sign','traffic_sign:forward','traffic_sign:backward',
          'maxspeed','maxspeed:forward','maxspeed:backward','maxspeed:conditional',
          'type','enforcement','man_made','barrier','access','vehicle','motor_vehicle',
          'motorcar','hgv','maxheight','maxweight','maxwidth','maxlength','hazmat',
          'restriction','restriction:conditional','oneway','overtaking')
    processor=osmium.FileProcessor(str(args.pbf)).with_locations('flex_mem').with_filter(osmium.filter.KeyFilter(*keys))
    for obj in processor:
        if obj.is_node(): handler.node(obj)
        elif obj.is_way(): handler.way(obj)
        elif obj.is_relation(): handler.relation(obj)
    db.commit();print('Extracted',time.perf_counter()-start,flush=True)
    bounds=Boundaries(db)
    bounds.apply_file(str(args.pbf),locations=True,idx='flex_mem')
    db.commit();print('Boundaries',db.execute('SELECT count(*) FROM provinces').fetchone(),flush=True)
    assign(db)
    db.executescript('CREATE INDEX feature_kind ON features(kind); CREATE INDEX feature_road ON features(road_id); CREATE INDEX road_province ON roads(province); ANALYZE;')
    db.commit()
    result={'seconds':time.perf_counter()-start,'invalid_geometry':dict(handler.invalid),'boundary_errors':bounds.errors,'pbf_sha256':digest,'header':header,'integrity_check':db.execute('PRAGMA integrity_check').fetchone()[0]}
    (out/'extraction.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(result,ensure_ascii=False),flush=True)


if __name__=='__main__': main()
