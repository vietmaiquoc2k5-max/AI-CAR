"""Inspect public catalogue pages and published links, never internal app endpoints."""
import concurrent.futures
from html.parser import HTMLParser
import json
import re
import urllib.request
from pathlib import Path

ROOT=Path(__file__).resolve().parent


class Page(HTMLParser):
    def __init__(self):super().__init__();self.href=None;self.words=[];self.links=[];self.text=[];self.skip=0
    def handle_starttag(self,tag,attrs):
        if tag in ('script','style'):self.skip+=1
        if tag=='a':self.href=dict(attrs).get('href');self.words=[]
    def handle_data(self,data):
        if not self.skip:self.text.append(data)
        if self.href:self.words.append(data)
    def handle_endtag(self,tag):
        if tag in ('script','style'):self.skip=max(0,self.skip-1)
        if tag=='a' and self.href:self.links.append((self.href,' '.join(self.words).strip()));self.href=None


def fetch(url):
    try:
        with urllib.request.urlopen(url,timeout=20) as r:raw=r.read(2*1024*1024)
        page=Page();page.feed(raw.decode('utf-8',errors='replace'))
        return {'url':url,'status':200,'links':[{'url':h,'title':t} for h,t in page.links if '/datasets/' in h or 'dataset' in h or 'license' in h],
                'text_excerpt':' '.join(page.text)[:1200],'dataset_license': 'unspecified' if 'Giấy phép không được chỉ định' in ' '.join(page.text) else 'not_verified'}
    except Exception as e:return {'url':url,'error':str(e)}


if __name__=='__main__':
    urls=[f'https://opendata.khanhhoa.gov.vn/datasets?page={i}' for i in range(1,6)]
    urls+=['https://opendata.khanhhoa.gov.vn/datasets/du-lieu-cac-cang-ben-thuy-noi-dia-khu-neo-dau','https://opendata.hochiminhcity.gov.vn/search/type/dataset']
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:rows=list(pool.map(fetch,urls))
    inventory={}
    for row in rows:
        for link in row.get('links',[]):
            if '/datasets/' in link['url'] and len(link['title'])>len(inventory.get(link['url'],'')):inventory[link['url']]=link['title']
    result={'pages':rows,'khanhhoa_dataset_titles':inventory,'imported_observations':0,'reason':'No verified geocoded road warning dataset with offline reuse license from these pages'}
    (ROOT/'output/catalogues.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(result,indent=2,ensure_ascii=False))
