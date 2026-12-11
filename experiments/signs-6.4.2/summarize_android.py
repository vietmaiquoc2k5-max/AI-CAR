"""Validate timestamp gates and compare the completed isolated Android runs."""
import csv
import json
import math
import sys
from pathlib import Path

P = Path(__file__).resolve().parent
sys.path.insert(0, str(P.parent / "signs-6.4.1"))
from score_android import score

def percentile(values, quantile):
    if not values:
        return None
    ordered = sorted(values)
    return ordered[max(0, math.ceil(quantile * len(ordered)) - 1)]

rows = []
for path in sorted((P / "output/android").glob("isolated-*.json")):
    if path.stem.endswith("-score"):
        continue
    report = json.loads(path.read_text(encoding="utf8"))
    if "both" not in report:
        continue
    image_result = score(report)
    score_path = path.with_name(path.stem + "-score.json")
    if not score_path.exists():
        score_path.write_text(json.dumps(image_result, indent=2), encoding="utf8")
    for mode in ("sign_only", "vehicle_only", "both"):
        measurements = report[mode]
        samples = measurements["sign_samples"]
        assert all(a["pts_us"] < b["pts_us"] for a, b in zip(samples, samples[1:]))
        assert all(("detections" in item) == (item["age_ms"] <= 1500) for item in samples)
        assert sum(item["age_ms"] > 1500 for item in samples) == measurements["stale_results_discarded"]
        sign = measurements["sign"]
        vehicle = measurements["vehicles"]
        stages = measurements["sign_stages"]
        assert len(stages) == len(samples)
        row = dict(
            case=path.stem, mode=mode,
            engine=report.get("engine", "onnx"), backend=report.get("sign_backend", "CPU"),
            threads=report["threads"], model_sha256=report["sign_model_sha256"],
            source_fps=measurements["decode"]["calls_per_second"],
            sign_fps=sign["calls_per_second"] if sign else None,
            vehicle_fps=vehicle["calls_per_second"] if vehicle else None,
            sign_p50_ms=sign["p50_ms"] if sign else None,
            sign_p95_ms=sign["p95_ms"] if sign else None,
            vehicle_p50_ms=vehicle["p50_ms"] if vehicle else None,
            vehicle_p95_ms=vehicle["p95_ms"] if vehicle else None,
            decode_p50_ms=measurements["decode"]["p50_ms"],
            decode_p95_ms=measurements["decode"]["p95_ms"],
            stale=measurements["stale_results_discarded"], sign_calls=len(samples),
            stale_fraction=measurements["stale_results_discarded"]/len(samples) if samples else None,
            loaded_pss_kib=measurements["both_models_pss_kib"],
            sampled_peak_pss_kib=measurements["peak_sampled_pss_kib"],
            offscreen_view_draw_ms=report.get("offscreen_view_draw_ms"),
        )
        for stage in ("preprocess_ms", "inference_ms", "postprocess_ms"):
            values = [item[stage] for item in stages]
            row[stage + "_p50"] = percentile(values, 0.5)
            row[stage + "_p95"] = percentile(values, 0.95)
        rows.append(row)
if rows:
    with (P / "android-comparison.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
print("Completed Android cases", len(rows)//3)
