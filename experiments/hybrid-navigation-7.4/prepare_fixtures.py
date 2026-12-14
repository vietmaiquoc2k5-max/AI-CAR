"""Public OSM planning fixtures, never device GPS. Not an oracle of traffic law."""
import json
from pathlib import Path
import sqlite3
import zipfile

ROOT=Path(__file__).resolve().parent

def main():
    database=ROOT/'data/fixture-search.sqlite'
    with zipfile.ZipFile(ROOT.parent/'hybrid-map-7.3/output/hcm-map.zip') as z: database.write_bytes(z.read('search.sqlite'))
    c=sqlite3.connect(database)
    names=['nguyen hue','le loi','ham nghi','nam ky khoi nghia','pasteur','dong khoi','nguyen thi minh khai',
           'dien bien phu','vo van kiet','mai chi tho','nguyen van linh','truong chinh','cong hoa',
           'hoang van thu','pham van dong','vo nguyen giap','nguyen van troi','le van sy','dinh tien hoang','nguyen huu canh']
    roads=[]
    for name in names:
        query=' AND '.join('"'+s+'"' for s in name.split())
        row=c.execute("SELECT name,lat,lon FROM places WHERE places MATCH ? AND kind='road' LIMIT 1",(query,)).fetchone()
        if row and row not in roads: roads.append(row)
    assert len(roads)>=15
    routes=[]; used=set()
    for a in roads:
        for b in roads:
            if a==b or (a[0],b[0]) in used: continue
            if abs(float(a[1])-float(b[1]))+abs(float(a[2])-float(b[2]))<0.005: continue
            used.add((a[0],b[0])); routes.append(dict(id=f'hcm-{len(routes)+1:02}',start_label=a[0],end_label=b[0],start=[float(a[1]),float(a[2])],end=[float(b[1]),float(b[2])],scope='Public OSM representative road points; not GPS or restriction oracle'))
            break
    # Extra distinct pairs to make 25 HCM requests.
    for i in range(100):
        if len(routes)>=25: break
        a=roads[i%len(roads)]; b=roads[(i+7)%len(roads)]
        if a==b or (a[0],b[0]) in used: continue
        used.add((a[0],b[0])); routes.append(dict(id=f'hcm-{len(routes)+1:02}',start_label=a[0],end_label=b[0],start=[float(a[1]),float(a[2])],end=[float(b[1]),float(b[2])],scope='Public OSM representative road points; not GPS or restriction oracle'))
    assert len(routes)==25
    for i,(name,a,b) in enumerate([
        ('Hanoi',[21.0283,105.852],[21.035,105.843]),('Da Nang',[16.066,108.223],[16.058,108.223]),
        ('Nha Trang',[12.242,109.196],[12.251,109.196]),('HCM-Bien Hoa',[10.7756,106.7038],[10.948,106.823]),
        ('HCM-Vung Tau',[10.7756,106.7038],[10.345,107.084])]):
        routes.append(dict(id=f'vn-{i+1:02}',start_label=name+' A',end_label=name+' B',start=a,end=b,scope='Public planning fixture; route restrictions require separate oracle'))
    raw=json.dumps(routes,ensure_ascii=False,indent=2)
    (ROOT/'route-fixtures.json').write_text(raw,encoding='utf-8')
    (ROOT/'data/androidTestAssets/route-fixtures.json').write_text(raw,encoding='utf-8')
    print('Prepared 30 distinct public route requests from',len(roads),'OSM road points and five named public cases')

if __name__=='__main__': main()
