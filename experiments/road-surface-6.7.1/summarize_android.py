import argparse,json,re
from pathlib import Path
import numpy as np
root=Path('experiments/road-surface-6.7.1')
p=argparse.ArgumentParser();p.add_argument('--prefix',default='final-');p.add_argument('--out',type=Path,required=True);args=p.parse_args()
if args.out.exists():raise FileExistsError(args.out)
summary={}
for path in sorted((root/'output').glob(args.prefix+'*/raw-report.json')):
 r=json.loads(path.read_text(encoding='utf-8-sig'));rows=r['rows'];steady=rows[1:];ui=r.get('ui_setimage_events',[])
 log=(path.parent/'logcat.txt').read_text(encoding='utf-8-sig');memory=(path.parent/'memory.txt').read_text(encoding='utf-8-sig')
 pss=[int(x.replace(',','')) for x in re.findall(r'TOTAL PSS:\s*([\d,]+)',memory)]
 percentile=lambda key,q:float(np.percentile([x[key] for x in steady],q)) if steady else None
 result={'source':r['source'],'co_run':r.get('co_run'),'frames':len(rows),'duration_ms':r['duration_ms'],
  'pipeline_p50_ms':percentile('pipeline_ms',50),'pipeline_p95_ms':percentile('pipeline_ms',95),
  'road_infer_p50_ms':percentile('inference_ms',50),'co_pipeline_p50_ms':percentile('co_pipeline_ms',50),
  'vehicle_infer_p50_ms':percentile('vehicle_inference_ms',50) if r.get('co_run') else None,
  'sign_infer_p50_ms':percentile('sign_inference_ms',50) if r.get('co_run') else None,
  'completion_fps':(len(rows)-1)*1000/(rows[-1]['completion_elapsed_ms']-rows[0]['completion_elapsed_ms']) if len(rows)>1 else None,
  'stale_all':sum(x['age_ms']>1500 for x in rows),'stale_rate_all':sum(x['age_ms']>1500 for x in rows)/len(rows),
  'stale_rate_after_first':sum(x['age_ms']>1500 for x in steady)/len(steady) if steady else None,
  'accepted_count':sum(x['accepted_for_publication'] for x in rows),'ui_count':len(ui),'ui_stale_count':sum(e['age_at_setimage_ms']>1500 for e in ui),
  'ui_age_p95_ms':float(np.percentile([e['age_at_setimage_ms'] for e in ui],95)) if ui else None,
  'peak_frame_pss_kib':max(x['pss_kib'] for x in rows),'external_peak_pss_kib':max(pss) if pss else None,
  'external_pss_sample_count':len(pss),'external_first10_median_pss_kib':float(np.median(pss[:10])) if pss else None,
  'external_last10_median_pss_kib':float(np.median(pss[-10:])) if pss else None,
  'lifecycle_pss':r['events'],'age_basis':r.get('age_basis'),'decoder':r.get('decoder'),'decoder_events':r.get('decoder_events'),
  'road_backend_request':r.get('road_backend_request'),'road_provider_first_infer_profile':r.get('road_provider_profile'),
  'road_fallback_reason':r.get('road_fallback_reason'),'vehicle_backend':r.get('vehicle_backend'),'sign_backend':r.get('sign_backend'),
  'camera_id':r.get('camera_id'),'native_onnx_loaded':bool(r['native_library_maps']),'fixture_index':r.get('fixture_index'),
  'pre_infer_reject_or_rate_drops':r.get('dropped'),
  'fatal_exception_lines':sum('FATAL EXCEPTION' in s for s in log.splitlines()),'native_fatal_lines':sum('Fatal signal' in s for s in log.splitlines()),
  'anr_lines':sum('ANR in ' in s for s in log.splitlines()),
  'ui_frame_session_consistency_errors':sum(e['session']!=next(x['session'] for x in rows if x['frame']==e['frame']) for e in ui),
  'stream_gt_accuracy':None}
 summary[path.parent.name]=result
args.out.write_text(json.dumps(summary,indent=2),encoding='utf-8')
print(json.dumps({k:{x:r[x] for x in ['frames','completion_fps','pipeline_p50_ms','pipeline_p95_ms','stale_rate_all','ui_count','road_provider_first_infer_profile']} for k,r in summary.items()},indent=2))
