"""Offline evaluation of the original YOLO test split or a local MP4."""
import argparse
import ast
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import time
import zipfile

import cv2
import numpy as np
import onnxruntime as ort


PHASE = Path(__file__).resolve().parent
MODEL = PHASE.parent / "pretrained/yolo11s-vietnam/best.onnx"
ZIP = PHASE.parent / "vtsr-android-5.5/traffic-sign-detection-vietnam.zip"
CLASSES = json.loads((PHASE / "assets/classes.json").read_text(encoding="utf-8"))
SCORE_FLOOR = 0.001
OPERATING_SCORE = 0.25
NMS_IOU = 0.45
IOU_LEVELS = np.arange(50, 96, 5) / 100


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


class Detector:
    def __init__(self, model=None, size=640):
        self.size = size
        options = ort.SessionOptions()
        options.intra_op_num_threads = 4
        self.session = ort.InferenceSession(str(model or MODEL), options, providers=["CPUExecutionProvider"])
        names = ast.literal_eval(self.session.get_modelmeta().custom_metadata_map["names"])
        if names != {row["id"]: row["name"] for row in CLASSES} or sorted(names) != list(range(82)):
            raise ValueError("ONNX metadata does not match the class table")
        self.input = self.session.get_inputs()[0]
        if self.input.shape != [1, 3, size, size] or self.session.get_outputs()[0].shape != [1, 86, sum((size//stride)**2 for stride in (8,16,32))]:
            raise ValueError("Unexpected ONNX tensor shape")

    def detect(self, image):
        height, width = image.shape[:2]
        scale = self.size / max(width, height)
        w, h = max(1, round(width * scale)), max(1, round(height * scale))
        x, y = (self.size - w) // 2, (self.size - h) // 2
        padded = np.full((self.size, self.size, 3), 114, dtype=np.uint8)
        padded[y:y+h, x:x+w] = cv2.resize(image, (w, h))
        tensor = cv2.dnn.blobFromImage(padded, 1 / 255, swapRB=True)
        raw = self.session.run(None, {self.input.name: tensor})[0][0].T
        scores = raw[:, 4:].max(axis=1)
        keep = scores > SCORE_FLOOR
        scores = scores[keep]
        raw = raw[keep]
        if not len(raw):
            return []
        ids = raw[:, 4:].argmax(axis=1)
        boxes = raw[:, :4].copy()
        boxes[:, :2] -= boxes[:, 2:] / 2
        kept = []
        for class_id in np.unique(ids):
            which = np.flatnonzero(ids == class_id)
            indices = cv2.dnn.NMSBoxes(boxes[which].tolist(), scores[which].tolist(), SCORE_FLOOR, NMS_IOU)
            kept.extend(which[np.asarray(indices, dtype=int).ravel()])
        detections = []
        for i in sorted(kept, key=scores.__getitem__, reverse=True)[:300]:
            left, top, bw, bh = boxes[i]
            coords = np.clip([(left-x)/w, (top-y)/h, (left+bw-x)/w, (top+bh-y)/h], 0, 1)
            if coords[2] > coords[0] and coords[3] > coords[1]:
                detections.append((int(ids[i]), float(scores[i]), coords.tolist()))
        return detections


def validate_box(class_id, box):
    if type(class_id) != int or not 0 <= class_id < len(CLASSES):
        raise ValueError(f"Unknown class {class_id}")
    if len(box) != 4 or not (0 <= box[0] < box[2] <= 1 and 0 <= box[1] < box[3] <= 1):
        raise ValueError(f"Invalid normalized xyxy box {box}")
    return class_id, box


def test_frames():
    with zipfile.ZipFile(ZIP) as archive:
        images = sorted(n for n in archive.namelist() if n.startswith("dataset/test/images/") and n.endswith(".jpg"))
        labels = {n for n in archive.namelist() if n.startswith("dataset/test/labels/") and n.endswith(".txt")}
        if {n.replace("/images/", "/labels/")[:-4] + ".txt" for n in images} != labels:
            raise ValueError("Unpaired images/labels in the archive")
        for name in images:
            truth = []
            for line in archive.read(name.replace("/images/", "/labels/")[:-4] + ".txt").decode("utf-8-sig").splitlines():
                if line.strip():
                    class_id, *values = line.split()
                    cx, cy, w, h = map(float, values)
                    box = np.clip([cx-w/2, cy-h/2, cx+w/2, cy+h/2], 0, 1).tolist()
                    truth.append(validate_box(int(class_id), box))
            image = cv2.imdecode(np.frombuffer(archive.read(name), np.uint8), cv2.IMREAD_COLOR)
            if image is None:
                raise ValueError(f"Cannot decode {name}")
            yield Path(name).name, image, truth


def video_frames(path, labels, period):
    cap = cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise ValueError(f"Cannot open {path}")
    seen = set()
    index = 0
    try:
        expected = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
        while cap.grab():
            if (labels is not None and index in labels) or (labels is None and index % period == 0):
                ok, image = cap.retrieve()
                if not ok:
                    raise ValueError(f"Cannot decode frame {index}")
                seen.add(index)
                yield index, image, labels[index] if labels is not None else None
            index += 1
        if index != expected or (labels is not None and set(labels) != seen):
            raise ValueError(f"Decoded {index}/{expected} frames or could not reach annotated frames")
    finally:
        cap.release()


def match_image(predictions, truths):
    """Confidence-ordered, same-class, one-to-one matches at each IoU level."""
    by_class = defaultdict(list)
    for class_id, box in truths:
        by_class[class_id].append(box)
    used = defaultdict(set)
    rows = []
    for class_id, score, box in sorted(predictions, key=lambda p: -p[1]):
        overlaps = []
        for index, other in enumerate(by_class[class_id]):
            intersection = max(0, min(box[2], other[2])-max(box[0], other[0])) * max(0, min(box[3], other[3])-max(box[1], other[1]))
            union = (box[2]-box[0])*(box[3]-box[1]) + (other[2]-other[0])*(other[3]-other[1]) - intersection
            overlaps.append((intersection / union, index))
        overlaps.sort(reverse=True)
        hits = []
        for level in IOU_LEVELS:
            matched = used[class_id, level]
            index = next((i for iou, i in overlaps if iou >= level and i not in matched), None)
            hits.append(index is not None)
            if index is not None:
                matched.add(index)
        rows.append((class_id, score, hits))
    return rows


def summarize(rows, support):
    rows.sort(key=lambda r: -r[0])
    selected = [hits[0] for score, hits in rows if score >= OPERATING_SCORE]
    tp = sum(selected)
    precision = tp / len(selected) if selected else None
    recall = tp / support if support else None
    result = dict(support=support, tp=tp, fp=len(selected)-tp, fn=support-tp, precision=precision,
                  recall=recall, f1=2*tp/(len(selected)+support) if len(selected)+support else None,
                  ap50=None, ap50_95=None)
    if support:
        aps = []
        for column in range(len(IOU_LEVELS)):
            hits = np.cumsum([hits[column] for _, hits in rows])
            curve = hits / np.arange(1, len(rows)+1)
            envelope = np.append(np.maximum.accumulate(curve[::-1])[::-1], 0)
            positions = np.searchsorted(hits / support, np.arange(101)/100, side="left")
            aps.append(float(envelope[positions].mean()))
        result.update(ap50=aps[0], ap50_95=float(np.mean(aps)))
    return result


def evaluate(output, video=None, annotations=None, period=30, runtime_metadata=None):
    if annotations and not video or period < 1:
        raise ValueError("Provide video for frame annotations and a positive period")
    output.mkdir(parents=True, exist_ok=False)
    detector = Detector()
    labels = None
    source_hash = digest(video or ZIP)
    if annotations:
        document = json.loads(annotations.read_text(encoding="utf-8"))
        if document["video_sha256"] != source_hash:
            raise ValueError("Annotations belong to another video")
        labels = {}
        for frame in document["frames"]:
            idx = frame["index"]
            if type(idx) != int or idx < 0 or idx in labels:
                raise ValueError(f"Invalid or duplicate frame {idx}")
            labels[idx] = [validate_box(item["class_id"], item["xyxy"]) for item in frame["boxes"]]
        if not labels:
            raise ValueError("Annotation file has no reviewed frames")
    frames = video_frames(video, labels, period) if video else test_frames()
    counts, rows, times = Counter(), defaultdict(list), []
    scored = not video or labels is not None
    detections = 0
    with (output / "predictions.jsonl").open("x", encoding="utf-8") as stream:
        for index, image, truth in frames:
            start = time.perf_counter()
            found = detector.detect(image)
            times.append(1000*(time.perf_counter()-start))
            visible = [p for p in found if p[1] >= OPERATING_SCORE]
            detections += len(visible)
            stream.write(json.dumps(dict(frame=index, width=image.shape[1], height=image.shape[0],
                                         predictions=visible), separators=(",", ":")) + "\n")
            if scored:
                counts.update(c for c, _ in truth)
                for class_id, score, hits in match_image(found, truth):
                    rows[class_id].append((score, hits))
            if len(times) % 100 == 0:
                print(f"Evaluated {len(times)} frames", flush=True)
    if not times:
        raise ValueError("Empty input")
    report = dict(source=video.name if video else "dataset/test", source_sha256=source_hash,
                  model_sha256=digest(MODEL), onnxruntime=ort.__version__, opencv=cv2.__version__,
                  samples=len(times), detections=detections, scored=scored, score=OPERATING_SCORE,
                  score_floor_ap=SCORE_FLOOR, nms_iou=NMS_IOU, latency_ms_p50_p95=np.percentile(times,[50,95]).tolist())
    if video:
        report["sample_every_frames"] = None if annotations else period
        report["annotation_sha256"] = digest(annotations) if annotations else None
    if scored:
        metrics = [dict(**c, **summarize(rows[c["id"]], counts[c["id"]])) for c in CLASSES]
        report["per_class"] = metrics
        for metric, key in [("ap50", "map50"), ("ap50_95", "map50_95")]:
            report[key] = float(np.mean([m[metric] for m in metrics if m["support"]]))
        report["total"] = {k: sum(m[k] for m in metrics) for k in ["support","tp","fp","fn"]}
    report.update(runtime_metadata or {})
    (output / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print({k:v for k,v in report.items() if k != "per_class"}, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--video", type=Path)
    parser.add_argument("--annotations", type=Path)
    parser.add_argument("--period", type=int, default=30)
    args = parser.parse_args()
    evaluate(args.output, args.video, args.annotations, args.period)
