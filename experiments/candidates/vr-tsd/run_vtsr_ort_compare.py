"""Reuse the VTSR ONNX smoke-test decoder in its isolated ORT environment."""
import importlib.util
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SOURCE = ROOT.parents[1] / "vtsr" / "infer.py"
IMAGE = ROOT / "images" / "vrtsd_example_thumb.jpg"
OUT = ROOT / "results"

spec = importlib.util.spec_from_file_location("vtsr_infer", SOURCE)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
module.OUT = OUT
sys.argv = [str(SOURCE), str(IMAGE)]
module.main()

report = OUT / f"{IMAGE.stem}_run.json"
data = json.loads(report.read_text(encoding="utf-8"))
data["test_image_source"] = "https://universe.roboflow.com/vietnam-traffic-sign-recognition-benchmark/vr-tsd ; CC BY 4.0 project example image (thumbnail from source.roboflow.com)"
report.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
