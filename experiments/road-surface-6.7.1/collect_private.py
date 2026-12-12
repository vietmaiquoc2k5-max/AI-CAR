"""Binary-safe collection from the debuggable emulator app, no shared-storage permissions."""
import argparse,subprocess
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('adb');p.add_argument('package');p.add_argument('output',type=Path);a=p.parse_args()
for name in ['mask-last.png','overlay-last.png']:
 data=subprocess.check_output([a.adb,'-s','emulator-5554','exec-out','run-as',a.package,'cat','files/'+name],timeout=30)
 if not data.startswith(b'\x89PNG\r\n\x1a\n'):raise ValueError('Invalid PNG response')
 target=a.output/name
 if target.exists():raise FileExistsError(target)
 target.write_bytes(data)
 print(name,len(data))
