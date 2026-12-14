# Phase 7.4 checkpoint - final handoff

Original baseline main/origin: d71b8cf22e3f866ef5b294417fa17fa0e09da372.
Existing local snapshot 6906c5c9 was created outside this agent's commit commands
while work ran; preserved unchanged. Supplementary final handoff commit follows it.
No Phase 7.4 push by this agent; user must confirm the specific final commit first.
Pre-existing dirty experiments/vtsr-android-5.5/vendor/YOLOX remains untouched.

## Product and scope

Same experiments/traffic-database-7.2/android / com.aidrive.gpspilot72,
versionCode 3 / 7.4-navigation. Main app and all AI/camera/model/lane/data modules
unchanged. Existing GPS/TripLogger behavior retained, never auto-record CSV.

Nominatim explicit-button Vietnam search, cache/1.5s budget, no autocomplete/GPS
bias, configurable HTTPS endpoint and separate consent. Developer/user explicitly
accepted public Nominatim policy in this session; use one active client at a time.
OSRM/FOSSGIS real car route geometry/steps/distance/duration/alternatives, source
label, static model ETA, preview/cancel/start visual trial. No traffic ETA claim.
Map and routing modes independent; prior online route remains on offline map.
OFFLINE routing has no operational graph/provider and makes no HTTP calls.
Visual GPS progress/reroute is conservative and experimental, not field validated.
GPS gaps >8s require TWO new fixes. Multiple moving off-route samples + 30s cooldown.
Generation tickets captured before queueing prevent canceled old requests sending
HTTP after re-enable/consent revocation. Restore private route session as preview
only; leaving app pauses visual guidance. Automatic navigation TTS always OFF.

## Final APKs (ignored, installed and device hashes verified)

ARM64: experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-arm64-v8a-debug.apk
103390030 bytes; e4ff0a0c1393b3ffbc2102ce70eb4c0bca49842142093f93d2b98451a4051d69.
x86_64: experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-x86_64-debug.apk
103713984 bytes; fa5bed00213fe2b36c5af13918d27489713abd169b5016f6d0babfe0044bd4d5.
Production source matches artifact-audit.json; identical DEX across ABIs.
Bundled map/search ZIP SHA 64eb22182774f03c2ce2ee285dba0677aa94641cd2ca0cfbed41cb19d409f1c9.
Traffic DB SHA dbc1fa5ce892de651262765407d150faf4c80aedee9a0b1094b9bad61807b17f unchanged.

## Final validation

29 unit tests PASS, both builds PASS, Lint 0 errors / 74 warnings including final
test-only guards. S24 FE SM-S721B ARM64/API37 install -r, no uninstall/data clear.
30/30 real OSRM routes, 30/30 BRouter feasibility calls (25 HCM pairs +5 repeats).
Online median 250.0ms; BRouter median 483.0ms.
Public fixture recalculation 266ms, NOT GPS field reroute.
Three public geocoder queries/cache and product UI route/search/steps/theme/source,
consent revoke and process preview restore PASS. Old 3 phone /11 emulator files
hash-preserved. Emulator actual validated-network loss then recovery with WiFi/
mobile states restored; phone network/GPS never changed. Canceled ticket HTTP=0.

Final S24 observer: 907.2s, 174/174 ActivityManager foreground and fresh
heartbeat samples, max diagnostic age 0.648s, crash/ANR 0, fatal false,
restart false, logging active 0 samples, old data hashes preserved. Cold process
first frame 337ms (not map readiness). PSS sampled 152.55..222.72MiB.
HWUI p50/p95 5/11ms, 55/1753 janky; NOT MapLibre GPU FPS.
Phone GPS callbacks in this observer 0; no field-drive validation.
Emulator Vietnamese voice synthesized offline with both radios off (107306 bytes);
phone vi voice synthesized while connected (107292 bytes), not phone-offline proof.

Physical landscape screenshot was invalid and excluded/deleted, never committed;
S24 portrait/product source changes verified, actual landscape verified on emulator.
Future screenshot helper checks foreground before/after and landscape dimensions.
Observer now defaults to metrics only; optional screenshots double-check foreground.
Raw logs/UI XML/screenshots/private filenames remain ignored output/private.
No serial, private GPS coordinates, road/speed/trip contents in public JSON/reports.

## Offline blocker / continuation

BRouter 1.7.10 MIT, 101 Java sources release11, TEST-ONLY JAR/graph.
Source archive SHA 6895a2607ca9c477797996f152455c9c9529135cad5748dfebdc1b9d65ade1ec.
Official E105_N10.rd5 36005066 bytes, SHA
875b1afcb7ee5c1f77d239c9743f2f5fb59179a08a68c6c867a2f6ce3bf66470.
No engine/RD5 in product APK. RestrictionData.isValid accepts only generic key;
conditional/vehicle-specific and maneuver correctness not proven. Vietnam PBF
inventory:1384 restriction:conditional +5 motorcar conditional. Valhalla3.7.0 is
next candidate, not cross-built/JNI integrated. No operational offline routing,
34-region routing packs/mosaic, legal turn oracle or TTS automatic guidance.
GO online preview/controlled replay; NO-GO operational driving/main integration.

Build/use/report links: experiments/hybrid-navigation-7.4/README.md,
HYBRID_NAVIGATION_REPORT.md, ROUTING_ENGINE_EVALUATION.md, ROUTING_BENCHMARK.md,
NAVIGATION_TEST_REPORT.md. write_reports.py regenerates measured reports.
Use existing C:/Users/vietm/.android/debug.keystore; never generate replacement.
R: is existing workspace alias. No active observer or outstanding phone window.
Test runner uses NEW_TASK|CLEAR_TASK for singleTop activity; host requires successful
instrumentation finish before accepting report. Earlier debug/partial runs stay in
ignored data/private history. JDWP diagnostic forward removed; no device root used.
Stage/commit source/docs/small redacted evidence only. NO PUSH without specific SHA approval.
