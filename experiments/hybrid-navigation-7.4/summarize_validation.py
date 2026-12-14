"""Generate a small measured-only benchmark; raw private captures remain ignored."""
import json
from pathlib import Path
import re
import math
import statistics
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parent
result={}
for kind in ['emulator','phone']:
    path=ROOT/'output'/f'android-{kind}.json'
    if not path.exists(): continue
    report=json.loads(path.read_text('utf-8')); samples=report['samples']
    pss=[s['ram_pss_kb'] for s in samples if s.get('ram_pss_kb')]
    summary={k:report.get(k) for k in ['kind','abi','api','duration_seconds','app_crash_anr_events','fatal_exception','process_restarted','previous_data_hashes_preserved','previous_files_hashed','gps_field_drive_validated']}
    summary.update(samples=len(samples),foreground_samples=sum(s.get('foreground') is True for s in samples),
                   logging_active_samples=sum(s.get('logging_active') is True for s in samples),
                   pss_min_mib=round(min(pss)/1024,2) if pss else None,pss_peak_mib=round(max(pss)/1024,2) if pss else None)
    summary['foreground_source']='ActivityManager snapshots' if any('diagnostic_foreground' in s for s in samples) else 'App diagnostic snapshots'
    summary['gps_callback_count_end']=samples[-1].get('gps_callback_count') if samples else None
    summary['fresh_nonmock_gps_observed']=any(s.get('fresh_nonmock_gps_fix') is True for s in samples)
    installed=ROOT/'output'/f'installed-{kind}.json'
    if installed.exists():summary['installed_apk_sha256']=json.loads(installed.read_text('utf-8'))['installed_apk_sha256']
    gfx=ROOT/'output/private'/kind/'gfxinfo.txt'
    if gfx.exists():
        text=gfx.read_text('utf-8')
        for key,pattern in [('hwui_total_frames',r'Total frames rendered:\s*(\d+)'),('hwui_janky_frames',r'Janky frames:\s*(\d+)'),('hwui_p50_ms',r'50th percentile:\s*(\d+)ms'),('hwui_p95_ms',r'95th percentile:\s*(\d+)ms')]:
            match=re.search(pattern,text);summary[key]=int(match[1]) if match else None
    summary['gpu_fps']=None
    summary['cold_process_start']=report.get('cold_process_start',False)
    ages=[s['diagnostic_age_seconds'] for s in samples if isinstance(s.get('diagnostic_age_seconds'),(int,float))]
    summary['max_diagnostic_age_seconds']=max(ages) if ages else None
    summary['fresh_diagnostic_samples']=sum(-2<=age<=10 for age in ages)
    summary['cpu_gpu_utilization']=None
    summary['battery_life_estimate']=None
    private=ROOT/'output/private'/kind
    if (private/'battery.txt').exists():
        battery=(private/'battery.txt').read_text('utf-8')
        for key,pattern in [('battery_level_percent',r'(?m)^\s*level:\s*(\d+)'),('battery_temperature_tenths_c',r'(?m)^\s*temperature:\s*(\d+)')]:
            match=re.search(pattern,battery);summary[key]=int(match[1]) if match else None
        match=re.search(r'USB powered:\s*(true|false)',battery)
        summary['usb_powered_at_end']=match[1]=='true' if match else None
    if (private/'thermal.txt').exists():
        match=re.search(r'Thermal Status:\s*(\d+)',(private/'thermal.txt').read_text('utf-8'))
        summary['android_thermal_status_at_end']=int(match[1]) if match else None
    if (private/'launch.txt').exists():
        match=re.search(r'TotalTime:\s*(\d+)',(private/'launch.txt').read_text('utf-8'))
        summary['activity_launch_first_frame_ms']=int(match[1]) if match else None
    summary['note']='Foreground observation; HWUI statistics are not MapLibre GL GPU FPS. No driving/thermal endurance or 60 FPS claim.'
    result[kind]=summary
route_result={}
for kind in ['phone','emulator']:
    path=ROOT/'output'/f'navigation-{kind}.json'
    if not path.exists(): continue
    data=json.loads(path.read_text('utf-8')); metrics={}
    for key in ['online_routes','offline_feasibility_routes']:
        rows=data.get(key,[]); times=sorted(row['elapsed_ms'] for row in rows if row.get('available') and isinstance(row.get('elapsed_ms'),(int,float)))
        metrics[key]=dict(attempted=len(rows),available=sum(row.get('available') is True for row in rows),
                          min_ms=min(times) if times else None,median_ms=statistics.median(times) if times else None,
                          p95_ms=times[math.ceil(len(times)*.95)-1] if times else None,max_ms=max(times) if times else None)
    pss=[row['pss_kb_after'] for row in data.get('offline_feasibility_routes',[]) if row.get('pss_kb_after')]
    metrics.update(public_fixture_recalculation_ms=data.get('public_fixture_recalculation_ms'),
                   offline_test_process_pss_after_queries_peak_mib=round(max(pss)/1024,2) if pss else None,
                   offline_graph_bytes=data.get('offline_graph_bytes'),tested_apk_sha256=data.get('tested_apk_sha256'),
                   offline_operational_enabled=False,restriction_correctness_validated=False)
    route_result[kind]=metrics
result['routing']=route_result
lint=ROOT.parent/'traffic-database-7.2/android/app/build/reports/lint-results-debug.xml'
if lint.exists():
    issues=ET.parse(lint).getroot().findall('issue')
    result['lint']=dict(errors=sum(i.get('severity') in ['Error','Fatal'] for i in issues),warnings=sum(i.get('severity')=='Warning' for i in issues))
(ROOT/'output/benchmark.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
print(json.dumps(result,indent=2))
