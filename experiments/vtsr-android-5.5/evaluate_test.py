"""Run the untouched test split once and save YOLOX/COCO metrics plus confusion data.

Run from the repository root with the experiment venv after training completes:
  .venv/Scripts/python evaluate_test.py --ckpt output/training/yolox_nano_vtsr_5_5/best_ckpt.pth
"""
from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from pathlib import Path

import numpy as np
import torch

ROOT = Path(__file__).resolve().parent
VENDOR = ROOT / "vendor" / "YOLOX"
EXP_FILE = ROOT / "exps" / "yolox_nano_vtsr.py"
sys.path.insert(0, str(VENDOR))

from yolox.exp import get_exp  # noqa: E402


def iou_xyxy(a: list[float], b: list[float]) -> float:
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    intersection = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    return intersection / max(area_a + area_b - intersection, 1e-12)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--ckpt", required=True, type=Path)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--conf", type=float, default=0.25)
    parser.add_argument("--iou", type=float, default=0.5)
    args = parser.parse_args()
    if not torch.cuda.is_available():
        raise RuntimeError("CUDA is unavailable; refusing to report evaluation as run")
    checkpoint = args.ckpt.resolve()
    if not checkpoint.is_file():
        raise FileNotFoundError(checkpoint)

    exp = get_exp(str(EXP_FILE), None)
    exp.test_conf = 0.001  # retain low-score candidates for the COCO AP calculation
    exp.nmsthre = 0.65
    exp.test_size = (640, 640)
    evaluator = exp.get_evaluator(args.batch_size, False, testdev=True, legacy=False)
    evaluator.per_class_AP = True
    evaluator.per_class_AR = True

    model = exp.get_model().cuda().eval()
    state = torch.load(checkpoint, map_location="cuda:0")
    model.load_state_dict(state["model"])
    with torch.no_grad():
        eval_results, predictions = evaluator.evaluate(
            model, distributed=False, half=True, return_outputs=True
        )
    ap, ap50, coco_summary = eval_results

    dataset = evaluator.dataloader.dataset
    category_ids = list(dataset.class_ids)
    category_names = {
        int(category_id): dataset.coco.cats[int(category_id)]["name"]
        for category_id in category_ids
    }
    target_names = [category_names[cid] for cid in category_ids]
    name_to_idx = {name: i for i, name in enumerate(target_names)}
    background = len(target_names)
    confusion = np.zeros((background + 1, background + 1), dtype=np.int64)
    gt_by_image: dict[int, list[tuple[int, list[float]]]] = defaultdict(list)
    for ann in dataset.coco.dataset["annotations"]:
        cid = int(ann["category_id"])
        x, y, w, h = map(float, ann["bbox"])
        gt_by_image[int(ann["image_id"])].append(
            (name_to_idx[category_names[cid]], [x, y, x + w, y + h])
        )

    serialized_predictions: list[dict] = []
    for image_id in dataset.coco.getImgIds():
        pred_record = predictions.get(int(image_id), {})
        pred_boxes = pred_record.get("bboxes", [])
        pred_scores = pred_record.get("scores", [])
        pred_cats = pred_record.get("categories", [])
        kept = []
        for box, score, category_id in zip(pred_boxes, pred_scores, pred_cats):
            class_index = name_to_idx[category_names[int(category_id)]]
            serialized_predictions.append({
                "image_id": int(image_id),
                "category_id": int(category_id),
                "class_name": target_names[class_index],
                "score": float(score),
                "bbox_xyxy": [float(v) for v in box],
            })
            if float(score) >= args.conf:
                kept.append((class_index, [float(v) for v in box], float(score)))

        gt = gt_by_image.get(int(image_id), [])
        candidates = sorted(
            (
                (iou_xyxy(gbox, pbox), gi, pi)
                for gi, (_, gbox) in enumerate(gt)
                for pi, (_, pbox, _) in enumerate(kept)
                if iou_xyxy(gbox, pbox) >= args.iou
            ),
            reverse=True,
        )
        matched_gt: set[int] = set()
        matched_pred: set[int] = set()
        for _, gi, pi in candidates:
            if gi in matched_gt or pi in matched_pred:
                continue
            matched_gt.add(gi)
            matched_pred.add(pi)
            confusion[gt[gi][0], kept[pi][0]] += 1
        for gi, (gt_class, _) in enumerate(gt):
            if gi not in matched_gt:
                confusion[gt_class, background] += 1
        for pi, (pred_class, _, _) in enumerate(kept):
            if pi not in matched_pred:
                confusion[background, pred_class] += 1

    per_class = {}
    for idx, name in enumerate(target_names):
        tp = int(confusion[idx, idx])
        fp = int(confusion[:, idx].sum() - tp)
        fn = int(confusion[idx, :].sum() - tp)
        per_class[name] = {
            "precision_at_conf_iou": tp / (tp + fp) if tp + fp else 0.0,
            "recall_at_conf_iou": tp / (tp + fn) if tp + fn else 0.0,
            "tp": tp,
            "fp": fp,
            "fn": fn,
        }

    out_dir = ROOT / "output" / "evaluation"
    out_dir.mkdir(parents=True, exist_ok=True)
    report = {
        "checkpoint": str(checkpoint),
        "checkpoint_sha256": __import__("hashlib").sha256(checkpoint.read_bytes()).hexdigest(),
        "dataset_split": "test",
        "num_test_images": len(dataset),
        "input_size": [640, 640],
        "prediction_confidence_for_precision_recall": args.conf,
        "match_iou_threshold": args.iou,
        "precision_recall_note": "Greedy one-to-one IoU matching; unmatched predictions/GT count as FP/FN. This is distinct from COCO AP.",
        "coco_map50_95": float(ap),
        "coco_map50": float(ap50),
        "coco_summary": coco_summary,
        "per_class_precision_recall": per_class,
        "confusion_matrix_rows_ground_truth_columns_prediction": {
            "labels": target_names + ["background"],
            "counts": confusion.tolist(),
        },
        "predictions": serialized_predictions,
    }
    (out_dir / "test-evaluation.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(json.dumps({k: v for k, v in report.items() if k != "predictions"}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
