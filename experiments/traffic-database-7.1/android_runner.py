"""Install only the isolated experiment, verify checksum and capture real emulator results."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import time
from compact import ROOT,sha256
from lookup import match

PACKAGE='com.aidrive.traffic71'
DEVICE='emulator-5554'


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--adb',default=shutil.which('adb') or str(Path(os.environ.get('ANDROID_HOME',str(Path(os.environ.get('LOCALAPPDATA',''))/'Android/Sdk')))/'platform-tools/adb.exe'))
    args=parser.parse_args();env=os.environ.copy();env.setdefault('ANDROID_USER_HOME','C:/AndroidTestHome')
    def adb(*parts,check=True):
        r=subprocess.run([args.adb,'-s',DEVICE,*parts],capture_output=True,env=env)
        if check and r.returncode:raise RuntimeError(r.stderr.decode('utf-8',errors='replace'))
        return r.stdout
    if adb('get-state').decode().strip()!='device':raise RuntimeError('Default emulator unavailable; no physical fallback')
    abi=adb('shell','getprop','ro.product.cpu.abi').decode().strip();api=adb('shell','getprop','ro.build.version.sdk').decode().strip()
    if abi!='x86_64' or api!='37':raise RuntimeError('Unexpected emulator ABI/API: '+abi+'/'+api)
    if adb('shell','getprop','sys.boot_completed').decode().strip()!='1':raise RuntimeError('Emulator not fully booted')
    apk=ROOT/'android-harness/app/build/outputs/apk/debug/app-debug.apk'
    installed=adb('install','-r',str(apk)).decode()
    if 'Success' not in installed:raise RuntimeError(installed)
    adb('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
    folder='/sdcard/Android/data/'+PACKAGE+'/files'
    adb('push',str(ROOT/'output/pilot.sqlite'),folder+'/traffic.sqlite')
    actual=adb('shell','toybox','sha256sum',folder+'/traffic.sqlite').decode().split()[0]
    expected=sha256(ROOT/'output/pilot.sqlite')
    if actual!=expected:raise RuntimeError('ADB database checksum mismatch')
    adb('shell','am','force-stop',PACKAGE)
    adb('shell','rm','-f',folder+'/report.json')
    adb('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
    deadline=time.monotonic()+180;report=None
    while time.monotonic()<deadline:
        raw=adb('shell','cat',folder+'/report.json',check=False)
        try:report=json.loads(raw);break
        except (ValueError,UnicodeDecodeError):time.sleep(2)
    if report is None:raise RuntimeError('Harness timed out; no completed report')
    (ROOT/'output/android-report.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    logs=adb('logcat','-d','-v','threadtime').decode('utf-8',errors='replace')
    (ROOT/'output/logcat.txt').write_text(logs,encoding='utf-8')
    (ROOT/'output/emulator.png').write_bytes(adb('exec-out','screencap','-p'))
    activity=adb('shell','dumpsys','activity','activities').decode('utf-8',errors='replace')
    resumed=[l.strip() for l in activity.splitlines() if 'topResumedActivity' in l]
    if report.get('status')!='completed':raise RuntimeError('Harness reported error: '+str(report))
    db=sqlite3.connect((ROOT/'output/pilot.sqlite').as_uri()+'?mode=ro',uri=True)
    points=json.loads((ROOT/'android-harness/app/src/main/assets/points.json').read_text(encoding='utf-8'))
    if len(points)!=len(report['cases']):raise RuntimeError('APK replay asset differs from final point set')
    equal_sets=equal_top=equal_unambiguous=unambiguous=0
    for p,got in zip(points,report['cases']):
        expected_result=match(db,p['lon'],p['lat'],p['course']);ids=[c['road_id'] for c in expected_result['candidates']]
        if p['road_id']!=got['road_id']:raise RuntimeError('APK point order mismatch')
        equal_sets+=set(ids)==set(got['candidate_ids'])
        equal_top+=(ids[0] if ids else -1)==got['top1']
        if not expected_result['ambiguous']:
            unambiguous+=1;equal_unambiguous+=(ids[0] if ids else -1)==got['top1']
    result={'device':DEVICE,'abi':abi,'api':api,'package':PACKAGE,'database_sha256':actual,'status':report['status'],'rtree_loaded':report['rtree_loaded'],'cases':len(points),'candidate_set_equal_to_python':equal_sets,'top1_equal_to_python':equal_top,'unambiguous_cases':unambiguous,'unambiguous_top1_equal':equal_unambiguous,'target_anr_lines':[l for l in logs.splitlines() if 'ANR in '+PACKAGE in l],'foreground':resumed,'field_gps_validation':False,'alerts_enabled':False,'apk_sha256':sha256(apk)}
    pid=adb('shell','pidof',PACKAGE).decode().strip()
    own=adb('logcat','-d','--pid='+pid).decode('utf-8',errors='replace') if pid else ''
    result['fatal_exception_lines']=[l for l in own.splitlines() if 'FATAL EXCEPTION' in l]
    (ROOT/'output/android-validation.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
    assert equal_sets==len(points) and equal_unambiguous==unambiguous
    assert not result['target_anr_lines'] and not result['fatal_exception_lines']
    print(json.dumps(result,indent=2))


if __name__=='__main__':main()
