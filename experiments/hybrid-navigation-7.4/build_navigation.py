"""Build the existing GPS Pilot project and audit APK contents; no main-app task."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent.parent
PROJECT = REPO/'experiments/traffic-database-7.2/android'


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--abi',choices=['arm64-v8a','x86_64'],required=True)
    p.add_argument('--java',type=Path,required=True); p.add_argument('--sdk',type=Path,required=True)
    p.add_argument('--gradle-home',type=Path,required=True); p.add_argument('--ascii-root',type=Path,required=True)
    p.add_argument('--debug-keystore',type=Path,required=True,help='Existing Phase 7.2 debug keystore; never generate a replacement')
    p.add_argument('--instrumentation',action='store_true')
    a = p.parse_args(); alias = a.ascii_root
    assert (alias/'experiments/hybrid-navigation-7.4/build_navigation.py').read_bytes() == Path(__file__).read_bytes()
    assets = PROJECT/'app/src/main/assets'
    for name in ['NOTICE.txt','MapLibre-BSD-2-Clause.txt','OkHttp-Apache-2.0.txt']:
        assert (assets/'licenses'/name).exists(), 'Missing pinned license asset: '+name
    package = REPO/'experiments/hybrid-map-7.3/output/hcm-map.zip'
    assert package.exists(), 'Run prepare_map.py first'
    with zipfile.ZipFile(package) as z:
        manifest=json.loads(z.read('manifest.json'))
        assert len(z.namelist()) == len(set(z.namelist())), 'Duplicate ZIP entry'
        assert set(z.namelist()) == set(manifest['files']) | {'manifest.json'}
        for name,expected in manifest['files'].items():
            data=z.read(name)
            assert len(data)==expected['bytes'] and hashlib.sha256(data).hexdigest()==expected['sha256']
    shutil.copyfile(package,assets/'map-pilot.zip')
    env=os.environ.copy()
    env.update(ANDROID_HOME=str(a.sdk),ANDROID_USER_HOME=str(alias/'.android'),GRADLE_USER_HOME=str(a.gradle_home))
    tasks=['testDebugUnitTest','assembleDebug','lintDebug']
    if a.instrumentation: tasks.append('assembleDebugAndroidTest')
    cmd=[str(a.java),'-Duser.home='+str(Path.home()),'-classpath',str(alias/'gradle/wrapper/gradle-wrapper.jar'),
         'org.gradle.wrapper.GradleWrapperMain','-p',str(alias/'experiments/traffic-database-7.2/android'),*tasks,
         '-PpilotAbi='+a.abi,'-PpilotDebugKeystore='+str(a.debug_keystore),
         '-PpilotTestRunner=com.aidrive.gpspilot72.NavigationInstrumentation','--console=plain','--no-daemon','--max-workers=2']
    out=ROOT/'output'; out.mkdir(exist_ok=True)
    with (out/('build-'+a.abi+'.log')).open('w',encoding='utf-8') as log:
        subprocess.run(cmd,env=env,stdout=log,stderr=subprocess.STDOUT,check=True)
    target=out/f'ai-car-hybrid-7.4-{a.abi}-debug.apk'
    shutil.copyfile(PROJECT/'app/build/outputs/apk/debug/app-debug.apk',target)
    if a.instrumentation:
        shutil.copyfile(PROJECT/'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk',out/'navigation-tests.apk')
    traffic=json.loads((assets/'database.json').read_text('utf-8'))
    with zipfile.ZipFile(target) as z:
        assert all('assets/licenses/'+name in z.namelist() for name in ['NOTICE.txt','MapLibre-BSD-2-Clause.txt','OkHttp-Apache-2.0.txt'])
        assert hashlib.sha256(z.read('assets/traffic.sqlite')).hexdigest()==traffic['sha256']
        assert hashlib.sha256(z.read('assets/map-pilot.zip')).hexdigest()==hashlib.file_digest(package.open('rb'),'sha256').hexdigest()
        native={n:hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.startswith('lib/') and n.endswith('.so')}
        assert native and all(n.split('/')[1]==a.abi for n in native)
        assert any(n.endswith('/libmaplibre.so') for n in native)
        assert any(n.endswith('/libsqliteX.so') for n in native)
    aapt=a.sdk/'build-tools/36.0.0/aapt.exe'
    badging=subprocess.check_output([str(aapt),'dump','badging',str(alias/'experiments/hybrid-navigation-7.4/output'/target.name)],encoding='utf-8')
    assert "package: name='com.aidrive.gpspilot72' versionCode='3'" in badging
    permissions=sorted(line.split("'")[1] for line in badging.splitlines() if line.startswith('uses-permission:'))
    assert permissions==sorted(['android.permission.ACCESS_FINE_LOCATION','android.permission.ACCESS_COARSE_LOCATION','android.permission.INTERNET','android.permission.ACCESS_NETWORK_STATE','com.aidrive.gpspilot72.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'])
    tests=[ET.parse(f).getroot().attrib for f in (PROJECT/'app/build/test-results/testDebugUnitTest').glob('TEST-*.xml')]
    assert tests and all(int(t['failures'])==int(t['errors'])==0 for t in tests)
    report=dict(abi=a.abi,package='com.aidrive.gpspilot72',version='7.4-navigation',apk=target.name,bytes=target.stat().st_size,
                sha256=hashlib.file_digest(target.open('rb'),'sha256').hexdigest(),native_libraries=native,
                traffic_sha256=traffic['sha256'],map_sha256=hashlib.file_digest(package.open('rb'),'sha256').hexdigest(),
                map_scope=manifest['scope'],permissions=permissions,unit_tests=sum(int(t['tests']) for t in tests),failures=0)
    (out/('build-'+a.abi+'.json')).write_text(json.dumps(report,indent=2),encoding='utf-8'); print(json.dumps(report,indent=2))


if __name__=='__main__': main()
