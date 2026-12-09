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

OUT = ROOT / "output" / "training" / "batch-size-smoke.json"
results = []

if not torch.cuda.is_available():
    raise SystemExit("CUDA is unavailable")
torch.cuda.init()

for batch_size in (2, 4, 6):
    item = {"batch_size": batch_size, "status": "RUNNING"}
    started = time.perf_counter()
    device = torch.device("cuda:0")
    try:
        torch.cuda.empty_cache()
        torch.cuda.reset_peak_memory_stats(device)
        exp = Exp()
        exp.data_num_workers = 0
        model = exp.get_model().to(device).train()
        loader = exp.get_data_loader(batch_size=batch_size, is_distributed=False, no_aug=True, cache_img=None)
        images, targets, _, _ = next(iter(loader))
        images = images.to(device=device, dtype=torch.float32)
        targets = targets.to(device=device, dtype=torch.float32)
        optimizer = exp.get_optimizer(batch_size=batch_size)
        scaler = torch.amp.GradScaler("cuda")

        optimizer.zero_grad(set_to_none=True)
        with torch.autocast(device_type="cuda", dtype=torch.float16):
            losses = model(images, targets)
            loss = losses["total_loss"]
        scaler.scale(loss).backward()
        scaler.step(optimizer)
        scaler.update()
        torch.cuda.synchronize(device)
        item.update({
            "status": "PASS",
            "input_shape": list(images.shape),
            "peak_allocated_vram_bytes": torch.cuda.max_memory_allocated(device),
            "peak_reserved_vram_bytes": torch.cuda.max_memory_reserved(device),
            "free_vram_after_bytes": torch.cuda.mem_get_info(device)[0],
            "step_seconds": time.perf_counter() - started,
        })
    except Exception as error:
        item.update({
            "status": "FAIL",
            "error_type": type(error).__name__,
            "error": str(error),
            "traceback": traceback.format_exc(),
            "step_seconds": time.perf_counter() - started,
        })
    finally:
        results.append(item)
        OUT.write_text(json.dumps({"gpu": torch.cuda.get_device_name(0), "results": results}, indent=2), encoding="utf-8")
        for name in ("model", "loader", "optimizer", "scaler", "images", "targets", "exp"):
            if name in locals():
                del locals()[name]
        torch.cuda.empty_cache()

print(json.dumps({"gpu": torch.cuda.get_device_name(0), "results": results}, indent=2))
