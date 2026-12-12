"""Summarize actual Android runs, keeping unavailable accuracy/temporal metrics null."""
import argparse,json,re
from collections import Counter
from pathlib import Path
import numpy as np
ROOT=Path('experiments/distance-6.6')

def summarize(path):
 r=json.loads(path.read_text(encoding='utf-8-sig')); rows=r['rows'];events=r['events']
 warmed=[]
 for row in rows:
  load=[e['elapsed_ms'] for e in events if e['event'].startswith('DEPTH_LOADED') and e['elapsed_ms']<=row['completion_elapsed_ms']]
  if load and row['completion_elapsed_ms']-row['capture_to_completion_ms']>=max(load):warmed.append(row)
 timing=[x['pipeline_ms'] for x in warmed]
 results=[v for x in rows for v in x['results']];counts=Counter(v['status'] for v in results)
 log=(path.parent/'logcat.txt').read_text(encoding='utf-8-sig')
 memory=(path.parent/'memory.txt').read_text(encoding='utf-8-sig')
 pss=[int(x.replace(',','')) for x in re.findall(r'TOTAL PSS:\s*([\d,]+)',memory)]
 return {'mode':r['mode'],'source':r['source'],'active_camera_id':r.get('active_camera_id'),'completed_depth_frames':len(rows),'duration_ms':r['duration_ms'],
   'steady_rows':len(warmed),'cold_load_rows':len(rows)-len(warmed),
   'pipeline_p50_ms':float(np.percentile(timing,50)) if timing else None,'pipeline_p95_ms':float(np.percentile(timing,95)) if timing else None,
   'depth_inference_p50_ms':float(np.median([x['depth_inference_ms'] for x in warmed])) if warmed else None,
   'service_fps':1000/np.mean(timing) if timing else None,
   'completion_fps':(len(rows)-1)*1000/(rows[-1]['completion_elapsed_ms']-rows[0]['completion_elapsed_ms']) if len(rows)>1 else None,
   'all_rows_pipeline_p95_ms':float(np.percentile([x['pipeline_ms'] for x in rows],95)),
   'pss_peak_during_primary_frames_kib':max(x['pss_kib'] for x in rows),
   'pss_peak_external_samples_kib':max(pss) if pss else None,
   'enabled_disabled_closed_pss_events':events,
   'stale_vehicle_results':counts['STALE'],'vehicle_result_attempts':len(results),
   'stale_vehicle_result_rate':counts['STALE']/len(results) if results else None,
   'over_1500ms_frame_rate':sum(x['capture_to_completion_ms']>1500 for x in rows)/len(rows),
   'metric_values_displayed':sum(v.get('axial_meters') is not None for v in results),
   'valid_research_values':sum(v.get('research_raw_depth') is not None for v in results),
   'status_counts':dict(counts),'sign_detections':sum(x['signs'] for x in rows),
   'camera_frames_dropped_by_rate_or_busy_gate':r['dropped'],
   'ort_probe_finite':all(x['finite']==280*280 for x in r['metric3d_probe']),
   'ort_native_loaded':bool(r['ort_native_maps']),
   'depth_outputs_all_finite':all(x['finite_depth']==518*518 for x in rows),
   'fatal_exception_lines':sum('FATAL EXCEPTION' in x for x in log.splitlines()),
   'anr_lines':sum('ANR in ' in x for x in log.splitlines()),
   'mp4_metric_accuracy':None,'validated_temporal_distance_error':None,
   'calibration_approved':r['calibration_approved'],'camera_metadata':r.get('camera_characteristics')}


def main():
 p=argparse.ArgumentParser();p.add_argument('--out',type=Path,required=True);args=p.parse_args()
 if args.out.exists():raise FileExistsError('Choose a fresh summary path')
 report={path.parent.name:summarize(path) for path in sorted((ROOT/'output').glob('*/raw-report.json'))}
 args.out.write_text(json.dumps(report,indent=2),encoding='utf-8')
 print(json.dumps({k:{n:v[n] for n in ['completed_depth_frames','pipeline_p50_ms','pipeline_p95_ms','completion_fps','stale_vehicle_result_rate']} for k,v in report.items()},indent=2))

if __name__=='__main__':main()
