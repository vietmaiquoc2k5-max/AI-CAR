"""Actual Android summary and same-input CPU/runtime mask agreement; agreement is not GT accuracy."""
import argparse,json,re
from pathlib import Path
import cv2,numpy as np
from evaluate import Runner
ROOT=Path('experiments/road-surface-6.7')

def main():
 parser=argparse.ArgumentParser();parser.add_argument('--out',type=Path,required=True);parser.add_argument('--prefix',default='');args=parser.parse_args()
 if args.out.exists():raise FileExistsError(args.out)
 report={}
 for path in sorted((ROOT/'output').glob('*/raw-report.json')):
  if not path.parent.name.startswith(args.prefix):continue
  r=json.loads(path.read_text(encoding='utf-8-sig'));rows=r['rows'];steady=rows[1:]
  log=(path.parent/'logcat.txt').read_text(encoding='utf-8-sig')
  memory=(path.parent/'memory.txt').read_text(encoding='utf-8-sig')
  pss=[int(x.replace(',','')) for x in re.findall(r'TOTAL PSS:\s*([\d,]+)',memory)]
  result={'model':r['mode'],'source':r['source'],'frames':len(rows),'duration_ms':r['duration_ms'],
   'steady_pipeline_p50_ms':float(np.percentile([x['pipeline_ms'] for x in steady],50)) if steady else None,
   'steady_pipeline_p95_ms':float(np.percentile([x['pipeline_ms'] for x in steady],95)) if steady else None,
   'steady_inference_p50_ms':float(np.percentile([x['inference_ms'] for x in steady],50)) if steady else None,
   'age_p95_ms':float(np.percentile([x['age_ms'] for x in rows],95)),
   'completion_fps':(len(rows)-1)*1000/(rows[-1]['completion_elapsed_ms']-rows[0]['completion_elapsed_ms']) if len(rows)>1 else None,
   'stale_at_completion_rate':sum(x['age_ms']>1500 for x in rows)/len(rows),
   'accepted_for_publication':sum(x['accepted_for_publication'] for x in rows),
   'publication_reject_rate':sum(not x['accepted_for_publication'] for x in rows)/len(rows),
   'peak_frame_pss_kib':max(x['pss_kib'] for x in rows),'peak_external_sampled_pss_kib':max(pss) if pss else None,
   'lifecycle_pss_events':r['events'],'dropped_camera_frames':r['dropped'],'native_onnx_loaded':bool(r['native_library_maps']),
   'fatal_exception_lines':sum('FATAL EXCEPTION' in s for s in log.splitlines()),'anr_lines':sum('ANR in ' in s for s in log.splitlines()),
   'camera_id':r.get('camera_id'),'unlabeled_stream_accuracy':None,
   'ui_setimage_count':len(r['ui_setimage_events']) if 'ui_setimage_events' in r else None,
   'ui_setimage_age_p95_ms':float(np.percentile([e['age_at_setimage_ms'] for e in r['ui_setimage_events']],95)) if r.get('ui_setimage_events') else None,
   'ui_setimage_stale_count':sum(e['age_at_setimage_ms']>1500 for e in r['ui_setimage_events']) if 'ui_setimage_events' in r else None,
   'artifact_policy':r.get('artifact_policy','pilot per-frame PNG export'),
   'scope':'first row excluded for steady timing; producer age starts at acquisition; UI timestamp is setImageBitmap call, not SurfaceFlinger presentation or sensor exposure'}
  if r['source']=='fixtures':
   index=(rows[-1]['frame']-1)%3
   image=cv2.imread(str(ROOT/f'android/app/src/main/assets/fixture{index}.png'))
   engine=Runner(r['mode']);expected,_=engine.run(image);del engine
   actual=cv2.imread(str(path.parent/'mask-last.png'),cv2.IMREAD_GRAYSCALE)>127
   if expected.shape!=actual.shape:raise ValueError('Runtime mask geometry mismatch')
   union=np.sum(expected|actual)
   result['same_input_runtime_mask_agreement']={'iou':float(np.sum(expected&actual)/union) if union else 1.0,
           'pixel_disagreement_rate':float(np.mean(expected!=actual)),'fixture_index':index,
           'meaning':'cross-runtime/preprocess agreement only; not measured against ground truth'}
  report[path.parent.name]=result
 args.out.write_text(json.dumps(report,indent=2),encoding='utf-8')
 print(json.dumps({k:{x:v[x] for x in ['frames','steady_pipeline_p50_ms','steady_pipeline_p95_ms','completion_fps','stale_at_completion_rate','accepted_for_publication']} for k,v in report.items()},indent=2))

if __name__=='__main__':main()
