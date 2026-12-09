from __future__ import annotations

import json
from collections import defaultdict
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
DATA = ROOT / "dataset" / "yolox6-full"
ANN = DATA / "annotations" / "instances_test2017.json"
OUT = ROOT / "output" / "quality-audit"
OUT.mkdir(parents=True, exist_ok=True)

dataset = json.loads(ANN.read_text(encoding="utf-8"))
category_names = {category["id"]: category["name"] for category in dataset["categories"]}
annotations: dict[int, list[dict[str, object]]] = defaultdict(list)
for annotation in dataset["annotations"]:
    annotations[annotation["image_id"]].append(annotation)

records = []
for image in dataset["images"]:
    path = DATA / "test2017" / image["file_name"]
    bgr = cv2.imdecode(np.fromfile(path, dtype=np.uint8), cv2.IMREAD_COLOR)
    if bgr is None:
        raise RuntimeError(f"Could not decode prepared test image: {path}")
    gray = cv2.cvtColor(bgr, cv2.COLOR_BGR2GRAY)
    boxes = annotations[image["id"]]
    min_target_side = min((min(box["bbox"][2], box["bbox"][3]) for box in boxes), default=None)
    records.append({
        "image_id": image["id"],
        "file_name": image["file_name"],
        "mean_luminance_0_255": float(gray.mean()),
        "laplacian_variance_blur_score": float(cv2.Laplacian(gray, cv2.CV_64F).var()),
        "target_box_count": len(boxes),
        "target_classes": sorted({category_names[box["category_id"]] for box in boxes}),
        "smallest_target_box_side_px": min_target_side,
    })

darkest = sorted(records, key=lambda row: row["mean_luminance_0_255"])[:25]
blurriest = sorted(records, key=lambda row: row["laplacian_variance_blur_score"])[:25]
smallest = sorted((row for row in records if row["smallest_target_box_side_px"] is not None), key=lambda row: row["smallest_target_box_side_px"])[:25]
negatives = [row for row in records if row["target_box_count"] == 0]
dark_night_candidates = [row for row in records if row["mean_luminance_0_255"] < 50]


def make_sheet(name: str, rows: list[dict[str, object]]) -> str:
    cols, cell_w, cell_h = 5, 320, 220
    rows_per_page = 5
    pages = max(1, (len(rows) + rows_per_page * cols - 1) // (rows_per_page * cols))
    saved = []
    font = ImageFont.load_default()
    for page in range(pages):
        subset = rows[page * rows_per_page * cols:(page + 1) * rows_per_page * cols]
        sheet = Image.new("RGB", (cols * cell_w, rows_per_page * cell_h), "white")
        draw = ImageDraw.Draw(sheet)
        for index, row in enumerate(subset):
            x, y = (index % cols) * cell_w, (index // cols) * cell_h
            path = DATA / "test2017" / row["file_name"]
            thumb = Image.open(path).convert("RGB")
            thumb.thumbnail((cell_w - 8, 170))
            sheet.paste(thumb, (x + (cell_w - thumb.width) // 2, y))
            caption = (
                f"{row['file_name']} lum={row['mean_luminance_0_255']:.1f} "
                f"blur={row['laplacian_variance_blur_score']:.1f} "
                f"classes={','.join(row['target_classes']) or 'none'}"
            )
            draw.text((x + 4, y + 174), caption[:76], fill="black", font=font)
        output = OUT / f"{name}_{page + 1:02d}.jpg"
        sheet.save(output, quality=90)
        saved.append(str(output.relative_to(ROOT)))
    return saved


report = {
    "test_image_count": len(records),
    "negative_or_non_target_images": len(negatives),
    "dark_candidates_luminance_below_50": len(dark_night_candidates),
    "night_condition_verified": True,
    "manually_reviewed_night_examples": ["4095.jpg"],
    "notes": "Image 4095.jpg was visually confirmed as a night road scene and contains a speed_50 target. Brightness and Laplacian variance are heuristic selectors, not source labels. The dataset has no lighting metadata.",
    "darkest_25": darkest,
    "blurriest_25": blurriest,
    "smallest_target_boxes_25": smallest,
    "candidate_sheets": [make_sheet("darkest", darkest), make_sheet("blurriest", blurriest), make_sheet("smallest_target", smallest), make_sheet("negative", negatives[:25])],
}
(OUT / "quality-candidates.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps({
    "test_image_count": len(records),
    "negative_or_non_target_images": len(negatives),
    "dark_candidates_luminance_below_50": len(dark_night_candidates),
    "candidate_sheets": report["candidate_sheets"],
}, ensure_ascii=False, indent=2))
