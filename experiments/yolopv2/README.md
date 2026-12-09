# YOLOPv2 drivable-area experiment

This is a standalone Android experiment for the official pretrained YOLOPv2 model. It runs a single model at a time through ONNX Runtime CPU and displays the drivable-area mask full screen beside the source frame. It does not run object detection or lane segmentation and issues no traffic advice.

## Current decision

- PC TorchScript inference: passed on the official example image.
- ONNX export and ONNX Runtime parity: passed; the exported graph has one segmentation output only.
- Emulator inference: passed on `emulator-5554` (x86_64, API 37), with finite logits and no fatal exception/ANR in captured logs.
- Segmentation accuracy: not validated; no paired ground-truth mask was available for the sample.
- Checkpoint licensing: unresolved for integration; see [`MODEL_NOTICE.md`](../pretrained/yolopv2/MODEL_NOTICE.md).
- App integration: not approved by these smoke tests; the main app remains unchanged.

## Run/build

The app package is `com.aidrive.assist.yolopv2experiment`. It packages only x86_64 native runtime files for the configured emulator and uses a single-threaded worker to avoid concurrent inference.

From the workspace root, build with the existing Gradle wrapper and Android SDK 37. Use `adb -s emulator-5554` for install/launch; this APK is not built for physical-device validation.

The model and official sample photo remain in the local experiment workspace and are excluded from the public Git commit while checkpoint and source-image redistribution rights remain unclear. The local APK was built with `app/src/main/assets/yolopv2-drivable-area-fp32.onnx`; verify its SHA-256 against [`MODEL_NOTICE.md`](../pretrained/yolopv2/MODEL_NOTICE.md) before reproducing the emulator test. A checkout without that local asset can build the APK but cannot run inference until the asset is supplied.

## Results

See [`output/validation-20261209.md`](output/validation-20261209.md). The summary and cross-runtime parity JSON are included; emulator screenshots, diagnostic logs, model weights, and sample imagery remain local and are not part of the public upload.
