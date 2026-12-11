"""Export existing weights without training and preserve all 82 class IDs."""
import json
import hashlib
from pathlib import Path
import numpy as np
import onnxruntime as ort
from ultralytics import YOLO
P = Path(__file__).resolve().parent
report = {}
assert (P/"models/source.pt").is_file(), "Missing original checkpoint"
model = YOLO(P/"models/source.pt")
assert len(model.names) == 82
for size in (640, 512, 416):
    target = P/f"models/signs-{size}.onnx"
    if not target.exists():
        result = Path(model.export(format="onnx", imgsz=size, simplify=False, opset=17, device="cpu"))
        result.rename(target)
    session = ort.InferenceSession(str(target), providers=["CPUExecutionProvider"])
    shape = [1, 3, size, size]
    result = session.run(None, {session.get_inputs()[0].name: np.zeros(shape,np.float32)})[0]
    assert list(result.shape) == [1,86,sum((size//s)**2 for s in (8,16,32))]
    report[str(size)] = dict(shape=list(result.shape), finite=bool(np.isfinite(result).all()))
    (P/"export-status.json").write_text(json.dumps(report,indent=2))
options = ort.SessionOptions()
options.optimized_model_filepath = str(P/"models/optimized-640.onnx")
options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_EXTENDED
if not (P/"models/optimized-640.onnx").exists():
    ort.InferenceSession(str(P.parent/"pretrained/yolo11s-vietnam/best.onnx"), options)
