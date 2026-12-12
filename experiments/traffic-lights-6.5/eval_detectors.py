import json
import os
import time
import zipfile
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict

import ai_edge_litert.interpreter as litert
import cv2
import numpy as np
import onnxruntime as ort

STATES = ["RED", "YELLOW", "GREEN", "UNKNOWN"]
S2TLD_ZIP = r"C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip"
VN_ZIP = "experiments/vtsr-android-5.5/traffic-sign-detection-vietnam.zip"
VN_SPLIT = "experiments/signs-6.4.2/split.json"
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


def iou(a, b):
    iw = max(0.0, min(a[2], b[2]) - max(a[0], b[0]))
    ih = max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
    inter = iw * ih
    ua = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    ub = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    u = ua + ub - inter
    return inter / u if u > 0 else 0.0


def nms(boxes_scores_labels, iou_thresh=0.45):
    if not boxes_scores_labels:
        return []
    items = sorted(boxes_scores_labels, key=lambda x: x[4], reverse=True)
    kept = []
    for cand in items:
        if all(iou(cand[:4], k[:4]) <= iou_thresh for k in kept):
            kept.append(cand)
    return kept


def load_vn_frames():
    split = json.load(open(VN_SPLIT, encoding="utf-8"))
    keep = set(split["keep"])
    z = zipfile.ZipFile(VN_ZIP)
    test_imgs = {n.rsplit("/", 1)[-1]: n for n in z.namelist() if n.lower().endswith((".jpg", ".png")) and "/test/" in n}
    test_lbls = {n.rsplit("/", 1)[-1]: n for n in z.namelist() if n.endswith(".txt") and "/test/" in n}
    frames = []
    for img_name in sorted(keep):
        stem = img_name.rsplit(".", 1)[0] + ".txt"
        ip, lp = test_imgs.get(img_name), test_lbls.get(stem)
        if not ip or not lp:
            continue
        lines = [ln.strip().split() for ln in z.read(lp).decode("utf-8", "ignore").splitlines() if ln.strip()]
        tl = [p for p in lines if p[0] in ("54", "55")]
        if not tl:
            continue
        im = cv2.imdecode(np.frombuffer(z.read(ip), np.uint8), cv2.IMREAD_COLOR)
        H, W = im.shape[:2]
        gts = []
        for p in tl:
            cid = int(p[0])
            cx, cy, bw, bh = map(float, p[1:5])
            gts.append(([
                max(0.0, (cx - bw / 2) * W),
                max(0.0, (cy - bh / 2) * H),
                min(float(W), (cx + bw / 2) * W),
                min(float(H), (cy + bh / 2) * H),
            ], "GREEN" if cid == 54 else "RED"))
        frames.append({"id": img_name, "im": im, "gts": gts})
    return frames


def load_s2tld_stratified(limit=200):
    z = zipfile.ZipFile(S2TLD_ZIP)
    xmls = sorted([n for n in z.namelist() if n.endswith(".xml")])
    imgs = {n.rsplit("/", 1)[-1].rsplit(".", 1)[0]: n for n in z.namelist() if n.lower().endswith((".jpg", ".png"))}
    step = max(1, len(xmls) // limit)
    picked = xmls[::step][:limit]
    frames = []
    for xn in picked:
        root = ET.fromstring(z.read(xn))
        stem = xn.rsplit("/", 1)[-1].rsplit(".", 1)[0]
        im = cv2.imdecode(np.frombuffer(z.read(imgs[stem]), np.uint8), cv2.IMREAD_COLOR)
        gts = []
        for obj in root.findall("object"):
            st = s2tld_gt(obj.find("name").text)
            if st is None:
                continue
            bb = obj.find("bndbox")
            box = [float(bb.find(t).text) for t in ("xmin", "ymin", "xmax", "ymax")]
            gts.append((box, st))
        if gts:
            frames.append({"id": imgs[stem], "im": im, "gts": gts})
    return frames


# Load detectors & classifiers
yolo26 = litert.Interpreter(model_path="app/src/main/assets/yolo26n_w8a32.tflite", num_threads=4)
yolo26.allocate_tensors()
y26_in = yolo26.get_input_details()[0]["index"]
y26_out = yolo26.get_output_details()[0]["index"]

tl_sess = ort.InferenceSession("experiments/traffic-lights-6.5/models/tinylens/model_quantized.onnx", providers=["CPUExecutionProvider"])
ol_nano = ort.InferenceSession("experiments/traffic-lights-6.5/models/openlenda/openlenda_nano.onnx", providers=["CPUExecutionProvider"])
ol_tiny = ort.InferenceSession("experiments/traffic-lights-6.5/models/openlenda/openlenda_tiny.onnx", providers=["CPUExecutionProvider"])
uk_det = ort.InferenceSession("experiments/traffic-lights-6.5/models/uk-yolo11/lights3-v4-s-960x1280.onnx", providers=["CPUExecutionProvider"])
uk_cls = ort.InferenceSession("experiments/traffic-lights-6.5/models/uk-yolo11/cls-litstate5-v4-s-128.onnx", providers=["CPUExecutionProvider"])
aw_cls = ort.InferenceSession("experiments/traffic-lights-6.5/models/autoware/traffic_light_classifier_mobilenetv2_batch_1.onnx", providers=["CPUExecutionProvider"])
aw_labels = [l.strip() for l in open("experiments/traffic-lights-6.5/models/autoware/lamp_labels.txt", encoding="utf-8")]
aw_mean = np.array([123.675, 116.28, 103.53], np.float32)
aw_std = np.array([58.395, 57.12, 57.375], np.float32)
vn_y11 = ort.InferenceSession("experiments/pretrained/yolo11s-vietnam/best.onnx", providers=["CPUExecutionProvider"])
vn_y11_in = vn_y11.get_inputs()[0].name


def classify_aw(im, box, conf_gate=0.0):
    H, W = im.shape[:2]
    x1, y1, x2, y2 = [int(round(v)) for v in box]
    c = im[max(0, y1):min(H, y2), max(0, x1):min(W, x2)]
    if c.size == 0:
        return "UNKNOWN", 0.0
    if c.shape[0] > c.shape[1] * 1.2:
        c = cv2.rotate(c, cv2.ROTATE_90_COUNTERCLOCKWISE)
    s = 224.0 / max(c.shape[:2])
    c2 = cv2.resize(c[:, :, ::-1], (max(1, round(c.shape[1] * s)), max(1, round(c.shape[0] * s))))
    inp = np.full((224, 224, 3), 114, np.float32)
    oy, ox = (224 - c2.shape[0]) // 2, (224 - c2.shape[1]) // 2
    inp[oy:oy + c2.shape[0], ox:ox + c2.shape[1]] = c2
    x = ((inp - aw_mean) / aw_std).transpose(2, 0, 1)[None]
    # Autoware ONNX already outputs post-softmax probabilities summing to 1.0.
    probs = aw_cls.run(None, {"input": x})[0][0]
    idx = int(np.argmax(probs))
    conf = float(probs[idx])
    lbl = aw_labels[idx]
    if conf < conf_gate or lbl == "unknown":
        return "UNKNOWN", conf
    if "red" in lbl:
        return "RED", conf
    if "yellow" in lbl:
        return "YELLOW", conf
    if "green" in lbl:
        return "GREEN", conf
    return "UNKNOWN", conf


def classify_uk(im, box, conf_gate=0.0):
    H, W = im.shape[:2]
    x1, y1, x2, y2 = box
    pad = 0.25 * max(x2 - x1, y2 - y1)
    c = im[max(0, round(y1 - pad)):min(H, round(y2 + pad)), max(0, round(x1 - pad)):min(W, round(x2 + pad))]
    if c.size == 0:
        return "UNKNOWN", 0.0
    s = 128.0 / max(c.shape[:2])
    c2 = cv2.resize(c, (max(1, round(c.shape[1] * s)), max(1, round(c.shape[0] * s))),
                    interpolation=cv2.INTER_AREA if s < 1 else cv2.INTER_CUBIC)
    out = np.full((128, 128, 3), 114, np.uint8)
    oy, ox = (128 - c2.shape[0]) // 2, (128 - c2.shape[1]) // 2
    out[oy:oy + c2.shape[0], ox:ox + c2.shape[1]] = c2
    x = (out[:, :, ::-1].astype(np.float32) / 255.0).transpose(2, 0, 1)[None]
    probs = uk_cls.run(None, {"images": x})[0][0]
    idx = int(np.argmax(probs))
    conf = float(probs[idx])
    uk_map = {0: "YELLOW", 1: "GREEN", 2: "UNKNOWN", 3: "RED", 4: "RED"}
    if conf < conf_gate:
        return "UNKNOWN", conf
    return uk_map[idx], conf


def run_yolo26(im, conf=0.25):
    H, W = im.shape[:2]
    sc = min(640.0 / W, 640.0 / H)
    nw, nh = int(round(W * sc)), int(round(H * sc))
    dx, dy = (640 - nw) // 2, (640 - nh) // 2
    can = np.full((640, 640, 3), 114, np.uint8)
    can[dy:dy + nh, dx:dx + nw] = cv2.resize(im[:, :, ::-1], (nw, nh))
    x = (can.astype(np.float32) / 255.0).transpose(2, 0, 1)[None]
    yolo26.set_tensor(y26_in, x)
    yolo26.invoke()
    raw = yolo26.get_tensor(y26_out)[0]
    s = raw[4 + 9]
    m = s >= conf
    if not np.any(m):
        return []
    b = raw[:4, m]
    mul = 640.0 if float(b.max()) <= 2.0 else 1.0
    cands = []
    for k in range(b.shape[1]):
        cx, cy, w, h = b[0, k] * mul, b[1, k] * mul, b[2, k] * mul, b[3, k] * mul
        cands.append(((cx - w / 2 - dx) / sc, (cy - h / 2 - dy) / sc, (cx + w / 2 - dx) / sc, (cy + h / 2 - dy) / sc, float(s[m][k]), "LIGHT"))
    return nms(cands)


def run_tinylens(im, conf=0.35):
    H, W = im.shape[:2]
    x = (cv2.resize(im[:, :, ::-1], (640, 640)).astype(np.float32) / 255.0).transpose(2, 0, 1)[None]
    outs = tl_sess.run(None, {"pixel_values": x})
    # Check shapes
    scores, boxes = (outs[0], outs[1]) if outs[0].shape[-1] == 2 else (outs[1], outs[0])
    sc = scores[0, :, 1] # class 1 = light
    m = sc >= conf
    cands = []
    for q in np.nonzero(m)[0]:
        cx, cy, w, h = boxes[0, q]
        cands.append(((cx - w / 2) * W, (cy - h / 2) * H, (cx + w / 2) * W, (cy + h / 2) * H, float(sc[q]), "LIGHT"))
    return nms(cands)


def run_openlenda(sess, im, conf=0.25):
    H, W = im.shape[:2]
    r = min(416.0 / H, 416.0 / W)
    nw, nh = int(W * r), int(H * r)
    pad = np.full((416, 416, 3), 114, np.float32)
    pad[:nh, :nw] = cv2.resize(im, (nw, nh))
    out = sess.run(None, {"images": pad.transpose(2, 0, 1)[None]})[0][0]
    obj = out[:, 4]
    cls_s = out[:, 5:]
    cid = np.argmax(cls_s, axis=1)
    sc = obj * cls_s[np.arange(len(out)), cid]
    m = sc >= conf
    c_map = {0: "RED", 1: "GREEN", 2: "YELLOW", 3: "UNKNOWN", 4: "GREEN", 5: "GREEN", 6: "GREEN", 7: "UNKNOWN"}
    cands = []
    for i in np.nonzero(m)[0]:
        cx, cy, w, h = out[i, :4]
        cands.append(((cx - w / 2) / r, (cy - h / 2) / r, (cx + w / 2) / r, (cy + h / 2) / r, float(sc[i]), c_map[int(cid[i])]))
    return nms(cands)


def run_uk_det(im, conf=0.25):
    H, W = im.shape[:2]
    # 960x1280 (H, W)
    sc = min(1280.0 / W, 960.0 / H)
    nw, nh = int(round(W * sc)), int(round(H * sc))
    dx, dy = (1280 - nw) // 2, (960 - nh) // 2
    can = np.full((960, 1280, 3), 114, np.uint8)
    can[dy:dy + nh, dx:dx + nw] = cv2.resize(im[:, :, ::-1], (nw, nh))
    x = (can.astype(np.float32) / 255.0).transpose(2, 0, 1)[None]
    raw = uk_det.run(None, {"images": x})[0][0] # [7, 25200]
    # class 0: signal_head, 1: ped_signal, 2: signal_back -> only use 0 (or 0,1)
    scores = raw[4:6].max(axis=0)
    m = scores >= conf
    cands = []
    for k in np.nonzero(m)[0]:
        cx, cy, w, h = raw[:4, k]
        cands.append(((cx - w / 2 - dx) / sc, (cy - h / 2 - dy) / sc, (cx + w / 2 - dx) / sc, (cy + h / 2 - dy) / sc, float(scores[k]), "HEAD"))
    return nms(cands)


def run_vn_y11(im, conf=0.25):
    H, W = im.shape[:2]
    sc = min(640.0 / W, 640.0 / H)
    nw, nh = int(round(W * sc)), int(round(H * sc))
    dx, dy = (640 - nw) // 2, (640 - nh) // 2
    can = np.full((640, 640, 3), 114, np.uint8)
    can[dy:dy + nh, dx:dx + nw] = cv2.resize(im[:, :, ::-1], (nw, nh))
    raw = vn_y11.run(None, {vn_y11_in: (can.astype(np.float32) / 255.0).transpose(2, 0, 1)[None]})[0][0]
    s54, s55 = raw[4 + 54], raw[4 + 55]
    cands = []
    for cid, s_arr, st in [(54, s54, "GREEN"), (55, s55, "RED")]:
        for k in np.nonzero(s_arr >= conf)[0]:
            cx, cy, w, h = raw[:4, k]
            cands.append(((cx - w / 2 - dx) / sc, (cy - h / 2 - dy) / sc, (cx + w / 2 - dx) / sc, (cy + h / 2 - dy) / sc, float(s_arr[k]), st))
    return nms(cands)


def score_detector(frames, fn, iou_thr=0.5):
    box_tp = box_fp = box_fn = 0
    state_tp = state_fp = state_fn = 0
    cm = [[0] * 4 for _ in range(4)]
    t0 = time.perf_counter()
    for fr in frames:
        im, gts = fr["im"], fr["gts"]
        preds = fn(im)
        # greedy match by IoU >= iou_thr
        used = set()
        for p in preds:
            best_i, best_iou = -1, 0.0
            for gi, (gb, _) in enumerate(gts):
                if gi in used:
                    continue
                val = iou(p[:4], gb)
                if val >= iou_thr and val > best_iou:
                    best_i, best_iou = gi, val
            if best_i >= 0:
                used.add(best_i)
                box_tp += 1
                gt_st = gts[best_i][1]
                pr_st = p[5]
                cm[STATES.index(gt_st)][STATES.index(pr_st)] += 1
                if gt_st == pr_st:
                    state_tp += 1
                else:
                    state_fp += 1
                    state_fn += 1
            else:
                box_fp += 1
                state_fp += 1
        miss = len(gts) - len(used)
        box_fn += miss
        state_fn += miss
    dt = time.perf_counter() - t0
    bp = box_tp / (box_tp + box_fp) if (box_tp + box_fp) else 0.0
    br = box_tp / (box_tp + box_fn) if (box_tp + box_fn) else 0.0
    sp = state_tp / (state_tp + state_fp) if (state_tp + state_fp) else 0.0
    sr = state_tp / (state_tp + state_fn) if (state_tp + state_fn) else 0.0
    sf1 = 2 * sp * sr / (sp + sr) if (sp + sr) else 0.0
    matched = sum(sum(r) for r in cm)
    cond_acc = sum(cm[i][i] for i in range(4)) / matched if matched else 0.0
    return {
        "frames": len(frames),
        "gt_boxes": sum(len(f["gts"]) for f in frames),
        "ms_per_frame": round(dt * 1000 / len(frames), 1),
        "box_tp": box_tp, "box_fp": box_fp, "box_fn": box_fn,
        "box_precision": round(bp, 4), "box_recall": round(br, 4),
        "e2e_state_tp": state_tp, "e2e_state_precision": round(sp, 4),
        "e2e_state_recall": round(sr, 4), "e2e_state_f1": round(sf1, 4),
        "matched_state_acc": round(cond_acc, 4),
        "matched_cm": cm,
    }


vn_frames = load_vn_frames()
s2_frames = load_s2tld_stratified(100)
print(f"Loaded VN frames={len(vn_frames)} (boxes={sum(len(f['gts']) for f in vn_frames)}), S2TLD subset={len(s2_frames)} (boxes={sum(len(f['gts']) for f in s2_frames)})", flush=True)


def make_two_stage(det_fn, cls_fn):
    def _run(im):
        boxes = det_fn(im)
        return [(b[0], b[1], b[2], b[3], b[4], cls_fn(im, b[:4])[0]) for b in boxes]
    return _run


def cached_detector(det_fn):
    cache = {}
    def _wrap(im):
        key = id(im)
        if key not in cache:
            cache[key] = det_fn(im)
        return cache[key]
    return _wrap


y26_cached = cached_detector(lambda im: run_yolo26(im, 0.25))
tl_cached = cached_detector(lambda im: run_tinylens(im, 0.35))
uk_cached = cached_detector(lambda im: run_uk_det(im, 0.25))

pipelines = {
    "M1_tinylens_plus_autoware_mv2_g60": make_two_stage(tl_cached, lambda im, b: classify_aw(im, b, 0.60)),
    "M1_tinylens_plus_autoware_mv2_raw": make_two_stage(tl_cached, lambda im, b: classify_aw(im, b, 0.0)),
    "M1_tinylens_plus_uk_cls128": make_two_stage(tl_cached, lambda im, b: classify_uk(im, b, 0.55)),
    "M2_openlenda_nano_416": lambda im: run_openlenda(ol_nano, im, 0.25),
    "M2_openlenda_tiny_416": lambda im: run_openlenda(ol_tiny, im, 0.25),
    "REF_yolo11s_vn_2cls": lambda im: run_vn_y11(im, 0.25),
    "M2_uk_lights3_plus_cls128": make_two_stage(uk_cached, lambda im, b: classify_uk(im, b, 0.55)),
    "M1_yolo26n_plus_autoware_mv2_raw": make_two_stage(y26_cached, lambda im, b: classify_aw(im, b, 0.0)),
    "M1_yolo26n_plus_autoware_mv2_g60": make_two_stage(y26_cached, lambda im, b: classify_aw(im, b, 0.60)),
    "M1_yolo26n_plus_uk_cls128": make_two_stage(y26_cached, lambda im, b: classify_uk(im, b, 0.55)),
}

res = {"vn_test": {}, "s2tld_100": {}}
out_file = os.path.join(OUT_DIR, "detector_eval_report.json")
for ds, frames in [("vn_test", vn_frames), ("s2tld_100", s2_frames)]:
    print(f"=== {ds} ===", flush=True)
    for name, fn in pipelines.items():
        r = score_detector(frames, fn, iou_thr=0.5)
        res[ds][name] = r
        print(f"{name:34s}: boxP={r['box_precision']:.3f} boxR={r['box_recall']:.3f} condAcc={r['matched_state_acc']:.3f} e2eF1={r['e2e_state_f1']:.3f} ({r['ms_per_frame']}ms)", flush=True)
        with open(out_file, "w", encoding="utf-8") as f:
            json.dump(res, f, indent=2)
