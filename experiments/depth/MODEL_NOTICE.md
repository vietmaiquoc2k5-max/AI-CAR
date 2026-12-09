# Depth Anything V2 Metric experiment

## Source and contract

- Model: [Depth Anything V2 Metric VKITTI Small LiteRT export](https://huggingface.co/litert-community/Depth-Anything-V2-Metric-VKITTI-Small), Apache-2.0 per its model card.
- Source checkpoint revision: `c725b8589bdf6ab04072cab74c0467830db80d6d`; export implementation revision: `a561b849ebae10a6f5ef49e26c83cbbcd36c71bf`.
- Local artifact: `app/src/main/assets/Depth-Anything-V2-Metric-VKITTI-Small-fp32.tflite`, 98,906,752 bytes, SHA-256 `b6baf9e88a898350a9c2f517eaf26f638e0f6d53c33775157df51d69dcdba75a`; matches the publisher's `SHA256SUMS`.
- Signature `main`: input `pixel_values`, float32 `[1,3,518,518]`; output `depth_metres`, float32 `[1,518,518]`. Kotlin LiteRT and the PC LiteRT interpreter both loaded these fixed shapes.
- Preprocessing: center-square crop, RGB, divide by 255, OpenCV cubic resize to 518, ImageNet mean/std normalization, NCHW.

## PC ground-truth evaluation

- Evaluated all 697 Micro-KITTI test images. RGB inputs are 48×48; `velodyneGT` maps are 360×360 and sparse. All 697 ground-truth file hashes matched their recorded Git LFS SHA-256 values.
- Dataset archive SHA-256: `f066cae940742e0767a88d9cdc5b370ef454ae17a8a3e55f5ecaf77bcb5defa5`. The derivative dataset is CC-BY-NC-SA-3.0 and must remain separate from any redistribution that is incompatible with that license.
- Scored 4,545,622 valid LiDAR pixels in `(0,80]` m. Predictions stayed on the model's metric scale, without median scaling; predictions were clipped to `[0.001,80]` m for metric calculations.
- Results: AbsRel `0.7861`, SqRel `14.058`, MAE `16.291 m`, RMSE `21.357 m`, RMSE-log `1.8114`, δ1 `0.000022`, δ2 `0.00106`, δ3 `0.00647`.
- LiteRT/XNNPACK CPU, 4 threads: model allocation `119.9 ms`; inference median `746.1 ms`, p95 `842.8 ms`, mean `752.7 ms` (`1.33 FPS`). The recorded preprocess/inference/ground-truth-I/O path averaged `761.6 ms` (`1.31 FPS`).
- The test package provides 48×48 imagery, far below typical camera input resolution. The poor absolute-scale result is still sufficient to reject this checkpoint for distance display in this experiment; it is not a validated distance source.

## Emulator benchmark

- Built the isolated package `com.aidrive.assist.depthexperiment` and ran it on `emulator-5554`, x86_64/API 37. APK SHA-256: `5be7a63c702838725d2a9bbeb6d9a3e212185620a57c7f5355c31c79d510a84c` (122,066,720 bytes).
- LiteRT loaded the native library and ran on CPU. The emulator could not compile the GPU backend, so it fell back to CPU.
- On 11 selected frames from `AI_Drive_Assist_test.mp4` (1 warm-up, 10 measured): inference median `1,444.3 ms`, p95 `1,658.0 ms`, mean `1,468.1 ms` (`0.681 FPS`). Preprocessing/inference/output pipeline mean `1,688.7 ms` (`0.592 FPS`). All `268,324/268,324` output values were finite.
- Process PSS: `46,110 KiB` before model load, `393,408 KiB` after load, `450,842 KiB` peak sampled during inference, and `402,941 KiB` after the run.
- The MP4 has no measured distance ground truth. The full-screen experiment shows a normalized depth heatmap for visualization only; it displays no distance in metres and emits no traffic guidance.
- Process-scoped Logcat contains no `FATAL EXCEPTION` or ANR.

## Decision

Keep this model isolated. Do not integrate it into the main app or display vehicle/object ranges: the PC ground-truth error is high and emulator throughput is below 1 FPS. No collision alerts or traffic instructions are emitted.

Full reports and artifacts: [PC evaluation](output/pc-validation-20261209/pc-evaluation.json), [Android benchmark](output/android-validation-20261209/benchmark-report.txt), [emulator screenshot](output/android-validation-20261209/depth-emulator-result.png), and [combined validation report](output/validation-20261209.md).
