# Stage 2 — monocular depth experiment

Status: model loaded and one real inference completed on emulator-5554 using the user-provided MP4. This is an experiment only; no vehicle-distance value is enabled in the main application.

## Model and contract

- Depth Anything V2 Metric VKITTI Small, LiteRT/TFLite FP32 export (Apache-2.0 according to the model card).
- Input: float32 `[1, 3, 518, 518]`, RGB NCHW, center-square crop, bicubic resize and ImageNet normalization.
- Output: float32 `[1, 518, 518]`, named `depth_metres` by this export.
- Runtime: LiteRT native library loaded for emulator ABI x86_64. GPU compilation failed on this emulator; CPU fallback compiled and ran.

## Run

- Input: `AI_Drive_Assist_test.mp4`, decoded frame `1920x1080` at 40.36 s.
- Backend: CPU; measured inference: 1995.5 ms for one frame after initialization.
- Output shape: `518x518`; finite values: `268324/268324`.
- Raw tensor min/median/max: `3.531 / 32.830 / 78.964`. These are model outputs in the export's stated scale, **not validated real-world distances**.
- The MP4 has no measured distance ground truth. No calibration or error measurement was possible. The app therefore reports that output is unverified, renders only a normalized depth preview, and does not show metres, object ranges, or alerts.

## Artifacts

- `model-report.txt`: report read from the running experiment APK.
- `logcat.txt`: emulator log, including LiteRT library loading, GPU fallback, CPU model load, and completed inference.
- `inference-preview.png`: screenshot of the selected source frame and normalized depth map.

The metric model is trained for Virtual KITTI 2 outdoor scenes. Generalization to the user's footage and camera geometry remains unmeasured, so its meter scale is not accepted for live ADAS output.
