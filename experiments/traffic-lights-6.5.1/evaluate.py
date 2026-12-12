"""Reproducible labeled image evaluation, IoU >= .50, no training/tuning.
No video labels are inferred from models. Video evaluation requires explicit GT.
"""
import hashlib
import json
from pathlib import Path
import time
import zipfile
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
import cv2
import numpy as np
import psutil
import adapters as a
from hybrid import Hybrid

OUT = Path('experiments/traffic-lights-6.5.1/output')


def s2frames():
    with zipfile.ZipFile(a.S2TLD_ZIP) as z:
        imgs = {Path(n).stem:n for n in z.namelist() if n.lower().endswith(('.jpg','.png'))}
        for name in sorted(n for n in z.namelist() if n.endswith('.xml')):
            root = ET.fromstring(z.read(name))
            gts = []
            for ob in root.findall('object'):
                state = a.s2tld_gt(ob.findtext('name'))
                box = [float(ob.find('bndbox').findtext(k)) for k in ('xmin','ymin','xmax','ymax')]
                if state and box[2] > box[0] and box[3] > box[1]:
                    gts.append((box,state))
            im = cv2.imdecode(np.frombuffer(z.read(imgs[Path(name).stem]),np.uint8),cv2.IMREAD_COLOR)
            yield {'id':imgs[Path(name).stem], 'im':im, 'gts':gts}


def summarize(records):
    tp=fp=fn=correct=0
    cm=np.zeros((4,4),int)
    groups=defaultdict(Counter)
    times=[]
    for r in records:
        times.append(r['latency_ms'])
        gt=r['gt']; used=set()
        for p in sorted(r['predictions'], key=lambda p:-p[4]):
            candidates=[(a.iou(p[:4],g[0]),i) for i,g in enumerate(gt) if i not in used]
            overlap,i=max(candidates,default=(0,-1))
            if overlap < .5:
                fp+=1
                continue
            used.add(i); tp+=1
            state=gt[i][1]; good=state==p[5]
            correct+=good; cm[a.STATES.index(state),a.STATES.index(p[5])]+=1
            for tag in r['tags'][i]:
                groups[tag]['localized']+=1
                groups[tag]['correct_state']+=good
        fn+=len(gt)-len(used)
        for tags in r['tags']:
            for tag in tags:
                groups[tag]['support']+=1
    for counts in groups.values():
        counts['box_recall']=counts['localized']/counts['support']
        counts['e2e_recall']=counts['correct_state']/counts['support']
    return {'frames':len(records),'box_tp':tp,'box_fp':fp,'box_fn':fn,
            'box_precision':tp/(tp+fp) if tp+fp else None,'box_recall':tp/(tp+fn) if tp+fn else None,
            'matched_state_accuracy':correct/tp if tp else None,
            'e2e_f1':2*correct/(2*tp+fp+fn) if 2*tp+fp+fn else None,
            'states':a.STATES,'matched_confusion_matrix':cm.tolist(),'strata':dict(groups),
            'latency_ms_p50':float(np.percentile(times,50)), 'latency_ms_p95':float(np.percentile(times,95)),
            'mean_inference_fps':1000/np.mean(times),
            'offline_over_1500ms_rate':sum(t>1500 for t in times)/len(times)}


def main():
    OUT.mkdir(parents=True,exist_ok=True)
    pipeline=Hybrid()
    pipeline.detect(np.zeros((640,640,3),np.uint8)) # real warmup, excluded
    all_records=[]; rss=[]
    with (OUT/'predictions.jsonl').open('w',encoding='utf-8') as log:
        for dataset,frames in [('vn_test',a.load_vn_frames()),('s2tld',s2frames())]:
            records=defaultdict(list)
            for index,fr in enumerate(frames):
                im=fr['im']; tags=[]
                for box,state in fr['gts']:
                    x1,y1,x2,y2=map(round,box)
                    crop=im[max(0,y1):min(im.shape[0],y2),max(0,x1):min(im.shape[1],x2)]
                    tags.append([state, 'small_<20px' if min(x2-x1,y2-y1)<20 else '>=20px',
                                 'multi_cluster' if len(fr['gts'])>1 else 'single_cluster',
                                 'dark_roi_proxy' if crop.size and cv2.cvtColor(crop,cv2.COLOR_BGR2HSV)[:,:,2].mean()<70 else 'normal_roi_proxy'])
                vn,coco,dt=pipeline.detect(im)
                for mode,proposals,cost in [('vn',vn,dt[0]),('y26',coco,dt[1]),('union',vn+coco,sum(dt))]:
                    start=time.perf_counter(); predictions=pipeline.classify(im,proposals)
                    elapsed=cost+(time.perf_counter()-start)*1000
                    r={'dataset':dataset,'id':fr['id'],'mode':mode,'gt':fr['gts'],'tags':tags,
                       'predictions':predictions,'latency_ms':elapsed,
                       'input_proposals':len(proposals),'after_nms':len(predictions)}
                    records[mode].append(r); log.write(json.dumps(r)+'\n')
                rss.append(psutil.Process().memory_info().rss)
                if index%50==0:
                    print(dataset,index,'rssMiB',round(rss[-1]/2**20),flush=True)
            result={m:summarize(rs) for m,rs in records.items()}
            all_records.append((dataset,result))
            (OUT/'metrics.json').write_text(json.dumps({'datasets':dict(all_records),'peak_sampled_process_rss_mib':max(rss)/2**20,
                'video_labeled_evaluation':'BLOCKED: no labeled real video available',
                'camera_mp4_stale_result_rate':None,'integration':'BLOCKED pending video/night/yellow evidence'},indent=2),encoding='utf-8')
            print(dataset,json.dumps(result),flush=True)
    paths=[a.S2TLD_ZIP,a.VN_ZIP,'experiments/pretrained/yolo11s-vietnam/best.onnx',
           'app/src/main/assets/yolo26n_w8a32.tflite','experiments/traffic-lights-6.5/models/autoware/traffic_light_classifier_mobilenetv2_batch_1.onnx']
    hashes={p:hashlib.file_digest(open(p,'rb'),'sha256').hexdigest() for p in paths}
    (OUT/'sha256.json').write_text(json.dumps(hashes,indent=2),encoding='utf-8')


if __name__=='__main__':
    main()
