import csv
import json
import os
import zipfile
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict

import cv2
import numpy as np
import onnxruntime as ort

STATES = ["RED", "YELLOW", "GREEN", "UNKNOWN"]
S2TLD_ZIP = r"C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip"
VN_ZIP = "experiments/vtsr-android-5.5/traffic-sign-detection-vietnam.zip"
VN_SPLIT = "experiments/signs-6.4.2/split.json"
HSV_CSV = "experiments/traffic-lights-6.4/output/s2tld-hsv-predictions.csv"
OUT_DIR = "experiments/traffic-lights-6.5/output"
os.makedirs(OUT_DIR, exist_ok=True)


def s2tld_gt(raw: str):
    r = raw.strip().lower()
    if r == "red":
        return "RED"
    if r == "yellow":
        return "YELLOW"
    if r == "green":
        return "GREEN"
    if r in ("off", "wait on", "wait_on", "wait-on"):
        return "UNKNOWN"
    return None


def softmax(logits):
    x = logits - np.max(logits)
    e = np.exp(x)
    return e / np.sum(e)


def compute_metrics(pairs):
    cm = [[0] * 4 for _ in range(4)]
    for gt, pred in pairs:
        cm[STATES.index(gt)][STATES.index(pred)] += 1
    total = len(pairs)
    correct = sum(cm[i][i] for i in range(4))
    per_state = {}
    f1s = []
    for i, st in enumerate(STATES):
        sup = sum(cm[i])
        pred_n = sum(cm[r][i] for r in range(4))
        tp = cm[i][i]
        prec = tp / pred_n if pred_n else 0.0
        rec = tp / sup if sup else 0.0
        f1 = (2 * prec * rec / (prec + rec)) if (prec + rec) else 0.0
        if sup > 0:
            f1s.append(f1)
        per_state[st] = {
            "support": sup,
            "predicted": pred_n,
            "tp": tp,
            "precision": round(prec, 4),
            "recall": round(rec, 4),
            "f1": round(f1, 4),
        }
    return {
        "total": total,
        "accuracy": round(correct / total, 4) if total else 0.0,
        "macro_f1": round(float(np.mean(f1s)), 4) if f1s else 0.0,
        "confusion_matrix": {"states": STATES, "rows_gt_cols_pred": cm},
        "per_state": per_state,
    }


def load_s2tld():
    z = zipfile.ZipFile(S2TLD_ZIP)
    xmls = sorted([n for n in z.namelist() if n.endswith(".xml")])
    imgs = {n.rsplit("/", 1)[-1].rsplit(".", 1)[0]: n for n in z.namelist() if n.lower().endswith((".jpg", ".png"))}
    items = []
    for xn in xmls:
        root = ET.fromstring(z.read(xn))
        stem = xn.rsplit("/", 1)[-1].rsplit(".", 1)[0]
        im = cv2.imdecode(np.frombuffer(z.read(imgs[stem]), np.uint8), cv2.IMREAD_COLOR)
        H, W = im.shape[:2]
        for obj in root.findall("object"):
            raw = obj.find("name").text.strip()
            gt = s2tld_gt(raw)
            if gt is None:
                continue
            bb = obj.find("bndbox")
            x1, y1, x2, y2 = [int(bb.find(t).text) for t in ("xmin", "ymin", "xmax", "ymax")]
            x1, y1, x2, y2 = max(0, x1), max(0, y1), min(W, x2), min(H, y2)
            if x2 <= x1 or y2 <= y1:
                continue
            crop = im[y1:y2, x1:x2]
            hsv = cv2.cvtColor(crop, cv2.COLOR_BGR2HSV)
            mean_v = float(hsv[:, :, 2].mean())
            w, h = x2 - x1, y2 - y1
            size_bin = "small_<20px" if min(w, h) < 20 else ("medium_20_39px" if min(w, h) < 40 else "large_>=40px")
            orient = "vertical" if h > w * 1.2 else ("horizontal" if w > h * 1.2 else "square")
            items.append({
                "source": "s2tld",
                "image": imgs[stem],
                "raw_label": raw.lower(),
                "gt": gt,
                "im": im,
                "box": (x1, y1, x2, y2),
                "crop": crop,
                "size_bin": size_bin,
                "orient": orient,
                "mean_v": mean_v,
                "dark": mean_v < 70.0,
            })
    return items


def load_vn_test():
    split = json.load(open(VN_SPLIT, encoding="utf-8"))
    keep = set(split["keep"])
    z = zipfile.ZipFile(VN_ZIP)
    test_imgs = {n.rsplit("/", 1)[-1]: n for n in z.namelist() if n.lower().endswith((".jpg", ".png")) and "/test/" in n}
    test_lbls = {n.rsplit("/", 1)[-1]: n for n in z.namelist() if n.endswith(".txt") and "/test/" in n}
    items = []
    for img_name in sorted(keep):
        stem = img_name.rsplit(".", 1)[0] + ".txt"
        ip = test_imgs.get(img_name)
        lp = test_lbls.get(stem)
        if not ip or not lp:
            continue
        lines = [ln.strip() for ln in z.read(lp).decode("utf-8", "ignore").splitlines() if ln.strip()]
        tl_lines = [ln.split() for ln in lines if ln.split()[0] in ("54", "55")]
        if not tl_lines:
            continue
        im = cv2.imdecode(np.frombuffer(z.read(ip), np.uint8), cv2.IMREAD_COLOR)
        H, W = im.shape[:2]
        for p in tl_lines:
            cls_id = int(p[0])
            cx, cy, bw, bh = map(float, p[1:5])
            x1 = max(0, int(round((cx - bw / 2) * W)))
            y1 = max(0, int(round((cy - bh / 2) * H)))
            x2 = min(W, int(round((cx + bw / 2) * W)))
            y2 = min(H, int(round((cy + bh / 2) * H)))
            if x2 <= x1 or y2 <= y1:
                continue
            crop = im[y1:y2, x1:x2]
            mean_v = float(cv2.cvtColor(crop, cv2.COLOR_BGR2HSV)[:, :, 2].mean())
            w, h = x2 - x1, y2 - y1
            gt = "GREEN" if cls_id == 54 else "RED"
            size_bin = "small_<20px" if min(w, h) < 20 else ("medium_20_39px" if min(w, h) < 40 else "large_>=40px")
            orient = "vertical" if h > w * 1.2 else ("horizontal" if w > h * 1.2 else "square")
            items.append({
                "source": "vn_test",
                "image": img_name,
                "raw_label": "Green Light" if cls_id == 54 else "Red Light",
                "gt": gt,
                "im": im,
                "box": (x1, y1, x2, y2),
                "crop": crop,
                "size_bin": size_bin,
                "orient": orient,
                "mean_v": mean_v,
                "dark": mean_v < 70.0,
            })
    return items


# Load models
sess_aw = ort.InferenceSession("experiments/traffic-lights-6.5/models/autoware/traffic_light_classifier_mobilenetv2_batch_1.onnx", providers=["CPUExecutionProvider"])
aw_labels = [l.strip() for l in open("experiments/traffic-lights-6.5/models/autoware/lamp_labels.txt", encoding="utf-8")]
aw_mean = np.array([123.675, 116.28, 103.53], np.float32)
aw_std = np.array([58.395, 57.12, 57.375], np.float32)

sess_uk = ort.InferenceSession("experiments/traffic-lights-6.5/models/uk-yolo11/cls-litstate5-v4-s-128.onnx", providers=["CPUExecutionProvider"])
# {0: 'amber', 1: 'green', 2: 'none_lit', 3: 'red', 4: 'red_amber'}
uk_map = {0: "YELLOW", 1: "GREEN", 2: "UNKNOWN", 3: "RED", 4: "RED"}

sess_mv3 = ort.InferenceSession("experiments/traffic-lights-6.5/models/mobilenetv3-mit/tl_classifier.onnx", providers=["CPUExecutionProvider"])
mv3_map = {0: "GREEN", 1: "RED", 2: "YELLOW"}
mv3_mean = np.array([0.485, 0.456, 0.406], np.float32)
mv3_std = np.array([0.229, 0.224, 0.225], np.float32)


def pred_aw(crop, mode="rgb_pad", conf_gate=0.0):
    c = crop
    if mode == "rgb_pad_rot90" and c.shape[0] > c.shape[1] * 1.2:
        c = cv2.rotate(c, cv2.ROTATE_90_COUNTERCLOCKWISE)
    if mode in ("rgb_pad", "rgb_pad_rot90"):
        s = 224.0 / max(c.shape[:2])
        c2 = cv2.resize(c[:, :, ::-1], (max(1, round(c.shape[1] * s)), max(1, round(c.shape[0] * s))))
        inp = np.full((224, 224, 3), 114, np.float32)
        oy, ox = (224 - c2.shape[0]) // 2, (224 - c2.shape[1]) // 2
        inp[oy:oy + c2.shape[0], ox:ox + c2.shape[1]] = c2
    else:
        inp = cv2.resize(c[:, :, ::-1], (224, 224), interpolation=cv2.INTER_LINEAR).astype(np.float32)
    x = ((inp - aw_mean) / aw_std).transpose(2, 0, 1)[None]
    # Autoware ONNX model already ends with Softmax (outputs sum to 1.0).
    probs = sess_aw.run(None, {"input": x})[0][0]
    idx = int(np.argmax(probs))
    conf = float(probs[idx])
    lbl = aw_labels[idx]
    if conf < conf_gate or lbl == "unknown":
        return "UNKNOWN", conf, lbl
    if "red" in lbl:
        return "RED", conf, lbl
    if "yellow" in lbl:
        return "YELLOW", conf, lbl
    if "green" in lbl:
        return "GREEN", conf, lbl
    return "UNKNOWN", conf, lbl


def pred_uk(im, box, conf_gate=0.0):
    x1, y1, x2, y2 = box
    pad = 0.25 * max(x2 - x1, y2 - y1)
    H, W = im.shape[:2]
    c = im[max(0, round(y1 - pad)):min(H, round(y2 + pad)), max(0, round(x1 - pad)):min(W, round(x2 + pad))]
    if c.size == 0:
        return "UNKNOWN", 0.0, "empty"
    s = 128.0 / max(c.shape[:2])
    c2 = cv2.resize(c, (max(1, round(c.shape[1] * s)), max(1, round(c.shape[0] * s))),
                    interpolation=cv2.INTER_AREA if s < 1 else cv2.INTER_CUBIC)
    out = np.full((128, 128, 3), 114, np.uint8)
    oy, ox = (128 - c2.shape[0]) // 2, (128 - c2.shape[1]) // 2
    out[oy:oy + c2.shape[0], ox:ox + c2.shape[1]] = c2
    x = (out[:, :, ::-1].astype(np.float32) / 255.0).transpose(2, 0, 1)[None]
    probs = sess_uk.run(None, {"images": x})[0][0]
    idx = int(np.argmax(probs))
    conf = float(probs[idx])
    if conf < conf_gate:
        return "UNKNOWN", conf, f"low_conf({idx})"
    return uk_map[idx], conf, str(idx)


def pred_mv3(crop, conf_gate=0.70):
    rgb = cv2.resize(crop[:, :, ::-1], (224, 224), interpolation=cv2.INTER_LINEAR).astype(np.float32) / 255.0
    x = ((rgb - mv3_mean) / mv3_std).transpose(2, 0, 1)[None]
    probs = softmax(sess_mv3.run(None, {"input": x})[0][0])
    idx = int(np.argmax(probs))
    conf = float(probs[idx])
    if conf < conf_gate:
        return "UNKNOWN", conf, str(idx)
    return mv3_map[idx], conf, str(idx)


s2tld = load_s2tld()
vn_test = load_vn_test()
print(f"Loaded S2TLD={len(s2tld)}, VN_test={len(vn_test)}")

# Baseline HSV from Phase 6.4 CSV
hsv_pairs = []
with open(HSV_CSV, encoding="utf-8") as f:
    for row in csv.reader(f):
        if len(row) >= 3 and row[1] in STATES and row[2] in STATES:
            hsv_pairs.append((row[1], row[2]))

models = {
    "hsv_baseline_phase64": None,
    "autoware_mv2_resize_raw": lambda it: pred_aw(it["crop"], "rgb_resize", 0.0)[0],
    "autoware_mv2_pad114_raw": lambda it: pred_aw(it["crop"], "rgb_pad", 0.0)[0],
    "autoware_mv2_pad114_rot90": lambda it: pred_aw(it["crop"], "rgb_pad_rot90", 0.0)[0],
    "autoware_mv2_pad114_rot90_g60": lambda it: pred_aw(it["crop"], "rgb_pad_rot90", 0.60)[0],
    "autoware_mv2_pad114_rot90_g70": lambda it: pred_aw(it["crop"], "rgb_pad_rot90", 0.70)[0],
    "mobilenetv3_mit_gate70": lambda it: pred_mv3(it["crop"], 0.70)[0],
    "uk_yolo11s_cls128_raw": lambda it: pred_uk(it["im"], it["box"], 0.0)[0],
    "uk_yolo11s_cls128_gate55": lambda it: pred_uk(it["im"], it["box"], 0.55)[0],
}

report = {"s2tld": {}, "vn_test": {}, "s2tld_subgroups": {}, "s2tld_off_vs_waiton": {}}
if len(hsv_pairs) == len(s2tld):
    report["s2tld"]["hsv_baseline_phase64"] = compute_metrics(hsv_pairs)

for ds_name, items in [("s2tld", s2tld), ("vn_test", vn_test)]:
    for mname, fn in models.items():
        if fn is None:
            continue
        pairs = []
        sub_orient = defaultdict(list)
        sub_size = defaultdict(list)
        sub_dark = defaultdict(list)
        sub_raw_unk = defaultdict(list)
        for it in items:
            p = fn(it)
            pairs.append((it["gt"], p))
            if ds_name == "s2tld":
                sub_orient[it["orient"]].append((it["gt"], p))
                sub_size[it["size_bin"]].append((it["gt"], p))
                sub_dark["dark_v<70" if it["dark"] else "normal_v>=70"].append((it["gt"], p))
                if it["raw_label"] in ("off", "wait_on", "wait on"):
                    sub_raw_unk[it["raw_label"]].append(p)
        report[ds_name][mname] = compute_metrics(pairs)
        if ds_name == "s2tld":
            report["s2tld_subgroups"][mname] = {
                "orient": {k: compute_metrics(v)["accuracy"] for k, v in sub_orient.items()},
                "size": {k: compute_metrics(v)["accuracy"] for k, v in sub_size.items()},
                "lighting": {k: compute_metrics(v)["accuracy"] for k, v in sub_dark.items()},
            }
            report["s2tld_off_vs_waiton"][mname] = {k: dict(Counter(v)) for k, v in sub_raw_unk.items()}

with open(os.path.join(OUT_DIR, "crop_eval_report.json"), "w", encoding="utf-8") as f:
    json.dump(report, f, indent=2)

print("=== S2TLD SUMMARY ===")
for k, v in report["s2tld"].items():
    ps = v["per_state"]
    print(f"{k:28s}: acc={v['accuracy']:.4f} macroF1={v['macro_f1']:.4f} R(R/Y/G/U)={ps['RED']['recall']:.3f}/{ps['YELLOW']['recall']:.3f}/{ps['GREEN']['recall']:.3f}/{ps['UNKNOWN']['recall']:.3f}")
print("=== VN TEST SPLIT (86 crops) ===")
for k, v in report["vn_test"].items():
    ps = v["per_state"]
    print(f"{k:28s}: acc={v['accuracy']:.4f} R_red={ps['RED']['recall']:.3f} R_green={ps['GREEN']['recall']:.3f} P_red={ps['RED']['precision']:.3f} P_green={ps['GREEN']['precision']:.3f}")
