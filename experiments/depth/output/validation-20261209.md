# Depth Anything V2 Metric VKITTI Small — validation

Status: **not accepted for vehicle/object distance display**. This phase remained isolated under `experiments/depth`; the main app was not changed.

## Model provenance and tensor contract

The LiteRT Community model card identifies the export as the FP32 Depth Anything V2 Small metric checkpoint fine-tuned on Virtual KITTI 2, with an 80 m output range and Apache-2.0 license. The checkpoint revision is `c725b8589bdf6ab04072cab74c0467830db80d6d`; export implementation revision is `a561b849ebae10a6f5ef49e26c83cbbcd36c71bf`. The model card specifies signature `main`, input `pixel_values` float32 `[1,3,518,518]`, output `depth_metres` float32 `[1,518,518]`, and center-square RGB crop, cubic resize, and ImageNet normalization. ([model card](https://huggingface.co/litert-community/Depth-Anything-V2-Metric-VKITTI-Small))

The local model is 98,906,752 bytes with SHA-256 `b6baf9e88a898350a9c2f517eaf26f638e0f6d53c33775157df51d69dcdba75a`, matching the publisher's checksum file. The PC interpreter reports raw tensor names `g0::x` and `g0::squeeze`; the `main` signature exposes the card's names. The Android `CompiledModel` read the named signature tensors at the expected shapes.

## PC test against ground truth

The test used all 697 images from the Micro-KITTI test split. Its images are 48×48 and its `velodyneGT` depth arrays are sparse 360×360 maps; the dataset card describes the 48×48 split and its corresponding ground-truth crops. The dataset is derived from KITTI and licensed CC-BY-NC-SA-3.0. ([Micro-KITTI dataset card](https://huggingface.co/datasets/idsia-robotics/micro-kitti))

All 697 GT arrays matched the SHA-256 LFS OID references in the pinned dataset package. Archive revision: `af28d6d8411231254d0b7e238db53d90897b9c69`; archive SHA-256: `f066cae940742e0767a88d9cdc5b370ef454ae17a8a3e55f5ecaf77bcb5defa5`. The scoring mask included only finite GT values in `(0,80]` m, totaling 4,545,622 measured pixels. No median scaling was applied; predictions were clipped to `[0.001,80]` m for the reported metrics.

| Metric | Result |
|---|---:|
| AbsRel | 0.7861 |
| SqRel | 14.058 |
| MAE | 16.291 m |
| RMSE | 21.357 m |
| RMSE log | 1.8114 |
| δ1 / δ2 / δ3 | 0.000022 / 0.00106 / 0.00647 |

LiteRT Interpreter with XNNPACK on the PC, 4 threads, allocated the model in 119.9 ms. Across 694 measured invocations after 3 warm-ups, inference latency was 746.1 ms median, 842.8 ms p95, and 752.7 ms mean (1.33 FPS). The recorded preprocessing/inference/GT-I/O path averaged 761.6 ms (1.31 FPS). Full frame metrics are in [`per-frame-metrics.csv`](pc-validation-20261209/per-frame-metrics.csv); the JSON has contract, preprocessing, provenance, and aggregate results.

This split's 48×48 RGB resolution is much lower than a normal camera frame, so it does not establish how the model behaves on high-resolution input. Its direct-scale results on this held-out road data are poor and cannot support operational distances.

## Emulator test

Built the isolated APK and installed it only on `emulator-5554` after confirming x86_64/API 37. APK SHA-256: `5be7a63c702838725d2a9bbeb6d9a3e212185620a57c7f5355c31c79d510a84c` (122,066,720 bytes). LiteRT loaded its native library; the emulator did not support the GPU delegate, so inference ran on CPU.

The app processed 11 timestamped frames from the user's `AI_Drive_Assist_test.mp4`: one warm-up and ten measured frames. The source is 1920×1080 and has no measured depth ground truth.

| Measurement | Result |
|---|---:|
| Inference median / p95 / mean | 1,444.3 / 1,658.0 / 1,468.1 ms |
| Inference throughput from mean | 0.681 FPS |
| Preprocess + inference + output mean | 1,688.7 ms |
| Pipeline throughput from mean | 0.592 FPS |
| Finite model outputs | 268,324 / 268,324 |
| PSS before model / after load / sampled peak / post-run | 46,110 / 393,408 / 450,842 / 402,941 KiB |

The full-screen experiment shows the original frame beside a per-image normalized depth preview and states that distances are unverified. It shows no metre values, object ranges, collision alerts, or traffic instructions. PID-scoped Logcat had no fatal exception or ANR.

## Artifacts

- [PC aggregate report](pc-validation-20261209/pc-evaluation.json)
- [Per-frame PC metrics](pc-validation-20261209/per-frame-metrics.csv)
- [PC run log](pc-validation-20261209/run.log)
Android benchmark report, Logcat, memory snapshot, and full-screen screenshot remain in the local workspace; they are excluded from the public repository because the run used a user-selected video.

## Decision

Keep this model isolated. Do not integrate it into the main app or use it to show distances: its measured direct-scale error is high and its emulator pipeline runs below 1 FPS. The APK remains a benchmark viewer only and issues no driving guidance.
