"""Additional real-way consistency replay on motorways and QL-tagged roads."""
import json
import random
import sqlite3
from research import ROOT, distance
from evaluate import heading, match

db=sqlite3.connect(ROOT/'output/traffic.sqlite')
rows=db.execute("SELECT id,highway,ref,geometry,oneway FROM roads WHERE highway IN ('motorway','trunk','primary') ORDER BY id").fetchall()
groups={'motorway':[r for r in rows if r[1]=='motorway'],
        'national_route_QL':[r for r in rows if r[1]!='motorway' and (r[2] or '').upper().replace('.','').replace(' ','').startswith('QL')]}
cases=[]
for name,roads in groups.items():
    for rid,highway,ref,geo,oneway in random.Random(70).sample(roads,min(100,len(roads))):
        coords=json.loads(geo)
        a,b=max(zip(coords,coords[1:]),key=lambda pair:distance(*pair))
        p=((a[0]+b[0])/2,(a[1]+b[1])/2)
        course=heading(a,b)
        if oneway=='-1':course=(course+180)%360
        hits=match(db,*p,course)
        reverse=match(db,*p,(course+180)%360)
        cases.append({'group':name,'road_id':rid,'highway':highway,'ref':ref,
                      'lon':p[0],'lat':p[1],'course':course,'oneway':oneway,
                      'top1_same_way':bool(hits) and hits[0]['road_id']==rid,
                      'expected_in_candidates':any(r['road_id']==rid for r in hits),
                      'ambiguous_within_5m':sum(r['distance_m']<5 for r in hits)>1,
                      'reverse_excludes_source':not any(r['road_id']==rid for r in reverse) if oneway in ('yes','1','true','-1') else None})
summary={name:{'available_ways':len(roads),'cases':sum(c['group']==name for c in cases),
               'top1_same_way':sum(c['group']==name and c['top1_same_way'] for c in cases),
               'expected_in_candidates':sum(c['group']==name and c['expected_in_candidates'] for c in cases),
               'ambiguous_within_5m':sum(c['group']==name and c['ambiguous_within_5m'] for c in cases),
               'oneway_reverse_cases':sum(c['group']==name and c['reverse_excludes_source'] is not None for c in cases),
               'oneway_reverse_pass':sum(c['group']==name and c['reverse_excludes_source'] is True for c in cases)} for name,roads in groups.items()}
result={'method':'longest-segment midpoint/course on real OSM ways; not measured GNSS or field validation','summary':summary,'cases':cases}
(ROOT/'output/corridor_matching.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
assert len(cases)==200
assert all(c['expected_in_candidates'] for c in cases)
assert all(c['reverse_excludes_source'] is not False for c in cases)
print(json.dumps(summary,indent=2))
