"""Run exported VR-TSD ONNX locally and save detections plus an annotated image."""
import csv
import hashlib
import json
import time
from pathlib import Path

import onnx
import onnxruntime as ort
from PIL import Image, ImageDraw
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parent
MODEL = ROOT / "best.onnx"
IMAGE = ROOT / "images" / "vrtsd_example_thumb.jpg"
OUT = ROOT / "results"


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    graph = onnx.load(str(MODEL))
    sess = ort.InferenceSession(str(MODEL), providers=["CPUExecutionProvider"])
    model = YOLO(str(MODEL), task="detect")
    start = time.perf_counter()
    result = model.predict(str(IMAGE), imgsz=640, conf=0.25, iou=0.45, device="cpu", verbose=False)[0]
    latency = (time.perf_counter() - start) * 1000
    image = Image.open(IMAGE).convert("RGB")
    draw = ImageDraw.Draw(image)
    rows = []
    for box in result.boxes:
        cid, conf = int(box.cls.item()), float(box.conf.item())
        x1, y1, x2, y2 = [float(v) for v in box.xyxy[0].tolist()]
        label = model.names[cid]
        draw.rectangle((x1, y1, x2, y2), outline=(0, 255, 80), width=2)
        draw.text((x1, max(0, y1 - 14)), f"{label} {conf:.3f}", fill=(0, 255, 80))
        rows.append({"class_id": cid, "class_name": label, "confidence": conf,
                     "x1": round(x1, 2), "y1": round(y1, 2), "x2": round(x2, 2), "y2": round(y2, 2)})
    image.save(OUT / "vrtsd_onnx_annotated.png")
    with (OUT / "vrtsd_onnx_detections.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=["class_id", "class_name", "confidence", "x1", "y1", "x2", "y2"])
        w.writeheader(); w.writerows(rows)
    meta = {x.key: x.value for x in graph.metadata_props}
    report = {
        "onnx_sha256": hashlib.sha256(MODEL.read_bytes()).hexdigest(),
        "onnx_bytes": MODEL.stat().st_size,
        "onnxruntime": ort.__version__,
        "providers": sess.get_providers(),
        "inputs": [{"name": x.name, "type": x.type, "shape": x.shape} for x in sess.get_inputs()],
        "outputs": [{"name": x.name, "type": x.type, "shape": x.shape} for x in sess.get_outputs()],
        "classes": model.names,
        "image": IMAGE.name,
        "threshold": 0.25,
        "inference_ms": round(latency, 2),
        "detections": rows,
    }
    (OUT / "vrtsd_onnx_run.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
