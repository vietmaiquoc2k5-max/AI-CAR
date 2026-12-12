"""Public source/weight/data download only; no training or remote inference."""
import hashlib,json,urllib.request,zipfile
from pathlib import Path
ROOT=Path('experiments/road-surface-6.7')

def get(url):
 with urllib.request.urlopen(url,timeout=60) as r:return r.read()

def fetch(url,path):
 path.parent.mkdir(parents=True,exist_ok=True)
 if not path.exists():
  partial=path.with_suffix(path.suffix+'.partial')
  with urllib.request.urlopen(url,timeout=120) as src,partial.open('wb') as dst:
   size=0
   while block:=src.read(1024*1024):
    dst.write(block);size+=len(block)
    if size%(50*1024*1024)<1024*1024:print(path.name,size,flush=True)
  partial.replace(path)
 return {'url':url,'bytes':path.stat().st_size,'sha256':hashlib.file_digest(path.open('rb'),'sha256').hexdigest()}

repo='Xenova/segformer-b0-finetuned-cityscapes-1024-1024'
meta=json.loads(get('https://huggingface.co/api/models/'+repo+'?blobs=true'));revision=meta['sha'];files={}
for name in ['onnx/model.onnx','config.json','preprocessor_config.json']:
 record=fetch(f'https://huggingface.co/{repo}/resolve/{revision}/{name}',ROOT/'models'/Path(name).name)
 blob=next(x for x in meta['siblings'] if x['rfilename']==name)
 if 'lfs' in blob:assert record['sha256']==blob['lfs']['sha256']
 files[name]=record
road=fetch('https://s3.eu-central-1.amazonaws.com/avg-kitti/data_road.zip',ROOT/'data/data_road.zip')
with zipfile.ZipFile(ROOT/'data/data_road.zip') as z:
 assert z.testzip() is None
 names=z.namelist();images=[n for n in names if '/training/image_2/' in n and n.endswith('.png')];labels=[n for n in names if '/training/gt_image_2/' in n and '_road_' in n]
 assert len(images)==len(labels)==289,(len(images),len(labels))
record={'segformer_repo':repo,'revision':revision,'files':files,'kitti_road':road,'labeled_images':289,
 'license_urls':['https://www.cvlibs.net/datasets/kitti/','https://raw.githubusercontent.com/NVlabs/SegFormer/master/LICENSE'],
 'terms':'KITTI CC-BY-NC-SA-3.0, SegFormer NVIDIA noncommercial research/evaluation. Keep data/weights/APK local; no redistribution. Original YOLOPv2 checkpoint licensing remains unresolved.'}
(ROOT/'output/provenance.json').write_text(json.dumps(record,indent=2),encoding='utf-8');print(json.dumps(record,indent=2))
