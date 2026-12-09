# YOLOPv2 validation — 2026-12-09

## Model/provenance

- Source: CAIC-AD official release `V0.0.1` (`8e69e4c`); trained on BDD100K per project README.
- Checkpoint: `experiments/pretrained/yolopv2/yolopv2.pt`, 156,380,200 bytes, SHA-256 `f2a8c8374203ae3e67ff9c184e931f763957de92a993b23269e4e721627f1f8c`.
- Export: fixed-shape ONNX opset 18; one output only, drivable-area logits. ONNX is 90,981,578 bytes, SHA-256 `dfbe824671123783dc7695ec19337f9d491e2eb46464089671e2c8e5e3c1f5ce`.
- The project code is MIT. The checkpoint's separate license is not clear; an open issue asks about pretrained weight commercial use. BDD100K terms have commercial-use restrictions. Keep this experiment isolated until rights are clarified.

## PC smoke test

Ran the actual TorchScript checkpoint on official `data/example.jpg` with 4 CPU threads, two warm-up runs, and ten measured runs.

- Input `float32 [1,3,384,640]`; output `float32 [1,2,384,640]`; decoded mask `720x1280`.
- All segmentation logits were finite.
- TorchScript inference: median 556.6 ms, p95 610.1 ms, mean 566.6 ms (1.76 FPS from mean).
- Exported ONNX versus TorchScript logits on the same preprocessed tensor: max absolute error `1.36e-5`, mean absolute error `5.40e-8`.
- ONNX Runtime CPU: median 234.5 ms, p95 243.6 ms, mean 234.2 ms (4.27 FPS from mean).
- Android ONNX mask versus PC TorchScript mask on the same sample: cross-runtime mask IoU `0.9967`, disagreement `0.00075` of pixels. This is parity between runtimes, not model accuracy.
- No ground-truth segmentation mask accompanied the sample; this is not an accuracy score.

Detailed files: `../../pretrained/yolopv2/output/pc-validation-20261209/pc-validation.json` and `onnx-validation.json` in the same folder.

## Emulator test

Built and installed only on `emulator-5554` (x86_64, API 37). ONNX Runtime Android 1.32.0 CPU; one warm-up and ten measured inferences on the bundled official example image.

- Debug APK: `../app/build/outputs/apk/debug/app-debug.apk`, 138,739,105 bytes, SHA-256 `604e83056e13e9bea2a6394588b120749879a7ab6fe52eca10c931588efa085b`; native libraries filtered to x86_64 for the emulator.
- Runtime input/output: `float32 [1,3,384,640]` → `float32 [1,2,384,640]`; all 491,520 logits finite.
- ONNX inference: median 233.7 ms, p95 272.3 ms, mean 237.2 ms (4.2 inference/s).
- Preprocess + inference + mask decode: median 315.8 ms, p95 360.3 ms, mean 316.9 ms (3.2 FPS throughput on the repeated sample).
- Process PSS: 40,475 KiB before model load; 183,171 KiB after session load; sampled peak 323,915 KiB; 321,071 KiB after the final run before session close. A later `dumpsys meminfo` after closing the runtime showed 115,826 KiB current PSS.
- No `FATAL EXCEPTION` or ANR was found in the captured app log. Screenshot shows the source frame and drivable-area overlay in full-screen landscape.
- After collecting artifacts, the experiment package was uninstalled from `emulator-5554`; the main package remained installed and was not modified.

The benchmark report, cross-runtime parity JSON, full Logcat, PSS dump, overlay, and screenshot are saved locally. The public upload includes the summary and parity JSON only; raw diagnostic files and sample imagery remain local.

## Integration/scheduling decision

The PC and emulator runtime checks passed, but accuracy lacks ground truth and checkpoint rights remain unclear, so do not integrate this module into the main app yet. Keep inference serial on one worker and do not run it concurrently with the sign or depth models. The observed emulator pipeline rate is 3.2 FPS on one static sample; an initial isolated cadence of 1 inference/second leaves headroom for camera and UI work, but requires a later camera-stream benchmark before adoption.
