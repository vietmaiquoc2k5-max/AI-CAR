import subprocess,sys
from pathlib import Path
root=Path('experiments/signs-6.9.1')
for case in ['phone-final3-awake','phone-final5-awake','phone-final-auto5','delivered-phone-video']:
 subprocess.run([sys.executable,str(root/'run_harness.py'),'--mode','replay','--run','hysteresis-'+case,'--reference',str(root/'output'/(case+'-raw.json'))],check=True)
