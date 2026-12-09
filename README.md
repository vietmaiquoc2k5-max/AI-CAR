# AI Drive Assist

Offline-first Android prototype for landscape in-car displays. Package: `com.aidrive.assist`; minimum Android: API 26; compile SDK: 37.

## Build

Install Android SDK Platform 37 and Build-Tools 36.0.0, then run on Windows:

```powershell
.\gradlew.bat assembleDebug
```

The APK is created at `app/build/outputs/apk/debug/app-debug.apk`.

## Current capabilities

- CameraX back-camera preview, camera permission flow, and approximate camera analysis FPS.
- Local video playback selected through Android's document picker for safe demo sessions.
- Camera and sound toggles, settings page, and optional Vietnamese speech when an offline Vietnamese system voice is installed.
- Landscape orientation and clear `AI CHƯA KÍCH HOẠT` status.

The app bundles on-device YOLO26n object detection with object tracking, CameraX, local MP4 analysis, GPU inference when available, and optional Vietnamese TTS. Lane detection is paused: `ai/LaneDetector.kt` is retained as source for possible future restoration, but it is not instantiated or called by CameraX, MP4 processing, or the active analysis pipeline. The UI does not show lane controls, lane overlays, lane status, or lane departure alerts. No network permission is declared.

## Next perception work

Traffic sign and traffic light module contracts, a serialized CameraX/MP4 frame coordinator, conservative signal-state filtering, and disabled UI status are present. No traffic model is bundled; `TRAFFIC MODEL UNAVAILABLE` and `TRAFFIC AI: OFF` are expected. The local loader requires a manifest with source, license, tensor contract, class map, and SHA-256, plus a manifest digest approved by the app build and a reviewed Android adapter. The YOLO26n COCO model is not used for traffic classes. Dataset/model provenance and remaining validation work are in [`TRAFFIC_MODEL_RESEARCH.md`](TRAFFIC_MODEL_RESEARCH.md). Lane detection is out of scope unless explicitly requested.
