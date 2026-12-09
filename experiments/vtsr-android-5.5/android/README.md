# VTSR YOLOX Android experiment

This separate Android app is for offline inference experiments with the six-class YOLOX-Nano trained in this phase. It has no connection to the main app or its camera/model allowlist. During development it may contain a checkpoint-smoke ONNX solely to validate the Android runtime and UI; `model-status.json` marks that build as experimental and shows whether accuracy evaluation is pending. Only a final evaluated checkpoint may replace it.

## Model contract

- Classes, in order: `speed_40`, `speed_50`, `speed_60`, `speed_80`, `stop`, `no_entry` (P-102).
- ONNX input: `images`, float32 `[1,3,640,640]`, NCHW BGR, pixel values 0–255; aspect-preserving resize, padding value 114 at top-left.
- ONNX output: `output`, float32 `[1,8400,11]`; decoded xywh, objectness, then six class probabilities. Export must use `--decode_in_inference`.
- Decoder: objectness × class probability, confidence threshold 0.25, per-class NMS IoU 0.45; undo letterbox scale and clip to source frame.
- Runtime: ONNX Runtime Android 1.32 CPU. The UI draws only detections from the bundled model. No distance, generic speed limit, or driving instruction is generated.

The app lets the user choose a local video and samples up to 60 timestamps for real inference, or choose a still image. It writes `last-run.json` to the app-specific reports directory and emits per-frame results in Logcat under `VTSR_YOLOX`.

Build from this folder with `gradlew.bat :app:testDebugUnitTest :app:assembleDebug`. The app remains experimental until class-wise test-set metrics and on-device behavior are reviewed.
