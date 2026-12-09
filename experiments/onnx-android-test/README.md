# VTSR ONNX Android standalone experiment

This standalone Android project exercises the actual `liamxdev/vtsr` INT8 ONNX model with ONNX Runtime Android CPU. It is intentionally outside the main `app` module. It does not modify or integrate the main app's traffic loader, manifest, model allowlist, YOLO26n, camera, tracking, or TTS code.

## Artifact and contract

- Source model: https://huggingface.co/liamxdev/vtsr
- Model card declares AGPL-3.0; this experiment includes the model and provides its corresponding source code in this folder. Review `THIRD_PARTY_NOTICES.md` before redistribution.
- Dataset attribution: Vietnam Traffic Sign Dataset v3, CC BY 4.0 as declared by the model card; original PC smoke-test image attribution remains in `../vtsr/README.md`.
- Bundled smoke image: `experiments/vtsr/images/roboflow_example1_thumb.jpg`, attributed to Vietnam Traffic Sign Dataset by giang, Roboflow Universe, CC BY 4.0; source URL is in `THIRD_PARTY_NOTICES.md`.
- ONNX input `images`: float32 `[1,3,640,640]`, NCHW; output `output0`: float32 `[1,60,8400]`.
- Preprocessing: RGB, stretch to 640×640, normalize [0,1]. Decoder: YOLO xywh + 56 class scores, threshold 0.25, per-class greedy NMS IoU 0.45, map coordinates back to source image.
- SHA-256: `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`; file size 3,367,466 bytes.

## Build and test

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

The Gradle wrapper is local to this experiment. The UI allows a user to select an image or run the bundled CC BY 4.0 smoke image; both routes perform actual offline inference and display model outputs. ONNX Runtime Android 1.32.0 is used because 1.22.0 failed to create a session for the model's `ConvInteger(10)` node. No traffic instruction or safety alert is issued. This is a model/runtime smoke test, not an accuracy or road-safety validation. VTSR lacks STOP and separate 40/50/60/80 speed-limit classes.
