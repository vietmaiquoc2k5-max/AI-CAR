"""Exercise real Activity finish with native work in flight, emulator only."""
import json,os,re,subprocess,time
from pathlib import Path

ROOT=Path(__file__).resolve().parent
OUT=ROOT/'output/final-back-lifecycle'
OUT.mkdir(exist_ok=False)
PKG='com.aidrive.assist.internal'
os.environ['ANDROID_USER_HOME']='C:/AndroidTestHome'
adb=Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'
def dev(*args,binary=False):
    p=subprocess.run([str(adb),'-s','emulator-5554',*map(str,args)],capture_output=True,timeout=40)
    if p.returncode:raise RuntimeError(p.stderr.decode('utf-8','replace'))
    return p.stdout if binary else p.stdout.decode('utf-8','replace')
assert dev('get-state').strip()=='device'
assert dev('shell','getprop','ro.product.cpu.abi').strip()=='x86_64'
assert dev('shell','getprop','ro.build.version.sdk').strip()=='37'
cmd=['shell','am','start','-S','-W','-f','0x10008000','-n',PKG+'/com.aidrive.assist.MainActivity',
     '--ez','debug_vietnam_signs','true','--ez','debug_signs_with_vehicles','true',
     '--es','debug_signs_video','phase643.mp4','--ei','debug_sign_fps','5','--ei','debug_sign_threads','2',
     '--es','debug_yolo_backend','CPU','--es','debug_sign_backend','cpu','--ez','debug_sign_voice','true']
print(dev(*cmd),flush=True)
pid=dev('shell','pidof',PKG).strip().split()[0]
file=(OUT/'logcat.txt').open('wb')
stream=subprocess.Popen([str(adb),'-s','emulator-5554','logcat','--pid='+pid,'-v','threadtime'],stdout=file,stderr=subprocess.STDOUT)
try:
    deadline=time.monotonic()+120
    while time.monotonic()<deadline:
        time.sleep(1)
        log=(OUT/'logcat.txt').read_text(encoding='utf-8',errors='replace')
        if re.search('FATAL EXCEPTION|Fatal signal|Frame failed',log):raise RuntimeError('Native error before BACK')
        if 'VietnamSigns: FRAME ' in log:break
    else:raise TimeoutError('No actual inference')
    # Unlike force-stop, BACK delivers onPause/onDestroy and drains owner cleanup.
    time.sleep(.3)
    dev('shell','input','keyevent','4');time.sleep(.5)
    dev('shell','input','keyevent','4');time.sleep(5)
    state=dev('shell','dumpsys','activity','activities')
    (OUT/'activity-state.txt').write_text(state,encoding='utf-8')
    log=(OUT/'logcat.txt').read_text(encoding='utf-8',errors='replace')
    assert not re.search('FATAL EXCEPTION|Fatal signal|Frame failed',log), 'Native error during cleanup'
    # onDestroy's camera/sign owner cleanup must have actually run, not merely hidden the window.
    destroyed='DestroyAccelerator' in log
    (OUT/'run.json').write_text(json.dumps({'device':'emulator-5554','pid':pid,'native_inference_before_back':True,'native_accelerator_destroy_logged':destroyed,'fatal_exception':False},indent=2))
    assert destroyed,'No native destruction evidence; inspect Activity state instead of claiming PASS'
    (OUT/'screenshot.png').write_bytes(dev('exec-out','screencap','-p',binary=True))
    print('COMPLETE native owner cleanup on BACK',flush=True)
finally:
    stream.terminate();stream.wait(timeout=10);file.close()
    dev('shell','am','force-stop',PKG)
