# Phase 6.7.1 checkpoint

Base: c7254af. Keep the existing dirty YOLOX submodule untouched. No main-app source/config/UI change; no physical device, paid API, model download/training or redistributed binaries.

Implemented in the existing standalone road lab (`experiments/road-surface-6.7/android`): sequential MediaCodec MP4 decode, PTS freshness, pooled RGB buffers, one pending frame, demand state, direct reusable ONNX input and mask/logit buffers, NNAPI attempt with CPU error fallback and actual provider profile, explicit co-run with unchanged YOLO26n/Vietnam/ObjectTracker sources generated at build time. Default OFF, CPU default, green 32% mask blend, TTL1500ms.

Build/tests passed. Final APK SHA in output/validated-apk.json. Successful raw native cases and failed emulator-wide stall are preserved locally. AVD was recovered without wiping data; all new adb operations have timeouts. Final labeled accuracy, post-recovery streaming/co-run and stability checks must be summarized in REPORT before commit/push. No main integration is approved by these preliminary results.
- Validation complete: six labeled regression cases; CPU/NNAPI attempt; real three-model MP4 300385ms soak (275 frames, 3 stale, 268 UI); co-run CameraX (35 frames, 0 stale); EOS 5 resets; final OFF. REPORT and final aggregate complete. Main integration held on unresolved initial emulator stall and checkpoint rights. Next action: verify staged source/evidence only, commit and push; do not rerun old benchmarks.
