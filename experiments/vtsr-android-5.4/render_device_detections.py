"""Render the actual last-run Android detections onto copies of test images.

This script only visualizes boxes stored in output/device-benchmark-report.json;
it does not run inference or invent detections.
"""

import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parent
REPORT = ROOT / "output" / "device-benchmark-report.json"
IMAGES = ROOT / "dataset_images"
DEST = ROOT / "output" / "annotated"


def get_font(size: int) -> ImageFont.ImageFont:
    candidates = [
        Path("C:/Windows/Fonts/arial.ttf"),
        Path("C:/Windows/Fonts/segoeui.ttf"),
    ]
    for font_path in candidates:
        if font_path.exists():
            return ImageFont.truetype(str(font_path), size)
    return ImageFont.load_default(size=size)


def main() -> None:
    report = json.loads(REPORT.read_text(encoding="utf-8-sig"))
    DEST.mkdir(parents=True, exist_ok=True)
    font = get_font(15)

    for case in report["test_images"]:
        image_path = IMAGES / case["image"]
        image = Image.open(image_path).convert("RGB")
        draw = ImageDraw.Draw(image)
        detections = case["detections_last_measured_run"]

        for detection in detections:
            x1, y1, x2, y2 = detection["box_xyxy"]
            box = (round(x1), round(y1), round(x2), round(y2))
            label = f'{detection["class_code"]} {detection["confidence"]:.3f}'
            draw.rectangle(box, outline=(255, 64, 64), width=3)
            text_box = draw.textbbox((box[0], max(0, box[1] - 21)), label, font=font)
            draw.rectangle(text_box, fill=(255, 64, 64))
            draw.text((box[0], max(0, box[1] - 21)), label, fill=(255, 255, 255), font=font)

        if not detections:
            draw.rectangle((8, 8, 190, 34), fill=(40, 40, 40))
            draw.text((14, 12), "NO DETECTIONS", fill=(255, 255, 255), font=font)

        image.save(DEST / f'{Path(case["image"]).stem}_android.jpg', quality=95)

    (DEST / "README.txt").write_text(
        "These copies render detections_last_measured_run from the actual Android "
        "report. Red boxes show model outputs; text is model class code and confidence. "
        "No detections are written as NO DETECTIONS. See ../device-benchmark-report.json "
        "for exact coordinates, class IDs, thresholds, ground truth, and latency.\n",
        encoding="utf-8",
    )
    print(f"Rendered {len(report['test_images'])} annotated images.")


if __name__ == "__main__":
    main()
