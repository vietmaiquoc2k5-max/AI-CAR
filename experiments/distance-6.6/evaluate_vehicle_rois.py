"""Detected-region diagnostic against measured sparse GT, not GT vehicle-instance labels."""
import json
from pathlib import Path
import cv2,numpy as np
from ai_edge_litert.interpreter import Interpreter
ROOT=Path('experiments/distance-6.6')

def iou(a,b):
 inter=max(0,min(a[2],b[2])-max(a[0],b[0]))*max(0,min(a[3],b[3])-max(a[1],b[1]))
 return inter/((a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-inter+1e-9)

def main():
 engine=Interpreter(model_path='app/src/main/assets/yolo26n_w8a32.tflite',num_threads=4);engine.allocate_tensors()
 inp=engine.get_input_details()[0]['index'];out=engine.get_output_details()[0]['index']
 annotations=json.loads((ROOT/'data/data/kitti_demo/test_annotations.json').read_text())['files'];rows=[];rejected={}
 for entry in annotations:
  im=cv2.imread(str(ROOT/'data'/entry['rgb']));h,w=im.shape[:2];scale=min(640/w,640/h);nw,nh=round(w*scale),round(h*scale);dx,dy=(640-nw)//2,(640-nh)//2
  canvas=np.zeros((640,640,3),np.uint8);canvas[dy:dy+nh,dx:dx+nw]=cv2.resize(im[:,:,::-1],(nw,nh))
  engine.set_tensor(inp,np.ascontiguousarray((canvas.astype(np.float32)/255).transpose(2,0,1)[None]));engine.invoke();raw=engine.get_tensor(out)[0]
  classes=raw[4:].argmax(axis=0);scores=raw[4:].max(axis=0);candidates=[]
  for i in np.nonzero((scores>=.35)&np.isin(classes,[2,3,5,7]))[0]:
   cx,cy,bw,bh=raw[:4,i]*640
   b=[max(0,float((cx-bw/2-dx)/scale)),max(0,float((cy-bh/2-dy)/scale)),min(w,float((cx+bw/2-dx)/scale)),min(h,float((cy+bh/2-dy)/scale))]
   if b[2]>b[0] and b[3]>b[1]:candidates.append((*b,float(scores[i]),int(classes[i])))
  kept=[]
  for p in sorted(candidates,key=lambda p:-p[4]):
   if not any(p[5]==q[5] and iou(p,q)>.45 for q in kept):kept.append(p)
  gt=cv2.imread(str(ROOT/'data'/entry['depth']),-1).astype(np.float32)/entry['depth_scale'];side=min(h,w);ox=(w-side)//2;oy=(h-side)//2
  pred=np.load(ROOT/f"output/pc-v1/dav2-float-{Path(entry['rgb']).stem}.npy")
  for p in kept:
   l,t,r,b=p[:4];roi=[round(l+.25*(r-l)),round(t+.2*(b-t)),round(r-.25*(r-l)),round(t+.65*(b-t))];x1,y1,x2,y2=roi
   reason=None
   if min(r-l,b-t)<8:reason='small_box'
   elif x1<ox or x2>ox+side or y1<oy or y2>oy+side:reason='outside_depth_crop'
   elif any(q is not p and max(0,min(x2,q[2])-max(x1,q[0]))*max(0,min(y2,q[3])-max(y1,q[1]))>.2*(x2-x1)*(y2-y1) for q in kept):reason='overlap'
   if reason:rejected[reason]=rejected.get(reason,0)+1;continue
   target=gt[y1:y2,x1:x2];prediction=pred[y1-oy:y2-oy,x1-ox:x2-ox];mask=(target>0)&(target<=80)&np.isfinite(target)
   if mask.sum()<9:rejected['insufficient_gt']=rejected.get('insufficient_gt',0)+1;continue
   # Exactly the measured LiDAR support, avoiding interpolation/filling of absent GT.
   actual=float(np.median(target[mask]));expected=float(np.median(prediction[mask]));roi_median=float(np.median(prediction))
   rows.append({'image':entry['rgb'],'predicted_class':p[5],'measured_gt_pixels':int(mask.sum()),'gt_roi_median_m':actual,
                'prediction_on_gt_support_m':expected,'full_roi_prediction_m':roi_median,'absolute_error_m':abs(expected-actual)})
 summary={'scope':'YOLO-predicted class/box ROI against sparse metric GT; not verified GT vehicle instances, no instance/class accuracy claim',
          'rows':rows,'rejected_rois':rejected,'matched_rois':len(rows),
          'aggregate':None if not rows else {'mae_m':float(np.mean([r['absolute_error_m'] for r in rows])),
             'rmse_m':float(np.sqrt(np.mean([r['absolute_error_m']**2 for r in rows]))),
             'abs_rel':float(np.mean([r['absolute_error_m']/r['gt_roi_median_m'] for r in rows])),
             'median_absolute_error_m':float(np.median([r['absolute_error_m'] for r in rows]))}}
 (ROOT/'output/roi-diagnostic.json').write_text(json.dumps(summary,indent=2),encoding='utf-8');print(json.dumps(summary,indent=2))

if __name__=='__main__':main()
