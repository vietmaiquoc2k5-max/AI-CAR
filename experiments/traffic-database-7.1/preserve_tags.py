"""Upgrade experiment packs to conservative tag retention; never write Phase7.0."""
import json
import sqlite3
from compact import ROOT,source,traffic_tags,pack_json,unpack_json,sha256,SOURCE,SOURCE_SHA

src=source();packs={};road_sets={};object_sets={};checks={}
for region in ('pilot','hcm','khanhhoa'):
    path=ROOT/'output'/f'{region}.sqlite'
    db=sqlite3.connect(path);db.execute('PRAGMA temp_store=MEMORY');packs[region]=db
    road_sets[region]={r[0] for r in db.execute('SELECT id FROM roads')}
    object_sets[region]={(typ,oid) for typ,oid in db.execute('SELECT osm_type,osm_id FROM objects')}
    checks[region]={'roads':0,'objects':0}
for rid,text in src.execute('SELECT id,tags FROM roads'):
    targets=[k for k in packs if rid in road_sets[k]]
    if not targets:continue
    tags=traffic_tags(json.loads(text));blob=pack_json(tags)
    assert unpack_json(blob)==tags
    for region in targets:
        packs[region].execute('UPDATE roads SET rules=? WHERE id=?',(blob,rid));checks[region]['roads']+=1
seen=set()
for typ,oid,text in src.execute('SELECT osm_type,osm_id,tags FROM features'):
    key=(typ,oid)
    if key in seen:continue
    seen.add(key);targets=[k for k in packs if key in object_sets[k]]
    if not targets:continue
    blob=pack_json(traffic_tags(json.loads(text)))
    for region in targets:
        packs[region].execute('UPDATE objects SET tags=? WHERE osm_type=? AND osm_id=?',(blob,typ,oid));checks[region]['objects']+=1
for region,db in packs.items():
    db.execute('INSERT OR REPLACE INTO metadata VALUES(?,?)',('tag_retention_policy',json.dumps('all source keys except six documented editor/import bookkeeping keys')))
    db.commit();db.execute('VACUUM');db.close()
    path=ROOT/'output'/f'{region}.sqlite';report=ROOT/'output'/f'{region}-build.json'
    data=json.loads(report.read_text(encoding='utf-8'));data.update(bytes=path.stat().st_size,database_sha256=sha256(path),tag_retention_roundtrip=checks[region])
    report.write_text(json.dumps(data,indent=2,ensure_ascii=False),encoding='utf-8')
assert sha256(SOURCE)==SOURCE_SHA
(ROOT/'output/tag-retention.json').write_text(json.dumps({'policy':'denylist of six editor/import bookkeeping keys; preserve all unknown semantic keys','verified_roundtrips':checks,'source_unchanged':True},indent=2),encoding='utf-8')
print(json.dumps(checks,indent=2))
