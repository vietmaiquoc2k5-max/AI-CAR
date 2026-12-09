import argparse
import csv
import hashlib
import json
import sys
import time
from pathlib import Path

import cv2
import numpy as np


SCRIPT_DIR = Path(__file__).absolute().parent
sys.path.insert(0, str(SCRIPT_DIR / ".python-deps"))

from ai_edge_litert.interpreter import Interpreter  # noqa: E402


MODEL_RELATIVE = Path("app/src/main/assets/Depth-Anything-V2-Metric-VKITTI-Small-fp32.tflite")
DATA_RELATIVE = Path("data/micro-kitti/extracted-current/mini-kitti/kitti_48x48/test")
POINTER_RELATIVE = Path("data/micro-kitti/extracted/kitti_48x48/test/velodyneGT")
OUTPUT_RELATIVE = Path("output/pc-validation-20261209")
INPUT_SIDE = 518
MAX_DEPTH_M = 80.0
MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def preprocess(image_path: Path) -> np.ndarray:
    bgr = cv2.imread(str(image_path), cv2.IMREAD_COLOR)
    if bgr is None:
        raise RuntimeError(f"Cannot decode image: {image_path}")
    rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
    height, width = rgb.shape[:2]
    side = min(height, width)
    left = (width - side) // 2
    top = (height - side) // 2
    crop = rgb[top : top + side, left : left + side]
    resized = cv2.resize(crop, (INPUT_SIDE, INPUT_SIDE), interpolation=cv2.INTER_CUBIC)
    normalized = resized.astype(np.float32) / 255.0
    normalized = (normalized - MEAN) / STD
    return np.ascontiguousarray(normalized.transpose(2, 0, 1)[None, ...], dtype=np.float32)


def metrics_for(prediction: np.ndarray, target: np.ndarray) -> dict[str, float | int]:
    valid = np.isfinite(target) & (target > 0.0) & (target <= MAX_DEPTH_M)
    if not np.any(valid):
        return {"valid_pixels": 0}

    gt = target[valid].astype(np.float64, copy=False)
    pred_raw = prediction[valid].astype(np.float64, copy=False)
    pred = np.clip(pred_raw, 1e-3, MAX_DEPTH_M)
    abs_diff = np.abs(pred - gt)
    ratio = np.maximum(pred / gt, gt / pred)
    log_diff = np.log(pred) - np.log(gt)
    return {
        "valid_pixels": int(gt.size),
        "abs_rel": float(np.mean(abs_diff / gt)),
        "sq_rel": float(np.mean((abs_diff**2) / gt)),
        "mae_m": float(np.mean(abs_diff)),
        "rmse_m": float(np.sqrt(np.mean(abs_diff**2))),
        "rmse_log": float(np.sqrt(np.mean(log_diff**2))),
        "delta1": float(np.mean(ratio < 1.25)),
        "delta2": float(np.mean(ratio < 1.25**2)),
        "delta3": float(np.mean(ratio < 1.25**3)),
        "prediction_min_m": float(np.min(pred_raw)),
        "prediction_median_m": float(np.median(pred_raw)),
        "prediction_max_m": float(np.max(pred_raw)),
    }


def read_expected_sha(pointer_path: Path) -> str:
    lines = pointer_path.read_text(encoding="ascii").splitlines()
    for line in lines:
        if line.startswith("oid sha256:"):
            return line.removeprefix("oid sha256:")
    raise RuntimeError(f"Missing Git LFS SHA-256 pointer: {pointer_path}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Offline LiteRT depth evaluation on Micro-KITTI test split")
    parser.add_argument("--model", type=Path, default=SCRIPT_DIR / MODEL_RELATIVE)
    parser.add_argument("--data", type=Path, default=SCRIPT_DIR / DATA_RELATIVE)
    parser.add_argument("--pointer-data", type=Path, default=SCRIPT_DIR / POINTER_RELATIVE)
    parser.add_argument("--output", type=Path, default=SCRIPT_DIR / OUTPUT_RELATIVE)
    parser.add_argument("--threads", type=int, default=1)
    args = parser.parse_args()

    model_path = args.model.absolute()
    data_root = args.data.absolute()
    pointer_root = args.pointer_data.absolute()
    output_root = args.output.absolute()
    images = sorted((data_root / "imgL").glob("*.png"), key=lambda path: int(path.stem.removeprefix("pt")))
    if not images:
        raise RuntimeError(f"No test images found under {data_root / 'imgL'}")

    start_load = time.perf_counter()
    interpreter = Interpreter(model_path=str(model_path), num_threads=args.threads)
    interpreter.allocate_tensors()
    load_ms = (time.perf_counter() - start_load) * 1000.0
    inputs = interpreter.get_input_details()
    outputs = interpreter.get_output_details()
    signatures = interpreter.get_signature_list()
    if len(inputs) != 1 or len(outputs) != 1:
        raise RuntimeError(f"Expected one input and output, got {len(inputs)} and {len(outputs)}")
    input_detail, output_detail = inputs[0], outputs[0]
    if tuple(input_detail["shape"]) != (1, 3, INPUT_SIDE, INPUT_SIDE) or input_detail["dtype"] != np.float32:
        raise RuntimeError(f"Unexpected input contract: {input_detail}")
    if tuple(output_detail["shape"]) != (1, INPUT_SIDE, INPUT_SIDE) or output_detail["dtype"] != np.float32:
        raise RuntimeError(f"Unexpected output contract: {output_detail}")
    if signatures.get("main") != {"inputs": ["pixel_values"], "outputs": ["depth_metres"]}:
        raise RuntimeError(f"Unexpected TFLite signature: {signatures}")

    frame_rows: list[dict[str, float | int | str]] = []
    inference_ms: list[float] = []
    pipeline_ms: list[float] = []
    valid_predictions: list[np.ndarray] = []
    valid_targets: list[np.ndarray] = []
    warmups = 3
    for frame_index, image_path in enumerate(images):
        pointer_path = pointer_root / f"{image_path.stem}.npy"
        target_path = data_root / "velodyneGT" / f"{image_path.stem}.npy"
        if not target_path.is_file():
            raise RuntimeError(f"Missing ground truth: {target_path}")
        expected_sha = read_expected_sha(pointer_path)
        actual_sha = sha256_file(target_path)
        if actual_sha != expected_sha:
            raise RuntimeError(f"Ground-truth SHA-256 mismatch for {target_path.name}: {actual_sha} != {expected_sha}")
        target = np.asarray(np.load(target_path, allow_pickle=False), dtype=np.float32).squeeze()
        if target.ndim != 2:
            raise RuntimeError(f"Expected 2D ground truth, got {target.shape} for {target_path}")

        pipeline_start = time.perf_counter()
        input_tensor = preprocess(image_path)
        interpreter.set_tensor(input_detail["index"], input_tensor)
        if frame_index < warmups:
            interpreter.invoke()
        else:
            predict_start = time.perf_counter()
            interpreter.invoke()
            elapsed_ms = (time.perf_counter() - predict_start) * 1000.0
            inference_ms.append(elapsed_ms)
        prediction = np.asarray(interpreter.get_tensor(output_detail["index"])[0], dtype=np.float32)
        if prediction.shape != (INPUT_SIDE, INPUT_SIDE) or not np.isfinite(prediction).all():
            raise RuntimeError(f"Invalid prediction tensor for {image_path.name}: {prediction.shape}")
        prediction = cv2.resize(prediction, (target.shape[1], target.shape[0]), interpolation=cv2.INTER_LINEAR)
        elapsed_pipeline_ms = (time.perf_counter() - pipeline_start) * 1000.0
        record = metrics_for(prediction, target)
        if record["valid_pixels"] == 0:
            raise RuntimeError(f"No valid GT pixels for {target_path.name}")
        valid_mask = np.isfinite(target) & (target > 0.0) & (target <= MAX_DEPTH_M)
        valid_predictions.append(prediction[valid_mask].copy())
        valid_targets.append(target[valid_mask].copy())
        if frame_index >= warmups:
            pipeline_ms.append(elapsed_pipeline_ms)
            record_pipeline_ms: float | None = elapsed_pipeline_ms
        else:
            record_pipeline_ms = None
        frame_rows.append({"frame": image_path.stem, **record, "pipeline_ms": record_pipeline_ms})
        if (frame_index + 1) % 100 == 0:
            print(f"processed {frame_index + 1}/{len(images)} frames", flush=True)

    if len(frame_rows) != len(images):
        raise RuntimeError(f"Expected metrics for {len(images)} test frames, got {len(frame_rows)}")

    aggregate = metrics_for(np.concatenate(valid_predictions), np.concatenate(valid_targets))

    infer = np.asarray(inference_ms, dtype=np.float64)
    summary = {
        "model": str(model_path),
        "model_sha256": sha256_file(model_path),
        "tflite_signature": signatures,
        "raw_input_tensor": {"name": input_detail["name"], "shape": input_detail["shape"].tolist(), "dtype": str(input_detail["dtype"])},
        "raw_output_tensor": {"name": output_detail["name"], "shape": output_detail["shape"].tolist(), "dtype": str(output_detail["dtype"])},
        "preprocessing": "RGB center-square crop; OpenCV INTER_CUBIC resize to 518; /255; ImageNet mean/std; NCHW float32",
        "dataset": "Micro-KITTI test split",
        "dataset_revision": "af28d6d8411231254d0b7e238db53d90897b9c69",
        "dataset_card": "https://huggingface.co/datasets/idsia-robotics/micro-kitti",
        "dataset_archive": str((SCRIPT_DIR / "data/micro-kitti/kitti_48x48-current.tar.gz").absolute()),
        "dataset_archive_sha256": sha256_file(SCRIPT_DIR / "data/micro-kitti/kitti_48x48-current.tar.gz"),
        "dataset_license": "CC-BY-NC-SA-3.0",
        "dataset_split_size": len(images),
        "metric_frames": len(frame_rows),
        "measured_inference_frames": len(inference_ms),
        "warmup_frames": warmups,
        "ground_truth": "velodyneGT NPY; each measured file SHA-256 verified against the LFS OID recorded in the pinned dataset package",
        "ground_truth_shape": list(np.load(data_root / "velodyneGT" / f"{images[warmups].stem}.npy", allow_pickle=False).squeeze().shape),
        "valid_gt_range_m": [0.0, MAX_DEPTH_M],
        "metric_protocol": "Direct metric scale; no median scaling; predicted depths clipped to [0.001, 80] m for error metrics; prediction resized bilinearly to GT resolution",
        "metrics": aggregate,
        "pc_runtime": {
            "backend": "LiteRT Interpreter with XNNPACK CPU delegate",
            "threads": args.threads,
            "model_allocate_ms": load_ms,
            "inference_median_ms": float(np.median(infer)),
            "inference_p95_ms": float(np.percentile(infer, 95)),
            "inference_mean_ms": float(np.mean(infer)),
            "inference_fps_from_mean": float(1000.0 / np.mean(infer)),
            "preprocess_inference_and_resize_mean_ms": float(np.mean(pipeline_ms)),
            "preprocess_inference_and_resize_fps": float(1000.0 / np.mean(pipeline_ms)),
        },
        "safety": "Offline evaluation only. No distance values are enabled in the app and no traffic guidance is emitted.",
    }

    output_root.mkdir(parents=True, exist_ok=True)
    csv_path = output_root / "per-frame-metrics.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(frame_rows[0]))
        writer.writeheader()
        writer.writerows(frame_rows)
    report_path = output_root / "pc-evaluation.json"
    report_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2))
    print(f"saved_report={report_path}")
    print(f"saved_frame_metrics={csv_path}")


if __name__ == "__main__":
    main()
