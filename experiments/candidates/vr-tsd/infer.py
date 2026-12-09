"""PC inference smoke test for the public VR-TSD YOLO checkpoint."""
import csv
import hashlib
import json
import sys
import time
from pathlib import Path

from PIL import Image
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parent
WEIGHTS = ROOT / "best.pt"
IMAGE = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT / "images" / "vrtsd_example_thumb.jpg"
RESULTS = ROOT / "results"
CONF = 0.25


def main():
    RESULTS.mkdir(parents=True, exist_ok=True)
    model = YOLO(str(WEIGHTS))
    started = time.perf_counter()
    result = model.predict(source=str(IMAGE), imgsz=640, conf=CONF, iou=0.45,
                           device="cpu", verbose=False, save=False)[0]
    latency_ms = (time.perf_counter() - started) * 1000
    image = Image.open(IMAGE).convert("RGB")
    draw = __import__("PIL.ImageDraw", fromlist=["ImageDraw"]).Draw(image)
    rows = []
    for box in result.boxes:
        class_id = int(box.cls.item())
        confidence = float(box.conf.item())
        x1, y1, x2, y2 = [float(v) for v in box.xyxy[0].tolist()]
        name = model.names[class_id]
        draw.rectangle((x1, y1, x2, y2), outline=(0, 255, 80), width=2)
        draw.text((x1, max(0, y1 - 14)), f"{name} {confidence:.3f}", fill=(0, 255, 80))
        rows.append({"class_id": class_id, "class_name": name, "confidence": confidence,
                     "x1": round(x1, 2), "y1": round(y1, 2), "x2": round(x2, 2), "y2": round(y2, 2)})
    stem = IMAGE.stem
    image.save(RESULTS / f"{stem}_pt_annotated.png")
    with (RESULTS / f"{stem}_pt_detections.csv").open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=["class_id", "class_name", "confidence", "x1", "y1", "x2", "y2"])
        writer.writeheader()
        writer.writerows(rows)
    metadata = {
        "weights": WEIGHTS.name,
        "weights_bytes": WEIGHTS.stat().st_size,
        "weights_sha256": hashlib.sha256(WEIGHTS.read_bytes()).hexdigest(),
        "ultralytics": __import__("ultralytics").__version__,
        "image": IMAGE.name,
        "image_size": list(Image.open(IMAGE).size),
        "image_source": "https://universe.roboflow.com/vietnam-traffic-sign-recognition-benchmark/vr-tsd (project states CC BY 4.0)",
        "inference_device": "CPU",
        "imgsz": 640,
        "confidence_threshold": CONF,
        "iou_threshold": 0.45,
        "inference_ms": round(latency_ms, 2),
        "classes": model.names,
        "detections": rows,
    }
    (RESULTS / f"{stem}_pt_run.json").write_text(json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"weights_bytes": metadata["weights_bytes"], "weights_sha256": metadata["weights_sha256"],
                      "classes": model.names, "inference_ms": metadata["inference_ms"],
                      "detections": rows}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
