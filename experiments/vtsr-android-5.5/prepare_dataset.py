"""Download, audit, and prepare the official dataset for YOLOX-Nano.

All 82 source labels and official splits are preserved under dataset/source.
The YOLOX COCO-format view trains six target classes. Non-target sign boxes
are omitted from the target task and act as hard negatives because the source
dataset supplies their labels. Validation/test detections on other signs count
as target-class false positives.
"""
from __future__ import annotations

import csv
import hashlib
import json
import os
import urllib.request
import zipfile
from collections import Counter, defaultdict
from pathlib import Path, PurePosixPath

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
ARCHIVE = ROOT / "traffic-sign-detection-vietnam.zip"
SOURCE_ROOT = ROOT / "dataset" / "source"
YOLOX_ROOT = ROOT / "dataset" / "yolox6-full"
OUTPUT = ROOT / "output" / "dataset-audit"
URL = (
    "https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam/"
    "resolve/main/traffic-sign-detection-vietnam.zip"
)
EXPECTED_BYTES = 904_774_951
CLASS_MAP = ROOT.parent / "vtsr-android-5.4" / "classid.csv"
TARGETS = [
    (2, "speed_40"),
    (39, "speed_50"),
    (12, "speed_60"),
    (41, "speed_80"),
    (64, "stop"),
    (0, "no_entry"),
]
SPLITS = ("train", "val", "test")
IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png"}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def label_for(image_path: Path) -> Path:
    return image_path.parent.parent / "labels" / f"{image_path.stem}.txt"


def download_archive() -> None:
    if ARCHIVE.exists() and ARCHIVE.stat().st_size == EXPECTED_BYTES:
        return
    partial = ARCHIVE.with_suffix(".zip.part")
    request = urllib.request.Request(URL, method="HEAD")
    with urllib.request.urlopen(request, timeout=60) as response:
        length = int(response.headers.get("Content-Length", "0"))
    if length != EXPECTED_BYTES:
        raise RuntimeError(f"Official archive size changed: expected {EXPECTED_BYTES}, got {length}")
    urllib.request.urlretrieve(URL, partial)
    if partial.stat().st_size != EXPECTED_BYTES:
        raise RuntimeError(f"Incomplete download: {partial.stat().st_size} bytes")
    partial.replace(ARCHIVE)


def safe_member(name: str) -> Path | None:
    parts = PurePosixPath(name).parts
    if not parts or parts[0] != "dataset" or ".." in parts or name.startswith("/"):
        return None
    if len(parts) != 4 or parts[1] not in SPLITS or parts[2] not in {"images", "labels"}:
        return None
    suffix = Path(parts[-1]).suffix.lower()
    if parts[2] == "images" and suffix not in IMAGE_SUFFIXES:
        return None
    if parts[2] == "labels" and suffix != ".txt":
        return None
    return Path(*parts)


def read_classes() -> tuple[list[dict[str, str]], dict[int, int]]:
    with CLASS_MAP.open(encoding="utf-8-sig", newline="") as source:
        rows = sorted(csv.DictReader(source), key=lambda row: int(row["ID"]))
    if len(rows) != 82 or [int(row["ID"]) for row in rows] != list(range(82)):
        raise RuntimeError("The checked-in dataset class map is not the expected contiguous 82-class map")
    target_index = {source_id: index for index, (source_id, _) in enumerate(TARGETS)}
    actual_names = {int(row["ID"]): row["classes-en"].strip().lower() for row in rows}
    expected_names = {
        0: "no entry",
        2: "speed limit 40hm/h",
        39: "speed limit 50hm/h",
        12: "speed limit 60hm/h",
        41: "speed limit 80hm/h",
        64: "stop",
    }
    for class_id, expected in expected_names.items():
        if actual_names.get(class_id) != expected:
            raise RuntimeError(f"Source class map mismatch for id {class_id}: {actual_names.get(class_id)!r}")
    return rows, target_index


def parse_labels(path: Path, class_count: int) -> list[tuple[int, float, float, float, float]]:
    result = []
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        fields = line.split()
        if len(fields) != 5:
            raise ValueError(f"{path}:{line_number}: expected five YOLO fields")
        class_id = int(fields[0])
        cx, cy, width, height = map(float, fields[1:])
        if not 0 <= class_id < class_count:
            raise ValueError(f"{path}:{line_number}: source class id {class_id} is outside [0, {class_count})")
        if not (0 <= cx <= 1 and 0 <= cy <= 1 and 0 < width <= 1 and 0 < height <= 1):
            raise ValueError(f"{path}:{line_number}: invalid normalized box")
        if cx - width / 2 < -1e-5 or cy - height / 2 < -1e-5 or cx + width / 2 > 1.00001 or cy + height / 2 > 1.00001:
            raise ValueError(f"{path}:{line_number}: box extends beyond image bounds")
        result.append((class_id, cx, cy, width, height))
    return result


def extract_and_check_archive(class_count: int) -> tuple[dict[str, list[Path]], dict[str, object]]:
    SOURCE_ROOT.mkdir(parents=True, exist_ok=True)
    images: dict[str, list[Path]] = {split: [] for split in SPLITS}
    source_counts = {split: Counter() for split in SPLITS}
    corrupt_images = []
    invalid_annotations = []

    with zipfile.ZipFile(ARCHIVE) as archive:
        bad_member = archive.testzip()
        if bad_member:
            raise RuntimeError(f"ZIP CRC failure: {bad_member}")
        names = archive.namelist()
        name_set = set(names)
        valid_images = []
        for name in names:
            relative = safe_member(name)
            if relative is None:
                continue
            if relative.parts[2] == "images":
                parts = PurePosixPath(name).parts
                label_name = "/".join((parts[0], parts[1], "labels", PurePosixPath(name).stem + ".txt"))
                if label_name not in name_set:
                    raise RuntimeError(f"Missing annotation for {name}")
                valid_images.append((name, relative, label_name))

        for image_name, relative, label_name in valid_images:
            split = relative.parts[1]
            image_path = SOURCE_ROOT / relative
            label_relative = safe_member(label_name)
            assert label_relative is not None
            label_path = SOURCE_ROOT / label_relative
            image_path.parent.mkdir(parents=True, exist_ok=True)
            label_path.parent.mkdir(parents=True, exist_ok=True)
            image_path.write_bytes(archive.read(image_name))
            label_path.write_bytes(archive.read(label_name))
            try:
                with Image.open(image_path) as image:
                    image.verify()
                with Image.open(image_path) as image:
                    width, height = image.size
                    if width <= 0 or height <= 0:
                        raise ValueError("invalid image dimensions")
            except Exception as error:
                corrupt_images.append({"path": str(image_path.relative_to(ROOT)), "error": str(error)})
                continue
            try:
                boxes = parse_labels(label_path, class_count)
            except (ValueError, UnicodeDecodeError) as error:
                invalid_annotations.append({
                    "split": split,
                    "image": str(image_path.relative_to(SOURCE_ROOT)),
                    "label": str(label_path.relative_to(SOURCE_ROOT)),
                    "error": str(error),
                })
                continue
            for class_id, *_ in boxes:
                source_counts[split][class_id] += 1
            images[split].append(image_path)

    counts = {
        split: {str(class_id): source_counts[split][class_id] for class_id in range(class_count)}
        for split in SPLITS
    }
    return images, {"source_box_counts": counts, "corrupt_images": corrupt_images, "invalid_annotations": invalid_annotations}


def duplicate_groups(images: dict[str, list[Path]]) -> tuple[dict[str, dict[str, str]], list[dict[str, object]]]:
    records: dict[str, dict[str, str]] = {}
    grouped: dict[str, list[dict[str, str]]] = defaultdict(list)
    for split in SPLITS:
        for path in images[split]:
            digest = sha256_file(path)
            label = label_for(path)
            grouped[digest].append({"split": split, "path": str(path.relative_to(SOURCE_ROOT)), "label": str(label.relative_to(SOURCE_ROOT))})
    collisions = []
    for digest, members in grouped.items():
        if len(members) > 1:
            collisions.append({"sha256": digest, "members": members})
    collisions.sort(key=lambda item: str(item["sha256"]))
    for digest, members in grouped.items():
        # Keep one copy, preferring test, then validation, then training.
        priority = {"test": 0, "val": 1, "train": 2}
        chosen = min(members, key=lambda item: priority[item["split"]])
        records[digest] = chosen
    return records, collisions


def difference_hash(path: Path) -> int:
    with Image.open(path) as image:
        gray = image.convert("L").resize((9, 8), Image.Resampling.LANCZOS)
        pixels = gray.tobytes()
    value = 0
    for y in range(8):
        for x in range(8):
            value = (value << 1) | int(pixels[y * 9 + x] > pixels[y * 9 + x + 1])
    return value


def near_duplicate_audit(images: dict[str, list[Path]], max_distance: int = 3) -> tuple[list[dict[str, object]], set[tuple[str, str]]]:
    hashes = {split: [(path, difference_hash(path)) for path in images[split]] for split in SPLITS}
    pairs = []
    excluded: set[tuple[str, str]] = set()
    comparisons = (("train", "val"), ("train", "test"), ("val", "test"))
    for left_split, right_split in comparisons:
        for left_path, left_hash in hashes[left_split]:
            for right_path, right_hash in hashes[right_split]:
                distance = (left_hash ^ right_hash).bit_count()
                if distance <= max_distance:
                    pairs.append({
                        "split_a": left_split,
                        "image_a": str(left_path.relative_to(SOURCE_ROOT)),
                        "split_b": right_split,
                        "image_b": str(right_path.relative_to(SOURCE_ROOT)),
                        "dhash_hamming_distance": distance,
                    })
                    if left_split == "train":
                        excluded.add((left_split, str(left_path.relative_to(SOURCE_ROOT))))
                    elif right_split == "train":
                        excluded.add((right_split, str(right_path.relative_to(SOURCE_ROOT))))
                    else:
                        excluded.add((left_split, str(left_path.relative_to(SOURCE_ROOT))))
    return pairs, excluded


def coco_annotation(image_id: int, ann_id: int, class_index: int, box: tuple[int, float, float, float, float], width: int, height: int) -> dict[str, object]:
    _, cx, cy, bw, bh = box
    box_width, box_height = bw * width, bh * height
    x, y = (cx * width - box_width / 2), (cy * height - box_height / 2)
    return {
        "id": ann_id,
        "image_id": image_id,
        "category_id": class_index + 1,
        "bbox": [x, y, box_width, box_height],
        "area": box_width * box_height,
        "iscrowd": 0,
    }


def make_overlays(images: dict[str, list[Path]], rows: list[dict[str, str]], target_index: dict[int, int]) -> list[str]:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    examples: dict[int, tuple[Path, list[tuple[int, float, float, float, float]]]] = {}
    for split in SPLITS:
        for image_path in sorted(images[split]):
            boxes = parse_labels(label_for(image_path), len(rows))
            found = {target_index[class_id] for class_id, *_ in boxes if class_id in target_index}
            for class_index in found:
                examples.setdefault(class_index, (image_path, boxes))
            if len(examples) == len(TARGETS):
                break
        if len(examples) == len(TARGETS):
            break

    missing = [TARGETS[index][1] for index in range(len(TARGETS)) if index not in examples]
    if missing:
        raise RuntimeError(f"No source example found for target classes: {missing}")

    font = ImageFont.load_default()
    files = []
    for class_index, (source_id, class_name) in enumerate(TARGETS):
        path, boxes = examples[class_index]
        image = Image.open(path).convert("RGB")
        draw = ImageDraw.Draw(image)
        width, height = image.size
        for box_class, cx, cy, bw, bh in boxes:
            if box_class not in target_index:
                continue
            x0, y0 = (cx - bw / 2) * width, (cy - bh / 2) * height
            x1, y1 = (cx + bw / 2) * width, (cy + bh / 2) * height
            draw.rectangle((x0, y0, x1, y1), outline="red", width=max(2, width // 300))
            label = f"{TARGETS[target_index[box_class]][1]} [src {box_class}]"
            draw.text((x0, max(0, y0 - 13)), label, fill="yellow", font=font, stroke_width=1, stroke_fill="black")
        output_path = OUTPUT / f"{class_name}_{path.stem}.jpg"
        image.save(output_path, quality=92)
        files.append(str(output_path.relative_to(ROOT)))
    return files


def build_six_class_view(images: dict[str, list[Path]], rows: list[dict[str, str]], target_index: dict[int, int], duplicate_owners: dict[str, dict[str, str]], exact_duplicates: list[dict[str, object]], near_duplicate_exclusions: set[tuple[str, str]]) -> dict[str, object]:

    YOLOX_ROOT.mkdir(parents=True, exist_ok=True)
    image_ids = Counter()
    ann_ids = Counter()
    boxes_by_split = {split: Counter() for split in SPLITS}
    image_counts = Counter()
    excluded = {split: Counter() for split in SPLITS}
    split_json: dict[str, object] = {}
    for split in SPLITS:
        yolo_split = "train2017" if split == "train" else "val2017" if split == "val" else "test2017"
        target_images = YOLOX_ROOT / yolo_split
        target_images.mkdir(parents=True, exist_ok=True)
        coco_images = []
        annotations = []
        seen_hashes = set()
        for source_path in sorted(images[split]):
            rel_image = str(source_path.relative_to(SOURCE_ROOT))
            digest = sha256_file(source_path)
            if (split, rel_image) in near_duplicate_exclusions:
                excluded[split]["near_duplicate_across_split_dhash_le_3"] += 1
                continue
            if digest in seen_hashes:
                excluded[split]["duplicate_within_split"] += 1
                continue
            seen_hashes.add(digest)
            duplicate_owner = duplicate_owners.get(digest)
            if duplicate_owner and duplicate_owner["split"] != split:
                excluded[split]["exact_duplicate_in_other_split"] += 1
                continue

            source_label = label_for(source_path)
            boxes = parse_labels(source_label, len(rows))
            target_boxes = [box for box in boxes if box[0] in target_index]
            image_ids[split] += 1
            image_id = image_ids[split]
            target_path = target_images / source_path.name
            try:
                if target_path.exists():
                    if sha256_file(target_path) != digest:
                        raise RuntimeError(f"Existing prepared image has different bytes: {target_path}")
                else:
                    os.link(source_path, target_path)
            except FileExistsError:
                raise RuntimeError(f"Unexpected duplicate target filename: {target_path}")
            except OSError:
                import shutil
                shutil.copy2(source_path, target_path)
            with Image.open(source_path) as image:
                width, height = image.size
            coco_images.append({"id": image_id, "file_name": source_path.name, "width": width, "height": height})
            image_counts[split] += 1
            for box in target_boxes:
                source_class = box[0]
                class_index = target_index[source_class]
                ann_ids[split] += 1
                annotations.append(coco_annotation(image_id, ann_ids[split], class_index, box, width, height))
                boxes_by_split[split][class_index] += 1

        split_json[split] = {"images": coco_images, "annotations": annotations}
        ann_dir = YOLOX_ROOT / "annotations"
        ann_dir.mkdir(parents=True, exist_ok=True)
        annotation_path = ann_dir / f"instances_{yolo_split}.json"
        annotation_path.write_text(json.dumps({
            "info": {"description": "Six Vietnamese traffic-sign target classes, mapped from official dataset IDs"},
            "licenses": [{"id": 1, "name": "CC BY 4.0", "url": "https://creativecommons.org/licenses/by/4.0/"}],
            "images": coco_images,
            "annotations": annotations,
            "categories": [{"id": index + 1, "name": name, "supercategory": "traffic_sign"} for index, (_, name) in enumerate(TARGETS)],
        }, ensure_ascii=False, indent=2), encoding="utf-8")

    report = {
        "dataset": "star092304/Traffic-sign-detection-VietNam",
        "dataset_license": "CC BY 4.0 (dataset card)",
        "source_url": URL,
        "source_archive_bytes": ARCHIVE.stat().st_size,
        "source_archive_sha256": sha256_file(ARCHIVE),
        "source_class_map": "experiments/vtsr-android-5.4/classid.csv; verified against target descriptions",
        "target_mapping": [{"source_id": source_id, "source_name": rows[source_id]["classes-en"].strip(), "target_id": index, "target_code": name} for index, (source_id, name) in enumerate(TARGETS)],
        "official_split_preserved": True,
        "non_target_policy": "Source archive provides annotations for all 82 classes. Non-target boxes are omitted from the six-class task and act as hard negatives; original annotations remain under dataset/source.",
        "validation_test_policy": "Keep all valid official images; emit only six target GT boxes so detections on other signs and empty images count as false positives.",
        "image_count_by_split": dict(image_counts),
        "target_box_count_by_split": {split: {TARGETS[i][1]: boxes_by_split[split][i] for i in range(len(TARGETS))} for split in SPLITS},
        "excluded_image_reasons": {split: dict(excluded[split]) for split in SPLITS},
        "exact_duplicate_groups": exact_duplicates,
        "near_duplicate_pairs_dhash_hamming_le_3": [],
        "same_video_leakage": "Cannot be established from the published archive: no source video/sequence IDs are present. Exact and image-hash duplicates are audited; visual scene overlap still requires human review.",
        "splits": split_json,
        "class_count": len(TARGETS),
    }
    (OUTPUT / "dataset-audit.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return report


def main() -> None:
    download_archive()
    rows, target_index = read_classes()
    images, scan = extract_and_check_archive(len(rows))
    if scan["corrupt_images"]:
        print(f"Excluded {len(scan['corrupt_images'])} corrupt images; details will be included in audit.")
    if scan["invalid_annotations"]:
        print(f"Excluded {len(scan['invalid_annotations'])} images with invalid annotations; details will be included in audit.")
    duplicate_owners, exact_duplicates = duplicate_groups(images)
    near_duplicate_pairs, near_duplicate_exclusions = near_duplicate_audit(images)
    overlays = make_overlays(images, rows, target_index)
    report = build_six_class_view(images, rows, target_index, duplicate_owners, exact_duplicates, near_duplicate_exclusions)
    report["source_box_count_by_split"] = scan["source_box_counts"]
    report["corrupt_images"] = scan["corrupt_images"]
    report["invalid_annotations"] = scan["invalid_annotations"]
    report["near_duplicate_pairs_dhash_hamming_le_3"] = near_duplicate_pairs
    report["near_duplicate_exclusions"] = sorted([{"split": split, "image": path} for split, path in near_duplicate_exclusions], key=lambda item: (item["split"], item["image"]))
    report["overlay_examples_for_manual_review"] = overlays
    (OUTPUT / "dataset-audit.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({
        "images_per_split": report["image_count_by_split"],
        "target_box_count_by_split": report["target_box_count_by_split"],
        "excluded_image_reasons": report["excluded_image_reasons"],
        "exact_duplicate_group_count": len(exact_duplicates),
        "overlays": overlays,
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
