"""Check the actual national DB and saved replay results, not synthetic detections."""
import json
import hashlib
import csv
import sqlite3
from research import ROOT
from shapely import STRtree, prepare
from shapely.geometry import shape, Point

db=sqlite3.connect(ROOT/'output/traffic.sqlite')
assert db.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
assert db.execute('SELECT count(*) FROM roads').fetchone()[0]>0
summary=json.loads((ROOT/'output/summary.json').read_text(encoding='utf-8'))
for table in ('roads','features','relations','provinces'):
    assert summary['counts'][table]==db.execute(f'SELECT count(*) FROM {table}').fetchone()[0]
with (ROOT/'output/provinces.csv').open(encoding='utf-8-sig',newline='') as stream:
    province_rows=list(csv.DictReader(stream))
assert abs(sum(float(r['road_km']) for r in province_rows)-summary['length']['road_km'])<1e-5
assert db.execute('SELECT count(*) FROM roads WHERE length_m<0').fetchone()[0]==0
assert db.execute('SELECT count(*) FROM roads').fetchone()[0]==db.execute('SELECT count(*) FROM road_index').fetchone()[0]
assert db.execute('SELECT count(*) FROM features WHERE lon IS NOT NULL').fetchone()[0]==db.execute('SELECT count(*) FROM feature_index').fetchone()[0]
assert db.execute('SELECT count(*) FROM features WHERE road_id IS NOT NULL AND road_id NOT IN (SELECT id FROM roads)').fetchone()[0]==0
assert db.execute('SELECT count(*) FROM features WHERE kind="surveillance_unknown" AND tag_key!="man_made"').fetchone()[0]==0
rows=json.loads((ROOT/'output/road_matching.json').read_text(encoding='utf-8'))
assert len(rows)==300
assert all(r['expected_in_candidates'] for r in rows)
assert all(r['reverse_excludes_source'] is not False for r in rows)
corridors=json.loads((ROOT/'output/corridor_matching.json').read_text(encoding='utf-8'))
assert len(corridors['cases'])==200
assert all(c['expected_in_candidates'] for c in corridors['cases'])
assert all(c['reverse_excludes_source'] is not False for c in corridors['cases'])
geoms=[shape(json.loads(r[0])) for r in db.execute('SELECT geometry FROM provinces')]
prepare(geoms)
tree=STRtree(geoms)
for r in rows:
    point=Point(r['lon'],r['lat'])
    original={int(i) for i in tree.query(point,predicate='intersects')}
    prepared={int(i) for i in tree.query(point) if geoms[int(i)].covers(point)}
    assert original==prepared
result={'integrity':'ok','rtree_counts':'equal to located source rows','foreign_road_links':'all valid','real_geometry_replay_cases':len(rows),'expected_way_in_candidates':'all','oneway_reverse_filter':'all applicable cases passed'}
result['prepared_province_predicate_replay']='300 real points equivalent to original intersects predicate'
result['corridor_real_way_replay_cases']=len(corridors['cases'])
db.close()
with (ROOT/'output/traffic.sqlite').open('rb') as stream:
    result['database_sha256']=hashlib.file_digest(stream,'sha256').hexdigest()
(ROOT/'output/verification.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
print(json.dumps(result,indent=2))
