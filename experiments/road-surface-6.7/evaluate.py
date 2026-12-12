"""Image-plane road diagnostic on all 289 manually labeled KITTI training images.
Not KITTI BEV/AP leaderboard scores; no training or GT-based threshold tuning.
"""
import argparse,gc,json,time,zipfile
from pathlib import Path
from collections import defaultdict
import cv2,numpy as np,onnxruntime as ort,psutil
ROOT=Path('experiments/road-surface-6.7')


def confusion(mask,gt_bgr):
 valid=gt_bgr[:,:,2]>0 # KITTI red channel is evaluation validity
 road=gt_bgr[:,:,0]>0  # blue channel marks road (magenta in RGB)
 return [int(np.sum(valid&road&mask)),int(np.sum(valid&~road&mask)),int(np.sum(valid&road&~mask)),int(np.sum(valid&~road&~mask))]


def metrics(counts):
 tp,fp,fn,tn=map(int,counts)
 ratio=lambda a,b:a/b if b else None
 road_iou=ratio(tp,tp+fp+fn);bg_iou=ratio(tn,tn+fp+fn)
 return {'tp':tp,'fp':fp,'fn':fn,'tn':tn,'road_iou':road_iou,'road_dice':ratio(2*tp,2*tp+fp+fn),
         'precision':ratio(tp,tp+fp),'recall':ratio(tp,tp+fn),'false_positive_rate':ratio(fp,fp+tn),
         'binary_miou':None if road_iou is None or bg_iou is None else (road_iou+bg_iou)/2}


class Runner:
 def __init__(self,mode):
  self.mode=mode
  opts=ort.SessionOptions();opts.intra_op_num_threads=4;opts.inter_op_num_threads=1
  path=ROOT/'models/model.onnx' if mode.startswith('segformer') else Path('experiments/pretrained/yolopv2/yolopv2-drivable-area-fp32.onnx')
  self.session=ort.InferenceSession(str(path),opts,providers=['CPUExecutionProvider'])
  self.input=self.session.get_inputs()[0].name
  if mode.startswith('segformer'):assert json.loads((ROOT/'models/config.json').read_text())['id2label']['0']=='road'
  self.contract={'input':[(x.name,x.shape,x.type) for x in self.session.get_inputs()],'output':[(x.name,x.shape,x.type) for x in self.session.get_outputs()]}

 def run(self,im):
  started=time.perf_counter();h,w=im.shape[:2]
  if self.mode.startswith('segformer'):
   size=(max(32,round(w/32)*32),max(32,round(h/32)*32)) if self.mode=='segformer-aspect' else (512,512)
   if self.mode=='segformer-aspect':
    scale=min(640/w,384/h);size=(max(32,round(w*scale/32)*32),max(32,round(h*scale/32)*32))
   rgb=cv2.resize(im[:,:,::-1],size,interpolation=cv2.INTER_LINEAR).astype(np.float32)/255
   rgb=(rgb-np.array([.485,.456,.406],np.float32))/np.array([.229,.224,.225],np.float32)
  else:
   if self.mode=='yolopv2-legacy':
    work=cv2.resize(im,(1280,720),interpolation=cv2.INTER_LINEAR);nw,nh,dx,dy=640,360,0,12
   else:
    work=im;s=min(640/w,384/h);nw,nh=max(1,round(w*s)),max(1,round(h*s));dx,dy=(640-nw)//2,(384-nh)//2
   canvas=np.full((384,640,3),114,np.uint8)
   canvas[dy:dy+nh,dx:dx+nw]=cv2.resize(work[:,:,::-1],(nw,nh),interpolation=cv2.INTER_LINEAR)
   rgb=canvas.astype(np.float32)/255
  x=np.ascontiguousarray(rgb.transpose(2,0,1)[None]);ready=time.perf_counter()
  output=self.session.run(None,{self.input:x})[0][0];inferred=time.perf_counter()
  if not np.isfinite(output).all():raise ValueError('Non-finite model output; no mask may be published')
  if self.mode.startswith('segformer'):
   assert output.shape[0]==19,output.shape
   road=cv2.resize(output[0],(w,h),interpolation=cv2.INTER_LINEAR);other=np.full((h,w),-np.inf,np.float32)
   for plane in output[1:]:np.maximum(other,cv2.resize(plane,(w,h),interpolation=cv2.INTER_LINEAR),out=other)
   mask=road>=other
  else:
   assert output.shape==(2,384,640),output.shape
   raw=output[:,dy:dy+nh,dx:dx+nw]
   a=cv2.resize(raw[0],(w,h),interpolation=cv2.INTER_LINEAR);b=cv2.resize(raw[1],(w,h),interpolation=cv2.INTER_LINEAR)
   mask=b>a
  return mask,{'preprocess_ms':(ready-started)*1000,'inference_ms':(inferred-ready)*1000,'pipeline_ms':(time.perf_counter()-started)*1000}


def main():
 parser=argparse.ArgumentParser();parser.add_argument('--out',type=Path,default=ROOT/'output/kitti-v1');parser.add_argument('--modes',nargs='+',choices=['yolopv2-legacy','yolopv2-letterbox','segformer-b0','segformer-aspect'],default=['yolopv2-legacy','yolopv2-letterbox','segformer-b0']);args=parser.parse_args()
 out=args.out;out.mkdir(parents=True,exist_ok=False)
 report={'scope':'KITTI road training partition, cross-dataset image-plane diagnostic, not official BEV/AP benchmark',
         'valid_gt':'red>0; road=blue>0; void ignored; source PNG decoded BGR','thresholds':'argmax only; no GT threshold fitting','models':{}}
 with zipfile.ZipFile(ROOT/'data/data_road.zip') as z:
  images=sorted(n for n in z.namelist() if '/training/image_2/' in n and n.endswith('.png'))
  assert len(images)==289
  for mode in args.modes:
   runner=Runner(mode);counts=defaultdict(lambda:np.zeros(4,np.int64));times=[];infer=[];rows=[];peak=0
   first=cv2.imdecode(np.frombuffer(z.read(images[0]),np.uint8),cv2.IMREAD_COLOR)
   runner.run(first) # real excluded warmup
   for i,name in enumerate(images):
    category,stem=Path(name).stem.split('_',1);label=name.replace('/image_2/','/gt_image_2/').replace(f'/{category}_{stem}.png',f'/{category}_road_{stem}.png')
    im=cv2.imdecode(np.frombuffer(z.read(name),np.uint8),cv2.IMREAD_COLOR);gt=cv2.imdecode(np.frombuffer(z.read(label),np.uint8),cv2.IMREAD_COLOR)
    if im.shape!=gt.shape:raise ValueError('GT/image misalignment')
    mask,timing=runner.run(im);c=confusion(mask,gt);counts['all']+=c;counts[category]+=c;times.append(timing['pipeline_ms']);infer.append(timing['inference_ms'])
    rows.append({'image':Path(name).name,'metrics':metrics(c),**timing})
    peak=max(peak,psutil.Process().memory_info().rss/2**20)
    if i in [0,95,191]:
     cv2.imwrite(str(out/f'{mode}-{Path(name).stem}-mask.png'),mask.astype(np.uint8)*255)
    if i%50==0:print(mode,i,flush=True)
   report['models'][mode]={'frames':len(images),'contract':runner.contract,'aggregate':metrics(counts['all']),
    'by_category':{k:metrics(v) for k,v in counts.items() if k!='all'},'mean_per_image_road_iou':float(np.mean([r['metrics']['road_iou'] for r in rows])),
    'pipeline_p50_ms':float(np.percentile(times,50)),'pipeline_p95_ms':float(np.percentile(times,95)),
    'inference_p50_ms':float(np.percentile(infer,50)),'inference_p95_ms':float(np.percentile(infer,95)),
    'service_fps':1000/float(np.mean(times)),'peak_sampled_process_rss_mib':peak,'rows':rows}
   print(mode,report['models'][mode]['aggregate'],flush=True)
   (out/'metrics.json').write_text(json.dumps(report,indent=2),encoding='utf-8');del runner;gc.collect()

if __name__=='__main__':main()
