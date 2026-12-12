"""Offline-only hybrid traffic light experiment. Run from repository root."""
import time
import adapters as a
import numpy as np


def merge(proposals, width, height, threshold=0.45):
    valid = []
    for p in proposals:
        if not np.isfinite(p[:5]).all() or not 0 <= p[4] <= 1:
            continue
        x1, y1, x2, y2 = p[:4]
        b = (max(0., x1), max(0., y1), min(float(width), x2), min(float(height), y2), p[4], p[5])
        if b[2] > b[0] and b[3] > b[1]:
            valid.append(b)
    return a.nms(valid, threshold)


def fresh(source, session, stamp_ms, now_ms, active_source, active_session, ttl_ms=1500):
    return source == active_source and session == active_session and 0 <= now_ms - stamp_ms <= ttl_ms


class Hybrid:
    def __init__(self):
        opts = a.ort.SessionOptions()
        opts.intra_op_num_threads = 4
        opts.inter_op_num_threads = 1
        def session(path):
            return a.ort.InferenceSession(path, opts, providers=['CPUExecutionProvider'])
        a.vn_y11 = session('experiments/pretrained/yolo11s-vietnam/best.onnx')
        a.vn_y11_in = a.vn_y11.get_inputs()[0].name
        a.aw_cls = session('experiments/traffic-lights-6.5/models/autoware/traffic_light_classifier_mobilenetv2_batch_1.onnx')
        with open('experiments/traffic-lights-6.5/models/autoware/lamp_labels.txt', encoding='utf-8') as f:
            a.aw_labels = [line.strip() for line in f]
        a.aw_mean = np.array([123.675,116.28,103.53],np.float32)
        a.aw_std = np.array([58.395,57.12,57.375],np.float32)
        a.yolo26 = a.litert.Interpreter(model_path='app/src/main/assets/yolo26n_w8a32.tflite', num_threads=4)
        a.yolo26.allocate_tensors()
        a.y26_in = a.yolo26.get_input_details()[0]['index']
        a.y26_out = a.yolo26.get_output_details()[0]['index']

    def detect(self, im):
        start = time.perf_counter()
        vn = a.run_vn_y11(im, .25)
        middle = time.perf_counter()
        coco = a.run_yolo26(im, .25)
        return vn, coco, [(middle-start)*1000, (time.perf_counter()-middle)*1000]

    def classify(self, im, proposals):
        h,w = im.shape[:2]
        # Cross-model/class-independent NMS BEFORE classifying; detector states ignored.
        boxes = merge(proposals, w, h)
        return [(*map(float,p[:5]), *a.classify_aw(im,p[:4],0.0)) for p in boxes]
