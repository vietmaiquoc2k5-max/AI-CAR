"""Derive metrics solely from actual native log/PSS output; missing device data stay null."""
import argparse,json,re
from pathlib import Path
import numpy as np
root=Path('experiments/signs-6.9');p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True);args=p.parse_args()
if args.out.exists():raise FileExistsError(args.out)
results={}
for meta in sorted((root/'output').glob('*/run.json')):
 folder=meta.parent;info=json.loads(meta.read_text(encoding='utf-8-sig'))
 text=(folder/'logcat.txt').read_text(encoding='utf-8-sig',errors='replace');rows=[];vehicles=[]
 for line in text.splitlines():
  if 'VietnamSigns' in line and 'FRAME {' in line:rows.append(json.loads(line.split('FRAME ',1)[1]))
  if 'VideoAI_TIMING' in line:
   stamp=re.search(r'\d\d-\d\d (\d\d):(\d\d):(\d\d\.\d+)\s',line)
   if stamp:vehicles.append(int(stamp[1])*3600+int(stamp[2])*60+float(stamp[3]))
 steady=rows[1:];percent=lambda key,q:float(np.percentile([r[key] for r in steady],q)) if steady else None
 memory=(folder/'memory.txt').read_text(encoding='utf-8',errors='replace') if (folder/'memory.txt').exists() else ''
 pss=[int(x.replace(',','')) for x in re.findall(r'TOTAL PSS:\s*([\d,]+)',memory)]
 stale=lambda r:r['publication_age_ms']>1500 or (r.get('video_position_ms') is not None and r.get('displayed_position_ms') is not None and not 0<=r['displayed_position_ms']-r['video_position_ms']<=1500)
 result={'source':info['source'],'variant':info['variant'],'requested_sign_fps':info['fps'],'vehicle_backend_request':info.get('vehicle_backend','auto'),'sign_backend_request':info.get('sign_backend','auto'),'measured_window_seconds':info['measured_window_seconds'],
  'scope':'emulator only; target FPS not actual FPS; timing excludes first completed sign row, stale includes it; UI publication is not display presentation acknowledgement',
  'case_cleanup_failed':(folder/'cleanup-failure.json').exists() or folder.name=='video-fp32-2',
  'sign_rows':len(rows),'sign_completion_fps':(len(rows)-1)*1000/(rows[-1]['completed_elapsed_ms']-rows[0]['completed_elapsed_ms']) if len(rows)>1 else None,
  'pipeline_p50_ms':percent('pipeline_ms',50),'pipeline_p95_ms':percent('pipeline_ms',95),'inference_p50_ms':percent('inference_ms',50),'inference_p95_ms':percent('inference_ms',95),
  'publication_age_p95_ms':percent('publication_age_ms',95),'published_sign_frames':sum(r['published'] for r in rows),
  'stale_results':sum(stale(r) for r in rows),'stale_rate':sum(stale(r) for r in rows)/len(rows) if rows else None,
  'published_stale_count':sum(stale(r) and r['published'] for r in rows),'nonempty_confirmed_frames':sum(r.get('confirmed_count',0)>0 for r in rows),'max_confirmed_signs':max([r.get('confirmed_count',0) for r in rows],default=0),
  'vehicle_video_rows':len(vehicles),'vehicle_completion_fps':(len(vehicles)-1)/((vehicles[-1]-vehicles[0])%86400) if len(vehicles)>1 and vehicles[-1]!=vehicles[0] else None,
  'peak_sampled_pss_kib':max(pss) if pss else None,'pss_samples':len(pss),'pss_first10_median_kib':float(np.median(pss[:10])) if pss else None,'pss_last10_median_kib':float(np.median(pss[-10:])) if pss else None,
  'backends':sorted({r['backend'] for r in rows}),'input_dropped':text.count('INPUT_DROPPED'),
  'fatal_exception_lines':sum('FATAL EXCEPTION' in l for l in text.splitlines()),'native_fatal_lines':sum('Fatal signal' in l for l in text.splitlines()),
  'sign_model_loads':len(re.findall(r'VietnamSigns.*MODEL_LOADED',text)),
  'voice_started':len(re.findall(r'SignVoice.*START session=',text)),'voice_completed':len(re.findall(r'SignVoice.*DONE session=',text)),'voice_stop_callbacks':text.count('SignVoice: STOPPED'),'voice_network_required_true':bool(re.search(r'SignVoice.*network_required=true',text)),
  'voice_status_lines':[l.split('SignVoice:',1)[-1].strip() for l in text.splitlines() if 'SignVoice' in l and any(x in l for x in ['SELECTED','offline','thành công','dữ liệu'])],
  'source_resets':text.count('SignVoice: RESET'),'debug_seeks':text.count('DEBUG_SEEK'),'voice_toggles':text.count('SignVoice: TOGGLE'),
  's24_fe_tested':False,'s24_gpu_fps':None,'s24_temperature_c':None,'emulated_battery_thermal_raw_local':True,'video_accuracy_ground_truth':None}
 results[folder.name]=result
args.out.write_text(json.dumps(results,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps({k:{x:r[x] for x in ['sign_rows','sign_completion_fps','pipeline_p95_ms','stale_rate','vehicle_completion_fps','voice_started','case_cleanup_failed']} for k,r in results.items()},indent=2))
