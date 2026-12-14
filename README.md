# AI Drive Assist

Offline-first Android prototype for landscape in-car displays. Package: `com.aidrive.assist`; minimum Android: API 26; compile SDK: 37.

## Phase 7.0 — Offline Vietnam traffic database research

The independent [traffic database experiment](experiments/traffic-database-7.0/README.md)
extracts public OSM evidence into local SQLite with RTree indexes, measures coverage,
and exports an interactive inspection map. See [research results](TRAFFIC_DATABASE_RESEARCH.md)
for source licenses, actual counts, benchmarks and integration gates. This phase does
not change Android source or remove the existing traffic-sign module. Large PBF,
database and map artifacts remain local and are not published to GitHub.

## Phase 7.1 — Mobile traffic data experiment

The separate [Phase 7.1 experiment](experiments/traffic-database-7.1/README.md)
builds lossless regional SQLite packages, preserves map matching context, studies
Vietnam speed rules, and validates RTree queries in an isolated Android harness.
See [measured results and integration decision](TRAFFIC_DATABASE_EXPANSION.md).
The main app and the Phase 7.0 research database remain unchanged.

## Phase 7.2 — Offline GPS pilot

Phase 7.2 adds a separate [offline GPS pilot](experiments/traffic-database-7.2/README.md)
with the TP.HCM regional database, an ARM64 APK for Galaxy S24 FE, optional local
trip recording and offline package switching. See [device measurements and limits](ANDROID_OFFLINE_GPS_PILOT.md).
The main Android app is unchanged; automatic traffic alerts remain disabled in the pilot.

## Phase 7.3 — Hybrid map foundation

The existing GPS Pilot now has a separate [Hybrid map workflow](experiments/hybrid-map-7.3/README.md)
using MapLibre, OpenFreeMap online styles and locally generated OSM vector packages.
The application ID and prior GPS/trip data remain in the Phase 7.2 project.
See [actual validation and limits](HYBRID_MAP_REPORT.md) and
[navigation architecture](HYBRID_NAVIGATION_ARCHITECTURE.md). Offline map coverage
is a declared urban HCM pilot extent; nationwide offline coverage and routing are
not claimed. Only the pilot gains Internet/network-state permissions.

## Phase 7.4 — Online route preview and navigation trial

The same GPS Pilot adds configurable OSRM car routes, user-triggered Nominatim
search, real route geometry/steps/ETA, local route restore and conservative GPS
progress/reroute trials. See [build and usage](experiments/hybrid-navigation-7.4/README.md),
[navigation results](HYBRID_NAVIGATION_REPORT.md), [engine evaluation](ROUTING_ENGINE_EVALUATION.md),
[tests](NAVIGATION_TEST_REPORT.md) and [measured benchmark](ROUTING_BENCHMARK.md).
BRouter 1.7.10 runs in test-only feasibility checks; operational offline routing
and automatic turn speech remain disabled pending restriction and field validation.
The Phase 7.3 map/search data and main camera app remain unchanged.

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

## Perception development direction

Pause new model training and keep all existing training outputs. Evaluate pretrained, offline models one at a time; keep the main app unchanged until each module passes PC, license, tensor-contract, accuracy, and emulator checks. No paid inference API is used.

| Area | Candidate and current result | Integration status |
| --- | --- | --- |
| Vehicles | Existing YOLO26n TFLite and `ObjectTracker` | Keep unchanged |
| Vietnam signs | Pretrained YOLO11s tested in a separate experiment ([validation](experiments/pretrained/yolo11s-vietnam/VALIDATION.md)) | Not bundled in the main app |
| Distance | Depth Anything V2 Metric VKITTI Small ran on PC ground-truth frames and emulator; measured accuracy and throughput were inadequate for useful distance display ([validation](experiments/depth/output/validation-20261209.md)) | Do not display distances |
| Drivable area | Official YOLOPv2 exported to segmentation-only ONNX and ran on PC/emulator; no ground-truth mask was available and checkpoint rights remain unclear ([validation](experiments/yolopv2/output/validation-20261209.md)) | Experiment only; not integrated |
| Traffic lights | No candidate has passed the target-state and license checks | Keep traffic status unavailable |

Keep experimental inference serialized on one worker and do not load/run the sign, depth, and segmentation models simultaneously before device benchmarking. Do not issue traffic instructions from an experimental model. The main app still has no traffic-sign, distance, or drivable-area model bundled; its `TRAFFIC MODEL UNAVAILABLE` and `TRAFFIC AI: OFF` states remain correct. See [`YOLOPv2 experiment results`](experiments/yolopv2/output/validation-20261209.md) and [`TRAFFIC_MODEL_RESEARCH.md`](TRAFFIC_MODEL_RESEARCH.md) for provenance and remaining validation work. Lane detection remains out of scope unless explicitly requested.
