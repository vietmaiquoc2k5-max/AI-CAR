"""Independent split evaluation with identical scoring for every model."""
import argparse
import hashlib
import json
import sys
import zipfile
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "signs-6.4.1"))
import evaluate as base
import onnxruntime as ort

PHASE = Path(__file__).resolve().parent

def split():
    seen = {}
    with zipfile.ZipFile(base.ZIP) as z:
        other = {hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist()
                 if "/images/" in n and ("/train/" in n or "/val/" in n) and n.endswith(".jpg")}
        keep, excluded = [], []
        for n in sorted(n for n in z.namelist() if n.startswith("dataset/test/images/") and n.endswith(".jpg")):
            digest = hashlib.sha256(z.read(n)).hexdigest()
            reason = "train_or_val" if digest in other else "duplicate_test" if digest in seen else None
            if reason:
                excluded.append(dict(image=Path(n).name, reason=reason))
            else:
                keep.append(Path(n).name)
                seen[digest] = n
    return dict(keep=keep, excluded=excluded, archive_sha256=base.digest(base.ZIP))

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--size", type=int, default=640)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    manifest_path = PHASE / "split.json"
    manifest = split()
    if manifest_path.exists():
        assert json.loads(manifest_path.read_text()) == manifest
    else:
        manifest_path.write_text(json.dumps(manifest, indent=2))
    original_frames = base.test_frames
    selected = set(manifest["keep"])
    base.test_frames = lambda: (row for row in original_frames() if row[0] in selected)
    base.MODEL = args.model
    original_detector = base.Detector
    base.Detector = lambda: original_detector(model=args.model, size=args.size)
    base.evaluate(args.output, runtime_metadata={
        "runtime": "ONNX Runtime", "runtime_version": ort.__version__, "threads": 4,
        "independent_split_sha256": base.digest(manifest_path)
    })
