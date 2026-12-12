"""Bound each ADB operation; a frozen guest must fail validation, never hang the suite."""
import subprocess,sys
args=sys.argv[1:]
timeout=120 if any(x in args for x in ['install','push','pull']) else 30
try:
 p=subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout)
 sys.stdout.buffer.write(p.stdout);sys.stderr.buffer.write(p.stderr);sys.exit(p.returncode)
except subprocess.TimeoutExpired as e:
 if e.stdout:sys.stdout.buffer.write(e.stdout)
 sys.stderr.write(f'ADB operation timed out after {timeout}s: {args[1:]}\n')
 sys.exit(124)
