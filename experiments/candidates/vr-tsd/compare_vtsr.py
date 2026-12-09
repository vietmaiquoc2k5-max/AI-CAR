"""Run existing VTSR ONNX on the same image without touching experiments/vtsr."""
import csv
import json
import time
from pathlib import Path

from PIL import Image, ImageDraw
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parent
IMAGE = ROOT / "images" / "vrtsd_example_thumb.jpg"
WEIGHTS = ROOT.parents[1] / "vtsr" / "models" / "vtsr_int8.onnx"
OUT = ROOT / "results"


def main():
    model = YOLO(str(WEIGHTS))
    start = time.perf_counter()
    result = model.predict(str(IMAGE), imgsz=640, conf=0.25, iou=0.45, device="cpu", verbose=False)[0]
    latency_ms = (time.perf_counter() - start) * 1000
    image = Image.open(IMAGE).convert("RGB")
    draw = ImageDraw.Draw(image)
    rows = []
    for box in result.boxes:
        cid, conf = int(box.cls.item()), float(box.conf.item())
        xyxy = [float(v) for v in box.xyxy[0].tolist()]
        code = model.names[cid]
        draw.rectangle(xyxy, outline=(255, 80, 30), width=2)
        draw.text((xyxy[0], max(0, xyxy[1] - 14)), f"{code} {conf:.3f}", fill=(255, 80, 30))
        rows.append({"class_id": cid, "class_code": code, "confidence": conf,
                     "x1": round(xyxy[0], 2), "y1": round(xyxy[1], 2),
                     "x2": round(xyxy[2], 2), "y2": round(xyxy[3], 2)})
    OUT.mkdir(parents=True, exist_ok=True)
    image.save(OUT / "vtsr_same_vrtsd_image_annotated.png")
    with (OUT / "vtsr_same_vrtsd_image_detections.csv").open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=["class_id", "class_code", "confidence", "x1", "y1", "x2", "y2"])
        writer.writeheader()
        writer.writerows(rows)
    (OUT / "vtsr_same_vrtsd_image_run.json").write_text(json.dumps({
        "weights": str(WEIGHTS), "image": str(IMAGE), "threshold": 0.25,
        "inference_ms": round(latency_ms, 2), "detections": rows,
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"inference_ms": round(latency_ms, 2), "detections": rows}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
