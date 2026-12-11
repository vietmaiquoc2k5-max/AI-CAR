"""Score the seven Android image inferences against all boxes in the fixture manifest."""
import argparse
import json
from pathlib import Path

from evaluate import CLASSES, PHASE, match_image, validate_box


def score(report):
    manifest = PHASE.parent / "pretrained/yolo11s-vietnam/android-experiment/app/src/main/assets/benchmark/manifest.json"
    expected = json.loads(manifest.read_text(encoding="utf-8"))["test_images"]
    images = {image["image"]: image for image in report["labeled_images"]}
    if len(images) != len(report["labeled_images"]) or set(images) != {item["image"] for item in expected}:
        raise ValueError("The Android report must cover every fixture exactly once")
    results = []
    for item in expected:
        image = images[item["image"]]
        w, h = image["width"], image["height"]
        predictions = []
        for det in image["detections"]:
            x1, y1, x2, y2 = det["xyxy_px"]
            class_id, box = validate_box(det["id"], [x1/w, y1/h, x2/w, y2/h])
            if det["vi"] != CLASSES[class_id]["vi"] or not 0.25 <= det["score"] <= 1:
                raise ValueError(f"Unexpected label or confidence in {item['image']}")
            predictions.append((class_id, det["score"], box))
        truth = []
        for target in item["ground_truth"]:
            cx, cy, bw, bh = target["xywh_normalized"]
            box = [max(0, cx-bw/2), max(0, cy-bh/2), min(1, cx+bw/2), min(1, cy+bh/2)]
            truth.append(validate_box(target["dataset_class_id"], box))
        tp = sum(hits[0] for _, _, hits in match_image(predictions, truth))
        results.append(dict(image=item["image"], tp=tp, fp=len(predictions)-tp, fn=len(truth)-tp))
    return dict(iou=0.5, confidence=0.25, per_image=results,
                total={key: sum(row[key] for row in results) for key in ("tp", "fp", "fn")})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    print(json.dumps(score(json.loads(args.report.read_text(encoding="utf-8-sig"))), indent=2))
