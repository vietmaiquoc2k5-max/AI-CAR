"""Generate a small measured-only benchmark; raw private captures remain ignored."""
import json
from pathlib import Path
import re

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
(ROOT/'output/benchmark.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
print(json.dumps(result,indent=2))
