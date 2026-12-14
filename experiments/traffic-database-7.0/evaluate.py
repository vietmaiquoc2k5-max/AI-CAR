"""National summaries, offline candidate queries and real-geometry replay checks."""
import collections
import csv
import html
import json
import math
import platform
import random
import re
import sqlite3
import statistics
import time
from pathlib import Path

import folium
from shapely.geometry import LineString
from research import ROOT, distance

AREAS={'HCMC':(106.4,10.6,107.0,11.0),'Hanoi':(105.6,20.8,106.1,21.3),'Phan_Rang':(108.85,11.45,109.15,11.75)}


def nearby(db, lon, lat, radius=200, table='feature'):
    dy=radius/111320; dx=dy/math.cos(math.radians(lat))
    # RTree produces rectangle candidates; caller must calculate distance.
    return db.execute(f'SELECT id FROM {table}_index WHERE min_lon<=? AND max_lon>=? AND min_lat<=? AND max_lat>=?',(lon+dx,lon-dx,lat+dy,lat-dy)).fetchall()


def heading(a,b):
    return math.degrees(math.atan2((b[0]-a[0])*math.cos(math.radians((a[1]+b[1])/2)),b[1]-a[1]))%360


def delta(a,b): return abs((a-b+180)%360-180)


def match(db, lon, lat, course, radius=50):
    results=[]
    scale=math.cos(math.radians(lat))
    for (rid,) in nearby(db,lon,lat,radius,'road'):
        geo,oneway=db.execute('SELECT geometry,oneway FROM roads WHERE id=?',(rid,)).fetchone()
        coords=json.loads(geo)
        best=(float('inf'),None)
        for a,b in zip(coords,coords[1:]):
            ax=(a[0]-lon)*111320*scale; ay=(a[1]-lat)*111320
            bx=(b[0]-lon)*111320*scale; by=(b[1]-lat)*111320
            dx=bx-ax;dy=by-ay
            if dx*dx+dy*dy==0: continue
            t=max(0,min(1,-(ax*dx+ay*dy)/(dx*dx+dy*dy)))
            d=math.hypot(ax+t*dx,ay+t*dy)
            if d<best[0]: best=(d,heading(a,b))
        d,h=best
        if h is None or d>radius: continue
        if oneway=='-1': allowed=[(h+180)%360]
        elif oneway in ('yes','1','true'): allowed=[h]
        else: allowed=[h,(h+180)%360]
        error=min(delta(course,h) for h in allowed)
        if error<=45: results.append({'road_id':rid,'distance_m':d,'heading_error':error,'oneway':oneway})
    return sorted(results,key=lambda x:x['distance_m']+x['heading_error']*.2)


def write_csv(path, columns, rows):
    with path.open('w',newline='',encoding='utf-8-sig') as f:
        w=csv.writer(f);w.writerow(columns);w.writerows(rows)


def main():
    out=ROOT/'output'; db=sqlite3.connect(out/'traffic.sqlite')
    # Metadata such as traffic_sign:direction is retained in raw tags, but is
    # not an additional sign. Also normalizes DBs from the initial extraction.
    db.execute("DELETE FROM feature_index WHERE id IN (SELECT id FROM features WHERE kind='traffic_sign' AND tag_key NOT IN ('traffic_sign','traffic_sign:forward','traffic_sign:backward','traffic_sign:both'))")
    db.execute("DELETE FROM features WHERE kind='traffic_sign' AND tag_key NOT IN ('traffic_sign','traffic_sign:forward','traffic_sign:backward','traffic_sign:both')")
    db.commit()
    summary={}
    summary['counts']={t:db.execute(f'SELECT count(*) FROM {t}').fetchone()[0] for t in ('roads','features','relations','provinces')}
    summary['features_by_kind']=dict(db.execute('SELECT kind,count(*) FROM features GROUP BY kind'))
    summary['values_by_kind']={kind:dict(db.execute('SELECT value,count(*) FROM features WHERE kind=? GROUP BY value ORDER BY count(*) DESC',(kind,))) for kind in summary['features_by_kind']}
    signs=collections.Counter()
    sign_map={'102':'no_entry','123a':'no_left_turn','123b':'no_right_turn','124a':'no_u_turn','124b':'no_u_turn_motorcar','124c':'no_left_or_u_turn','124d':'no_right_or_u_turn','124e':'no_left_or_u_turn_motorcar','124f':'no_right_or_u_turn_motorcar','125':'no_overtaking','126':'no_overtaking_hgv'}
    for val, in db.execute("SELECT value FROM features WHERE kind='traffic_sign'"):
        if val.lower() in ('stop','no_entry','no_left_turn','no_right_turn','no_u_turn','no_overtaking'):
            signs[val.lower()]+=1
        elif val.upper().startswith(('VN:','P.')):
            found=set()
            for token in re.split('[;,]',val.removeprefix('VN:')):
                code=token.strip().lower().removeprefix('vn:').removeprefix('p').lstrip('.').split(':',1)[0].strip()
                if code in sign_map: found.add(sign_map[code])
            signs.update(found)
    summary['recognized_sign_evidence']=dict(signs)
    write_csv(out/'traffic_sign_values.csv',['raw_value','evidence_rows'],db.execute("SELECT value,count(*) FROM features WHERE kind='traffic_sign' GROUP BY value ORDER BY count(*) DESC"))
    total,tagged,numeric=db.execute('SELECT sum(length_m),sum(length_m*speed_tagged),sum(length_m*numeric_speed) FROM roads').fetchone()
    summary['length']={'road_km':total/1000,'speed_tagged_km':tagged/1000,'numeric_speed_km':numeric/1000,'speed_tagged_percent':100*tagged/total,'numeric_speed_percent':100*numeric/total}
    summary['quality']={'unlocated_features':db.execute('SELECT count(*) FROM features WHERE lon IS NULL').fetchone()[0],'features_with_road':db.execute('SELECT count(*) FROM features WHERE road_id IS NOT NULL').fetchone()[0],'direction_values':dict(db.execute('SELECT direction,count(*) FROM features GROUP BY direction')),'unique_objects':db.execute('SELECT count(*) FROM (SELECT DISTINCT osm_type,osm_id FROM features)').fetchone()[0]}
    write_csv(out/'provinces.csv',['province','road_km','speed_tagged_km','coverage_percent','features'],[(p,l/1000,s/1000,100*s/l if l else 0,db.execute('SELECT count(*) FROM features WHERE province=?',(p,)).fetchone()[0]) for p,l,s in db.execute('SELECT province,sum(length_m),sum(length_m*speed_tagged) FROM roads GROUP BY province')])
    write_csv(out/'province_features.csv',['province','kind','count'],db.execute('SELECT coalesce(province,"UNLOCATED"),kind,count(*) FROM features GROUP BY province,kind'))
    write_csv(out/'road_classes.csv',['highway','ways','length_km','speed_km','coverage_percent'],[(h,n,l/1000,s/1000,100*s/l) for h,n,l,s in db.execute('SELECT highway,count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads GROUP BY highway')])
    write_csv(out/'routes.csv',['ref','ways','length_km','speed_km','coverage_percent'],[(ref,n,l/1000,s/1000,100*s/l) for ref,n,l,s in db.execute('SELECT ref,count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads WHERE ref IS NOT NULL GROUP BY ref ORDER BY sum(length_m) DESC')])
    summary['areas']={}
    map_=folium.Map(location=[16,107],zoom_start=6,tiles=None)
    folium.TileLayer('OpenStreetMap').add_to(map_)
    checks=[];query_points=[]
    for name,(x1,y1,x2,y2) in AREAS.items():
        roads=db.execute('SELECT r.id,r.geometry,r.oneway,r.length_m,r.speed_tagged FROM roads r JOIN road_index i ON r.id=i.id WHERE i.min_lon>=? AND i.max_lon<=? AND i.min_lat>=? AND i.max_lat<=? ORDER BY r.id',(x1,x2,y1,y2)).fetchall()
        feats=db.execute('SELECT kind,count(*) FROM features WHERE lon BETWEEN ? AND ? AND lat BETWEEN ? AND ? GROUP BY kind',(x1,x2,y1,y2)).fetchall()
        length=sum(r[3] for r in roads);speed=sum(r[3]*r[4] for r in roads)
        summary['areas'][name]={'bbox':[x1,y1,x2,y2],'contained_road_ways':len(roads),'road_km':length/1000,'speed_km':speed/1000,'coverage_percent':100*speed/length if length else 0,'features_by_kind':dict(feats)}
        rng=random.Random(70)
        sample=rng.sample(roads,min(100,len(roads)))
        for rid,geo,oneway,_,_ in sample:
            coords=json.loads(geo)
            # Midpoint of longest real segment avoids intersections and duplicate nodes.
            a,b=max(zip(coords,coords[1:]),key=lambda ab:distance(*ab))
            p=((a[0]+b[0])/2,(a[1]+b[1])/2)
            h=heading(a,b);h=(h+180)%360 if oneway=='-1' else h
            hits=match(db,*p,h)
            reverse=match(db,*p,(h+180)%360)
            checks.append({'area':name,'road_id':rid,'lon':p[0],'lat':p[1],'heading':h,'matched':hits[0]['road_id'] if hits else None,'expected_in_candidates':any(c['road_id']==rid for c in hits),'ambiguous':len(hits)>1 and hits[1]['distance_m']<5,'oneway':oneway,'reverse_excludes_source':not any(c['road_id']==rid for c in reverse) if oneway in ('yes','1','true','-1') else None})
            query_points.append(p)
        group=folium.FeatureGroup(name=name+' real evidence (up to 600 records)',show=True)
        for typ,oid,kind,value,x,y,direction in db.execute("SELECT osm_type,osm_id,kind,value,lon,lat,direction FROM features WHERE lon BETWEEN ? AND ? AND lat BETWEEN ? AND ? ORDER BY CASE WHEN kind LIKE '%enforcement%' OR kind='speed_camera' THEN 0 WHEN kind='traffic_sign' THEN 1 WHEN kind='turn_restriction' THEN 2 WHEN kind='speed_limit' THEN 3 WHEN kind='stop' THEN 4 WHEN kind='traffic_signals' THEN 5 ELSE 6 END,id LIMIT 600",(x1,x2,y1,y2)):
            popup=html.escape(f'{typ}/{oid}: {kind}={value}; direction={direction}')+f'<br><a href="https://www.openstreetmap.org/{typ}/{oid}" target="_blank">OSM source</a>'
            folium.CircleMarker([y,x],radius=3,popup=popup,color='#b33125').add_to(group)
        group.add_to(map_)
        speed_layer=folium.FeatureGroup(name=name+' speed-tagged roads',show=False)
        speed_features=[]
        for rid,geo,_,_,tagged in roads:
            if tagged:
                speed_features.append({'type':'Feature','properties':{'osm_way_id':rid},'geometry':{'type':'LineString','coordinates':json.loads(geo)}})
        folium.GeoJson({'type':'FeatureCollection','features':speed_features},
                       style_function=lambda feature: {'color':'blue','weight':3},
                       popup=folium.GeoJsonPopup(fields=['osm_way_id'])).add_to(speed_layer)
        speed_layer.add_to(map_)
    folium.LayerControl().add_to(map_)
    folium.Element('<div style="position:fixed;bottom:25px;left:15px;z-index:9999;background:white;padding:8px">Research only. © OpenStreetMap contributors / ODbL. Subset layers, not complete inventory.</div>').add_to(map_.get_root().html)
    map_.save(str(out/'traffic-map.html'))
    (out/'road_matching.json').write_text(json.dumps(checks,indent=2),encoding='utf-8')
    summary['replay']={'cases':len(checks),'top1_same_way':sum(c['matched']==c['road_id'] for c in checks),'expected_in_candidates':sum(c['expected_in_candidates'] for c in checks),'ambiguous':sum(c['ambiguous'] for c in checks),'oneway_reverse_cases':sum(c['reverse_excludes_source'] is not None for c in checks),'oneway_reverse_pass':sum(c['reverse_excludes_source'] is True for c in checks),'ground_truth':'OSM geometry replay; not recorded GPS or field validation'}
    bench={'host':platform.platform(),'python':platform.python_version(),'sqlite':sqlite3.sqlite_version,'query_plan':db.execute('EXPLAIN QUERY PLAN SELECT id FROM feature_index WHERE min_lon<=107 AND max_lon>=106 AND min_lat<=11 AND max_lat>=10').fetchall()}
    for name,fn,repeats in [('feature_bbox_200m',lambda p:nearby(db,*p),10),('road_match_50m',lambda p:match(db,*p,90),2)]:
        times=[];counts=[]
        for _ in range(repeats):
            for p in query_points:
                start=time.perf_counter_ns();r=fn(p);times.append((time.perf_counter_ns()-start)/1e6);counts.append(len(r))
        times.sort()
        bench[name]={'queries':len(times),'p50_ms':statistics.median(times),'p95_ms':times[int(.95*(len(times)-1))],'p99_ms':times[int(.99*(len(times)-1))],'max_ms':max(times),'mean_candidates':statistics.mean(counts),'cache':'same-connection warm OS cache; first call included'}
    summary['database_bytes']=(out/'traffic.sqlite').stat().st_size
    for name,obj in [('summary.json',summary),('benchmark.json',bench)]:
        (out/name).write_text(json.dumps(obj,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps({'summary':summary['counts'],'length':summary['length'],'replay':summary['replay'],'benchmark':bench},indent=2),flush=True)


if __name__=='__main__': main()
