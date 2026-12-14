import cv2,numpy as np
c=cv2.VideoCapture('videotest/.mp4')
rows=[]
for t in [14,15,16,17,18,32,33,34,35,81,82,83,84,85,98,99,100,101,102,113,114,115,116,117]:
 c.set(cv2.CAP_PROP_POS_MSEC,t*1000);ok,f=c.read();f=cv2.resize(f,(640,360));cv2.putText(f,str(t),(10,35),cv2.FONT_HERSHEY_SIMPLEX,1,(0,0,255),2);rows.append(f)
cv2.imwrite('experiments/signs-6.9.1/output/no-entry-passages.jpg',np.concatenate([np.concatenate(rows[i:i+4],axis=1) for i in range(0,len(rows),4)],axis=0))
