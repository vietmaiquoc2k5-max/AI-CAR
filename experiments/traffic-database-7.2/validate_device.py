"""Explicit serial only. Preserve app/data; collect redacted diagnostics, never trips."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parent
PACKAGE = 'com.aidrive.gpspilot72'


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--adb', required=True, type=Path)
    p.add_argument('--serial', required=True)
    p.add_argument('--kind', required=True, choices=['phone', 'emulator'])
    p.add_argument('--apk', type=Path, help='Optional install -r; never uninstall or clear data')
    p.add_argument('--seconds', type=int, default=30)
    a = p.parse_args()
    env = os.environ.copy(); env.setdefault('ANDROID_USER_HOME', r'C:\AndroidTestHome')
    def adb(*args, check=True):
        return subprocess.run([str(a.adb), '-s', a.serial, *args], env=env, capture_output=True, check=check, timeout=60).stdout.decode('utf-8', errors='replace').strip()
    assert adb('get-state') == 'device'
    abi = adb('shell', 'getprop', 'ro.product.cpu.abi')
    api = adb('shell', 'getprop', 'ro.build.version.sdk')
    model = adb('shell', 'getprop', 'ro.product.model')
    if a.kind == 'emulator': assert a.serial == 'emulator-5554' and abi == 'x86_64'
    else: assert abi == 'arm64-v8a' and model == 'SM-S721B', 'Unexpected phone: inspect before installing'
    device_start_seconds = int(adb('shell', 'date', '-u', '+%s'))
    if a.apk:
        try:
            previous = json.loads(adb('shell', 'cat', '/sdcard/Android/data/' + PACKAGE + '/files/technical_status.json', check=False))
            assert not previous.get('logging_active'), 'Stop recording in the app before replacing its APK'
        except ValueError: pass
        message = adb('install', '-r', str(a.apk))
        assert 'Success' in message, message
    run = str(uuid.uuid4())
    launch = adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity', '--ez', 'run_benchmark', 'true', '--es', 'benchmark_run_id', run)
    assert 'Status: ok' in launch
    directory = '/sdcard/Android/data/' + PACKAGE + '/files/'
    def diagnostic(name):
        try: return json.loads(adb('shell', 'cat', directory + name))
        except (ValueError, subprocess.CalledProcessError): return None
    # Package replacement can restore an existing Android task with its old Intent.
    # Deliver a fresh singleTop intent after startup; never accept an older run ID.
    for _ in range(30):
        status = diagnostic('technical_status.json')
        if status and status.get('database_state') == 'ready' and status.get('foreground'): break
        time.sleep(1)
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity', '--ez', 'run_benchmark', 'true', '--es', 'benchmark_run_id', run)
    benchmark = None
    for _ in range(45):
        benchmark = diagnostic('benchmark.json')
        if benchmark and benchmark.get('run_id') == run: break
        time.sleep(1)
    assert benchmark and benchmark.get('run_id') == run and benchmark.get('status') == 'completed', benchmark
    samples = []
    for _ in range(a.seconds):
        status = diagnostic('technical_status.json')
        if status and status.get('foreground'): samples.append(status)
        time.sleep(1)
    assert samples and samples[-1]['database_state'] == 'ready'
    private = ROOT / 'output/private' / a.kind; private.mkdir(parents=True, exist_ok=True)
    pid = adb('shell', 'pidof', PACKAGE).split()[0]
    logs = adb('logcat', '-d', '--pid=' + pid, '-v', 'threadtime')
    events = adb('logcat', '-d', '-b', 'events', '-v', 'epoch', '-s', 'am_anr', 'am_crash')
    app_events = []
    for line in events.splitlines():
        if PACKAGE not in line: continue
        try:
            if float(line.split()[0]) >= device_start_seconds-1: app_events.append(line)
        except (ValueError, IndexError): pass
    (private / 'logcat.txt').write_text(logs, encoding='utf-8')
    (private / 'meminfo.txt').write_text(adb('shell', 'dumpsys', 'meminfo', PACKAGE), encoding='utf-8')
    (private / 'gfxinfo.txt').write_text(adb('shell', 'dumpsys', 'gfxinfo', PACKAGE, 'framestats'), encoding='utf-8')
    capture = subprocess.run([str(a.adb), '-s', a.serial, 'exec-out', 'screencap', '-p'], env=env, capture_output=True, check=True).stdout
    (private / 'screen.png').write_bytes(capture)
    (private / 'app-crash-anr-events.txt').write_text('\n'.join(app_events), encoding='utf-8')
    assert 'FATAL EXCEPTION' not in logs and not app_events, app_events
    report = dict(captured_utc=datetime.now(timezone.utc).isoformat(), device_kind=a.kind, model=model,
                  abi=abi, api=int(api), page_size=int(adb('shell', 'getconf', 'PAGESIZE')),
                  device_clock_offset_seconds=round(int(adb('shell', 'date', '-u', '+%s'))-time.time()),
                  benchmark=benchmark, technical_samples=samples,
                  privacy='No serial, coordinates, road names, speed values or trip logs exported',
                  logcat_fatal_exception=False, logcat_package_anr=False,
                  gps_field_drive_validated=False, replay_is_not_gnss=True)
    (ROOT / 'output' / (a.kind + '-validation.json')).write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(dict(model=model, samples=len(samples), benchmark=benchmark, last_status=samples[-1]), indent=2))


if __name__ == '__main__': main()
