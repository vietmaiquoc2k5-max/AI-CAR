import json
import sqlite3
from compact import ROOT,source

src=source();db=sqlite3.connect((ROOT/'output/pilot.sqlite').as_uri()+'?mode=ro',uri=True)
names=dict(src.execute('SELECT id,name FROM provinces'))
rows=[]
for label,pid in [('Khanh_Hoa',1887959),('HCMC',1973756)]:
    before=src.execute('SELECT count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads WHERE province=?',(names[pid],)).fetchone()
    after=db.execute('SELECT count(*),sum(length_m),sum(length_m*speed_tagged) FROM roads WHERE core=1 AND province=?',(pid,)).fetchone()
    assert before[0]==after[0] and abs(before[1]-after[1])<.01 and abs(before[2]-after[2])<.01
    rows.append({'region':label,'scope':'whole OSM province by way midpoint','ways':after[0],'road_km':after[1]/1000,'speed_km':after[2]/1000,'percent_before':100*before[2]/before[1],'percent_after':100*after[2]/after[1]})
box=(108.85,109.15,11.45,11.75)
sql='SELECT count(*),sum(r.length_m),sum(r.length_m*r.speed_tagged) FROM roads r JOIN road_index i ON r.id=i.id WHERE i.min_lon>=? AND i.max_lon<=? AND i.min_lat>=? AND i.max_lat<=?'
a=src.execute(sql,box).fetchone();b=db.execute(sql+' AND r.core=1',box).fetchone()
assert a[0]==b[0] and abs(a[1]-b[1])<.01 and abs(a[2]-b[2])<.01
rows.append({'region':'Phan_Rang','scope':'same wholly-contained bbox as Phase7.0','ways':b[0],'road_km':b[1]/1000,'speed_km':b[2]/1000,'percent_before':100*a[2]/a[1],'percent_after':100*b[2]/b[1]})
(ROOT/'output/regions.json').write_text(json.dumps(rows,indent=2),encoding='utf-8')
print(json.dumps(rows,indent=2))
