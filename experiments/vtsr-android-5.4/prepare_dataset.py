from __future__ import annotations
import io, json, urllib.request, zipfile
from pathlib import Path

URL='https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam/resolve/main/traffic-sign-detection-vietnam.zip'
ROOT=Path(__file__).resolve().parent
OUT=ROOT/'dataset_images'; OUT.mkdir(exist_ok=True)
BLOCK=4*1024*1024
TARGETS={'speed_40':2,'speed_50':39,'speed_60':12,'speed_80':41,'P-102':0,'STOP':64,'NO_SIGN':None}
class RangeFile(io.RawIOBase):
    def __init__(self,url):
        self.url=url; self.pos=0; self.cache={}
        with urllib.request.urlopen(urllib.request.Request(url,method='HEAD'),timeout=30) as r: self.size=int(r.headers['Content-Length'])
    def seekable(self): return True
    def readable(self): return True
    def tell(self): return self.pos
    def seek(self,off,whence=io.SEEK_SET):
        self.pos=off if whence==io.SEEK_SET else self.pos+off if whence==io.SEEK_CUR else self.size+off
        return self.pos
    def read(self,n=-1):
        if n is None or n<0: n=self.size-self.pos
        n=min(n,self.size-self.pos); out=bytearray()
        while n:
            i=self.pos//BLOCK; start=i*BLOCK
            if i not in self.cache:
                end=min(start+BLOCK,self.size)-1
                req=urllib.request.Request(self.url,headers={'Range':f'bytes={start}-{end}'})
                with urllib.request.urlopen(req,timeout=90) as r:
                    if r.status!=206: raise RuntimeError(f'Range request failed status={r.status}')
                    self.cache[i]=r.read()
                if len(self.cache)>24: self.cache.pop(next(iter(self.cache)))
            block=self.cache[i]; off=self.pos-start; take=min(n,len(block)-off)
            if take<=0: break
            out.extend(block[off:off+take]); self.pos+=take; n-=take
        return bytes(out)

def parse_label(data:bytes):
    rows=[]
    for line in data.decode('utf-8').splitlines():
        p=line.split()
        if len(p)==5: rows.append([int(p[0]),*map(float,p[1:])])
    return rows

with zipfile.ZipFile(RangeFile(URL)) as z:
    names=z.namelist()
    label_names=sorted((n for n in names if n.startswith('dataset/test/labels/') and n.lower().endswith('.txt')),key=lambda n:int(Path(n).stem))
    selected={}
    negative=None
    for label_name in label_names:
        rows=parse_label(z.read(label_name))
        classes={r[0] for r in rows}
        image_name='dataset/test/images/'+Path(label_name).stem+'.jpg'
        if image_name not in names: continue
        if not rows and negative is None: negative=(label_name,image_name,rows)
        for key,cid in TARGETS.items():
            if cid is None or key in selected or cid not in classes: continue
            requested={v for v in TARGETS.values() if v is not None}
            if not (classes & requested - {cid}): selected[key]=(label_name,image_name,rows)
    selected['NO_SIGN']=negative
    report={'dataset':'star092304/Traffic-sign-detection-VietNam','dataset_license':'CC BY 4.0 (dataset card)','source_archive':URL,'archive_bytes':904774951,'test_images':[]}
    for key,item in selected.items():
        if item is None: report['test_images'].append({'case':key,'status':'UNAVAILABLE_IN_TEST_SPLIT'}); continue
        label_name,image_name,rows=item
        image_bytes=z.read(image_name); label_bytes=z.read(label_name)
        out_name=f'{key}_{Path(image_name).name}'
        (OUT/out_name).write_bytes(image_bytes)
        (OUT/f'{key}_{Path(image_name).stem}.txt').write_bytes(label_bytes)
        report['test_images'].append({'case':key,'image':out_name,'source_archive_path':image_name,'label_path':label_name,'ground_truth_yolo':rows,'image_bytes':len(image_bytes)})
        print(key,image_name,'boxes',len(rows),'bytes',len(image_bytes),'gt_classes',[r[0] for r in rows])
    (ROOT/'dataset_manifest.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
