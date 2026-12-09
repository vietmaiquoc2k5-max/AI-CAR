# AI Drive Assist experiment 5.4 — VTSR class and latency benchmark

This is a standalone copy of the ONNX test app with a distinct Android package (`com.aidrive.vtsrtest54`). The 5.3 project, APK, and results are retained unchanged. The main AI Drive Assist app is not modified.

## Checkpoint contract verified before running

- `liamxdev/vtsr`, `vtsr_int8.onnx`; SHA-256 `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`, 3,367,466 bytes.
- ONNX input `images` float32 `[1,3,640,640]` NCHW; output `output0` float32 `[1,60,8400]`.
- VTSR mapping: `P-102` exists (model class index 1); `P-127` exists (index 17), but is one generic maximum-speed class. STOP/R-122 and distinct 40/50/60/80 classes are absent and marked `UNSUPPORTED` for exact classification.
- Preprocessing RGB stretch to 640×640 and normalize to [0,1]; YOLO xywh + 56 scores; confidence 0.25; per-class NMS IoU 0.45.

## Test images and rights

Seven images come from the held-out `test` split in [`star092304/Traffic-sign-detection-VietNam`](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam), whose dataset card declares CC BY 4.0. They were extracted by HTTP byte ranges from the published dataset ZIP (the full 905 MB archive was not downloaded). Original YOLO annotation files, class IDs, class names, image hashes, and selection notes are in `../vtsr-android-5.4/` and `app/src/main/assets/benchmark/manifest.json`.

The 50 and 60 km/h sample frames contain multiple annotated signs. Evaluation therefore reports both object localization against every annotation and exact target class separately.

## Android benchmark protocol

Tap **Benchmark 7 ảnh · 5 warm-up + 30 đo**, or launch with action `com.aidrive.vtsrtest54.BENCHMARK`. For each image, the app decodes the image once, runs 5 excluded warm-ups, then records 30 measured runs. It reports:

- ONNX `session.run` time only;
- preprocessing and postprocessing separately;
- per-image pipeline time (resize/normalization/tensor creation + ONNX + decode/NMS), excluding the one-time file/asset decode;
- median, nearest-rank p90, and nearest-rank p95 for each timer;
- boxes, model class, confidence, and coordinates from the final measured run;
- object TP/FP/FN at IoU 0.50, independent of class, plus exact target-class status.

`P-127` overlap on a numbered speed sign is logged as a generic speed-sign box match; it is never counted as exact 40/50/60/80 TP. Confidence is not an accuracy metric. Seven images are a smoke set, not a representative accuracy study.

The benchmark writes `files/benchmark-report.json` in the app sandbox and logs per-image summaries under `VTSR_BENCH`. No user-facing traffic instruction or driving alert is produced.

## Build/test

Gradle/AGP can reject the original Unicode workspace path on Windows. This build was run from an ASCII Temp copy with Gradle 9.3.1, JDK 25, SDK 37. Run `:app:testDebugUnitTest :app:assembleDebug` there. The resulting APK keeps all four ABI variants from ONNX Runtime; no ABI was removed.
