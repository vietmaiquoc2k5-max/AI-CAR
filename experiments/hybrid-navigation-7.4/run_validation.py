"""Run real Android provider/engine tests on explicitly scoped devices, preserve raw logs privately."""
import argparse
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parent
PACKAGE='com.aidrive.gpspilot72'

def main():
    p=argparse.ArgumentParser(); p.add_argument('--adb',type=Path,required=True); p.add_argument('--serial',required=True)
    p.add_argument('--kind',choices=['emulator','phone'],required=True); p.add_argument('--count',type=int,default=3)
    p.add_argument('--apk',type=Path,required=True); p.add_argument('--tests',type=Path,required=True)
    p.add_argument('--allow-emulator-network-toggle',action='store_true'); a=p.parse_args()
    env=os.environ.copy(); env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
    private=ROOT/'output/private'/a.kind; private.mkdir(parents=True,exist_ok=True)
    def adb(*args,timeout=120):
        r=subprocess.run([str(a.adb),'-s',a.serial,*map(str,args)],env=env,capture_output=True,timeout=timeout,check=True)
        return r.stdout.decode('utf-8',errors='replace').strip()
    assert adb('get-state')=='device'
    abi=adb('shell','getprop','ro.product.cpu.abi'); model=adb('shell','getprop','ro.product.model')
    assert (a.kind=='emulator' and a.serial=='emulator-5554' and abi=='x86_64') or (a.kind=='phone' and model=='SM-S721B' and abi=='arm64-v8a')
    assert not a.allow_emulator_network_toggle or a.kind=='emulator'
    status=adb('shell','cat','/sdcard/Android/data/'+PACKAGE+'/files/technical_status.json')
    assert not json.loads(status).get('logging_active'), 'Never update a recording app'
    for apk in [a.apk,a.tests]: assert 'Success' in adb('install','-r',apk)
    args=['shell','am','instrument','-w','-e','allow_public_fixture_requests','true','-e','count',str(a.count)]
    if a.allow_emulator_network_toggle: args+=['-e','allow_emulator_network_toggle','true']
    args+=[PACKAGE+'.test/'+PACKAGE+'.NavigationInstrumentation']
    result=adb(*args,timeout=1800); (private/'instrumentation.txt').write_text(result,encoding='utf-8')
    assert re.search(r'INSTRUMENTATION_CODE:\s*-1\b',result) and 'INSTRUMENTATION_FAILED' not in result, 'Runner did not finish successfully; never reuse an old report'
    raw=adb('shell','cat','/sdcard/Android/data/'+PACKAGE+'/files/navigation74-tests.json')
    report=json.loads(raw)
    report['tested_apk_sha256']=hashlib.file_digest(a.apk.open('rb'),'sha256').hexdigest()
    (ROOT/'output'/('navigation-'+a.kind+'.json')).write_text(json.dumps(report,indent=2,ensure_ascii=False),encoding='utf-8')
    if report.get('private_route_screenshots_saved'):
        for orientation in ['portrait','landscape']:
            adb('pull','/sdcard/Android/data/'+PACKAGE+'/files/navigation74-'+orientation+'.png',private/('route-'+orientation+'.png'))
    print(json.dumps({k:v for k,v in report.items() if k not in ['online_routes','offline_feasibility_routes','public_geocoder_queries']},indent=2))
    assert report['status']=='PASS'

if __name__=='__main__': main()
