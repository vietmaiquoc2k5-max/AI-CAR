from __future__ import annotations

import hashlib
import json
import statistics
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch


ROOT = Path(__file__).absolute().parent
SOURCE = ROOT / "source" / "main" / "YOLOPv2-main"
WEIGHTS = ROOT / "yolopv2.pt"
OUTPUT = ROOT / "output" / "pc-validation-20261209"
SAMPLE = SOURCE / "data" / "example.jpg"


def preprocess(path: Path) -> tuple[np.ndarray, np.ndarray]:
    """Reproduce the official LoadImages preprocessing, retaining DA only."""
    frame = cv2.imread(str(path), cv2.IMREAD_COLOR)
    if frame is None:
        raise RuntimeError(f"Cannot read sample image: {path}")
    frame = cv2.resize(frame, (1280, 720), interpolation=cv2.INTER_LINEAR)
    height, width = frame.shape[:2]
    ratio = min(640 / height, 640 / width)
    resized_w, resized_h = int(round(width * ratio)), int(round(height * ratio))
    resized = cv2.resize(frame, (resized_w, resized_h), interpolation=cv2.INTER_LINEAR)
    pad_w = (640 - resized_w) % 32
    pad_h = (640 - resized_h) % 32
    left, right = int(round(pad_w / 2 - 0.1)), int(round(pad_w / 2 + 0.1))
    top, bottom = int(round(pad_h / 2 - 0.1)), int(round(pad_h / 2 + 0.1))
    padded = cv2.copyMakeBorder(
        resized, top, bottom, left, right, cv2.BORDER_CONSTANT, value=(114, 114, 114)
    )
    rgb_chw = np.ascontiguousarray(padded[:, :, ::-1].transpose(2, 0, 1))
    tensor = torch.from_numpy(rgb_chw).float().unsqueeze(0).div_(255.0)
    return tensor, frame


def driving_area_mask(seg: torch.Tensor) -> np.ndarray:
    # Official YOLOPv2 decoder: discard vertical padding and bilinear-upsample
    # the two drivable-area logits, then argmax over the two classes.
    cropped = seg[:, :, 12:372, :]
    upsampled = torch.nn.functional.interpolate(cropped, scale_factor=2, mode="bilinear")
    return upsampled.argmax(1).int().squeeze().cpu().numpy()


def percentile(values: list[float], p: float) -> float:
    return float(np.percentile(np.asarray(values, dtype=np.float64), p))


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    torch.set_num_threads(4)
    torch.set_grad_enabled(False)
    start_load = time.perf_counter()
    model = torch.jit.load(str(WEIGHTS), map_location="cpu").eval()
    load_ms = (time.perf_counter() - start_load) * 1000.0

    sample_input, source_frame = preprocess(SAMPLE)
    with torch.inference_mode():
        first = model(sample_input)
        if not isinstance(first, (tuple, list)) or len(first) < 2:
            raise RuntimeError(f"Unexpected official output container: {type(first)}")
        seg = first[1]
        if not isinstance(seg, torch.Tensor) or seg.ndim != 4:
            raise RuntimeError(f"Unexpected DA tensor type/shape: {type(seg)} / {getattr(seg, 'shape', None)}")
        if seg.shape[1] != 2:
            raise RuntimeError(f"Expected binary DA logits (2 channels); got {list(seg.shape)}")
        if not torch.isfinite(seg).all():
            raise RuntimeError("DA logits contain non-finite values")
        mask = driving_area_mask(seg)

        # Warm-up and benchmark real model inference on the official sample.
        for _ in range(2):
            model(sample_input)
        timings_ms: list[float] = []
        for _ in range(10):
            t0 = time.perf_counter()
            result = model(sample_input)
            timings_ms.append((time.perf_counter() - t0) * 1000.0)
            if not torch.isfinite(result[1]).all():
                raise RuntimeError("DA logits became non-finite during benchmark")

    mask = np.asarray(mask, dtype=np.uint8)
    if mask.shape != (720, 1280):
        raise RuntimeError(f"Expected decoded drivable mask 720x1280, got {mask.shape}")
    if not np.isin(mask, [0, 1]).all():
        raise RuntimeError("Decoded mask contains class values outside {0,1}")

    overlay = source_frame.copy()
    color = np.zeros_like(overlay)
    color[mask == 1] = (0, 180, 0)
    overlay = cv2.addWeighted(overlay, 0.68, color, 0.32, 0)
    cv2.imwrite(str(OUTPUT / "drivable-area-overlay.jpg"), overlay)
    cv2.imwrite(str(OUTPUT / "drivable-area-mask.png"), mask * 255)

    model_hash = hashlib.sha256(WEIGHTS.read_bytes()).hexdigest()
    report = {
        "model": "official CAIC-AD YOLOPv2 V0.0.1 TorchScript checkpoint",
        "weights": str(WEIGHTS.relative_to(ROOT)),
        "weights_bytes": WEIGHTS.stat().st_size,
        "sha256": model_hash,
        "device": "CPU, 4 PyTorch threads",
        "sample": str(SAMPLE.relative_to(SOURCE)),
        "preprocess": "official LoadImages: BGR image stretch to 1280x720, letterbox stride 32 to 640x384, BGR->RGB, CHW float32 / 255",
        "input_shape": list(sample_input.shape),
        "input_dtype": str(sample_input.dtype),
        "used_output": "output[1] drivable-area segmentation logits only; detection and lane outputs ignored",
        "segmentation_shape": list(seg.shape),
        "segmentation_dtype": str(seg.dtype),
        "segmentation_classes": 2,
        "decoder": "official crop rows 12:372, bilinear x2, argmax over binary drivable-area logits",
        "decoded_mask_shape": list(mask.shape),
        "mask_drivable_fraction": float((mask == 1).mean()),
        "model_load_ms": load_ms,
        "warmup_runs": 2,
        "measured_runs": len(timings_ms),
        "inference_ms_samples": timings_ms,
        "inference_ms_median": percentile(timings_ms, 50),
        "inference_ms_p95": percentile(timings_ms, 95),
        "inference_ms_mean": statistics.fmean(timings_ms),
        "fps_from_mean": 1000.0 / statistics.fmean(timings_ms),
        "all_logits_finite": True,
        "note": "PC contract smoke test and latency baseline only; not an accuracy benchmark because this sample lacks a paired ground-truth drivable-area mask.",
    }
    (OUTPUT / "pc-validation.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
