"""Authorized S24 FE validation; pinned serial, ABI/API/model. Never changes radios or clears data."""
import argparse,os,subprocess,time,json,re,hashlib
from pathlib import Path
ROOT=Path(__file__).resolve().parent;PKG='com.aidrive.assist.internal'
p=argparse.ArgumentParser();p.add_argument('--source',choices=['default','fixtures','speech','video','camera','settings'],required=True);p.add_argument('--variant',choices=['fp32','fp16','onnx'],default='fp32');p.add_argument('--fps',type=int,choices=[1,2,3,5],default=1);p.add_argument('--seconds',type=int,default=20);p.add_argument('--run',required=True);p.add_argument('--install',action='store_true');p.add_argument('--vehicle-backend',choices=['auto','CPU'],default='auto');p.add_argument('--sign-backend',choices=['auto','cpu','gpu'],default='auto');p.add_argument('--voice',action='store_true');p.add_argument('--toggle',type=int,default=0);p.add_argument('--seek',type=int,default=0);p.add_argument('--confidence',type=float,default=0.55);p.add_argument('--hits',type=int,default=2);p.add_argument('--raw',action='store_true');p.add_argument('--threads',type=int,choices=[1,2,4],default=4);p.add_argument('--serial',required=True,help='Explicit authorized S24 FE ADB serial');p.add_argument('--mean',type=float,default=0.70);p.add_argument('--peak',type=float,default=0.0);args=p.parse_args()
assert re.fullmatch('[A-Za-z0-9-]+',args.run) and 1<=args.seconds<=1200
out=ROOT/'output'/args.run;out.mkdir(exist_ok=False)
os.environ['ANDROID_USER_HOME']='C:/AndroidTestHome';adb=Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'
def dev(*cmd,binary=False,timeout=30):
 r=subprocess.run([str(adb),'-s',args.serial,*map(str,cmd)],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout)
 if r.returncode:raise RuntimeError(f'ADB failed {cmd}: {r.stderr.decode(errors="replace")}')
 return r.stdout if binary else r.stdout.decode('utf-8','replace').strip()
assert dev('get-state')=='device'
assert dev('shell','getprop','ro.product.cpu.abi')=='arm64-v8a'
assert dev('shell','getprop','ro.build.version.sdk')=='37'
assert dev('shell','getprop','ro.product.model')=='SM-S721B'
if args.install:print(dev('install','-r',ROOT/'output/signs691-arm64.apk',timeout=120),flush=True)
for perm in ['CAMERA','ACCESS_COARSE_LOCATION','ACCESS_FINE_LOCATION']:dev('shell','pm','grant',PKG,'android.permission.'+perm)
activity='Signs69CheckActivity' if args.source=='fixtures' else 'Signs69SpeechCheckActivity' if args.source=='speech' else 'MainActivity'
cmd=['shell','am','start','-S','-W','-n',PKG+'/com.aidrive.assist.'+activity]
if args.vehicle_backend=='CPU':cmd+=['--es','debug_yolo_backend','CPU']
if args.source in ['video','camera']:
 cmd+=['--ez','debug_vietnam_signs','true','--ez','debug_signs_with_vehicles','true','--ei','debug_sign_fps',str(args.fps),'--es','debug_sign_variant',args.variant,'--es','debug_sign_backend',args.sign_backend,'--ez','debug_sign_voice',str(args.voice).lower(),'--ei','debug_sign_toggle_seconds',str(args.toggle),'--ei','debug_sign_seek_seconds',str(args.seek),'--ez','debug_sign_loop','true']
 cmd+=['--ef','debug_sign_mean',str(args.mean),'--ef','debug_sign_peak',str(args.peak),'--ei','debug_sign_threads',str(args.threads),'--ef','debug_sign_confidence',str(args.confidence),'--ei','debug_sign_hits',str(args.hits),'--ez','debug_sign_raw',str(args.raw).lower()]
 if args.source=='video':
  dev('shell','mkdir','-p',f'/sdcard/Android/data/{PKG}/files')
  print(dev('push','--sync',ROOT.parent.parent/'videotest/.mp4',f'/sdcard/Android/data/{PKG}/files/phase643.mp4',timeout=120),flush=True)
  cmd+=['--es','debug_signs_video','phase643.mp4']
 else:cmd+=['--ez','debug_signs_camera','true']
if args.source=='settings':cmd+=['--ez','debug_sign_settings','true']
print(dev(*cmd),flush=True)
pid=dev('shell','pidof',PKG).split()[0]
logfile=(out/'logcat.txt').open('wb')
stream=subprocess.Popen([str(adb),'-s',args.serial,'logcat','--pid='+pid,'-v','threadtime','-s','VietnamSigns:I','SignVoice:I','Signs69Check:I','Signs69Voice:I','YOLO:I','YOLO_TIMING:I','VideoAI_TIMING:D','AndroidRuntime:E','Perception:E','VideoAI:E','libc:F'],stdout=logfile,stderr=subprocess.STDOUT)
try:
 deadline=time.monotonic()+180;ready=False
 while time.monotonic()<deadline:
  time.sleep(1);log=(out/'logcat.txt').read_text(encoding='utf-8',errors='replace')
  if re.search('FATAL EXCEPTION|Fatal signal|Signs69(?:Check|Voice).*FAILED|VietnamSigns.*Frame failed|Perception.*failed',log):raise RuntimeError('Native error; inspect preserved log')
  marker='Signs69Voice.*COMPLETE' if args.source=='speech' else 'Signs69Check.*COMPLETE' if args.source=='fixtures' else 'YOLO.*MODEL_LOADED' if args.source in ['default','settings'] else 'VietnamSigns.*FRAME '
  if re.search(marker,log):ready=True;break
 if not ready:raise TimeoutError('Inference startup timeout; not a pass')
 start=time.monotonic();memory=[];battery=[];thermal=[]
 while time.monotonic()-start<args.seconds:
  memory.append(dev('shell','dumpsys','meminfo',PKG))
  battery.append(dev('shell','dumpsys','battery'))
  if not thermal:thermal.append(dev('shell','dumpsys','thermalservice'))
  time.sleep(min(5,max(0,args.seconds-(time.monotonic()-start))))
  log=(out/'logcat.txt').read_text(encoding='utf-8',errors='replace')
  if re.search('FATAL EXCEPTION|Fatal signal|VietnamSigns.*Frame failed|Perception.*failed',log):raise RuntimeError('Native runtime error')
 thermal.append(dev('shell','dumpsys','thermalservice'))
 (out/'memory.txt').write_text('\n'.join(memory),encoding='utf-8');(out/'battery-log.txt').write_text('\n'.join(battery),encoding='utf-8');(out/'thermal-log.txt').write_text('\n'.join(thermal),encoding='utf-8')
 (out/'screenshot.png').write_bytes(dev('exec-out','screencap','-p',binary=True))
 if args.source in ['fixtures','speech']:
  name='signs69-check.json' if args.source=='fixtures' else 'signs69-voice-check.json'
  raw=dev('exec-out','run-as',PKG,'cat','files/'+name,binary=True);json.loads(raw)
  (out/'raw-check.json').write_bytes(raw)
 log=(out/'logcat.txt').read_text(encoding='utf-8',errors='replace')
 if args.source in ['default','settings']:assert not re.search('VietnamSigns.*MODEL_LOADED|SignVoice.*START session=',log)
 (out/'run.json').write_text(json.dumps({**{k:v for k,v in vars(args).items() if k!='serial'},'apk_sha256':hashlib.sha256((ROOT/'output/signs691-arm64.apk').read_bytes()).hexdigest() if args.install else None,'pid':pid,'device':'authorized-S24-FE','abi':'arm64-v8a','api':37,'measured_window_seconds':time.monotonic()-start,'thermal_scope':'physical S24 FE; dumpsys sampled temperature and thermal status'},indent=2),encoding='utf-8')
 print('MEASURED',args.run,flush=True)
 with (ROOT/'PROGRESS.md').open('a',encoding='utf-8') as f:f.write(f'\n- S24 FE completed {args.run}: {args.source}/{args.variant}, target{args.fps}FPS, {args.seconds}s observed; actual logs, RAM, device battery/thermal and screenshot preserved.\n')
finally:
 stream.terminate()
 try:stream.wait(timeout=5)
 except subprocess.TimeoutExpired:stream.kill();stream.wait()
 logfile.close()
 try:dev('shell','am','force-stop',PKG)
 except Exception as error:
  (out/'cleanup-failure.json').write_text(json.dumps({'status':'failed_cleanup_not_pass','error':str(error)},indent=2),encoding='utf-8')
  raise
print('COMPLETE',args.run,flush=True)
