# VTSR YOLOX Android checkpoint smoke

## Device and model

- Emulator: `emulator-5554`, Android API 37, x86_64.
- App: `com.aidrive.assist.vtsryoloxexperiment`, standalone experimental APK.
- Runtime: ONNX Runtime Android 1.32.0 CPU; native session loaded successfully.
- Checkpoint: epoch 10 smoke only; full validation and the one-time test-set evaluation are still pending.
- ONNX SHA-256: `2ab83e2d3b921c725c472a267ea94dad544103c439b906375388f42c8a26bdfb`.
- ONNX contract: `images` float32 `[1,3,640,640]` → `output` float32 `[1,8400,11]`.
- Framework/ONNX comparison on a real MP4 frame: max absolute error `0.0000611`, mean absolute error `4.51e-7`; output finite.

## User video inference

Input: `videotest/.mp4`, SHA-256 `D967A3CA16E0DA46A457C527DC5207242DBD0EA50B6A2EE4B2A18B090314A613`.

- Duration: 121,067 ms; 60 decoded samples at 2,018 ms intervals.
- Actual model detections above confidence 0.25: 0 across all 60 samples. Every class count was zero. No sign was added or inferred from context.
- Per-frame ONNX inference latency: mean `115.4 ms`, median `105.7 ms`, p95 `151.2 ms` on this emulator CPU. First-frame setup is included in the mean.
- The video contains no frame-level ground-truth annotations for this model, so it does not establish accuracy.

## Logs and images

- `home.png`: startup screen with explicit experimental/checkpoint status.
- `result-epoch10.png`: final sampled frame and actual zero-detection result.
- `video-epoch10-report.json`: per-sample timestamps, detections, and latencies.
- `logcat-video-epoch10.txt`: ONNX native load and completed video inference; no app fatal exception.
- `last-anr.txt`: Activity Manager reported no ANR. A transient System UI wait dialog appeared during emulator startup and cleared; the app then completed all 60 samples.
- APK SHA-256: `7f9ff42a14732d599a85535ee436abefcb34a62aa4ec80b202c8714afc465db`.

This smoke confirms Android runtime, input/output contract, decoder execution, report generation, and UI. The epoch 10 checkpoint is not suitable for accuracy claims or main-app integration; training is continuing from the archived checkpoint.
