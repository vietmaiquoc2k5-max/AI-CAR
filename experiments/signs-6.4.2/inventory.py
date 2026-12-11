"""Record local artifact identities and the status of each conversion trial."""
import csv
import hashlib
import json
from pathlib import Path

P = Path(__file__).resolve().parent
canonical = {
    "models/optimized-640.onnx": "optimized-640",
    "models/signs-640.onnx": "signs-640",
    "models/signs-512.onnx": "signs-512",
    "models/signs-416.onnx": "signs-416",
    "models/tflite-float/signs-640_float32.tflite": "tflite-float32",
    "models/signs-640-weights-fp16.tflite": "tflite-weights-fp16",
}
rows = []
paths = [P.parent / "pretrained/yolo11s-vietnam/best.onnx"]
paths += sorted(path for path in (P / "models").rglob("*") if path.suffix in (".pt", ".onnx", ".tflite"))
for path in paths:
    relative = path.relative_to(P) if path.is_relative_to(P) else Path("../pretrained/yolo11s-vietnam/best.onnx")
    key = relative.as_posix()
    name = canonical.get(key, "baseline" if key.startswith("../") else None)
    state = "evaluated on independent split" if name else "intermediate, not adopted"
    if path.suffix == ".pt":
        state = "original checkpoint used for export"
    if key == "models/tflite-float/signs-640_float16.tflite":
        state = "rejected, runtime failure (direct FP16 or FlexSplitV)"
    if "tf-patched" in key and path.suffix == ".tflite":
        state = "rejected, standalone runtime requires FlexSplitV"
    row = dict(artifact=key, model=name, bytes=path.stat().st_size,
               sha256=hashlib.file_digest(path.open("rb"), "sha256").hexdigest(), status=state)
    if name:
        report = json.loads((P / "output" / name / "verified-report.json").read_text(encoding="utf8"))
        assert row["sha256"] == report["model_sha256"]
    rows.append(row)
rows.append(dict(artifact="TFLite strict INT8", model=None, bytes=None, sha256=None,
                 status="conversion failed, dynamic attention MatMul operand is not constant"))
(P / "model-artifacts.json").write_text(json.dumps(rows, indent=2), encoding="utf8")
with (P / "model-artifacts.csv").open("w", encoding="utf-8-sig", newline="") as stream:
    writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
print("Local model artifacts", len(rows))
