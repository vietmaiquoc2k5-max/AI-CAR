"""Pinned-device debug validation. Preserves real reports/logs; never supplies detections."""
import argparse,hashlib,json,os,re,subprocess,time
from pathlib import Path

ROOT=Path(__file__).resolve().parent.parent
PKG='com.aidrive.assist.internal'
p=argparse.ArgumentParser()
p.add_argument('--device',default='emulator-5554',help='Explicit authorized ADB serial; physical device must be S24 FE')
p.add_argument('--mode',choices=['replay','native','speech'],required=True)
p.add_argument('--run',required=True)
p.add_argument('--install',action='store_true')
p.add_argument('--cache',action='store_true')
args=p.parse_args()
assert re.fullmatch('[a-zA-Z0-9-]+',args.run)
out=ROOT/'output'/args.run;out.mkdir(exist_ok=False)
os.environ['ANDROID_USER_HOME']='C:/AndroidTestHome'
adb=Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'
def dev(*cmd,binary=False,timeout=40):
    r=subprocess.run([str(adb),'-s',args.device,*map(str,cmd)],capture_output=True,timeout=timeout)
    if r.returncode:raise RuntimeError(r.stderr.decode('utf-8','replace'))
    return r.stdout if binary else r.stdout.decode('utf-8','replace').strip()
assert dev('get-state')=='device'
abi=dev('shell','getprop','ro.product.cpu.abi')
assert abi==('x86_64' if args.device=='emulator-5554' else 'arm64-v8a')
assert dev('shell','getprop','ro.build.version.sdk')=='37'
if args.device!='emulator-5554':assert dev('shell','getprop','ro.product.model')=='SM-S721B'
if args.install:
    apk=ROOT/'output'/('cache-prototype-x86_64.apk' if abi=='x86_64' else 'NO_ARM64_CACHE_PROTOTYPE.apk')
    print(dev('install','-r',apk,timeout=120),flush=True)
if args.mode=='replay':
    dev('push',ROOT/'output/reference-video.json',f'/sdcard/Android/data/{PKG}/files/reference-video.json')
activity='Signs69SpeechCheckActivity' if args.mode=='speech' else 'Signs691VideoCheckActivity'
cmd=['shell','am','start','-S','-W','-n',f'{PKG}/com.aidrive.assist.{activity}']
if args.mode=='replay':cmd+=['--es','reference','reference-video.json']
if args.cache:cmd+=['--ez','cache','true']
print(dev(*cmd),flush=True)
pid=dev('shell','pidof',PKG).split()[0]
log=(out/'logcat.txt').open('wb')
stream=subprocess.Popen([str(adb),'-s',args.device,'logcat','--pid='+pid,'-v','threadtime'],stdout=log,stderr=subprocess.STDOUT)
name='signs69-voice-check.json' if args.mode=='speech' else 'signs691-replay.json' if args.mode=='replay' else 'signs691-video.json'
try:
    deadline=time.monotonic()+600
    while time.monotonic()<deadline:
        time.sleep(2)
        text=(out/'logcat.txt').read_text(encoding='utf-8',errors='replace')
        if re.search(r'FATAL EXCEPTION|Fatal signal|Signs691Video.*FAILED|Signs69Voice.*FAILED',text):raise RuntimeError('Native harness failed; see logs')
        if 'COMPLETE '+name in text:break
    else:raise TimeoutError('Harness did not complete; not a pass')
    raw=dev('exec-out','run-as',PKG,'cat','files/'+name,binary=True)
    json.loads(raw);(out/'report.json').write_bytes(raw)
    (out/'screenshot.png').write_bytes(dev('exec-out','screencap','-p',binary=True))
    (out/'run.json').write_text(json.dumps({**{**vars(args),'device':args.device if args.device=='emulator-5554' else 'authorized-S24-FE'},'abi':abi,'pid':pid,'completed':True,'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest() if args.install else None},indent=2))
    print('COMPLETE',args.run,flush=True)
finally:
    stream.terminate();stream.wait(timeout=10);log.close()
    dev('shell','am','force-stop',PKG)
