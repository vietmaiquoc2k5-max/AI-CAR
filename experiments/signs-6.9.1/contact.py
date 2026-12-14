import cv2,numpy as np,json
from pathlib import Path
p=Path('experiments/signs-6.9.1/output');r=json.loads((p/'reference-video.json').read_text());c=cv2.VideoCapture('videotest/.mp4');panels=[]
for row in r['rows']:
 if row['video_ms']%1000: continue
 if not row['detections']:continue
 c.set(cv2.CAP_PROP_POS_MSEC,row['video_ms']);ok,frame=c.read()
 for b in row['detections']:
  x1,y1,x2,y2=b['xyxy'];cx=(x1+x2)/2;cy=(y1+y2)/2;radius=max(65,(x2-x1)*1.5,(y2-y1)*1.5)
  crop=frame[max(0,int(cy-radius)):min(1080,int(cy+radius)),max(0,int(cx-radius)):min(1920,int(cx+radius))]
  crop=cv2.resize(crop,(220,220));cv2.putText(crop,f"{row['video_ms']} c{b['class']} {b['confidence']:.2f}",(3,18),cv2.FONT_HERSHEY_SIMPLEX,.45,(0,0,255),1);panels.append(crop)
print('frames',len(r['rows']),'nonempty',sum(bool(x['detections']) for x in r['rows']),'panels',len(panels))
panels +=[np.zeros((220,220,3),np.uint8)]*((-len(panels))%6)
cv2.imwrite(str(p/'candidate-contact.jpg'),np.concatenate([np.concatenate(panels[i:i+6],axis=1) for i in range(0,len(panels),6)],axis=0))
