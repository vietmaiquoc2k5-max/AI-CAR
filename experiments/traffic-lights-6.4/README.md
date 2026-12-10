# Phase 6.4: traffic-light state experiment

This experiment consumes the existing YOLO26n class-9 boxes and classifies their crops with HSV color and bright-pixel evidence. It does not run another detector, train a model, or emit driving guidance. Its pure Kotlin implementation lives in `app/src/test/java/com/aidrive/assist/ai/TrafficLightClassifier.kt`, so it is available to JVM tests only; the production APK and UI remain unchanged.

## Current integration status

**Blocked: not integrated.** There is no labeled Vietnamese traffic-light image/video set in this checkout. The published Da Nang set with state labels is available only for non-commercial research by reasonable request; no author contact was made. The public S²TLD set is Chinese road imagery, so it can only provide a preliminary crop-level check and cannot clear the Vietnam localization requirement. Its maintainer GitHub identifies MIT while the linked Hugging Face copy identifies Apache-2.0; this experiment neither redistributes that archive nor any model weights.

S²TLD's high-resolution archive contains 1,222 annotated frames (XML boxes and red/yellow/green/off/wait-on states). It is a sequence of labeled frames, not an MP4. Evaluation uses the ground-truth crop, so it measures color classification only and excludes YOLO26n box misses, tracking, camera/MP4 integration, and on-device load. No MP4, Vietnam-specific result, device benchmark, or integration claim is made from these data.

## Reproduce crop evaluation

Download the author-linked S²TLD 1080×1920 archive from the upstream [S²TLD repository](https://github.com/Thinklab-SJTU/S2TLD) into a temporary directory, then run `testDebugUnitTest` with `-PtrafficLightEvalZip=<local archive path>`. The optional evaluation test writes `output/s2tld-hsv-report.txt` and `output/s2tld-hsv-predictions.csv`. Do not commit the archive or extracted data.

The score gate must be rerun on a separately labeled Vietnamese camera and MP4 set before app integration. Keep UNKNOWN for off, ambiguous, glared, too-small, or low-quality crops.

## S2TLD evaluation result

The reproducible crop evaluation yielded 42.73% overall accuracy (1,041/2,436). Red recall was 21.21% and green recall was 49.02%; the heuristic returned UNKNOWN for most red and green crops. These results are not sufficient for app integration. The full confusion matrix, per-state precision/recall, test/build record, and limitations are in [REPORT.md](REPORT.md); the generated report and per-crop predictions are in [`output/`](output/).
