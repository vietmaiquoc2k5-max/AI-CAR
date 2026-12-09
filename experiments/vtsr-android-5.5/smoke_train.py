from __future__ import annotations

import json
import sys
import time
import traceback
from pathlib import Path

import torch

ROOT = Path(__file__).resolve().parent
VENDOR = ROOT / "vendor" / "YOLOX"
sys.path.insert(0, str(VENDOR))
sys.path.insert(0, str(ROOT))
from exps.yolox_nano_vtsr import Exp  # noqa: E402

OUT = ROOT / "output" / "training"
OUT.mkdir(parents=True, exist_ok=True)
report_path = OUT / "smoke-training.json"
started = time.perf_counter()
report = {
    "status": "RUNNING",
    "training_mode": "from_scratch; official YOLOX-Nano weights are not used",
    "python": sys.version,
    "torch": torch.__version__,
    "cuda_build": torch.version.cuda,
}

try:
    if not torch.cuda.is_available():
        raise RuntimeError("CUDA is unavailable in the isolated training environment")
    device = torch.device("cuda:0")
    report["gpu"] = torch.cuda.get_device_name(0)
    report["free_vram_before_bytes"] = torch.cuda.mem_get_info(device)[0]
    torch.cuda.reset_peak_memory_stats(device)

    exp = Exp()
    exp.data_num_workers = 0
    model = exp.get_model().to(device).train()
    loader = exp.get_data_loader(batch_size=2, is_distributed=False, no_aug=True, cache_img=None)
    images, targets, _, _ = next(iter(loader))
    images = images.to(device=device, dtype=torch.float32)
    targets = targets.to(device=device, dtype=torch.float32)
    optimizer = exp.get_optimizer(batch_size=2)
    scaler = torch.amp.GradScaler("cuda")

    optimizer.zero_grad(set_to_none=True)
    with torch.autocast(device_type="cuda", dtype=torch.float16):
        losses = model(images, targets)
        loss = losses["total_loss"]
    scaler.scale(loss).backward()
    scaler.step(optimizer)
    scaler.update()
    torch.cuda.synchronize(device)

    report.update({
        "status": "PASS",
        "batch_size": int(images.shape[0]),
        "input_shape": list(images.shape),
        "target_tensor_shape": list(targets.shape),
        "loss_components": {
            name: float(value.detach().float().cpu()) if torch.is_tensor(value) else float(value)
            for name, value in losses.items()
        },
        "amp": True,
        "optimizer_step": True,
        "peak_allocated_vram_bytes": torch.cuda.max_memory_allocated(device),
        "peak_reserved_vram_bytes": torch.cuda.max_memory_reserved(device),
        "free_vram_after_bytes": torch.cuda.mem_get_info(device)[0],
        "elapsed_seconds": time.perf_counter() - started,
    })
except Exception as error:
    report.update({
        "status": "FAIL",
        "error_type": type(error).__name__,
        "error": str(error),
        "traceback": traceback.format_exc(),
        "elapsed_seconds": time.perf_counter() - started,
    })
finally:
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

print(json.dumps(report, indent=2))
if report["status"] != "PASS":
    raise SystemExit(1)
