"""Explicit device validation; private captures, redacted numeric summary, no trips exported."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parent
PACKAGE = 'com.aidrive.gpspilot72'


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--adb', type=Path, required=True); p.add_argument('--serial', required=True)
    p.add_argument('--kind', choices=['emulator','phone'], required=True)
    p.add_argument('--apk', type=Path); p.add_argument('--seconds', type=int, default=30)
    p.add_argument('--cold-start',action='store_true',help='Stop only this idle pilot before measuring process launch')
    p.add_argument('--require-foreground',action='store_true',help='Stop and preserve partial evidence if another activity takes foreground')
    p.add_argument('--screenshot',action='store_true',help='Optional final pilot screenshot; default captures metrics only')
    a = p.parse_args(); env=os.environ.copy(); env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
    def adb(*args, check=True, binary=False):
        result=subprocess.run([str(a.adb),'-s',a.serial,*map(str,args)],env=env,capture_output=True,check=check,timeout=90)
        return result.stdout if binary else result.stdout.decode('utf-8',errors='replace').strip()
    assert adb('get-state')=='device'
    abi=adb('shell','getprop','ro.product.cpu.abi'); model=adb('shell','getprop','ro.product.model')
    assert (a.kind=='emulator' and a.serial=='emulator-5554' and abi=='x86_64') or (a.kind=='phone' and model=='SM-S721B' and abi=='arm64-v8a')
    private=ROOT/'output/private'/a.kind; private.mkdir(parents=True,exist_ok=True)
    def hashes():
        # Hash only. Never read or publish the contents of any trip.
        raw=adb('shell','run-as',PACKAGE,'sh','-c',"'find files/databases files/trips -type f -exec sha256sum {} \\;'",check=False)
        return sorted(raw.splitlines())
    before=hashes(); (private/'data-hashes-before.txt').write_text('\n'.join(before),encoding='utf-8')
    directory='/sdcard/Android/data/'+PACKAGE+'/files/'
    def status():
        try: return json.loads(adb('shell','cat',directory+'technical_status.json',check=False))
        except ValueError: return {}
    if a.apk:
        assert not status().get('logging_active'), 'Stop recording before updating APK'
        assert 'Success' in adb('install','-r',a.apk)
    if a.cold_start:
        assert not status().get('logging_active'), 'Never stop an app recording a trip'
        adb('shell','am','force-stop',PACKAGE)
    device_start=int(adb('shell','date','-u','+%s'))
    device_clock_origin=time.monotonic()
    launch=adb('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
    (private/'launch.txt').write_text(launch,encoding='utf-8'); assert 'Status: ok' in launch
    adb('shell','dumpsys','gfxinfo',PACKAGE,'reset')
    initial_pid=adb('shell','pidof',PACKAGE).split()[0]
    ready_deadline=time.monotonic()+30
    while time.monotonic()<ready_deadline:
        fresh=status()
        try:
            if datetime.fromisoformat(fresh['captured_utc'].replace('Z','+00:00')).timestamp()>=device_start: break
        except (ValueError,KeyError): pass
        time.sleep(1)
    else: raise SystemExit('No fresh pilot heartbeat after launch; observation not started')
    samples=[]; start=time.monotonic(); next_progress=60; consecutive_background=0; stopped_for_background=False
    consecutive_stale=0; stopped_for_stale=False
    while time.monotonic()-start < a.seconds:
        s=status()
        if s:
            # Explicit whitelist; never coordinates, road names, speeds, or trip paths.
            sample={k:s.get(k) for k in ('app_version','abi','api','database_state','fresh_nonmock_gps_fix','gps_callback_count','ram_pss_kb','ram_pss_peak_kb','logging_active','foreground','hybrid_map')}
            activities=adb('shell','dumpsys','activity','activities')
            resumed=[line for line in activities.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line]
            sample['diagnostic_foreground']=sample['foreground']
            sample['foreground']=any(PACKAGE in line for line in resumed)
            sample['diagnostic_captured_utc']=s.get('captured_utc')
            try:
                captured=datetime.fromisoformat(s['captured_utc'].replace('Z','+00:00')).timestamp()
                sample['diagnostic_age_seconds']=round(device_start+time.monotonic()-device_clock_origin-captured,3)
            except (ValueError,KeyError): sample['diagnostic_age_seconds']=None
            sample['elapsed_seconds']=round(time.monotonic()-start,3)
            samples.append(sample)
            consecutive_background=0 if sample['foreground'] else consecutive_background+1
            age=sample['diagnostic_age_seconds']
            consecutive_stale=0 if age is not None and -2<=age<=10 else consecutive_stale+1
            if time.monotonic()-start >= next_progress:
                print(json.dumps(dict(kind=a.kind,elapsed_seconds=round(time.monotonic()-start),samples=len(samples),foreground=sample['foreground'],logging_active=sample.get('logging_active'))),flush=True)
                next_progress+=60
            if a.require_foreground and consecutive_background>=2:
                stopped_for_background=True
                break
            if a.require_foreground and consecutive_stale>=2:
                stopped_for_stale=True
                break
        time.sleep(5)
    pid=adb('shell','pidof',PACKAGE).split()[0]
    logs=adb('logcat','-d','--pid='+pid,'-v','threadtime')
    (private/'logcat.txt').write_text(logs,encoding='utf-8')
    for name,command in [('meminfo',['shell','dumpsys','meminfo',PACKAGE]),('gfxinfo',['shell','dumpsys','gfxinfo',PACKAGE,'framestats']),('thermal',['shell','dumpsys','thermalservice']),('battery',['shell','dumpsys','battery'])]:
        (private/(name+'.txt')).write_text(adb(*command),encoding='utf-8')
    if a.screenshot and samples and samples[-1].get('foreground'):
        current=adb('shell','dumpsys','activity','activities')
        if any(PACKAGE in line for line in current.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line):
            capture=adb('exec-out','screencap','-p',binary=True)
            current=adb('shell','dumpsys','activity','activities')
            if any(PACKAGE in line for line in current.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line):
                (private/'screen.png').write_bytes(capture)
    events=adb('logcat','-d','-b','events','-v','epoch','-s','am_anr','am_crash')
    app_events=[]
    for line in events.splitlines():
        if PACKAGE not in line: continue
        try:
            if float(line.split()[0]) >= device_start: app_events.append(line)
        except (ValueError,IndexError): pass
    after=hashes(); (private/'data-hashes-after.txt').write_text('\n'.join(after),encoding='utf-8')
    report=dict(captured_utc=datetime.now(timezone.utc).isoformat(),kind=a.kind,abi=abi,api=adb('shell','getprop','ro.build.version.sdk'),cold_process_start=a.cold_start,
                requested_seconds=a.seconds,stopped_for_other_foreground=stopped_for_background,stopped_for_stale_diagnostics=stopped_for_stale,
                duration_seconds=round(time.monotonic()-start,1),samples=samples,app_crash_anr_events=len(app_events),fatal_exception='FATAL EXCEPTION' in logs,
                previous_data_hashes_preserved=set(before).issubset(after) if before else None,previous_files_hashed=len(before),
                process_restarted=pid!=initial_pid,
                gps_field_drive_validated=False,privacy='No serial, coordinates, road names, speed values or trip contents included')
    (ROOT/'output'/('android-'+a.kind+'.json')).write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps({k:v for k,v in report.items() if k!='samples'},indent=2))
    if stopped_for_background: raise SystemExit('Observation incomplete: another application took foreground; phone left untouched')
    if stopped_for_stale: raise SystemExit('Observation incomplete: pilot heartbeat became stale')


if __name__=='__main__': main()
