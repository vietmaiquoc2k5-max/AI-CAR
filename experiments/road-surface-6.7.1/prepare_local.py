"""Reuse local weights/data only. Six deterministic labeled regression cases, not a new benchmark."""
from pathlib import Path
import shutil,json,zipfile,hashlib
import cv2,numpy as np
root=Path('experiments/road-surface-6.7.1');assets=Path('experiments/road-surface-6.7/android/app/src/main/assets')
assets.mkdir(parents=True,exist_ok=True)
(root/'output').mkdir(parents=True,exist_ok=True)
files=[('experiments/pretrained/yolopv2/yolopv2-drivable-area-fp32.onnx','yolopv2.onnx'),('app/src/main/assets/yolo26n_w8a32.tflite','yolo26n_w8a32.tflite'),('experiments/signs-6.4.2/models/tflite-float/signs-640_float32.tflite','vietnam_signs_fp32.tflite'),('app/src/main/assets/vietnam_sign_classes.json','vietnam_sign_classes.json')]
hashes={}
for source,name in files:
 p=Path(source);assert p.exists(),source
 digest=hashlib.sha256(p.read_bytes()).hexdigest();hashes[name]={'bytes':p.stat().st_size,'sha256':digest,'source':source}
 target=assets/name
 if not target.exists() or hashlib.sha256(target.read_bytes()).hexdigest()!=digest:shutil.copyfile(p,target)
assert hashes['yolopv2.onnx']['sha256']=='dfbe824671123783dc7695ec19337f9d491e2eb46464089671e2c8e5e3c1f5ce'
cases=[]
with zipfile.ZipFile('experiments/road-surface-6.7/data/data_road.zip') as z:
 names=sorted(n for n in z.namelist() if '/training/image_2/' in n and n.endswith('.png'))
 for category in ['um','umm','uu']:
  subset=[n for n in names if Path(n).name.startswith(category+'_')]
  for name in [subset[0],subset[len(subset)//2]]:
   im=cv2.imdecode(np.frombuffer(z.read(name),np.uint8),cv2.IMREAD_COLOR);h,w=im.shape[:2];scale=min(640/w,384/h)
   image=cv2.resize(im,(round(w*scale),round(h*scale)),interpolation=cv2.INTER_LINEAR)
   index=len(cases);cv2.imwrite(str(assets/f'gt{index}.png'),image)
   label=name.replace('/image_2/','/gt_image_2/').replace(f'/{category}_',f'/{category}_road_')
   cases.append({'index':index,'rgb':name,'gt':label,'width':image.shape[1],'height':image.shape[0],'rgb_sha256':hashlib.sha256(z.read(name)).hexdigest()})
record={'models':hashes,'cases':cases,'policy':'deterministic small regression only; no downloads/training'}
video=Path('videotest/.mp4')
if video.exists():
 digest=hashlib.sha256()
 with video.open('rb') as stream:
  while chunk:=stream.read(1048576):digest.update(chunk)
 record['video']={'local_path':'videotest/.mp4','bytes':video.stat().st_size,'sha256':digest.hexdigest(),'manual_road_ground_truth':False}
(root/'output/local-inputs.json').write_text(json.dumps(record,indent=2),encoding='utf-8')
print('Reused local models; prepared six labeled cases')
