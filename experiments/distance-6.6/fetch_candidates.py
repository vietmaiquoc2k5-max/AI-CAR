"""Fetch only a pinned ONNX export and official KITTI demo files; never train."""
import hashlib,json,urllib.request
from pathlib import Path
ROOT=Path('experiments/distance-6.6')

def get(url):
    with urllib.request.urlopen(url,timeout=60) as r: return r.read()

def fetch(url,path):
    path.parent.mkdir(parents=True,exist_ok=True)
    if not path.exists():
        with urllib.request.urlopen(url,timeout=120) as src,path.with_suffix(path.suffix+'.partial').open('wb') as dst:
            while block:=src.read(1024*1024): dst.write(block)
        path.with_suffix(path.suffix+'.partial').replace(path)
    return {'url':url,'bytes':path.stat().st_size,'sha256':hashlib.file_digest(path.open('rb'),'sha256').hexdigest()}

meta=json.loads(get('https://huggingface.co/api/models/onnx-community/metric3d-vit-small?blobs=true'))
revision=meta['sha']; file='onnx/model.onnx'
expected=next(s for s in meta['siblings'] if s['rfilename']==file)['lfs']['sha256']
model=fetch(f'https://huggingface.co/onnx-community/metric3d-vit-small/resolve/{revision}/{file}',ROOT/'models/metric3d-small.onnx')
assert model['sha256']==expected
commit=json.loads(get('https://api.github.com/repos/YvanYin/Metric3D/commits/main'))['sha']
base=f'https://raw.githubusercontent.com/YvanYin/Metric3D/{commit}/'
files={}
for name in ['data/kitti_demo/test_annotations.json']+[f'data/kitti_demo/{folder}/{n:010}.png' for folder in ['rgb','depth'] for n in [5,50,100]]:
    files[name]=fetch(base+name,ROOT/'data'/name)
record={'metric3d_revision':revision,'metric3d':model,'metric3d_expected_sha256':expected,'kitti_demo_repository_revision':commit,
        'demo_files':files,'note':'KITTI-derived demo for internal research; demo is not an independent held-out validation set. Dataset license must be retained; no images/weights redistributed.'}
(ROOT/'output/download-provenance.json').write_text(json.dumps(record,indent=2),encoding='utf-8')
print(json.dumps(record,indent=2))
