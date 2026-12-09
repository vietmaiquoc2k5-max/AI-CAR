from __future__ import annotations
import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
EXPERIMENT = Path(__file__).resolve().parent
sys.path.insert(0, str(EXPERIMENT / '.python-deps'))
import onnxruntime as ort
import yaml
from ultralytics import YOLO

MODEL_PATH = EXPERIMENT / 'best.onnx'
DATA_PATH = EXPERIMENT / 'data.yaml'
TEST_DIR = ROOT / 'experiments' / 'vtsr-android-5.4' / 'dataset_images'
OUT_DIR = EXPERIMENT / 'output' / 'pc-inference'
CASES = ['P-102_1010.jpg', 'speed_40_0468.jpg', 'speed_50_2914.jpg', 'speed_60_6418.jpg', 'speed_80_3715.jpg', 'STOP_3478.jpg', 'NO_SIGN_1705.jpg']
TARGET_IDS = {0, 2, 12, 39, 41, 64}


def iou(a: list[float], b: list[float]) -> float:
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    return inter / (area_a + area_b - inter) if area_a + area_b > inter else 0.0


def read_gt(label_path: Path, width: int, height: int) -> list[dict]:
    items = []
    if not label_path.exists():
        return items
    for row in label_path.read_text(encoding='utf-8').splitlines():
        values = row.split()
        if len(values) != 5:
            continue
        cls, cx, cy, w, h = int(float(values[0])), *map(float, values[1:])
        items.append({'class_id': cls, 'box': [(cx - w / 2) * width, (cy - h / 2) * height, (cx + w / 2) * width, (cy + h / 2) * height]})
    return items


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    data = yaml.safe_load(DATA_PATH.read_text(encoding='utf-8'))
    names = {int(k): str(v) for k, v in data['names'].items()}
    session = ort.InferenceSession(str(MODEL_PATH), providers=['CPUExecutionProvider'])
    input_info = session.get_inputs()[0]
    output_info = session.get_outputs()[0]
    print('ONNX Runtime', ort.__version__, 'providers', session.get_providers())
    print('Input', input_info.name, input_info.type, input_info.shape)
    print('Output', output_info.name, output_info.type, output_info.shape)
    print('Model metadata', session.get_modelmeta().custom_metadata_map)

    model = YOLO(str(MODEL_PATH), task='detect', verbose=False)
    model_names = {int(k): str(v) for k, v in model.names.items()}
    if len(names) != 82 or model_names != names:
        raise RuntimeError(f'Class map mismatch: YAML={len(names)}, ONNX={len(model_names)}')
    image_paths = [TEST_DIR / name for name in CASES]
    missing = [str(p) for p in image_paths if not p.is_file()]
    if missing:
        raise FileNotFoundError(missing)
    started = time.perf_counter()
    results = []
    for image_path in image_paths:
        one_result = model.predict(
            source=str(image_path), imgsz=640, batch=1, conf=0.25,
            device='cpu', verbose=False, save=True, project=str(OUT_DIR), name='annotated', exist_ok=True,
        )
        results.append(one_result[0])
    wall_ms = (time.perf_counter() - started) * 1000

    report_cases = []
    total_tp = total_fp = total_fn = 0
    inference_ms = []
    for image_path, result in zip(image_paths, results):
        height, width = result.orig_shape
        gt = read_gt(image_path.with_suffix('.txt'), width, height)
        pred_rows = []
        for box in result.boxes:
            cls = int(box.cls.item())
            coords = [float(v) for v in box.xyxy[0].tolist()]
            pred_rows.append({'class_id': cls, 'name': names[cls], 'confidence': float(box.conf.item()), 'xyxy': [round(v, 2) for v in coords]})
        target_gt = [g for g in gt if g['class_id'] in TARGET_IDS]
        target_pred = [p for p in pred_rows if p['class_id'] in TARGET_IDS]
        matched_gt: set[int] = set()
        matched_pred: set[int] = set()
        for pi, pred in enumerate(sorted(target_pred, key=lambda p: p['confidence'], reverse=True)):
            original_index = target_pred.index(pred)
            options = [(iou(pred['xyxy'], truth['box']), gi) for gi, truth in enumerate(target_gt) if gi not in matched_gt and truth['class_id'] == pred['class_id']]
            if options:
                best_iou, gi = max(options)
                if best_iou >= 0.5:
                    matched_gt.add(gi)
                    matched_pred.add(original_index)
        tp = len(matched_gt)
        fp = len(target_pred) - len(matched_pred)
        fn = len(target_gt) - tp
        total_tp += tp; total_fp += fp; total_fn += fn
        speed = {k: float(v) for k, v in result.speed.items()}
        inference_ms.append(speed.get('inference', 0.0))
        report_cases.append({
            'image': image_path.name,
            'ground_truth_target_signs': [{'class_id': g['class_id'], 'name': names[g['class_id']], 'xyxy': [round(v, 2) for v in g['box']]} for g in target_gt],
            'predictions_of_target_classes': target_pred,
            'target_tp_iou50': tp, 'target_fp': fp, 'target_fn': fn,
            'speed_ms': speed,
            'annotated_image': str((OUT_DIR / 'annotated' / image_path.name).relative_to(ROOT)),
        })
    summary = {
        'model': str(MODEL_PATH.relative_to(ROOT)), 'input_tensor': {'name': input_info.name, 'type': input_info.type, 'shape': input_info.shape},
        'output_tensor': {'name': output_info.name, 'type': output_info.type, 'shape': output_info.shape},
        'providers': session.get_providers(), 'class_count': len(names),
        'target_class_map': {str(i): names[i] for i in sorted(TARGET_IDS)},
        'threshold_confidence': 0.25, 'target_match_iou': 0.5, 'test_image_count': len(CASES),
        'target_tp': total_tp, 'target_fp': total_fp, 'target_fn': total_fn,
        'wall_ms_for_7_images': wall_ms, 'mean_reported_inference_ms_per_image': sum(inference_ms) / len(inference_ms),
        'cases': report_cases,
    }
    (OUT_DIR / 'report.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding='utf-8')
    lines = [
        '# YOLO11s Vietnam sign model: PC inference', '',
        '- Runtime: ONNX Runtime ' + ort.__version__ + ' CPUExecutionProvider',
        f"- Input: `{input_info.name}` {input_info.type} {input_info.shape}",
        f"- Output: `{output_info.name}` {output_info.type} {output_info.shape}",
        f'- Classes: {len(names)}; confidence threshold 0.25; match IoU 0.50',
        f'- Seven held-out dataset test images: target TP {total_tp}, FP {total_fp}, FN {total_fn}',
        f'- Batch-1 pipeline wall time: {wall_ms:.1f} ms for {len(CASES)} images; mean ONNX inference (Ultralytics reported): {sum(inference_ms)/len(inference_ms):.1f} ms/image', '',
        '| Image | Ground truth target | Target detections | TP / FP / FN | Inference ms |',
        '|---|---|---|---|---:|',
    ]
    for case in report_cases:
        gt_names = ', '.join(g['name'] for g in case['ground_truth_target_signs']) or 'none'
        pred_names = ', '.join(f"{p['name']} ({p['confidence']:.2f})" for p in case['predictions_of_target_classes']) or 'none'
        lines.append(f"| {case['image']} | {gt_names} | {pred_names} | {case['target_tp_iou50']} / {case['target_fp']} / {case['target_fn']} | {case['speed_ms'].get('inference', 0.0):.1f} |")
    (OUT_DIR / 'report.md').write_text('\n'.join(lines) + '\n', encoding='utf-8')
    print(json.dumps(summary, ensure_ascii=False, indent=2))

if __name__ == '__main__':
    main()
