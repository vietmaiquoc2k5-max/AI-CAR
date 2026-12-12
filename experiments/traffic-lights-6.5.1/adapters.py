"""Phase 6.5 inference adapters, reused without loading unrelated models.
Provenance: ../traffic-lights-6.5/eval_detectors.py at b307af1a.
The detector class state is discarded by Hybrid; only Autoware assigns state.
"""
import json
import zipfile
import xml.etree.ElementTree as ET
import cv2
import numpy as np
import onnxruntime as ort
import ai_edge_litert.interpreter as litert

STATES = ["RED", "YELLOW", "GREEN", "UNKNOWN"]
S2TLD_ZIP = r"C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip"
VN_ZIP = "experiments/vtsr-android-5.5/traffic-sign-detection-vietnam.zip"
VN_SPLIT = "experiments/signs-6.4.2/split.json"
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
