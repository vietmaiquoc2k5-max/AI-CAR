"""Evaluate the shipped VR-TSD ONNX model on the seven labeled target images."""
from __future__ import annotations

import json
import statistics
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "experiments" / "pretrained" / "yolo11s-vietnam" / ".python-deps"))

from PIL import Image
from ultralytics import YOLO


MODEL_PATH = ROOT / "experiments" / "candidates" / "vr-tsd" / "best.onnx"
ASSETS = ROOT / "experiments" / "pretrained" / "yolo11s-vietnam" / "android-experiment" / "app" / "src" / "main" / "assets"
MANIFEST_PATH = ASSETS / "benchmark" / "manifest.json"
OUTPUT_DIR = ROOT / "experiments" / "signs-6.3" / "output" / "pc-validation-20261210"

# Map only model labels with an exact sign identity. Never map generic P-127.
VR_NAME_TO_DATASET_ID = {
    "102-cam-di-nguoc-chieu": 0,
    "127-toc-do-toi-da-40": 2,
    "127-toc-do-toi-da-50": 39,
    "127-toc-do-toi-da-60": 12,
    "127-toc-do-toi-da-80": 41,
}
TARGET_DATASET_IDS = {0, 2, 12, 39, 41, 64}
CONFIDENCE = 0.25
NMS_IOU = 0.45
MATCH_IOU = 0.50


def iou(a: list[float], b: list[float]) -> float:
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    intersection = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    union = area_a + area_b - intersection
    return intersection / union if union > 0 else 0.0


def match(predictions: list[dict], truth: list[dict]) -> tuple[int, int, int]:
    unmatched = set(range(len(truth)))
    tp = 0
    fp = 0
    for prediction in sorted(predictions, key=lambda item: item["confidence"], reverse=True):
        candidates = [
            (index, iou(prediction["box_xyxy"], truth[index]["box_xyxy"]))
            for index in unmatched
            if truth[index]["dataset_class_id"] == prediction["dataset_class_id"]
        ]
        best = max(candidates, key=lambda item: item[1], default=None)
        if best and best[1] >= MATCH_IOU:
            tp += 1
            unmatched.remove(best[0])
        else:
            fp += 1
    return tp, fp, len(unmatched)


def main() -> None:
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    model = YOLO(str(MODEL_PATH), task="detect")
    names = {int(class_id): str(name) for class_id, name in model.names.items()}
    mapped_ids = {class_id for class_id, name in names.items() if name in VR_NAME_TO_DATASET_ID}
    for required_name in VR_NAME_TO_DATASET_ID:
        if required_name not in names.values():
            raise RuntimeError(f"Expected exact VR-TSD class is missing: {required_name}")

    total_tp = total_fp = total_fn = 0
    latencies_ms: list[float] = []
    image_reports = []
    for item in manifest["test_images"]:
        image_path = ASSETS / "benchmark" / item["image"]
        with Image.open(image_path) as image:
            width, height = image.size
        truth = []
        for entry in item["ground_truth"]:
            if int(entry["dataset_class_id"]) not in TARGET_DATASET_IDS:
                continue
            cx, cy, box_width, box_height = entry["xywh_normalized"]
            truth.append({
                "dataset_class_id": int(entry["dataset_class_id"]),
                "box_xyxy": [
                    (cx - box_width / 2) * width,
                    (cy - box_height / 2) * height,
                    (cx + box_width / 2) * width,
                    (cy + box_height / 2) * height,
                ],
            })

        started = time.perf_counter()
        result = model.predict(
            str(image_path), imgsz=640, conf=CONFIDENCE, iou=NMS_IOU,
            device="cpu", verbose=False,
        )[0]
        elapsed_ms = (time.perf_counter() - started) * 1000
        latencies_ms.append(elapsed_ms)

        predictions = []
        for box in result.boxes:
            class_id = int(box.cls.item())
            class_name = names[class_id]
            if class_name not in VR_NAME_TO_DATASET_ID:
                continue
            predictions.append({
                "class_id": class_id,
                "class_name": class_name,
                "dataset_class_id": VR_NAME_TO_DATASET_ID[class_name],
                "confidence": float(box.conf.item()),
                "box_xyxy": [float(value) for value in box.xyxy[0].tolist()],
            })

        counts = match(predictions, truth)
        total_tp += counts[0]
        total_fp += counts[1]
        total_fn += counts[2]
        image_reports.append({
            "case": item["case"],
            "image": item["image"],
            "latency_ms_first_pass_no_warmup": elapsed_ms,
            "target_counts_iou50": {"tp": counts[0], "fp": counts[1], "fn": counts[2]},
            "target_detections": predictions,
        })

    precision = total_tp / (total_tp + total_fp) if total_tp + total_fp else 0.0
    recall = total_tp / (total_tp + total_fn) if total_tp + total_fn else 0.0
    report = {
        "experiment": "VR-TSD target-class evaluation on seven labeled images",
        "model": "experiments/candidates/vr-tsd/best.onnx",
        "model_bytes": MODEL_PATH.stat().st_size,
        "model_sha256": __import__("hashlib").sha256(MODEL_PATH.read_bytes()).hexdigest(),
        "runtime": "Ultralytics ONNX Runtime CPU",
        "classes": len(names),
        "exact_target_class_ids": {names[class_id]: VR_NAME_TO_DATASET_ID[names[class_id]] for class_id in sorted(mapped_ids)},
        "stop_class_supported": any("stop" in name.lower() or "122" in name.lower() for name in names.values()),
        "confidence_threshold": CONFIDENCE,
        "nms_iou_threshold": NMS_IOU,
        "match_iou_threshold": MATCH_IOU,
        "workload": "Seven held-out labeled test images; model initialization excluded; one measured prediction pass per image; no warm-up.",
        "target_counts_iou50": {"tp": total_tp, "fp": total_fp, "fn": total_fn},
        "target_precision": precision,
        "target_recall": recall,
        "first_pass_latency_ms": {
            "mean": statistics.fmean(latencies_ms),
            "median": statistics.median(latencies_ms),
            "min": min(latencies_ms),
            "max": max(latencies_ms),
        },
        "note": "Only exact named speed classes and P-102 are counted. No generic maximum-speed class is converted into 40/50/60/80; STOP is unsupported.",
        "per_image": image_reports,
    }
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    (OUTPUT_DIR / "vrtsd-seven-image-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(json.dumps({key: report[key] for key in (
        "experiment", "model_bytes", "classes", "exact_target_class_ids",
        "stop_class_supported", "target_counts_iou50", "target_precision",
        "target_recall", "first_pass_latency_ms",
    )}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
