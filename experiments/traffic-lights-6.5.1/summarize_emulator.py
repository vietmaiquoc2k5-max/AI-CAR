"""Reduce actual emulator inference rows; retain raw artifacts locally."""
import json
from pathlib import Path
import numpy as np
from evaluate import summarize

out=Path('experiments/traffic-lights-6.5.1/output')
r=json.loads((out/'emulator-report.json').read_text(encoding='utf-8-sig'))
result={'abi':r['abi'],'api':r['api'],'native_onnx_loaded':bool(r['native_library_maps']),
        'scope':r['scope'],'warmup':'round 0 excluded; round 1 measured, 12 fixtures per pipeline',
        'camera_mp4_stale_result_rate':None,'pipelines':{}}
for mode in ('vn','union'):
    rows=[x for x in r['rows'] if x['round']==1 and x['mode']==mode]
    records=[]
    for row in rows:
        gt=row['fixture']['gt']
        records.append({'gt':gt,'tags':[[s,'small_<20px' if min(b[2]-b[0],b[3]-b[1])<20 else '>=20px'] for b,s in gt],
            'latency_ms':row['latency_ms'],
            'predictions':[(*p['box'],p['proposal_score'],p['state']) for p in row['predictions']]})
    metrics=summarize(records)
    metrics['max_sampled_pss_kib']=max(x['pss_kib'] for x in rows)
    metrics['synchronous_budget_reject_rate']=sum(x['over_1500ms'] for x in rows)/len(rows)
    result['pipelines'][mode]=metrics
log=(out/'emulator-logcat.txt').read_text(encoding='utf-8-sig')
result['fatal_exception_lines']=sum('FATAL EXCEPTION' in s for s in log.splitlines())
result['anr_lines']=sum('ANR in ' in s for s in log.splitlines())
(out/'emulator-summary.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
print(json.dumps(result,indent=2))
