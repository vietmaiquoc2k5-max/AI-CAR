"""Small native regression against manual labels. Never reruns the old full benchmark."""
import sys,json,zipfile
from pathlib import Path
import cv2,numpy as np
sys.path.insert(0,str(Path('experiments/road-surface-6.7')))
from evaluate import Runner,confusion,metrics
root=Path('experiments/road-surface-6.7.1')
out=root/'output/labeled-regression.json'
if out.exists():raise FileExistsError(out)
cases=json.loads((root/'output/local-inputs.json').read_text())['cases']
engine=Runner('yolopv2-letterbox');counts=np.zeros(4,np.int64);pc_counts=counts.copy();rows=[]
with zipfile.ZipFile('experiments/road-surface-6.7/data/data_road.zip') as z:
 for case in cases:
  i=case['index'];im=cv2.imread(f'experiments/road-surface-6.7/android/app/src/main/assets/gt{i}.png')
  gt=cv2.imdecode(np.frombuffer(z.read(case['gt']),np.uint8),cv2.IMREAD_COLOR)
  gt=cv2.resize(gt,(im.shape[1],im.shape[0]),interpolation=cv2.INTER_NEAREST)
  expected,_=engine.run(im)
  actual=cv2.imread(str(root/f'output/final-cpu-gt{i}/mask-last.png'),cv2.IMREAD_GRAYSCALE)
  if actual is None:raise ValueError(f'Missing real native mask {i}')
  actual=actual>127;assert actual.shape==expected.shape
  c=confusion(actual,gt);pc=confusion(expected,gt);counts+=c;pc_counts+=pc
  union=np.sum(actual|expected)
  rows.append({**case,'native_gt':metrics(c),'pc_gt':metrics(pc),'native_pc_agreement_iou':float(np.sum(actual&expected)/union) if union else 1.,'pixel_disagreement':float(np.mean(actual!=expected))})
extras={}
base=cv2.imread(str(root/'output/final-cpu-gt0/mask-last.png'),0)>127
for name in ['final-nnapi-gt0','final-co-gt0']:
 actual=cv2.imread(str(root/f'output/{name}/mask-last.png'),0)
 if actual is not None:
  actual=actual>127;union=np.sum(actual|base)
  extras[name]={'agreement_with_cpu_iou':float(np.sum(actual&base)/union) if union else 1.,'pixel_disagreement':float(np.mean(actual!=base))}
report={'scope':'6 predetermined KITTI manual-road-label regression cases, 2 per category, at bounded native input resolution; not full-resolution 289-image baseline or independent held-out acceptance','gt_resize':'nearest neighbor labels, red validity/blue road; prediction classes never bilinear resized','native_aggregate':metrics(counts),'pc_same_inputs_aggregate':metrics(pc_counts),'cases':rows,'backend_co_run_parity':extras,'unlabeled_camera_video_accuracy':None}
out.write_text(json.dumps(report,indent=2));print(json.dumps({'native':report['native_aggregate'],'pc':report['pc_same_inputs_aggregate'],'extras':extras},indent=2))
