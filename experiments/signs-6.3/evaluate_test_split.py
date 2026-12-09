from __future__ import annotations

import hashlib
import json
import statistics
import tempfile
import time
import zipfile
from collections import defaultdict
from pathlib import Path

import onnxruntime as ort
import yaml
from ultralytics import YOLO


ROOT = Path(__file__).resolve().parents[2]
EXPERIMENT = ROOT / "experiments" / "pretrained" / "yolo11s-vietnam"
ARCHIVE = ROOT / "experiments" / "vtsr-android-5.5" / "traffic-sign-detection-vietnam.zip"
COCO_TEST = ROOT / "experiments" / "vtsr-android-5.5" / "dataset" / "yolox6-full" / "annotations" / "instances_test2017.json"
OUTPUT = ROOT / "experiments" / "signs-6.3" / "output" / "pc-validation-20261210"
MODEL = EXPERIMENT / "best.onnx"
DATA = EXPERIMENT / "data.yaml"
SOURCE_CLASS_BY_MODEL_ID = {
    0: "no_entry",
    2: "speed_40",
    39: "speed_50",
    12: "speed_60",
    41: "speed_80",
    64: "stop",
}
CONFIDENCE = 0.25
IOU_THRESHOLD = 0.50


def box_iou(a: list[float], b: list[float]) -> float:
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    intersection = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    union = area_a + area_b - intersection
    return intersection / union if union > 0 else 0.0


def percentiles(values: list[float]) -> dict[str, float]:
    ordered = sorted(values)
    if not ordered:
        return {"mean_ms": 0.0, "median_ms": 0.0, "p95_ms": 0.0}
    return {
        "mean_ms": statistics.fmean(ordered),
        "median_ms": statistics.median(ordered),
        "p95_ms": ordered[min(len(ordered) - 1, int(0.95 * (len(ordered) - 1)))],
    }


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    coco = json.loads(COCO_TEST.read_text(encoding="utf-8"))
    categories = {int(item["id"]): str(item["name"]) for item in coco["categories"]}
    image_records = sorted(coco["images"], key=lambda item: item["file_name"])
    ground_truth: dict[str, list[dict]] = defaultdict(list)
    for annotation in coco["annotations"]:
        name = categories[int(annotation["category_id"])]
        x, y, width, height = map(float, annotation["bbox"])
        ground_truth[str(annotation["image_id"])].append(
            {"class_name": name, "box": [x, y, x + width, y + height]}
        )
    image_id_by_name = {str(item["file_name"]): str(item["id"]) for item in image_records}

    class_config = yaml.safe_load(DATA.read_text(encoding="utf-8"))
    class_names = {int(index): str(name) for index, name in class_config["names"].items()}
    model_target_names = {
        class_id: SOURCE_CLASS_BY_MODEL_ID[class_id]
        for class_id in SOURCE_CLASS_BY_MODEL_ID
    }
    if len(class_names) != 82:
        raise RuntimeError(f"Expected 82 model classes, found {len(class_names)}")
    if not MODEL.is_file() or not ARCHIVE.is_file() or not COCO_TEST.is_file():
        raise FileNotFoundError("Model, labeled test archive, or COCO test annotations are missing")

    with tempfile.TemporaryDirectory(prefix="aidrive-sign-63-") as temporary:
        image_dir = Path(temporary) / "images"
        image_dir.mkdir()
        image_paths: list[Path] = []
        with zipfile.ZipFile(ARCHIVE) as archive:
            for record in image_records:
                name = Path(str(record["file_name"])).name
                member = f"dataset/test/images/{name}"
                destination = image_dir / name
                destination.write_bytes(archive.read(member))
                image_paths.append(destination)

        model = YOLO(str(MODEL), task="detect", verbose=False)
        if {int(index): str(name) for index, name in model.names.items()} != class_names:
            raise RuntimeError("ONNX class map does not match the checked-in data.yaml")
        all_counts = {"tp": 0, "fp": 0, "fn": 0}
        class_counts = {
            name: {"tp": 0, "fp": 0, "fn": 0}
            for name in model_target_names.values()
        }
        pipeline_ms: list[float] = []
        per_image: list[dict] = []
        started = time.perf_counter()
        for image_path in image_paths:
            result = model.predict(
                source=str(image_path),
                imgsz=640,
                batch=1,
                conf=CONFIDENCE,
                iou=0.45,
                device="cpu",
                verbose=False,
            )[0]
            image_name = image_path.name
            image_id = image_id_by_name[image_name]
            truths = ground_truth.get(image_id, [])
            predictions = []
            for box in result.boxes:
                model_class = int(box.cls.item())
                if model_class not in model_target_names:
                    continue
                predictions.append({
                    "class_name": model_target_names[model_class],
                    "confidence": float(box.conf.item()),
                    "box": [float(value) for value in box.xyxy[0].tolist()],
                })
            unmatched = set(range(len(truths)))
            matched_prediction: set[int] = set()
            for prediction_index, prediction in sorted(
                enumerate(predictions), key=lambda item: item[1]["confidence"], reverse=True
            ):
                candidates = [
                    (box_iou(prediction["box"], truths[index]["box"]), index)
                    for index in unmatched
                    if truths[index]["class_name"] == prediction["class_name"]
                ]
                if candidates:
                    best_iou, truth_index = max(candidates)
                    if best_iou >= IOU_THRESHOLD:
                        unmatched.remove(truth_index)
                        matched_prediction.add(prediction_index)

            image_counts = {
                "tp": len(matched_prediction),
                "fp": len(predictions) - len(matched_prediction),
                "fn": len(unmatched),
            }
            for key in all_counts:
                all_counts[key] += image_counts[key]
            for name in class_counts:
                predicted_indices = [i for i, item in enumerate(predictions) if item["class_name"] == name]
                true_indices = [i for i, item in enumerate(truths) if item["class_name"] == name]
                matched_for_class = sum(
                    1 for i in matched_prediction if predictions[i]["class_name"] == name
                )
                class_counts[name]["tp"] += matched_for_class
                class_counts[name]["fp"] += len(predicted_indices) - matched_for_class
                class_counts[name]["fn"] += len(true_indices) - matched_for_class

            speed = result.speed or {}
            pipeline_ms.append(sum(float(speed.get(key, 0.0)) for key in ("preprocess", "inference", "postprocess")))
            per_image.append({
                "image": image_name,
                "target_ground_truth_count": len(truths),
                "target_predictions": predictions,
                "counts_iou50": image_counts,
                "pipeline_ms": pipeline_ms[-1],
            })
            if len(per_image) % 100 == 0:
                print(f"Evaluated {len(per_image)}/{len(image_records)} held-out images", flush=True)
        wall_ms = (time.perf_counter() - started) * 1000

    totals = {
        "images": len(image_records),
        "images_with_target_signs": sum(bool(ground_truth.get(str(item["id"]))) for item in image_records),
        "images_without_target_signs": sum(not bool(ground_truth.get(str(item["id"]))) for item in image_records),
        "target_ground_truth_boxes": sum(len(items) for items in ground_truth.values()),
        **all_counts,
        "precision": all_counts["tp"] / max(1, all_counts["tp"] + all_counts["fp"]),
        "recall": all_counts["tp"] / max(1, all_counts["tp"] + all_counts["fn"]),
    }
    report = {
        "model": str(MODEL.relative_to(ROOT)),
        "model_bytes": MODEL.stat().st_size,
        "model_sha256": hashlib.sha256(MODEL.read_bytes()).hexdigest(),
        "onnxruntime": ort.__version__,
        "execution_provider": "CPUExecutionProvider (Ultralytics ONNX path)",
        "dataset": "star092304/Traffic-sign-detection-VietNam official test split",
        "dataset_license": "CC BY 4.0",
        "dataset_test_images": len(image_records),
        "source_archive_sha256": "d8c8a777c691c15c15d72b1b2c9b0b2abd55090d1505dd3974f5fbab9ca2bbca",
        "target_model_class_ids": {str(key): value for key, value in model_target_names.items()},
        "confidence_threshold": CONFIDENCE,
        "match_iou_threshold": IOU_THRESHOLD,
        "timing_scope": "Ultralytics CPU preprocessing + ONNX inference + postprocessing; batch 1",
        "wall_ms": wall_ms,
        "pipeline_latency": percentiles(pipeline_ms),
        "totals": totals,
        "per_class": class_counts,
        "per_image": per_image,
        "warning": "This is an image test split only; no labeled video was present in the archive or repository.",
    }
    (OUTPUT / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    lines = [
        "# YOLO11s Vietnam: full labeled test split", "",
        f"- Dataset: {totals['images']} official test images; {totals['target_ground_truth_boxes']} target boxes.",
        f"- Target counts at conf {CONFIDENCE:.2f}, IoU {IOU_THRESHOLD:.2f}: TP {all_counts['tp']}, FP {all_counts['fp']}, FN {all_counts['fn']}.",
        f"- Target precision: {totals['precision']:.4f}; recall: {totals['recall']:.4f}.",
        f"- Full pipeline latency on this PC: median {report['pipeline_latency']['median_ms']:.1f} ms, p95 {report['pipeline_latency']['p95_ms']:.1f} ms.",
        f"- Batch-1 wall time: {wall_ms / 1000:.1f} seconds. This is not emulator or phone performance.",
        "", "| Class | TP | FP | FN | Precision | Recall |", "|---|---:|---:|---:|---:|---:|",
    ]
    for name, counts in class_counts.items():
        precision = counts["tp"] / max(1, counts["tp"] + counts["fp"])
        recall = counts["tp"] / max(1, counts["tp"] + counts["fn"])
        lines.append(f"| {name} | {counts['tp']} | {counts['fp']} | {counts['fn']} | {precision:.4f} | {recall:.4f} |")
    lines.extend(["", "The test split contains still images and annotations, not an annotated video sequence."])
    (OUTPUT / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps({key: report[key] for key in ("pipeline_latency", "totals", "per_class", "wall_ms")}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
