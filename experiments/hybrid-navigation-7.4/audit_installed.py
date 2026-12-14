"""Compare the actual installed APK hash with the audited build; no serial in output."""
import argparse
import json
import os
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parent
p=argparse.ArgumentParser();p.add_argument('--adb',required=True);p.add_argument('--serial',required=True)
p.add_argument('--kind',choices=['phone','emulator'],required=True);a=p.parse_args()
env=os.environ.copy();env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
def adb(*args):
    return subprocess.check_output([a.adb,'-s',a.serial,*args],env=env,timeout=60).decode('utf-8',errors='replace').strip()
abi=adb('shell','getprop','ro.product.cpu.abi')
if a.kind=='emulator':assert a.serial=='emulator-5554' and abi=='x86_64'
else:assert adb('shell','getprop','ro.product.model')=='SM-S721B' and abi=='arm64-v8a'
path=adb('shell','pm','path','com.aidrive.gpspilot72').splitlines()[0].removeprefix('package:')
assert path.startswith('/data/app/') and path.endswith('/base.apk') and not any(c in path for c in " ;\n\r'\"$`" )
actual=adb('shell','sha256sum',path).split()[0]
expected=json.loads((ROOT/'output'/f'build-{abi}.json').read_text('utf-8'))['sha256']
assert actual==expected,'Installed APK differs from latest audited build'
report=dict(kind=a.kind,abi=abi,installed_apk_sha256=actual,matches_audited_build=True)
(ROOT/'output'/f'installed-{a.kind}.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print(json.dumps(report,indent=2))
