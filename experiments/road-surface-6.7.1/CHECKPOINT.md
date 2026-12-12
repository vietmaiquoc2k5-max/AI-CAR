# Phase 6.7.1 final checkpoint

Implementation/results commit: 1873c00f6c7778d42fa9fd6fcb1424a5fd4abfdf, pushed to origin/main and verified by ls-remote. Base: c7254af. Documentation-only closing commit follows; no further benchmark is needed for these notes.

Completed: MediaCodec streaming MP4, latest-only demand/pool, reusable ONNX input/logits/mask buffers, fixed TTL1500ms, green sampled-frame overlay, NNAPI attempt (nnapi-reference, CPU retained), true YOLO26n GPU + Vietnam CPU co-run, six manually labeled KITTI regression cases with exact PC/native mask parity, seek/EOS/session checks, five-minute three-model soak, co-run CameraX and final default OFF. Lab+main APK builds succeeded offline. 45 tests passed; one deferred S2TLD dataset test skipped.

Final evidence: REPORT.md, MODEL_NOTICE.md, output/android-summary.json, labeled-regression.json, unit-tests.json, validated-apk.json and emulator-stall-summary.json. Raw reports/logs/PSS/screenshots/weights/APK/clip stay local and ignored. Five-minute co-run: 275 frames, 0.9167 FPS, p50/p95 777/897ms, 3/275 stale, 268 UI calls, peak frame PSS571301KiB, zero stale UI calls. Subsequent CameraX co-run:35 frames, zero stale. EOS:5 resets. Emulator left in default OFF.

Integration held: initial emulator-wide stall after co-run while starting CameraX remains unexplained; recovered five-minute sequence did not reproduce it. Checkpoint deployment rights remain unresolved. No main-app overlay/toggle/weights were added; lab remains a sampled-frame viewer, not a continuous PreviewView/MediaPlayer integration. No lane/distance/traffic-light/collision-alert activation, physical device, paid API, model download/training or redistributed binaries. Main app/GPS/signs/tracking unchanged. Dirty YOLOX remains exactly four files, +36/-11, untouched.

Future work: establish checkpoint permission and investigate the recorded emulator stall before approving app integration; then validate lifecycle/preview PTS/transforms and target-domain labeled motion video. Do not repeat the old 289-image benchmark or reinterpret parity as video GT accuracy.
