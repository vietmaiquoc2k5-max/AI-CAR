"""Local ONNX reference predictions on unchanged real driving video; never ground truth."""
import json, time, hashlib
from pathlib import Path
import cv2
import numpy as np
import onnxruntime as ort

ROOT = Path(__file__).resolve().parent
video = ROOT.parents[1] / 'videotest/.mp4'
options = ort.SessionOptions()
options.intra_op_num_threads = 2
options.inter_op_num_threads = 1
session = ort.InferenceSession(str(ROOT.parent / 'pretrained/yolo11s-vietnam/best.onnx'), options, providers=['CPUExecutionProvider'])
cap = cv2.VideoCapture(str(video))
rows = []
started = time.monotonic()
for ms in range(0, 121000, 200):
    cap.set(cv2.CAP_PROP_POS_MSEC, ms)
    ok, frame = cap.read()
    if not ok:
        break
    h, w = frame.shape[:2]
    scale = 640 / max(h, w)
    rw, rh = round(w*scale), round(h*scale)
    px, py = (640-rw)//2, (640-rh)//2
    image = np.full((640,640,3),114,dtype=np.uint8)
    image[py:py+rh,px:px+rw] = cv2.resize(frame,(rw,rh))
    tensor = np.ascontiguousarray(image[:,:,::-1].transpose(2,0,1)[None],dtype=np.float32)/255
    start = time.monotonic()
    raw = session.run(None, {'images':tensor})[0][0]
    ids = raw[4:].argmax(axis=0)
    scores = raw[4:].max(axis=0)
    boxes = []
    for c in set(ids[scores>.25].tolist()):
        indices = np.where((ids==c)&(scores>.25))[0]
        xywh = raw[:4,indices].T.copy()
        xywh[:,:2] -= xywh[:,2:]/2
        keep = cv2.dnn.NMSBoxes(xywh.tolist(), scores[indices].tolist(), .25, .45)
        for j in np.asarray(keep).flatten():
            x,y,bw,bh = xywh[j]
            boxes.append({'class':int(c),'confidence':float(scores[indices[j]]), 'xyxy':[(float(x)-px)/scale,(float(y)-py)/scale,(float(x+bw)-px)/scale,(float(y+bh)-py)/scale]})
    rows.append({'video_ms':ms,'inference_ms':(time.monotonic()-start)*1000,'detections':boxes})
    if ms%10000==0:
        print(ms,len(boxes),flush=True)
    # Contact images support manual error inspection; labels must be assigned independently.
    if boxes:
        panels=[]
        for b in boxes:
            x1,y1,x2,y2=b['xyxy']
            cx,cy=(x1+x2)/2,(y1+y2)/2
            radius=max(65,(x2-x1)*1.5,(y2-y1)*1.5)
            crop=frame[max(0,int(cy-radius)):min(h,int(cy+radius)),max(0,int(cx-radius)):min(w,int(cx+radius))]
            if not crop.size: continue
            crop=cv2.resize(crop,(220,220))
            cv2.putText(crop,f'{ms} c{b["class"]} {b["confidence"]:.2f}',(3,18),cv2.FONT_HERSHEY_SIMPLEX,.45,(0,0,255),1)
            panels.append(crop)
        if ms%1000==0 and panels:
            cv2.imencode('.jpg',np.concatenate(panels,axis=1))[1].tofile(str(ROOT/'output'/f'candidates-{ms}.jpg'))
report={'source_sha256':hashlib.sha256(video.read_bytes()).hexdigest(),'scope':'CPU host ONNX reference, fixed media-time sampling; not Android FPS, TTS latency, or GT', 'duration_s':time.monotonic()-started,'rows':rows}
(ROOT/'output/reference-video.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print('COMPLETE',len(rows),flush=True)
