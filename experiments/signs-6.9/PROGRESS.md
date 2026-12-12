# Phase 6.9 progress

- Read AGENTS.md and 6.4.3 report; start 9c32a563. Main internal sign integration already exists. Preserve YOLO26n/ObjectTracker/GPS and dirty YOLOX. Road/distance/lights/collision features remain deferred.
- ADB lists only emulator-5554; no Samsung S24 FE connected. Prepare ARM64 and device guide; no phone installation or invented measurements.
- Reuse local FP32/FP16-weights/ONNX640 artifacts. Add separate per-sign stable tracking, strict offline Vietnamese TTS, queue/cooldown/settings, model/rate benchmark and emulator validation before any phone deployment.
- Implemented pure per-sign tracking/confirmation and bounded announcement policy; added vi-VN installed non-network voice selection, local WAV probe, explicit missing-data status, volume/rate and OFF switch in existing settings. Source/seek/off/pause cancel speech. Added FP16/ONNX640 adapters using local weights and unchanged 82-label mapping; shared worker admission limits redundant YOLO work while preserving latest-frame pipelines.
- First native install was rejected for debug certificate mismatch; no uninstall/data clear performed. Located the previous local debug key and verified its public SHA256 matches 6.4.3 APK. Added an optional local debug-store property, no key is copied/committed. Build/test passed before this signing correction. Added strict offline-voice eligibility tests and debug-only EOS loop for long MP4 validation.
- Final common-source builds x86_64 and arm64-v8a both succeeded offline with the matching local debug certificate. All45 unit tests passed, zero failures/errors/skips, including existing S2TLD archive test. APK ABI/model/label hashes verified and saved in output/build-validation.json; APKs remain local only. Native fixture validation now running; no physical device connected.

- Emulator completed signed-fixtures: fixtures/fp32, target1FPS, 1s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed video-fp32-1: video/fp32, target1FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed video-fp32-2: video/fp32, target2FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.
- GPU/host-renderer suite stopped after two measured FP32 cases: cleanup force-stop hung; subsequent shell/console probes timed out although get-state reported device. Failed case retained, not PASS. Restarted only verified Medium_Phone port5554, userdata retained, using explicit SwiftShader software renderer for controlled emulator stability. Added optional debug CPU YOLO selection (detector source unchanged); phone default remains GPU-auto/CPU-fallback. Results from renderer/backend profiles must remain separate.

- Emulator completed control-default: default/fp32, target1FPS, 5s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp32-1: video/fp32, target1FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp32-2: video/fp32, target2FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp32-3: video/fp32, target3FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp32-5: video/fp32, target5FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp16-1: video/fp16, target1FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp16-2: video/fp16, target2FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp16-3: video/fp16, target3FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-fp16-5: video/fp16, target5FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-onnx-1: video/onnx, target1FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-onnx-2: video/onnx, target2FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-onnx-3: video/onnx, target3FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed cpu-video-onnx-5: video/onnx, target5FPS, 20s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.
- Completed12 controlled CPU/SwiftShader MP4 configurations (all cleanup succeeded). FP32 target1 achieved~0.896 sign FPS,~1.793 vehicle FPS, pipeline p95~1002ms, zero stale in its short window; higher requested rates did not reach3/5FPS. FP16 showed a long-tail spike; ONNX used more PSS. Keep FP32 640 / conservative1Hz as provisional default, not a Samsung profile. Early video windows had zero confirmed tracks; no live-video identity/voice accuracy claim. Prepare final native offline speech fixture and15-minute emulator observation; S24 remains absent.

- Emulator completed final-offline-speech: speech/fp32, target1FPS, 1s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed final-offline-video-toggle: video/fp32, target1FPS, 35s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed verified-offline-speech: speech/fp32, target1FPS, 1s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed verified-offline-video-toggle: video/fp32, target1FPS, 35s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed verified-offline-camera: camera/fp32, target1FPS, 35s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.
- Final offline speech trace proved actual START and DONE for class64 STOP, ~2.121s, network default none; no repeated start after OFF/ON/session reset. CameraX35s and offline toggle/seek cases completed.15-minute offline MP4 soak now ongoing on final APK; ~6min snapshot307 rows,1 age-stale, no confirmed live signs so far. Do not interpret accepted empty-result frames as recognized signs.

- Emulator completed verified-offline-soak: video/fp32, target1FPS, 900s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.
- Completed actual15-minute offline emulator soak:902.04s,785 sign results,~0.870signFPS/~1.530vehicleFPS,pipeline852/1172ms,8stale(1.02%),0published-stale,PSSpeak345581KiB.0confirmed live-video frames/0live sign utterances; no motion accuracy claim. Radios restored. Final code review hardened PixelCopy sign generation capture at request time; targeted rebuild/tests and toggle/seek validation follow, without rerunning matrix/soak or relabeling the old APK hash.

- Emulator completed final-generation-toggle: video/fp32, target1FPS, 35s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed final-settings: settings/fp32, target1FPS, 5s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.

- Emulator completed final-default-off: default/fp32, target1FPS, 5s observed; actual logs, RAM, emulated battery/thermal and screenshot preserved.
- Final ticket fix passed all45 tests and both ABI builds;35s native toggle/seek plus settings/default OFF completed.0published stale in all collected cases. Final ADB still emulator-only; post-restart am_anr0, exit-info force-stops only. Device video SHA matches local. Final REPORT/checkpoint/guide/aggregate complete; S24 and motion-video accuracy explicitly unverified. Ready for guarded source-only commit/push.
- Committed implementation/report/aggregate as4e01c913 and pushed origin/main; remote SHA verified. Final tree after code commit only original dirty YOLOX. Closing handoff records completed local work and explicit unverified phone/motion-video scope; no artifacts or credentials published.
