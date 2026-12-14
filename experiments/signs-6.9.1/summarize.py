"""Summarize preserved measurements; never substitute predictions for manual truth."""
import datetime,hashlib,json,re,statistics,xml.etree.ElementTree as ET,zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent
OUT=ROOT/'output'
REVIEW=json.loads((ROOT/'video-review.json').read_text())
def save(name,value):
    (OUT/name).write_text(json.dumps(value,ensure_ascii=False,indent=2),encoding='utf-8')
def percentile(values,q):
    if not values:return None
    values=sorted(values);x=(len(values)-1)*q;i=int(x)
    return values[i]+(values[min(i+1,len(values)-1)]-values[i])*(x-i)
def event_for(ms,b):
    xy=b['xyxy'];cx=(xy[0]+xy[2])/2
    return next((e for e in REVIEW['events'] if b['class']==e['class'] and e['window_ms'][0]<=ms<=e['window_ms'][1] and e['center_x_range'][0]<=cx<=e['center_x_range'][1]),None)
def classify(ms,b):
    e=event_for(ms,b)
    if e:return 'reviewed_event',e['id']
    if any(b['class']==n['class'] and n['window_ms'][0]<=ms<=n['window_ms'][1] for n in REVIEW['reviewed_wrong_labels']):return 'reviewed_wrong_label',None
    return 'unreviewed',None

matrices={}
for directory in OUT.iterdir():
    report=directory/'report.json'
    if not report.exists():continue
    data=json.loads(report.read_text(encoding='utf-8-sig'));frames=data.get('frames',[])
    if not isinstance(frames,list) or not frames or 'matrix' not in frames[0]:continue
    result={}
    for config in frames[0]['matrix']:
        result[config]={}
        for phase in ['before','after']:
            tracks={};events=set();wrong=set();unknown=set();onsets=[]
            for row in frames:
                for box in row['matrix'][config][phase]:
                    key=str(box['track']);category,event=classify(row['video_ms'],box)
                    if key not in tracks:
                        tracks[key]={'class':box['class'],'first_confirmed_video_ms':row['video_ms'],'classification':category,'event':event,'xyxy':box['xyxy']}
                    if event:events.add(event)
                    elif category=='reviewed_wrong_label':wrong.add(key)
                    else:unknown.add(key)
            result[config][phase]={'unique_tracks':len(tracks),'reviewed_events_found':sorted(events),'reviewed_events_missed':sorted({e['id'] for e in REVIEW['events']}-events),'reviewed_wrong_label_tracks':len(wrong),'unreviewed_tracks':len(unknown),'tracks':tracks}
    matrices[directory.name]={'scope':data['scope'],'frames':len(frames),'configs':result}
save('matrix-summary.json',matrices)

runs={}
for directory in OUT.iterdir():
    log=directory/'logcat.txt'
    if not log.exists():continue
    text=log.read_text(encoding='utf-8',errors='replace')
    rows=[json.loads(line.split('FRAME ',1)[1]) for line in text.splitlines() if 'VietnamSigns: FRAME ' in line]
    times=[]
    for line in text.splitlines():
        if 'VideoAI_TIMING:' in line:
            try:times.append(datetime.datetime.strptime('2026 '+line[:18],'%Y %m-%d %H:%M:%S.%f').timestamp())
            except ValueError:pass
    fps=lambda n,a,b:(n-1)/(b-a) if n>1 and b>a else None
    speech=[{k:int(v) for k,v in re.findall(r'(confirmation_to_start_ms|first_detection_to_start_ms|request_to_start_ms)=(\d+)',line)} for line in text.splitlines() if 'SignVoice' in line and 'START session=' in line]
    params=directory/'run.json'
    visibility=[]
    first_session_rows=[r for r in rows if r['session']==rows[0]['session']] if rows else []
    for event in REVIEW['events']:
        matching=[r for r in first_session_rows if any(event_for(r.get('video_position_ms',-1),b)==event for b in r.get('raw_detections',[]))]
        confirmations=[(r,c) for r in first_session_rows for c in r.get('confirmed',[]) if c['class']==event['class'] and event['window_ms'][0]<=r.get('video_position_ms',-1)<=event['window_ms'][1]]
        timing={'event':event['id'],'onset_review_estimate_ms':event['onset_estimate_ms'],'first_raw_source_ms':None,'first_raw_available_source_estimate_ms':None,'first_confirmation_source_estimate_ms':None,'tts_start_source_estimate_ms':None}
        if matching:
            first=matching[0];ready=first['video_position_ms']+first['pipeline_ms']
            timing.update(first_raw_source_ms=first['video_position_ms'],first_raw_available_source_estimate_ms=ready,
                onset_to_raw_available_estimate_ms=[max(0,ready-event['onset_estimate_ms'][1]),max(0,ready-event['onset_estimate_ms'][0])])
        if confirmations:
            r,c=confirmations[0]
            ready=r['video_position_ms']+c['first_confirmed_elapsed_ms']-r['captured_elapsed_ms']
            timing['first_confirmation_source_estimate_ms']=ready
            timing['first_detection_to_confirmation_ms']=c['first_confirmed_elapsed_ms']-c['first_detected_elapsed_ms']
            for line in text.splitlines():
                if 'START session=' in line and f"track={c['track']} " in line:
                    delta=re.search(r'confirmation_to_start_ms=(\d+)',line)
                    if delta:timing['tts_start_source_estimate_ms']=ready+int(delta[1])
                    break
        visibility.append(timing)
    memory=directory/'memory.txt'
    pss=[int(x) for x in re.findall(r'TOTAL PSS:\s*(\d+)',memory.read_text(encoding='utf-8',errors='replace'))] if memory.exists() else []
    battery=directory/'battery-log.txt'
    temperatures=[int(x)/10 for x in re.findall(r'^\s*temperature:\s*(\d+)',battery.read_text(encoding='utf-8',errors='replace'),re.M)] if battery.exists() else []
    runs[directory.name]={
        'parameters':json.loads(params.read_text()) if params.exists() else {'completed':False},
        'sign_frames':len(rows),
        'peak_sampled_pss_kib':max(pss) if pss else None,
        'battery_temperature_c_range':[min(temperatures),max(temperatures)] if temperatures else None,
        'actual_sign_fps':fps(len(rows),rows[0]['completed_elapsed_ms']/1000,rows[-1]['completed_elapsed_ms']/1000) if rows else None,
        'vehicle_frames':len(times),'actual_vehicle_fps':fps(len(times),times[0],times[-1]) if times else None,
        'raw_detections':sum(r['count'] for r in rows),
        'confidence_rejected':sum(r.get('confidence_rejected',0) for r in rows),
        'consensus_rejected':sum(r.get('consensus_rejected',0) for r in rows),
        'tracking_waiting':sum(r.get('tracking_rejected',0) for r in rows),
        'stale_frames':sum(not r['published'] for r in rows),
        'unique_confirmed_tracks':len({(r['session'],t) for r in rows for t in r.get('track_ids',[])}),
        'inference_p50_ms':percentile([r['inference_ms'] for r in rows],.5),
        'inference_p95_ms':percentile([r['inference_ms'] for r in rows],.95),
        'preprocess_p50_ms':percentile([r['preprocess_ms'] for r in rows],.5),
        'postprocess_p50_ms':percentile([r['postprocess_ms'] for r in rows],.5),
        'pipeline_p50_ms':percentile([r['pipeline_ms'] for r in rows],.5),
        'pipeline_p95_ms':percentile([r['pipeline_ms'] for r in rows],.95),
        'tts_start':len(speech),'tts_done':len(re.findall(r'SignVoice.*DONE session=',text)),
        'cancellations':len(re.findall(r'SignVoice.*CANCEL ',text)),
        'cooldown_rejected':sum(map(int,re.findall(r'cooldown_rejected=(\d+)',text))),
        'speech_latencies_ms':speech,
        'fatal_exception':len(re.findall('FATAL EXCEPTION|Fatal signal',text)),
        'source_resets':len(re.findall(r'SignVoice.*RESET session=',text)),
        'backends':sorted({r['backend'] for r in rows}),
        'visibility_timing':visibility,
        'visibility_timing_limit':'Coarse manual onset ranges; source estimate uses MediaPlayer position + monotonic publication delay, not exact decoder PTS or audio first-sample timing.',
    }
# Public summaries retain device model/scope, not the phone's unique ADB serial.
for run in runs.values():
    params=run['parameters']
    if params.get('device') not in (None,'emulator-5554'):params['device']='authorized-S24-FE'
    params.pop('serial',None)
save('runtime-summary.json',runs)

soak=(ROOT.parent/'signs-6.9/output/verified-offline-soak/logcat.txt').read_text(encoding='utf-8')
old=[json.loads(x.split('FRAME ',1)[1]) for x in soak.splitlines() if 'VietnamSigns: FRAME ' in x]
save('baseline-soak-analysis.json',{'rows':len(old),'raw_detections':sum(x['count'] for x in old),'raw_nonempty_frames':sum(x['count']>0 for x in old),'confirmed_frames':sum(x.get('confirmed_count',0)>0 for x in old),'tts_start':len(re.findall('START session=',soak)),'limit':'Checkpoint did not log raw boxes/scores or gate reasons. Per-frame confidence/tracking attribution cannot be recovered; current reference/native replay is separate evidence.'})

tests=[ET.parse(p).getroot() for p in (ROOT.parents[1]/'app/build/test-results/testDebugUnitTest').glob('TEST-*.xml')]
save('unit-tests.json',{k:sum(int(t.attrib.get(k,0)) for t in tests) for k in ['tests','failures','errors','skipped']})
artifacts={}
for name in ['signs691-arm64.apk','signs691-x86_64.apk','cache-prototype-x86_64.apk']:
    p=OUT/name
    if not p.exists():continue
    with zipfile.ZipFile(p) as z:
        artifacts[name]={'bytes':p.stat().st_size,'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'abis':sorted({n.split('/')[1] for n in z.namelist() if n.startswith('lib/')}),'private_assets':{n:hashlib.sha256(z.read('assets/'+n)).hexdigest() for n in ['vietnam_sign_classes.json','vietnam_signs_fp32.tflite','vietnam_signs_fp16.tflite','vietnam_sign_reference.onnx']}}
save('artifacts.json',artifacts)
print('Summarized',len(runs),'runs and',len(matrices),'matrices')
