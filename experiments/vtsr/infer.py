"""Local ONNX Runtime smoke test for the VTSR traffic-sign model."""
from __future__ import annotations

import ast
import csv
import hashlib
import json
import sys
import time
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parent
MODEL = ROOT / "models" / "vtsr_int8.onnx"
OUT = ROOT / "results"
CONF_THRESHOLD = 0.25
IOU_THRESHOLD = 0.45


def iou(a: np.ndarray, b: np.ndarray) -> float:
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    return inter / max(area_a + area_b - inter, 1e-9)


def main() -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    OUT.mkdir(parents=True, exist_ok=True)
    image_path = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT / "images" / "video_test_capture.png"
    source = Image.open(image_path).convert("RGB")
    source_w, source_h = source.size
    resized = source.resize((640, 640), Image.Resampling.BILINEAR)
    tensor = np.asarray(resized, dtype=np.float32).transpose(2, 0, 1)[None] / 255.0

    model = onnx.load(str(MODEL))
    metadata = {item.key: item.value for item in model.metadata_props}
    class_names = ast.literal_eval(metadata["names"])
    session = ort.InferenceSession(str(MODEL), providers=["CPUExecutionProvider"])
    start = time.perf_counter()
    raw = session.run(None, {session.get_inputs()[0].name: tensor})[0][0].T
    latency_ms = (time.perf_counter() - start) * 1000

    # YOLOv8 export has [x, y, w, h, class scores...] and no embedded NMS.
    boxes_xywh = raw[:, :4]
    scores = raw[:, 4:]
    class_ids = scores.argmax(axis=1)
    confidences = scores[np.arange(scores.shape[0]), class_ids]
    candidates = np.flatnonzero(confidences >= CONF_THRESHOLD)
    boxes = np.empty((len(candidates), 4), dtype=np.float32)
    for j, i in enumerate(candidates):
        cx, cy, w, h = boxes_xywh[i]
        boxes[j] = (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)

    kept: list[int] = []
    for class_id in np.unique(class_ids[candidates]):
        group = [j for j, i in enumerate(candidates) if class_ids[i] == class_id]
        group.sort(key=lambda j: float(confidences[candidates[j]]), reverse=True)
        while group:
            best = group.pop(0)
            kept.append(best)
            group = [j for j in group if iou(boxes[best], boxes[j]) <= IOU_THRESHOLD]

    rows = []
    annotated = source.copy()
    draw = ImageDraw.Draw(annotated)
    for j in kept:
        i = candidates[j]
        x1, y1, x2, y2 = boxes[j]
        # This dataset/model uses 640x640 stretch preprocessing.
        x1, x2 = x1 * source_w / 640, x2 * source_w / 640
        y1, y2 = y1 * source_h / 640, y2 * source_h / 640
        code = class_names[int(class_ids[i])]
        label_mapping = json.loads((ROOT / "label-mapping.json").read_text(encoding="utf-8"))
        confidence = float(confidences[i])
        description = label_mapping.get(code, code)
        label = f"{code} {confidence:.3f}"
        draw.rectangle((x1, y1, x2, y2), outline=(0, 255, 80), width=max(2, source_w // 800))
        draw.text((x1, max(0, y1 - 20)), label, fill=(0, 255, 80), font=ImageFont.load_default())
        rows.append({"class_id": int(class_ids[i]), "class_code": code, "description_vi": description, "confidence": confidence,
                     "x1": round(float(x1), 2), "y1": round(float(y1), 2),
                     "x2": round(float(x2), 2), "y2": round(float(y2), 2)})

    stem = image_path.stem
    annotated.save(OUT / f"{stem}_vtsr.png")
    with (OUT / f"{stem}_detections.csv").open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=["class_id", "class_code", "description_vi", "confidence", "x1", "y1", "x2", "y2"])
        writer.writeheader()
        writer.writerows(rows)

    inputs = session.get_inputs()
    outputs = session.get_outputs()
    report = {
        "model": MODEL.name,
        "model_bytes": MODEL.stat().st_size,
        "model_sha256": hashlib.sha256(MODEL.read_bytes()).hexdigest(),
        "license_model": metadata.get("license"),
        "dataset": "Vietnam Traffic Sign Dataset v3 (Roboflow; CC BY 4.0 per project/model card)",
        "input": [{"name": x.name, "type": x.type, "shape": x.shape} for x in inputs],
        "output": [{"name": x.name, "type": x.type, "shape": x.shape} for x in outputs],
        "onnxruntime": ort.__version__,
        "provider": session.get_providers(),
        "test_image": image_path.name,
        "test_image_source": "https://universe.roboflow.com/giang-yp9g1/vietnam-traffic-sign-altsi ; CC BY 4.0 project example image (thumbnail from source.roboflow.com)",
        "image_size": [source_w, source_h],
        "preprocess": "RGB, stretch to 640x640, float32 [0,1], NCHW",
        "confidence_threshold": CONF_THRESHOLD,
        "nms_iou_threshold": IOU_THRESHOLD,
        "inference_ms_cpu": round(latency_ms, 2),
        "detections": rows,
        "class_count": len(class_names),
        "class_codes": [class_names[i] for i in range(len(class_names))],
    }
    (OUT / f"{stem}_run.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: report[k] for k in ["model_bytes", "model_sha256", "input", "output", "inference_ms_cpu", "detections"]}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
