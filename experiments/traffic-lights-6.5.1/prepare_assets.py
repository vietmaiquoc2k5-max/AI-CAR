from pathlib import Path
import sys,json,shutil
import cv2
sys.path.insert(0,'experiments/traffic-lights-6.5.1')
import adapters as a
from evaluate import s2frames
out=Path('experiments/traffic-lights-6.5.1/android/app/src/main/assets'); out.mkdir(parents=True,exist_ok=True)
for src,dest in [('experiments/pretrained/yolo11s-vietnam/best.onnx','vn.onnx'),('experiments/traffic-lights-6.5/models/autoware/traffic_light_classifier_mobilenetv2_batch_1.onnx','aw.onnx'),('app/src/main/assets/yolo26n_w8a32.tflite','y26.tflite')]:
    shutil.copyfile(src,out/dest)
rows=[]
def add(fr,source):
    name=f'{source}_{len(rows):02}.png'; cv2.imwrite(str(out/name),fr['im'])
    rows.append({'asset':name,'source':source,'id':fr['id'],'gt':fr['gts']})
for fr in a.load_vn_frames()[:4]: add(fr,'vn')
counts={s:0 for s in a.STATES}
for fr in s2frames():
    states={s for _,s in fr['gts']}
    if any(counts[s]<2 for s in states):
        add(fr,'s2')
        for s in states: counts[s]+=1
    if all(c>=2 for c in counts.values()): break
(out/'fixtures.json').write_text(json.dumps(rows),encoding='utf-8')
Path('experiments/traffic-lights-6.5.1/output/emulator-fixture-manifest.json').write_text(json.dumps(rows,indent=2),encoding='utf-8')
print(len(rows),'fixtures',counts)
