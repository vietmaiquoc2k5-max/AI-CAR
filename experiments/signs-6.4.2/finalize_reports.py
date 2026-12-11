"""Add explicit execution metadata without modifying the original reports."""
import hashlib
import json
from importlib.metadata import version
from pathlib import Path

P=Path(__file__).resolve().parent
manifest=json.loads((P/"split.json").read_text())
selected=set(manifest["keep"])
split_hash=hashlib.file_digest((P/"split.json").open("rb"),"sha256").hexdigest()
for name in ("baseline","optimized-640","signs-640","signs-512","signs-416","tflite-float32","tflite-weights-fp16"):
    directory=P/"output"/name
    raw=json.loads((directory/"report.json").read_text(encoding="utf8"))
    frames=[json.loads(line) for line in (directory/"predictions.jsonl").read_text().splitlines()]
    assert len(frames)==len(selected)==raw["samples"]==1004
    assert {row["frame"] for row in frames}==selected
    assert sum(len(row["predictions"]) for row in frames)==raw["detections"]
    assert len(raw["per_class"])==82
    raw.update(independent_split_sha256=split_hash,threads=4)
    if name.startswith("tflite-"):
        raw["evaluator_onnxruntime_version"]=raw.pop("onnxruntime")
        raw.update(runtime="LiteRT Interpreter",runtime_version=version("ai-edge-litert"))
    else:
        raw.update(runtime="ONNX Runtime",runtime_version=raw["onnxruntime"])
    destination=directory/"verified-report.json"
    if destination.exists():
        assert json.loads(destination.read_text(encoding="utf8"))==raw
    else:
        destination.write_text(json.dumps(raw,ensure_ascii=False,indent=2),encoding="utf8")
print("Verified seven models on identical 1004-image split")
