"""Measure real OSM geometry replay, not field/GNSS accuracy."""
import collections
import csv
import datetime
import json
import random
import sqlite3
import statistics
import time
from pathlib import Path
from compact import ROOT,source,unpack_coords,unpack_json,sha256,SOURCE_SHA,SOURCE
from lookup import match,nearby,heading
from rules import resolve_speed


def perf(fn,points,repeats=3):
    elapsed=[]
    for _ in range(repeats):
        for p in points:
            start=time.perf_counter_ns();fn(p);elapsed.append((time.perf_counter_ns()-start)/1e6)
    elapsed.sort();n=len(elapsed)
    return {'queries':n,'p50_ms':statistics.median(elapsed),'p95_ms':elapsed[int(.95*(n-1))],'p99_ms':elapsed[int(.99*(n-1))],'max_ms':max(elapsed),'cache':'warm OS cache; same connection; first call included'}


def main():
    db=sqlite3.connect((ROOT/'output/pilot.sqlite').as_uri()+'?mode=ro',uri=True);db.execute('PRAGMA temp_store=MEMORY');src=source()
    assert db.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
    assert sha256(SOURCE)==SOURCE_SHA
    assert db.execute('SELECT count(*) FROM roads').fetchone()[0]==db.execute('SELECT count(*) FROM road_index').fetchone()[0]
    assert db.execute('SELECT count(*) FROM features WHERE lon IS NOT NULL').fetchone()[0]==db.execute('SELECT count(*) FROM feature_index').fetchone()[0]
    points=[]
    old=ROOT.parent/'traffic-database-7.0/output'
    for p in json.loads((old/'road_matching.json').read_text(encoding='utf-8')):
        if db.execute('SELECT 1 FROM roads WHERE id=? AND core=1',(p['road_id'],)).fetchone():points.append({'category':p['area'],'road_id':p['road_id'],'lon':p['lon'],'lat':p['lat'],'course':p['heading']})
    for p in json.loads((old/'corridor_matching.json').read_text(encoding='utf-8'))['cases']:
        if db.execute('SELECT 1 FROM roads WHERE id=? AND core=1',(p['road_id'],)).fetchone():points.append({'category':p['group'],'road_id':p['road_id'],'lon':p['lon'],'lat':p['lat'],'course':p['course']})
    for name,condition in [('Khanh_Hoa',"province=1887959"),('bridge',"bridge IS NOT NULL AND bridge!='no'"),('tunnel',"tunnel IS NOT NULL AND tunnel!='no'"),('reverse_oneway',"oneway='-1'"),('service',"highway='service'")]:
        rows=db.execute(f'SELECT id,geom,oneway FROM roads WHERE core=1 AND {condition} ORDER BY id').fetchall()
        for rid,blob,oneway in random.Random(71).sample(rows,min(25,len(rows))):
            coords=unpack_coords(blob);a,b=max(zip(coords,coords[1:]),key=lambda ab:(ab[0][0]-ab[1][0])**2+(ab[0][1]-ab[1][1])**2)
            course=heading(a,b);course=(course+180)%360 if oneway=='-1' else course
            points.append({'category':name,'road_id':rid,'lon':(a[0]+b[0])/2,'lat':(a[1]+b[1])/2,'course':course})
    # Genuine shared OSM nodes, including junction ambiguity. No noisy fake GPS.
    count=0
    for rid,blob,oneway in db.execute("SELECT id,geom,oneway FROM roads WHERE core=1 AND highway IN ('primary','secondary') ORDER BY id"):
        coords=unpack_coords(blob)
        if len(coords)<2 or coords[0]==coords[1]:continue
        p=coords[0];course=heading(coords[0],coords[1]);course=(course+180)%360 if oneway=='-1' else course
        hits=match(db,*p,course)
        if len(hits['candidates'])>1 and hits['ambiguous']:
            points.append({'category':'junction_geometry','road_id':rid,'lon':p[0],'lat':p[1],'course':course});count+=1
        if count>=25:break
    rows=[];categories=collections.defaultdict(collections.Counter)
    for p in points:
        got=match(db,p['lon'],p['lat'],p['course']);before=match(src,p['lon'],p['lat'],p['course'],compact=False)
        ids=[r['road_id'] for r in got['candidates']];original=[r['road_id'] for r in before['candidates']]
        one=db.execute('SELECT oneway FROM roads WHERE id=?',(p['road_id'],)).fetchone()[0]
        reverse=match(db,p['lon'],p['lat'],(p['course']+180)%360)
        reverse_ok=all(c['road_id']!=p['road_id'] for c in reverse['candidates']) if one in ('yes','true','1','-1') else None
        record=dict(p,top1=ids[0] if ids else None,expected_in_candidates=p['road_id'] in ids,candidate_set_equal=set(ids)==set(original),top1_equal=(ids[:1]==original[:1]),ambiguous=got['ambiguous'],usable_for_replay=got['usable_for_replay'],oneway_reverse_excluded=reverse_ok)
        rows.append(record);c=categories[p['category']];c['cases']+=1;c['top1_source']+=int(record['top1']==p['road_id']);c['candidate_set_equal']+=record['candidate_set_equal'];c['expected_in_candidates']+=record['expected_in_candidates'];c['ambiguous']+=record['ambiguous'];c['oneway_reverse_cases']+=reverse_ok is not None;c['oneway_reverse_pass']+=reverse_ok is True
    assert all(r['candidate_set_equal'] and r['top1_equal'] for r in rows),'Loss of candidates versus original research DB'
    assert all(r['oneway_reverse_excluded'] is not False for r in rows)
    sample=points[:300]
    bench={}
    regional_raw=sqlite3.connect((ROOT/'output/baseline-pilot.sqlite').as_uri()+'?mode=ro',uri=True)
    for label,conn,compact in [('phase70_national',src,False),('same_region_raw',regional_raw,False),('phase71',db,True)]:
        bench[label]={'bbox_200m':perf(lambda p:nearby(conn,p['lon'],p['lat'],200,'feature'),sample,5),'map_match_50m':perf(lambda p:match(conn,p['lon'],p['lat'],p['course'],compact=compact),sample,2)}
    # Counterfactual reverse travel on genuinely two-way roads.
    both=[]
    for r in points:
        one,blob=db.execute('SELECT oneway,rules FROM roads WHERE id=?',(r['road_id'],)).fetchone()
        tags=unpack_json(blob)
        if one in (None,'no','0','false') and tags.get('junction')!='roundabout' and 'oneway:conditional' not in tags:both.append(r)
        if len(both)==25:break
    two_way_pass=sum(any(c['road_id']==p['road_id'] for c in match(db,p['lon'],p['lat'],(p['course']+180)%360)['candidates']) for p in both)
    coverage=[]
    province_names=dict(src.execute('SELECT id,name FROM provinces'))
    original_coverage={h:(n,length,speed) for h,n,length,speed in src.execute("SELECT highway,count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads WHERE province IN (?,?) OR highway IN ('motorway','motorway_link') GROUP BY highway",(province_names[1887959],province_names[1973756]))}
    for highway,n,length,speed in db.execute('SELECT highway,count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads WHERE core=1 GROUP BY highway'):
        original=original_coverage[highway]
        assert n==original[0] and abs(length-original[1])<.01 and abs(speed-original[2])<.01
        coverage.append({'highway':highway,'ways':n,'road_km':length/1000,'speed_km':speed/1000,'percent_before':100*original[2]/original[1],'percent_after':100*speed/length})
    age=collections.Counter();evidence=collections.Counter();additional=collections.Counter()
    for updated,rules in db.execute('SELECT updated,rules FROM roads WHERE core=1'):
        age['last_osm_edit_before_2024_12_14']+=updated[:10]<'2024-12-14'
        tags=unpack_json(rules)
        evidence[resolve_speed(tags,{'direction':'forward'})['evidence']]+=1
        if any(k in tags for k in ('check_date','survey:date','check_date:maxspeed')):age['has_check_or_survey_date_tag']+=1
    for key,val,n in db.execute('SELECT tag_key,value,count(*) FROM expansion GROUP BY tag_key,value'):additional[key+':'+val]=n
    unlocated=db.execute('SELECT count(*) FROM features WHERE lon IS NULL').fetchone()[0]
    cameras={r[0] for r in db.execute("SELECT osm_id FROM features WHERE osm_type='node' AND kind='speed_camera'")}
    relation_device_overlap=0
    for blob, in db.execute('SELECT members FROM relations'):
        relation_device_overlap+=any(typ=='n' and nid in cameras and role=='device' for typ,nid,role in unpack_json(blob))
    result={'method':'real OSM geometry replay, not GNSS field evidence','cases':len(rows),'by_category':dict(categories),'two_way_reverse':{'cases':len(both),'pass':two_way_pass},'coverage':coverage,'source_unchanged_sha256':sha256(SOURCE),'integrity':'ok','unlocated_features':unlocated,'incomplete_relations':db.execute('SELECT count(*) FROM relations WHERE complete=0').fetchone()[0],'edit_age_not_field_freshness':dict(age),'forward_evidence_with_unverified_context':dict(evidence),'additional_indexed_rules':dict(additional),'speed_camera_nodes':len(cameras),'relations_sharing_explicit_camera_device_node':relation_device_overlap,'benchmark':bench}
    (ROOT/'output/validation.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    (ROOT/'output/replay.json').write_text(json.dumps(rows,indent=2,ensure_ascii=False),encoding='utf-8')
    assets=ROOT/'android-harness/app/src/main/assets';assets.mkdir(parents=True,exist_ok=True)
    (assets/'points.json').write_text(json.dumps(points,separators=(',',':')),encoding='utf-8')
    print(json.dumps(result,indent=2,ensure_ascii=False))


if __name__=='__main__':main()
