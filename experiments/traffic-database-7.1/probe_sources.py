"""Public sources only. No account tokens, private APIs or challenge bypass."""
import concurrent.futures
import datetime
import hashlib
import json
from pathlib import Path
import urllib.request
from catalogue import Page

ROOT=Path(__file__).resolve().parent
SOURCES={
 'mapillary_docs':'https://www.mapillary.com/developer/api-documentation',
 'mapillary_terms':'https://www.mapillary.com/terms',
 'mapillary_features':'https://graph.mapillary.com/map_features?bbox=108.95,11.55,109.05,11.65&fields=id,geometry,object_value&limit=1',
 'khanhhoa':'https://opendata.khanhhoa.gov.vn/datasets',
 'hcm':'https://opendata.hochiminhcity.gov.vn/',
 'danang':'https://congdulieu.vn/',
 'hanoi':'https://data.hanoi.gov.vn/',
 'vnopenmap':'https://vnopenmap.pro.vn/',
 'official_speed_law':'https://congbaocdn.chinhphu.vn/180507251028987904/2026/9/29/470578-1790671323_v1_1790672463_signed.pdf',
 'overpass':'https://overpass-api.de/api/interpreter?data='+urllib.parse.quote('[out:json][timeout:35];area["ISO3166-1"="VN"]["admin_level"="2"]->.vn;(nwr(area.vn)["highway"="speed_camera"];nwr(area.vn)["enforcement"];nwr(area.vn)["traffic_sign"];node(area.vn)["highway"="stop"];);out meta center;'),
}


def probe(item):
    name,url=item
    row={'name':name,'url':url,'checked_utc':datetime.datetime.now(datetime.timezone.utc).isoformat()}
    try:
        req=urllib.request.Request(url,headers={'User-Agent':'AI-CAR-TrafficDataResearch/7.1'})
        with urllib.request.urlopen(req,timeout=45) as response:
            body=response.read(10*1024*1024+1)
            if len(body)>10*1024*1024:raise ValueError('Public response exceeds research size limit')
            row.update(status=response.status,bytes=len(body),sha256=hashlib.sha256(body).hexdigest())
            text=body.decode('utf-8',errors='replace')
            visible=Page()
            if not body.startswith(b'%PDF'):visible.feed(text)
            plain=' '.join(visible.text).lower()
            challenge=any(w in plain for w in ('testing whether you are a human','verify you are human','access denied','not logged in'))
            row['captcha_marker_in_html']='captcha' in text.lower()
            row['challenge_or_login']=challenge
            if challenge:row['action']='Stopped at access boundary; no bypass'
            (ROOT/'data'/f'{name}.raw').write_bytes(body)
            if name=='overpass':
                data=json.loads(text)
                if 'remark' in data:raise ValueError(data['remark'])
                row['objects']=len(data.get('elements',[]))
    except Exception as e:
        row['error']=str(e)
        row['action']='Record blocker and continue; no paid or private fallback'
    return row


if __name__=='__main__':
    (ROOT/'data').mkdir(exist_ok=True);(ROOT/'output').mkdir(exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:rows=list(pool.map(probe,SOURCES.items()))
    (ROOT/'output/sources.json').write_text(json.dumps(rows,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(rows,indent=2,ensure_ascii=False))
