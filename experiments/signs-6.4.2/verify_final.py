"""Audit persisted benchmark evidence and final APKs without rerunning inference."""
import csv
import hashlib
import json
import py_compile
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

P = Path(__file__).resolve().parent
sys.path.insert(0, str(P.parent / "signs-6.4.1"))
from score_android import score

def save_once(path, value):
    if path.exists():
        assert json.loads(path.read_text(encoding="utf8")) == value, path
    else:
        path.write_text(json.dumps(value, indent=2), encoding="utf8")

summary = {"native_cases": [], "apk_artifacts": [], "unit_tests": {}}
for path in sorted((P / "output/android").glob("*.json")):
    if path.name.endswith("-score.json") or not path.name.startswith(("isolated-", "offline-", "release-")):
        continue
    report = json.loads(path.read_text(encoding="utf8"))
    if "labeled_images" not in report:
        continue
    scored = score(report)
    save_once(path.with_name(path.stem + "-score.json"), scored)
    assert "libonnxruntime.so" in report["ort_libraries"]
    log = path.with_name(path.stem + "-log.txt").read_text(encoding="utf-8-sig")
    assert not re.search(r"FATAL EXCEPTION|ANR in |Fatal signal|am_anr", log), path
    modes = {}
    for mode in ("sign_only", "vehicle_only", "both"):
        measurements = report[mode]
        samples = measurements["sign_samples"]
        assert all(a["pts_us"] < b["pts_us"] for a, b in zip(samples, samples[1:]))
        assert all(("detections" in row) == (row["age_ms"] <= 1500) for row in samples)
        assert sum(row["age_ms"] > 1500 for row in samples) == measurements["stale_results_discarded"]
        modes[mode] = {"calls": len(samples), "stale": measurements["stale_results_discarded"]}
    summary["native_cases"].append({"case": path.stem, "modes": modes,
        "offscreen_view_size": report.get("offscreen_view_size"),
        "offscreen_view_draw_ms": report.get("offscreen_view_draw_ms")})

for abi, machine in (("x86_64", 62), ("arm64-v8a", 183)):
    apk = P / f"output/android/benchmark-release-{abi}.apk"
    badging = (P / f"output/android/release-{abi}-badging.txt").read_text(encoding="utf-8-sig")
    assert "uses-permission: name='android.permission.INTERNET'" not in badging
    assert f"native-code: '{abi}'" in badging
    build_log = (P / f"output/android/release-{abi}-build.txt").read_text(encoding="utf16")
    assert "BUILD SUCCESSFUL" in build_log
    with zipfile.ZipFile(apk) as archive:
        libraries = [name for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")]
        assert libraries and {name.split('/')[1] for name in libraries} == {abi}
        for name in libraries:
            header = archive.read(name)[:20]
            assert header[:4] == b"\x7fELF" and header[5] == 1
            assert struct.unpack("<H", header[18:20])[0] == machine
    summary["apk_artifacts"].append({"artifact": apk.name, "abi": abi, "bytes": apk.stat().st_size,
        "sha256": hashlib.file_digest(apk.open("rb"), "sha256").hexdigest(),
        "internet_permission": False, "elf_machine": machine,
        "validation": "three-mode emulator inference passed" if abi == "x86_64" else "build/archive only; no device inference"})

suites = [ET.parse(path).getroot() for path in (P / "output/unit-tests").glob("TEST-*.xml")]
for key in ("tests", "failures", "errors", "skipped"):
    summary["unit_tests"][key] = sum(int(suite.attrib.get(key, 0)) for suite in suites)
assert summary["unit_tests"] == {"tests": 21, "failures": 0, "errors": 0, "skipped": 0}
for source in P.glob("*.py"):
    py_compile.compile(str(source), doraise=True)
save_once(P / "output/android/release-apks.json", summary["apk_artifacts"])
save_once(P / "final-validation.json", summary)
print(json.dumps(summary, indent=2))
