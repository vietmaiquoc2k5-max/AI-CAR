# YOLO11s Vietnam signs: emulator validation

- Device: `emulator-5554`, `Medium_Phone`, x86_64, API 37; read-only AVD.
- App: isolated YOLO11s experiment APK, CPU-only ONNX Runtime Android 1.32.0.
- Model SHA-256: `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063`.
- Input: `images` float32 `[1,3,640,640]`; output `output0` float32 `[1,86,8400]`; 82 classes.
- Workload: seven labeled test images; five warm-up and 30 measured runs per image, in sequence.
- Target classes: 7 TP, 0 FP, 0 FN. All six target classes were detected on their positive sample. All-class totals: 15 TP, 3 FP, 0 FN.
- ONNX session: median 159.7 ms, p95 207.9 ms.
- Full tensor preprocessing + inference + decode/NMS pipeline: median 180.1 ms, p95 233.5 ms; median-derived 5.55 FPS and mean-derived 5.40 FPS.
- Process PSS: 36,602 KiB before ONNX; 119,027 KiB after model load; 314,799 KiB sampled peak; 297,163 KiB after benchmark.
- No `FATAL EXCEPTION`, ANR, model-load error, or benchmark failure appeared in the app process Logcat. ONNX Runtime printed a non-fatal telemetry JNI warning while CPU inference succeeded.
- App benchmark report: `benchmark-report.json`; process Logcat: `logcat-app-7641.txt`; screenshot: `yolo11s-emulator-stop.png`.

This seven-image run is a device smoke test and does not establish production accuracy or physical-device performance. No driving advice or alerts were generated.
