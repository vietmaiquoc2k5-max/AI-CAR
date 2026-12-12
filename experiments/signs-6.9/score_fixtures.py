"""Actual native fixture scoring. No model prediction is treated as ground truth."""
import json,sys
from pathlib import Path
root=Path('experiments/signs-6.9');sys.path.insert(0,str(Path('experiments/signs-6.4.1')))
from score_android import score
p=root/'output/signed-fixtures/raw-check.json'
if not p.exists():raise RuntimeError('Native fixture suite is not complete')
r=json.loads(p.read_text(encoding='utf-8-sig'));assert len(r['labels'])==82 and r['ort_native_maps']
results={}
for m in r['models']:
 results[m['variant']]={'backend':m['backend'],**score(m),'repeated_still_sequence_scope':'Three actual model observations per fixture, elapsedRealtime timestamps; not a motion-video/track-ID ground truth test','still_sequences':m['still_sequence_checks']}
p=root/'output/fixture-scores.json'
if p.exists():raise FileExistsError(p)
p.write_text(json.dumps(results,ensure_ascii=False,indent=2),encoding='utf-8');print({k:v['total'] for k,v in results.items()})
