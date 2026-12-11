"""Compare FP32/weights-FP16 tensors and decoded boxes against original ONNX."""
import json
from pathlib import Path

import cv2
import numpy as np

from evaluate_tflite import Detector, base

P = Path(__file__).resolve().parent
destination = P / "tflite-parity.json"
if destination.exists():
    raise FileExistsError(destination)
image_path = P.parent / "pretrained/yolo11s-vietnam/android-experiment/app/src/main/assets/benchmark/STOP_3478.jpg"
image = cv2.imdecode(np.frombuffer(image_path.read_bytes(), np.uint8), cv2.IMREAD_COLOR)
reference = base.Detector()

def capture(detector):
    session = detector.session
    run = session.run
    tensors = []
    def recording(*args):
        result = run(*args)
        tensors.append(result[0].copy())
        return result
    session.run = recording
    detections = [row for row in detector.detect(image) if row[1] >= base.OPERATING_SCORE]
    session.run = run
    return tensors[0], detections

original, original_boxes = capture(reference)
report = {"fixture": image_path.name, "reference_sha256": base.digest(base.MODEL),
          "output_shape": list(original.shape), "operating_confidence": base.OPERATING_SCORE,
          "nms_iou": base.NMS_IOU, "reference_detections": original_boxes, "models": {}}
for name, path in (
    ("float32", P / "models/tflite-float/signs-640_float32.tflite"),
    ("weights-fp16", P / "models/signs-640-weights-fp16.tflite"),
):
    detector = Detector(path)
    raw, boxes = capture(detector)
    assert raw.shape == original.shape and np.isfinite(raw).all()
    assert all(0 <= row[1] <= 1 for row in boxes)
    for class_id, _, coordinates in boxes:
        base.validate_box(class_id, coordinates)
    assert [row[0] for row in boxes] == [row[0] for row in original_boxes]
    report["models"][name] = {
        "sha256": base.digest(path), "input_shape": detector.session.input["shape"].tolist(),
        "input_dtype": str(detector.session.input["dtype"]), "output_shape": list(raw.shape),
        "max_abs_error": float(np.abs(raw-original).max()),
        "mean_abs_error": float(np.abs(raw-original).mean()),
        "coordinate_max_abs_error_pixels": float(np.abs(raw[:, :4]-original[:, :4]).max()),
        "score_max_abs_error": float(np.abs(raw[:, 4:]-original[:, 4:]).max()),
        "decoded_box_max_abs_error_normalized": float(np.abs(np.array([r[2] for r in boxes])-np.array([r[2] for r in original_boxes])).max()),
        "decoded_confidence_max_abs_error": max(abs(a[1]-b[1]) for a,b in zip(boxes, original_boxes)),
        "detections": boxes,
    }
destination.write_text(json.dumps(report, indent=2), encoding="utf8")
print(json.dumps(report, indent=2))
