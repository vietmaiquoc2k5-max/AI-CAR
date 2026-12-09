from __future__ import annotations

import csv
import json
import os
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent
VENDOR = ROOT / "vendor" / "YOLOX"
PYTHON = ROOT / ".venv" / "Scripts" / "python.exe"
OUTPUT = ROOT / "output" / "training" / "yolox_nano_vtsr_5_5"
OUTPUT.mkdir(parents=True, exist_ok=True)
LOG = OUTPUT / "train_log.txt"
TELEMETRY = OUTPUT / "gpu_telemetry.csv"
REPORT = OUTPUT / "run_metadata.json"

env = os.environ.copy()
env["PYTHONUTF8"] = "1"
env["PYTHONIOENCODING"] = "utf-8"
env.setdefault("OMP_NUM_THREADS", "4")
env["TORCH_EXTENSIONS_DIR"] = str(OUTPUT / "torch_extensions")
env.setdefault("MAX_JOBS", "2")
command = [
    str(PYTHON), "tools/train.py",
    "-f", str(ROOT / "exps" / "yolox_nano_vtsr.py"),
    "-d", "1", "-b", "6", "--fp16",
    "-expn", "yolox_nano_vtsr_5_5",
]
if "--resume" in sys.argv:
    command.append("--resume")
    if "--ckpt" in sys.argv:
        checkpoint = Path(sys.argv[sys.argv.index("--ckpt") + 1]).resolve()
        command.extend(["-c", str(checkpoint)])

report = {
    "started_utc": datetime.now(timezone.utc).isoformat(),
    "status": "RUNNING",
    "python": sys.version,
    "command": command,
    "cwd": str(VENDOR),
    "model_initialization": "random; no pretrained weights",
    "max_epochs": 100,
    "early_stopping": {"minimum_epoch": 20, "patience_eval_rounds": 10, "minimum_delta_mAP50_95": 0.001, "evaluation_interval_epochs": 5},
    "input_size": [640, 640],
    "batch_size": 6,
    "mixed_precision": True,
    "torch_extensions_dir": str(OUTPUT / "torch_extensions"),
    "checkpoint_resume_supported": True,
    "yolox_repository": "https://github.com/Megvii-BaseDetection/YOLOX",
    "yolox_commit": "6ddff4824372906469a7fae2dc3206c7aa4bbaee",
}

preflight = subprocess.run(
    [str(PYTHON), "-c", "import torch; assert torch.cuda.is_available(); print(torch.cuda.get_device_name(0)); print(torch.cuda.mem_get_info(0))"],
    capture_output=True, text=True, env=env,
)
report["cuda_preflight_stdout"] = preflight.stdout.strip()
report["cuda_preflight_stderr"] = preflight.stderr.strip()
if preflight.returncode:
    report.update({"status": "FAIL_PREFLIGHT", "exit_code": preflight.returncode})
    REPORT.write_text(json.dumps(report, indent=2), encoding="utf-8")
    raise SystemExit(preflight.returncode)

with LOG.open("w", encoding="utf-8") as log, TELEMETRY.open("w", newline="", encoding="utf-8") as telemetry:
    writer = csv.writer(telemetry)
    writer.writerow(["timestamp", "gpu_name", "memory_used_mib", "utilization_percent", "temperature_c"])
    process = subprocess.Popen(command, cwd=VENDOR, env=env, stdout=log, stderr=subprocess.STDOUT)
    report["pid"] = process.pid
    REPORT.write_text(json.dumps(report, indent=2), encoding="utf-8")
    while process.poll() is None:
        sample = subprocess.run(
            ["nvidia-smi", "--query-gpu=timestamp,name,memory.used,utilization.gpu,temperature.gpu", "--format=csv,noheader,nounits"],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        if sample.returncode == 0:
            values = next(csv.reader([sample.stdout.strip()]), [])
            if len(values) == 5:
                writer.writerow(values)
                telemetry.flush()
        time.sleep(5)
    exit_code = process.wait()

log_text = LOG.read_text(encoding="utf-8", errors="replace")
fatal_markers = ("Traceback (most recent call last):", "PermissionError:", "ModuleNotFoundError:")
fatal_lines = [line.strip() for line in log_text.splitlines() if any(marker in line for marker in fatal_markers)]
reported_success = exit_code == 0 and not fatal_lines
final_exit_code = exit_code if exit_code != 0 else (0 if reported_success else 1)

report.update({
    "finished_utc": datetime.now(timezone.utc).isoformat(),
    "exit_code": final_exit_code,
    "process_exit_code": exit_code,
    "status": "COMPLETED" if reported_success else "FAILED",
    "train_log": str(LOG),
    "gpu_telemetry": str(TELEMETRY),
})
if fatal_lines:
    report["failure_details"] = fatal_lines[-8:]
REPORT.write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report, indent=2))
raise SystemExit(final_exit_code)
