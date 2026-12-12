"""Disconnect emulator radios, run actual offline TTS/model checks, restore previous radio settings."""
import subprocess,os,json,sys,time,argparse
from pathlib import Path
parser=argparse.ArgumentParser();parser.add_argument('--prefix',default='final');parser.add_argument('--speech-only',action='store_true');parser.add_argument('--soak-seconds',type=int,default=0);opts=parser.parse_args()
assert 0<=opts.soak_seconds<=1200
assert opts.prefix.replace('-','').isalnum()
root=Path(__file__).resolve().parent;out=root/('output/offline-network-'+opts.prefix)
out.mkdir(exist_ok=False);os.environ['ANDROID_USER_HOME']='C:/AndroidTestHome';adb=Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'
def dev(*cmd):
 p=subprocess.run([str(adb),'-s','emulator-5554',*cmd],capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=30)
 if p.returncode:raise RuntimeError(p.stderr)
 return p.stdout.strip()
assert dev('shell','getprop','ro.product.cpu.abi')=='x86_64'
before={key:dev('shell','settings','get','global',key) for key in ['airplane_mode_on','wifi_on','mobile_data']}
(out/'before.json').write_text(json.dumps(before,indent=2),encoding='utf-8')
try:
 dev('shell','cmd','connectivity','airplane-mode','enable');dev('shell','svc','wifi','disable');dev('shell','svc','data','disable');time.sleep(3)
 network=dev('shell','dumpsys','connectivity');(out/'connectivity-log.txt').write_text(network,encoding='utf-8')
 after={key:dev('shell','settings','get','global',key) for key in before}
 (out/'during.json').write_text(json.dumps(after,indent=2),encoding='utf-8')
 if after['airplane_mode_on']!='1' or after['wifi_on']!='0' or after['mobile_data']!='0':raise RuntimeError('Radio-off state not confirmed; no offline claim')
 cases=[ ['--install','--source','speech','--run',opts.prefix+'-offline-speech','--seconds','1'],['--source','video','--variant','fp32','--fps','1','--voice','--toggle','3','--seek','7','--vehicle-backend','CPU','--sign-backend','cpu','--seconds','35','--run',opts.prefix+'-offline-video-toggle'] ]
 if opts.soak_seconds:
  cases += [ ['--source','camera','--variant','fp32','--fps','1','--voice','--vehicle-backend','CPU','--sign-backend','cpu','--seconds','35','--run',opts.prefix+'-offline-camera'], ['--source','video','--variant','fp32','--fps','1','--voice','--vehicle-backend','CPU','--sign-backend','cpu','--seconds',str(opts.soak_seconds),'--run',opts.prefix+'-offline-soak'] ]
 for args in (cases[:1] if opts.speech_only else cases):
  subprocess.run([sys.executable,str(root/'run_emulator.py'),*args],check=True)
 print('Offline cases completed with recorded airplane/WiFi/data off; inspect default-network and TTS evidence',flush=True)
finally:
 dev('shell','cmd','connectivity','airplane-mode','enable' if before['airplane_mode_on']=='1' else 'disable')
 dev('shell','svc','wifi','enable' if before['wifi_on'] in ['1','2'] else 'disable')
 dev('shell','svc','data','enable' if before['mobile_data']=='1' else 'disable')
 restored={key:dev('shell','settings','get','global',key) for key in before}
 (out/'restored.json').write_text(json.dumps(restored,indent=2),encoding='utf-8')
 print('Restored emulator radio preferences:',restored,flush=True)
