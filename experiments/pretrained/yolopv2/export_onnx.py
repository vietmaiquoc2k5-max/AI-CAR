from __future__ import annotations

import hashlib
import json
import statistics
import sys
import time
from pathlib import Path

ROOT = Path(__file__).absolute().parent
DEPS = ROOT / ".python-deps"
sys.path.insert(0, str(DEPS))
sys.path.insert(0, str(ROOT))

import numpy as np
import onnx
import onnxruntime as ort
import torch

from pc_validate import OUTPUT, WEIGHTS, preprocess


ONNX_PATH = ROOT / "yolopv2-drivable-area-fp32.onnx"
FULL_ONNX_PATH = ROOT / "output" / "yolopv2-full-temporary.onnx"
SAMPLE = ROOT / "source" / "main" / "YOLOPv2-main" / "data" / "example.jpg"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(4 * 1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def main() -> None:
    torch.set_num_threads(4)
    torch.set_grad_enabled(False)
    OUTPUT.mkdir(parents=True, exist_ok=True)
    model = torch.jit.load(str(WEIGHTS), map_location="cpu").eval()
    sample, _ = preprocess(SAMPLE)
    with torch.inference_mode():
        expected = model(sample)[1].cpu().numpy()
        torch.onnx.export(
            model,
            sample,
            str(FULL_ONNX_PATH),
            export_params=True,
            opset_version=18,
            do_constant_folding=True,
            input_names=["images"],
            output_names=["detection_raw", "anchor_grid", "seg_logits", "lane_logits"],
            dynamic_axes=None,
            dynamo=False,
        )

    graph = onnx.load(str(FULL_ONNX_PATH), load_external_data=True)
    onnx.checker.check_model(graph)
    segmentation_outputs = []
    for output in graph.graph.output:
        dims = [dimension.dim_value for dimension in output.type.tensor_type.shape.dim]
        if dims == [1, 2, 384, 640]:
            segmentation_outputs.append(output)
    if len(segmentation_outputs) != 1:
        shapes = [(output.name, [d.dim_value for d in output.type.tensor_type.shape.dim]) for output in graph.graph.output]
        raise RuntimeError(f"Could not uniquely identify the 2-class DA output: {shapes}")
    segmentation_output_name = segmentation_outputs[0].name
    onnx.utils.extract_model(str(FULL_ONNX_PATH), str(ONNX_PATH), ["images"], [segmentation_output_name])
    graph = onnx.load(str(ONNX_PATH), load_external_data=True)
    onnx.checker.check_model(graph)
    exported_opset = next(item.version for item in graph.opset_import if item.domain in ("", "ai.onnx"))
    options = ort.SessionOptions()
    options.intra_op_num_threads = 4
    options.inter_op_num_threads = 1
    options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    session = ort.InferenceSession(str(ONNX_PATH), sess_options=options, providers=["CPUExecutionProvider"])
    ort_input = session.get_inputs()[0]
    ort_output = session.get_outputs()[0]
    input_array = sample.cpu().numpy()
    actual = session.run([ort_output.name], {ort_input.name: input_array})[0]
    delta = np.abs(actual.astype(np.float64) - expected.astype(np.float64))

    for _ in range(2):
        session.run([ort_output.name], {ort_input.name: input_array})
    timings: list[float] = []
    for _ in range(10):
        start = time.perf_counter()
        values = session.run([ort_output.name], {ort_input.name: input_array})[0]
        timings.append((time.perf_counter() - start) * 1000.0)
        if not np.isfinite(values).all():
            raise RuntimeError("ONNX output contains non-finite values")

    report = {
        "checkpoint_sha256": sha256(WEIGHTS),
        "onnx_path": ONNX_PATH.name,
        "onnx_bytes": ONNX_PATH.stat().st_size,
        "onnx_sha256": sha256(ONNX_PATH),
        "exporter": f"torch {torch.__version__}, legacy torch.onnx.export, opset {exported_opset}, fixed shapes",
        "graph_validation": "onnx.checker.check_model passed",
        "runtime": f"onnxruntime {ort.__version__}, CPUExecutionProvider, 4 intra-op threads",
        "input_contract": {"name": ort_input.name, "shape": ort_input.shape, "type": ort_input.type, "observed_tensor": list(input_array.shape)},
        "output_contract": {"name": ort_output.name, "shape": ort_output.shape, "type": ort_output.type, "observed_tensor": list(actual.shape), "semantics": "binary drivable-area logits only"},
        "torch_vs_onnx_max_abs_error": float(delta.max()),
        "torch_vs_onnx_mean_abs_error": float(delta.mean()),
        "all_outputs_finite": bool(np.isfinite(actual).all()),
        "warmup_runs": 2,
        "measured_runs": len(timings),
        "inference_ms_samples": timings,
        "inference_ms_median": float(np.percentile(timings, 50)),
        "inference_ms_p95": float(np.percentile(timings, 95)),
        "inference_ms_mean": statistics.fmean(timings),
        "fps_from_mean": 1000.0 / statistics.fmean(timings),
        "sample": "official data/example.jpg; no paired ground truth available",
    }
    (OUTPUT / "onnx-validation.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    FULL_ONNX_PATH.unlink(missing_ok=True)
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
