from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

import cv2
import numpy as np
import onnx
import onnxruntime as ort
import torch

ROOT = Path(__file__).resolve().parent
VENDOR = ROOT / "vendor" / "YOLOX"
sys.path.insert(0, str(VENDOR))
sys.path.insert(0, str(ROOT))
from exps.yolox_nano_vtsr import Exp  # noqa: E402


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def preprocess(frame: np.ndarray) -> tuple[np.ndarray, float]:
    height, width = frame.shape[:2]
    scale = min(640 / height, 640 / width)
    resized_width = max(1, int(width * scale))
    resized_height = max(1, int(height * scale))
    resized = cv2.resize(frame, (resized_width, resized_height), interpolation=cv2.INTER_LINEAR)
    padded = np.full((640, 640, 3), 114, dtype=np.uint8)
    padded[:resized_height, :resized_width] = resized
    tensor = np.ascontiguousarray(padded.transpose(2, 0, 1)[None], dtype=np.float32)
    return tensor, float(scale)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--onnx", type=Path, required=True)
    parser.add_argument("--video", type=Path, required=True)
    parser.add_argument("--timestamp-ms", type=int, default=1000)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--phase-label", default="checkpoint-smoke")
    args = parser.parse_args()

    onnx_model = onnx.load(str(args.onnx))
    onnx.checker.check_model(onnx_model)
    session = ort.InferenceSession(str(args.onnx), providers=["CPUExecutionProvider"])
    input_meta = session.get_inputs()[0]
    output_meta = session.get_outputs()[0]
    expected_input = [1, 3, 640, 640]
    expected_output = [1, 8_400, 11]
    if input_meta.shape != expected_input or output_meta.shape != expected_output:
        raise RuntimeError(f"Unexpected ONNX contract: {input_meta.name} {input_meta.shape} -> {output_meta.name} {output_meta.shape}")

    capture = cv2.VideoCapture(str(args.video))
    if not capture.isOpened():
        raise RuntimeError(f"Could not open test video: {args.video}")
    capture.set(cv2.CAP_PROP_POS_MSEC, args.timestamp_ms)
    ok, frame = capture.read()
    capture.release()
    if not ok:
        raise RuntimeError(f"Could not decode video frame at {args.timestamp_ms} ms")

    input_tensor, scale = preprocess(frame)
    onnx_output = session.run([output_meta.name], {input_meta.name: input_tensor})[0]
    if not np.isfinite(onnx_output).all():
        raise RuntimeError("ONNX output contains non-finite values")

    exp = Exp()
    model = exp.get_model().cpu().eval()
    checkpoint = torch.load(args.checkpoint, map_location="cpu", weights_only=False)
    model.load_state_dict(checkpoint["model"])
    model.head.decode_in_inference = True
    with torch.inference_mode():
        framework_output = model(torch.from_numpy(input_tensor)).cpu().numpy()
    if framework_output.shape != onnx_output.shape:
        raise RuntimeError(f"Framework/ONNX shape mismatch: {framework_output.shape} vs {onnx_output.shape}")

    absolute_error = np.abs(framework_output - onnx_output)
    report = {
        "phase_label": args.phase_label,
        "checkpoint_start_epoch": int(checkpoint.get("start_epoch", -1)),
        "video_frame": str(args.video),
        "timestamp_ms": args.timestamp_ms,
        "frame_shape_bgr": list(frame.shape),
        "preprocessing": "BGR NCHW; 640x640; keep 0..255; top-left letterbox pad=114",
        "letterbox_scale": scale,
        "onnx_input": {"name": input_meta.name, "shape": input_meta.shape, "type": input_meta.type},
        "onnx_output": {"name": output_meta.name, "shape": output_meta.shape, "type": output_meta.type},
        "onnx_sha256": sha256(args.onnx),
        "onnx_size_bytes": args.onnx.stat().st_size,
        "framework_onnx_max_abs_error": float(absolute_error.max()),
        "framework_onnx_mean_abs_error": float(absolute_error.mean()),
        "output_all_finite": bool(np.isfinite(onnx_output).all()),
        "checkpoint_and_export_are_smoke_only": args.phase_label != "final",
        "note": "This tensor-contract check does not measure sign accuracy or validate driving use.",
    }
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
