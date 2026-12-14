"""Actual emulator UI/file test; all emulator locations are non-field evidence."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent
PACKAGE = 'com.aidrive.gpspilot72'


def main():
    p = argparse.ArgumentParser(); p.add_argument('--adb', required=True); a = p.parse_args()
    env = os.environ.copy(); env.setdefault('ANDROID_USER_HOME', r'C:\AndroidTestHome')
    def adb(*args):
        return subprocess.check_output([a.adb, '-s', 'emulator-5554', *args], env=env, timeout=30).decode('utf-8').strip()
    assert adb('get-state') == 'device'
    assert adb('shell', 'getprop', 'ro.product.cpu.abi') == 'x86_64'
    base = '/sdcard/Android/data/' + PACKAGE + '/files/'
    def status(): return json.loads(adb('shell', 'cat', base + 'technical_status.json'))
    def wait_active(active):
        for _ in range(12):
            s = status()
            if s['logging_active'] == active: return s
            time.sleep(.5)
        raise AssertionError('Logging state did not change')
    def tap(label):
        adb('shell', 'uiautomator', 'dump', base + 'controls.xml')
        nodes = ET.fromstring(adb('shell', 'cat', base + 'controls.xml')).iter('node')
        n = next(n for n in nodes if n.get('text', '').upper() == label.upper())
        assert n.get('package') == PACKAGE and n.get('enabled') == 'true'
        x1,y1,x2,y2 = map(int, re.findall(r'\d+', n.get('bounds')))
        adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
    adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity')
    assert status()['fine_location_permission'], 'Grant precise location on emulator before UI test'
    if status()['logging_active']: tap('Dừng ghi'); wait_active(False)
    before = adb('shell', 'run-as', PACKAGE, 'ls', 'files/trips').splitlines()
    tap('Bắt đầu ghi'); started = wait_active(True)
    time.sleep(3)
    tap('Dừng ghi'); stopped = wait_active(False)
    after_stop = adb('shell', 'run-as', PACKAGE, 'ls', 'files/trips').splitlines()
    assert len(after_stop) == len(before)+1 and set(before).issubset(after_stop)
    tap('Bắt đầu ghi'); wait_active(True)
    adb('shell', 'am', 'start', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', PACKAGE + '/.MainActivity')
    background_stopped = wait_active(False)
    after_pause = adb('shell', 'run-as', PACKAGE, 'ls', 'files/trips').splitlines()
    assert len(after_pause) == len(after_stop)+1 and set(after_stop).issubset(after_pause)
    for filename in set(after_pause)-set(before):
        # Inspect emulator CSV events only; do not export coordinate values.
        text = adb('shell', 'run-as', PACKAGE, 'cat', 'files/trips/'+filename)
        assert text.startswith('event,utc,') and '"start"' in text and '"stop"' in text
    tap('Xuất CSV của hành trình gần nhất')
    time.sleep(1)
    focus = adb('shell', 'dumpsys', 'window', 'windows')
    assert 'com.google.android.documentsui' in focus or 'com.android.documentsui' in focus
    adb('shell', 'input', 'keyevent', '4')  # Cancel export; preserve existing documents.
    report = dict(evidence='Actual emulator UI and CSV I/O; not GNSS field validation',
                  explicit_start=started['logging_active'], explicit_stop=not stopped['logging_active'],
                  automatic_background_stop=not background_stopped['logging_active'],
                  existing_logs_preserved=True, new_trip_files=2, csv_start_stop_events=True,
                  saf_picker_opened_and_cancelled=True, phone_recording_started_by_test=False,
                  stopped_trip_emulator_fix_count=stopped['recorded_fix_count'])
    (ROOT/'output/emulator-controls.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__': main()
