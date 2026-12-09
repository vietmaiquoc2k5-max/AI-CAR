from __future__ import annotations
import io, urllib.request, zipfile

URL='https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam/resolve/main/traffic-sign-detection-vietnam.zip'
BLOCK=4*1024*1024
class RangeFile(io.RawIOBase):
    def __init__(self, url):
        self.url=url; self.pos=0; self.cache={}
        q=urllib.request.Request(url,method='HEAD')
        with urllib.request.urlopen(q,timeout=30) as r: self.size=int(r.headers['Content-Length'])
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
                with urllib.request.urlopen(req,timeout=60) as r: self.cache[i]=r.read()
                if len(self.cache)>16: self.cache.pop(next(iter(self.cache)))
            block=self.cache[i]; off=self.pos-start; take=min(n,len(block)-off)
            if take<=0: break
            out.extend(block[off:off+take]); self.pos+=take; n-=take
        return bytes(out)
with zipfile.ZipFile(RangeFile(URL)) as z:
    names=z.namelist()
    print('entries',len(names))
    for n in names[:35]: print(n)
    for prefix in ['dataset/test/labels/','test/labels/']:
        matches=[x for x in names if x.startswith(prefix)]
        if matches: print('TEST_LABEL_DIR',prefix,'count',len(matches),'first',matches[:3])
