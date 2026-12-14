import cv2,numpy as np,json
from pathlib import Path
r=json.loads(Path('experiments/signs-6.9.1/output/reference-video.json').read_text());c=cv2.VideoCapture('videotest/.mp4');panels=[]
for ms in [7600,16400,23600,45400,103600,104600,114000]:
 row=next(x for x in r['rows'] if x['video_ms']==ms);c.set(cv2.CAP_PROP_POS_MSEC,ms);ok,f=c.read()
 for b in row['detections']:
  x1,y1,x2,y2=b['xyxy'];cx=(x1+x2)/2;cy=(y1+y2)/2;rr=max(80,(x2-x1)*1.3,(y2-y1)*1.3);crop=f[max(0,int(cy-rr)):min(1080,int(cy+rr)),max(0,int(cx-rr)):min(1920,int(cx+rr))];crop=cv2.resize(crop,(350,350));cv2.putText(crop,f"{ms} c{b['class']}",(10,25),cv2.FONT_HERSHEY_SIMPLEX,.65,(0,0,255),2);panels.append(crop)
panels +=[np.zeros((350,350,3),np.uint8)]*((-len(panels))%4);cv2.imwrite('experiments/signs-6.9.1/output/review-confirmed.jpg',np.concatenate([np.concatenate(panels[i:i+4],axis=1) for i in range(0,len(panels),4)],axis=0))
