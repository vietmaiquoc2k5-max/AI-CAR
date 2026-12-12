"""New full-resolution diagnostic, not a held-out KITTI benchmark or vehicle-range certification."""
import gc,hashlib,json,time
from pathlib import Path
import cv2,numpy as np,onnxruntime as ort,psutil
from ai_edge_litert.interpreter import Interpreter
ROOT=Path('experiments/distance-6.6'); OUT=ROOT/'output/pc-v1'
MEAN=np.array([.485,.456,.406],np.float32); STD=np.array([.229,.224,.225],np.float32)

def errors(pred,gt):
    valid=np.isfinite(gt)&(gt>0)&(gt<=80)
    total=int(valid.sum()); ok=valid&np.isfinite(pred)&(pred>0)
    if not ok.any(): return {'gt_pixels':total,'valid_predictions':0,'invalid_rate':1 if total else None}
    p=pred[ok].astype(np.float64); g=gt[ok].astype(np.float64); e=p-g
    return {'gt_pixels':total,'valid_predictions':int(ok.sum()),'invalid_rate':1-int(ok.sum())/total,
            'mae_m':float(np.abs(e).mean()),'rmse_m':float(np.sqrt((e**2).mean())),
            'abs_rel':float((np.abs(e)/g).mean()),'median_absolute_error_m':float(np.median(np.abs(e)))}

def main():
    OUT.mkdir(parents=True,exist_ok=False)
    annotations=json.loads((ROOT/'data/data/kitti_demo/test_annotations.json').read_text())['files']
    frames=[]
    for entry in annotations:
        im=cv2.imread(str(ROOT/'data'/entry['rgb'])); gt=cv2.imread(str(ROOT/'data'/entry['depth']),-1).astype(np.float32)/entry['depth_scale']
        h,w=im.shape[:2]; side=min(h,w); x=(w-side)//2; y=(h-side)//2
        frames.append((entry,im,gt[y:y+side,x:x+side],im[y:y+side,x:x+side]))
    report={'scope':'three official KITTI demos, no confirmed independent split; sparse metric GT, no vehicle-instance labels',
            'prediction_clipping':'none','median_scaling':False,'models':{}}
    for mode in ['dav2-old-uint8','dav2-float','metric3d-518','metric3d-280']:
        if mode.startswith('dav2'):
            engine=Interpreter(model_path='experiments/depth/app/src/main/assets/Depth-Anything-V2-Metric-VKITTI-Small-fp32.tflite',num_threads=4)
            engine.allocate_tensors(); inp=engine.get_input_details()[0]; output=engine.get_output_details()[0]; size=518
        else:
            opts=ort.SessionOptions(); opts.intra_op_num_threads=4; opts.inter_op_num_threads=1
            engine=ort.InferenceSession(str(ROOT/'models/metric3d-small.onnx'),opts,providers=['CPUExecutionProvider']); size=int(mode.split('-')[1])
        rows=[]; preds=[]; targets=[]; times=[]; rss=[]
        for entry,im,gt,crop in frames:
            rgb=cv2.cvtColor(crop,cv2.COLOR_BGR2RGB)
            if mode=='dav2-old-uint8': values=cv2.resize(rgb,(size,size),interpolation=cv2.INTER_CUBIC).astype(np.float32)/255
            else: values=cv2.resize(rgb.astype(np.float32)/255,(size,size),interpolation=cv2.INTER_CUBIC)
            values=(values-MEAN)/STD if mode.startswith('dav2') else values*255
            x=np.ascontiguousarray(values.transpose(2,0,1)[None],dtype=np.float32)
            def infer():
                if mode.startswith('dav2'):
                    engine.set_tensor(inp['index'],x); engine.invoke(); return engine.get_tensor(output['index'])[0]
                return engine.run(['predicted_depth'],{'pixel_values':x})[0][0]
            infer() # excluded warmup per image/shape
            started=time.perf_counter(); pred=infer(); elapsed=(time.perf_counter()-started)*1000
            if mode.startswith('metric3d'): pred=pred*(entry['cam_in'][0]*size/crop.shape[1]/1000)
            pred=cv2.resize(pred,(gt.shape[1],gt.shape[0]),interpolation=cv2.INTER_LINEAR)
            np.save(OUT/f"{mode}-{Path(entry['rgb']).stem}.npy",pred)
            rows.append({'image':entry['rgb'],'intrinsics_from_annotation':entry['cam_in'],'metrics':errors(pred,gt),'inference_ms':elapsed})
            preds.append(pred.ravel()); targets.append(gt.ravel()); times.append(elapsed); rss.append(psutil.Process().memory_info().rss/2**20)
        p=np.concatenate(preds); g=np.concatenate(targets)
        bins={}
        for lo,hi in [(0,5),(5,10),(10,20),(20,40),(40,80)]:
            mask=(g>lo)&(g<=hi); bins[f'{lo}-{hi}m']=errors(p[mask],g[mask])
        report['models'][mode]={'rows':rows,'aggregate':errors(p,g),'distance_bins':bins,
             'inference_p50_ms':float(np.percentile(times,50)),'inference_p95_ms':float(np.percentile(times,95)),
             'service_fps':1000/np.mean(times),'peak_sampled_rss_mib':max(rss),'input_shape':[1,3,size,size]}
        print(mode,report['models'][mode]['aggregate'],flush=True)
        del engine; gc.collect()
        (OUT/'metrics.json').write_text(json.dumps(report,indent=2),encoding='utf-8')

if __name__=='__main__': main()
