# Phase 6.1 GPS and tracker validation — 2026-12-10

## Existing test failure

`LeadVehicleMotionMonitorTest.needsStableLeadVehicleBeforeReportingMovement` failed because the Float32 lead-box area ratio at the configured 12% movement threshold evaluated just below the boundary. At 1,950 ms the sample is nominally at the threshold, but the strict comparison reset the consecutive-candidate counter. The next sample became only the first confirmation, so movement was not reported. The test scenario and assertions were not changed.

`LeadVehicleMotionMonitor` now adds a `1e-6` comparison tolerance to center-shift and relative-area threshold comparisons. This only absorbs floating-point representation error at the threshold boundary; thresholds and confirmation count are unchanged.

## GPS and recorded-video separation

- GPS remains camera-only; the existing `GpsSpeedMonitor` converts valid Android `Location` speed from m/s to km/h.
- Emulator camera capture showed `36.0 km/h`, location accuracy `±5 m`, speed accuracy `±2 km/h`, and a fresh sample (`1.4 s`). See `gps-camera-after-mp4.png` and `gps-camera-after-mp4.xml`.
- The selected MP4 showed `Tốc độ GPS: không áp dụng cho video MP4 đã quay` while video analysis continued with two detections/two tracks. Current GPS speed was not used. See `mp4-after-open.png`, `mp4-window.xml`, and `logcat-mp4-after-open.txt`; no `GpsSpeed` samples appear in the captured MP4 log.
- Returning from MP4 to camera restored the camera GPS status and fresh speed reading. GPS feed and no-signal captures are also in `gps-route.*` and `gps-no-signal.*`.

## Verification

- `testDebugUnitTest`: 16 tests, 0 failures, 0 errors (5 XML suites).
- `assembleDebug`: succeeded; installed package signature matched the existing emulator installation.
- Tested on `emulator-5554` (x86_64, API 37), including camera → MP4 → camera. No physical device was used.
- Captured logs contain no `FATAL EXCEPTION`, `ANR in`, or `Fatal signal` markers. A transient `PixelCopy failed result=3` occurred during MP4 sampling; analysis continued and then reset tracking after a timestamp jump.

## Artifacts

Screenshots, UI hierarchy dumps, filtered GPS/video logs, and a full Logcat capture are stored in this directory. The full capture is `logcat-full.txt`; screenshots and logs are ignored by Git.
