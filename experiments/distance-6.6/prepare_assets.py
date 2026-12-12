from pathlib import Path
import shutil,json
root=Path('experiments/distance-6.6'); assets=root/'android/app/src/main/assets'; assets.mkdir(parents=True,exist_ok=True)
for src,name in [('experiments/depth/app/src/main/assets/Depth-Anything-V2-Metric-VKITTI-Small-fp32.tflite','depth.tflite'),('experiments/distance-6.6/models/metric3d-small.onnx','metric3d.onnx'),('app/src/main/assets/yolo26n_w8a32.tflite','yolo26n_w8a32.tflite'),('experiments/signs-6.4.2/models/tflite-float/signs-640_float32.tflite','vietnam_signs_fp32.tflite'),('app/src/main/assets/vietnam_sign_classes.json','vietnam_sign_classes.json')]:
 shutil.copyfile(src,assets/name)
for p in (root/'data/data/kitti_demo/rgb').glob('*.png'): shutil.copyfile(p,assets/p.name)
for p in (root/'android').rglob('*.xml'):
 if 'build' not in p.parts: p.write_text(p.read_text(encoding='utf-8-sig'),encoding='utf-8')
