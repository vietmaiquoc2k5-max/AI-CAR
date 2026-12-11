# Phase 6.4.3 – Internal Vietnam sign integration

Base: d003897f0e7e4891bcc439662c0995b5dca29644, main. Read AGENTS.md and phase 6.4.2 reports. Existing dirty YOLOX submodule preserved. No export/build/benchmark was active. Reused all local artifacts; no download.

- Verified FP32 SHA-256 27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734, reference ONNX 9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063, metadata f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae.
- Architecture: CameraX KEEP_ONLY_LATEST, synchronous worker-owned ImageProxy; VideoView/PixelCopy single in-flight bitmap. Implement a separate detector on the existing background worker, with independent throttling, session/age validation, and expiring sign overlay. Vehicle model/tracker logic stays unchanged. Reuse the existing sign switch, default OFF; internal debug build opt-in bundles local weights only. Camera and video must work with vehicle AI OFF as well.
- Internal personal testing explicitly authorized by owner. Model card Apache-2.0 conflicts with source ONNX AGPL-3.0 metadata; distribution is not approved. Keep APKs/weights local, no public release. ONNX remains the phase 6.4.2 reference; no 416/INT8 integration.
- Implemented independent LiteRT adapter, pure decoder/rotation/freshness rules, seven unit tests, verified metadata, private debug asset task, and debug fixture/reference check Activity. Connected existing sign switch and both pipelines. Sign results expire independently of vehicle overlays, use source/session identity and 1500 ms gate, and do not enter the vehicle tracker or alert logic. Building in a persistent ASCII directory; no model downloads.
- Build succeeded after fixing the AGP assets API configuration. 28 unit tests executed; APK preserved as output/integration-x86_64.apk. Emulator was stopped; restarting the existing Medium_Phone AVD on port 5554 before installation. No physical device used.
- Emulator completed default (emulator-5554 x86_64/API 37).
- Emulator completed fixtures (emulator-5554 x86_64/API 37).
- Emulator completed video-both (emulator-5554 x86_64/API 37).
- Emulator completed video-sign-only (emulator-5554 x86_64/API 37).
- Emulator completed camera-both (emulator-5554 x86_64/API 37).
- Emulator completed camera-sign-only (emulator-5554 x86_64/API 37).
- Initial six emulator cases completed: default OFF, seven fixtures plus five synthetic lighting/no-sign cases, video both/sign-only, camera both/sign-only. Both runtimes score 15 TP/3 FP/0 FN. Diagnostic screenshot attempt exposed sign invalidation coupled to slow video sample intervals; corrected sign-only discontinuity detection using adjacent playback ticks, leaving vehicle tracker reset logic unchanged. Preserve initial outputs and rerun into output/final. The optional S2TLD unit test skipped because no archive property was provided; found the existing ZIP and will rerun all tests with it, without downloads.
- Emulator completed final/default (emulator-5554 x86_64/API 37).
- Emulator completed final/fixtures (emulator-5554 x86_64/API 37).
- Emulator completed final/video-both (emulator-5554 x86_64/API 37).
- Emulator completed final/video-sign-only (emulator-5554 x86_64/API 37).
- Emulator completed final/camera-both (emulator-5554 x86_64/API 37).
- Emulator completed final/camera-sign-only (emulator-5554 x86_64/API 37).
