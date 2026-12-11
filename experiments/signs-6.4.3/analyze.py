"""Score real integration fixtures and summarize on-emulator pipeline telemetry."""
import hashlib
from datetime import datetime
import json
import math
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

P = Path(__file__).resolve().parent
O = P / "output"
if len(sys.argv) > 1:
    assert re.fullmatch(r"[a-zA-Z0-9-]+",sys.argv[1])
    O /= sys.argv[1]
sys.path.insert(0, str(P.parent / "signs-6.4.1"))
from score_android import score

def save(path, value):
    if path.exists():
        assert json.loads(path.read_text(encoding="utf8")) == value, path
    else:
        path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf8")

def percentile(values, quantile):
    return sorted(values)[max(0, math.ceil(len(values)*quantile)-1)] if values else None

fixtures = json.loads((O / "fixtures.json").read_text(encoding="utf8"))
assert len(fixtures["labels"]) == 82 and [r["id"] for r in fixtures["labels"]] == list(range(82))
assert "libonnxruntime.so" in fixtures["ort_libraries"]
fixture_scores = {"litert": score(fixtures), "onnx_reference": score({"labeled_images": fixtures["reference_images"]})}
fixture_scores["lighting"] = [{"image": r["image"], "count": len(r["detections"]), "detections": r["detections"]}
                              for r in fixtures["lighting_checks"]]
save(O / "fixture-scores.json", fixture_scores)

cases = []
for case in ("video-both", "video-sign-only", "camera-both", "camera-sign-only"):
    path = O / f"{case}-log.txt"
    if not path.exists():
        continue
    log = path.read_text(encoding="utf-8-sig")
    assert not re.search(r"FATAL EXCEPTION|Fatal signal|ANR in |Frame failed|Camera frame processing failed", log), path
    lines = [line for line in log.splitlines() if "VietnamSigns:" in line and "FRAME {" in line]
    rows = [json.loads(line.split("FRAME ",1)[1]) for line in lines]
    times = [datetime.strptime("2026-"+line[:18], "%Y-%m-%d %H:%M:%S.%f") for line in lines]
    assert len(rows) >= 5, case
    assert {r["backend"] for r in rows} == {"CPU"}, "Review GPU evidence before changing this assertion"
    stamps = [r["source_timestamp_ns"] for r in rows]
    assert all(a < b for a,b in zip(stamps,stamps[1:])), case
    assert all(r["publication_age_ms"] <= 1500 for r in rows if r["published"])
    assert all(0 <= r["displayed_position_ms"]-r["video_position_ms"] <= 1500 for r in rows
               if r["published"] and "video_position_ms" in r)
    native_loads = len(re.findall(r"VietnamSigns: MODEL_LOADED", log))
    assert native_loads == 1, (case,native_loads)
    memory = (O / f"{case}-memory.txt").read_text(encoding="utf-8-sig")
    pss = [int(v) for v in re.findall(r"TOTAL PSS:\s*(\d+)", memory)]
    window_ms = (stamps[-1]-stamps[0])/1e6
    row = {"case": case,"calls":len(rows),"published":sum(r["published"] for r in rows),
           "stale_results":sum(r["publication_age_ms"] > 1500 or
               ("video_position_ms" in r and not 0 <= r["displayed_position_ms"]-r["video_position_ms"] <= 1500) for r in rows),
           "sign_fps_between_first_last_source_stamp":(len(rows)-1)*1000/window_ms,
           "sign_completion_fps":((len(rows)-1)*1000/(rows[-1]["completed_elapsed_ms"]-rows[0]["completed_elapsed_ms"])
                                  if "completed_elapsed_ms" in rows[0] else (len(rows)-1)/(times[-1]-times[0]).total_seconds()),
           "input_dropped":len(re.findall(r"VietnamSigns: INPUT_DROPPED",log)),
           "max_sampled_pss_kib":max(pss) if pss else None,"sign_model_instances":native_loads}
    row["stale_fraction"] = row["stale_results"]/len(rows)
    for metric in ("preprocess_ms","inference_ms","postprocess_ms","pipeline_ms","publication_age_ms"):
        row[metric+"_p50"] = percentile([r[metric] for r in rows],0.5)
        row[metric+"_p95"] = percentile([r[metric] for r in rows],0.95)
    save(O / f"{case}-frames.json", rows)
    cases.append(row)
save(O / "integration-comparison.json",cases)

suites = [ET.parse(path).getroot() for path in (O / "unit-tests-final").glob("TEST-*.xml")]
if suites:
    tests = {key:sum(int(suite.get(key,0)) for suite in suites) for key in ("tests","failures","errors","skipped")}
    assert tests == {"tests":28,"failures":0,"errors":0,"skipped":0}, tests
    apk=O/"integration-x86_64.apk"
    with zipfile.ZipFile(apk) as archive:
        assert hashlib.sha256(archive.read("assets/vietnam_signs_fp32.tflite")).hexdigest() == "27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734"
        assert hashlib.sha256(archive.read("assets/vietnam_sign_classes.json")).hexdigest() == "f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae"
        assert {n.split('/')[1] for n in archive.namelist() if n.startswith('lib/')} == {"x86_64"}
    badging=(O/"apk-badging.txt").read_text(encoding="utf-8-sig")
    assert "uses-permission: name='android.permission.INTERNET'" not in badging
    tests.update(apk=apk.name,apk_sha256=hashlib.file_digest(apk.open('rb'),'sha256').hexdigest(),apk_bytes=apk.stat().st_size,internet_permission=False)
    save(O/"build-validation.json",tests)
print(json.dumps({"fixture_scores":fixture_scores,"integration_cases":cases},indent=2))
