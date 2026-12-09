# YOLO11s Vietnam traffic sign validation

## Artifact and provenance

- Model repository: `star092304/traffic-sign-detection-vietnam-yolo`.
- Observed Hub revision: `58719e5` (main page); the `data.yaml` file page shows file revision `0f5eea6`.
- Local `best.onnx`: 38,055,211 bytes, SHA-256 `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063`.
- Local `data.yaml`: 2,204 bytes, SHA-256 `459b609e3ce50c25f469c9f8bad24d9e499a188a583350d1c329a27cc7171816`.
- Model card describes YOLO11s trained for 50 epochs and identifies `yolo11s.pt` pretrained on COCO as its base model.
- The Hub model card labels the artifact Apache-2.0. The referenced Ultralytics project is AGPL-3.0; the model card does not document a separate license grant for the COCO pretrained checkpoint or explain the exported derivative's licensing. Keep this model in the isolated experiment until the weight licensing is confirmed for the intended distribution.
- The model binaries stay in the local workspace and are excluded from the public Git upload until their redistribution terms are confirmed.
- Dataset attribution/license is documented by the linked dataset as CC BY 4.0.

## Class map and tensor contract

The YAML and ONNX metadata agree on 82 classes. The required subset is:

| Dataset ID | Model name | Requested code |
|---:|---|---|
| 0 | No Entry | P-102 |
| 2 | Speed limit 40km/h | speed_40 |
| 39 | Speed limit 50km/h | speed_50 |
| 12 | Speed limit 60km/h | speed_60 |
| 41 | Speed limit 80km/h | speed_80 |
| 64 | Stop | STOP |

- Input: `images`, float32 `[1, 3, 640, 640]`, NCHW.
- Android preprocessing: RGB, scale to `[0,1]`, centered letterbox with fill value 114.
- Output: `output0`, float32 `[1, 86, 8400]`; four `xywh` channels followed by 82 class scores. The graph has no embedded NMS.
- Experiment postprocessing: class-wise NMS at IoU 0.45 and confidence 0.25, followed by removal of letterbox padding.

## PC inference

Run: `run_pc_inference.py`, ONNX Runtime 1.32.0 CPU provider, seven held-out labeled images from the dataset test split.

- Target signs: 7 TP, 1 FP, 0 FN at confidence 0.25 and IoU 0.50.
- The seven sample images included P-102/No Entry, STOP, and speed limits 40/50/60/80. All six required target classes were detected on their positive example.
- The single false positive was an extra speed-limit-60 prediction at the image edge in the speed_50 sample.
- Latest PC run: mean reported ONNX inference 453.1 ms/image; full script wall time 7,911 ms for seven images. This is a small smoke set, not a general accuracy estimate.
- Detailed results and annotated images: `output/pc-inference/report.md` and `output/pc-inference/annotated/`.

## Emulator validation

- Device: `emulator-5554`, AVD `Medium_Phone`, x86_64, API 37. The AVD was started read-only.
- APK: debug experiment app, 190,477,256 bytes, SHA-256 `7d6f923cbb1b489e5baab9225d6cab41bef8b5f69909dd2af8b58948b073c72d`.
- ONNX Runtime Android 1.32.0, CPU provider; contract validation passed and all 210 measured inferences completed after 35 warm-ups.
- Target subset: 7 TP, 0 FP, 0 FN across the seven sample images. All six target classes were detected on their positive sample. Across all 82 classes the smoke set had 15 TP, 3 FP, 0 FN.
- Inference latency: median 159.7 ms, p95 207.9 ms. Preprocess + inference + NMS pipeline: median 180.1 ms, p95 233.5 ms; 5.55 FPS from median and 5.40 FPS from mean.
- Process PSS: baseline 36,602 KiB; after model load 119,027 KiB; sampled peak 314,799 KiB; after benchmark 297,163 KiB. This is the app process on the emulator, not a physical-device estimate.
- The app's process Logcat has no `FATAL EXCEPTION`, ANR, model-load error, or benchmark failure. ONNX Runtime emitted a non-fatal `ORTTelemetry` JNI warning; actual CPU inference completed successfully.
- The numeric report is retained locally; process Logcat and the full-screen sample-image screenshot are excluded from the public repository.

The seven images are a smoke set only. The module remains isolated from the main app pending broader evaluation and confirmation of the checkpoint license.
