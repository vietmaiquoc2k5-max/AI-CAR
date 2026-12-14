"""Build the isolated app; verify bundled bytes/ABI/permissions. No main-app task."""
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


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--abi', choices=['arm64-v8a', 'x86_64'], default='arm64-v8a')
    p.add_argument('--java', type=Path, required=True)
    p.add_argument('--sdk', type=Path, required=True)
    p.add_argument('--gradle-home', type=Path, required=True)
    p.add_argument('--ascii-root', type=Path, help='Optional existing ASCII alias of repository for Windows JUnit')
    a = p.parse_args()
    out = ROOT / 'output'; out.mkdir(exist_ok=True)
    env = os.environ.copy(); env.update(ANDROID_HOME=str(a.sdk), GRADLE_USER_HOME=str(a.gradle_home))
    alias = a.ascii_root or REPO
    assert (alias / 'experiments/traffic-database-7.2/build_pilot.py').read_bytes() == Path(__file__).read_bytes()
    command = [str(a.java), '-Duser.home=' + str(Path.home()), '-classpath', str(alias / 'gradle/wrapper/gradle-wrapper.jar'),
               'org.gradle.wrapper.GradleWrapperMain', '-p', str(alias / 'experiments/traffic-database-7.2/android'),
               'testDebugUnitTest', 'assembleDebug', '-PpilotAbi=' + a.abi, '--console=plain']
    with (out / ('build-' + a.abi + '.log')).open('w', encoding='utf-8') as log:
        subprocess.run(command, env=env, stdout=log, stderr=subprocess.STDOUT, check=True)
    apk = out / f'ai-car-gps-pilot-7.2-{a.abi}-debug.apk'
    shutil.copyfile(ROOT / 'android/app/build/outputs/apk/debug/app-debug.apk', apk)
    expected = json.loads((ROOT / 'android/app/src/main/assets/database.json').read_text('utf-8'))
    with zipfile.ZipFile(apk) as z:
        assert hashlib.sha256(z.read('assets/traffic.sqlite')).hexdigest() == expected['sha256']
        assert [n for n in z.namelist() if n.endswith('.sqlite')] == ['assets/traffic.sqlite']
        libs = [n for n in z.namelist() if n.startswith('lib/') and n.endswith('.so')]
        assert libs == [f'lib/{a.abi}/libsqliteX.so'], libs
        native_sha = hashlib.sha256(z.read(libs[0])).hexdigest()
    aapt = a.sdk / 'build-tools/36.0.0' / ('aapt.exe' if os.name == 'nt' else 'aapt')
    ascii_apk = alias / 'experiments/traffic-database-7.2/output' / apk.name
    badging = subprocess.check_output([str(aapt), 'dump', 'badging', str(ascii_apk)], text=True, encoding='utf-8')
    assert "package: name='com.aidrive.gpspilot72'" in badging
    permissions = sorted(line.split("'")[1] for line in badging.splitlines() if line.startswith('uses-permission:'))
    assert permissions == ['android.permission.ACCESS_COARSE_LOCATION', 'android.permission.ACCESS_FINE_LOCATION'], permissions
    tests = [ET.parse(f).getroot().attrib for f in (ROOT / 'android/app/build/test-results/testDebugUnitTest').glob('TEST-*.xml')]
    assert tests and all(int(t['failures']) == int(t['errors']) == 0 for t in tests)
    report = dict(abi=a.abi, package='com.aidrive.gpspilot72', apk=apk.name, bytes=apk.stat().st_size,
                  sha256=hashlib.file_digest(apk.open('rb'), 'sha256').hexdigest(), native_library_sha256=native_sha,
                  region=expected['region'], database_sha256=expected['sha256'], database_bytes=expected['bytes'], permissions=permissions,
                  tests=sum(int(t['tests']) for t in tests), failures=0, errors=0)
    (out / ('build-' + a.abi + '.json')).write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__': main()
