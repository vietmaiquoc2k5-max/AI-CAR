import shutil,zipfile
import numpy as np
from pathlib import Path
import cv2
root=Path('experiments/road-surface-6.7');assets=root/'android/app/src/main/assets';assets.mkdir(parents=True,exist_ok=True)
for src,name in [(root/'models/model.onnx','segformer.onnx'),(Path('experiments/pretrained/yolopv2/yolopv2-drivable-area-fp32.onnx'),'yolopv2.onnx')]:shutil.copyfile(src,assets/name)
demo=sorted(Path('experiments/distance-6.6/data/data/kitti_demo/rgb').glob('*.png'))
if len(demo)>=3:
 images=[cv2.imread(str(p)) for p in demo[:3]]
else:
 # Clean-checkout fallback: use one real image per category from this phase's downloaded kit.
 with zipfile.ZipFile(root/'data/data_road.zip') as z:
  names=sorted(n for n in z.namelist() if '/training/image_2/' in n and n.endswith('.png'))
  selected=[next(n for n in names if Path(n).name.startswith(category+'_')) for category in ['um','umm','uu']]
  images=[cv2.imdecode(np.frombuffer(z.read(n),np.uint8),cv2.IMREAD_COLOR) for n in selected]
for i,im in enumerate(images):
 if im is None:raise ValueError('Fixture decode failed; no synthetic fallback')
 h,w=im.shape[:2];scale=min(640/w,384/h);im=cv2.resize(im,(round(w*scale),round(h*scale)),interpolation=cv2.INTER_LINEAR)
 cv2.imwrite(str(assets/f'fixture{i}.png'),im)
for p in (root/'android').rglob('*.xml'):
 if 'build' not in p.parts:p.write_text(p.read_text(encoding='utf-8-sig'),encoding='utf-8')
