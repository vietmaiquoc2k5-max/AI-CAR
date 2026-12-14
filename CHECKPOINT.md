# Phase 7.4 checkpoint - final verification IN PROGRESS

Baseline main/origin: d71b8cf22e3f866ef5b294417fa17fa0e09da372, verified by ls-remote.
User request: attachment be92a020-b757-41ef-85d3-3dfc93d34e66/Pasted text.txt.
Read AGENTS.md and Phase 7.3 reports/architecture. Preserve dirty vendor/YOLOX.
Main app, models, CameraX/tracker, lane pause, old databases and trips unchanged.

## Current implementation

Existing experiments/traffic-database-7.2/android, com.aidrive.gpspilot72,
versionCode 3 / 7.4-navigation. OSRM/FOSSGIS online car route API v1, configurable
HTTPS endpoint, real geometry/distance/duration/steps/alternatives and route overlay.
Nominatim button-triggered/cached online Vietnam search; FTS5 remains local.
Developer/user explicitly accepted public Nominatim policy: single active client,
no autocomplete or GPS bias, 1.5s budgets, disclosure/consent before requests.
Map and routing modes independent. No operational offline graph/provider.
Conservative visual navigation trial, weak/stale/ambiguous GPS stop guidance,
multiple moving off-route fixes, 30s reroute cooldown, route kept on failure.
GPS >8s gaps require TWO new fixes. Route session restores as preview only.
Manual Vietnamese TTS capability probe; automatic guidance speech always OFF.
Collapsed map controls, compact route banner, adaptive landscape layout.

Queued cancellation fixed: volatile UI generation guard, cancel disables HTTP gate,
provider/search tickets captured before queueing; canceled tickets cannot send HTTP
when a later request re-enables networking. Instrumentation verifies zero HTTP.
Production SOURCE FROZEN unless a real final-test failure requires changes.

## FINAL product APKs (all earlier hashes superseded)

ARM64: experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-arm64-v8a-debug.apk
103390030 bytes; SHA e4ff0a0c1393b3ffbc2102ce70eb4c0bca49842142093f93d2b98451a4051d69.
x86_64: experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-x86_64-debug.apk
103713984 bytes; SHA fa5bed00213fe2b36c5af13918d27489713abd169b5016f6d0babfe0044bd4d5.
29 unit tests PASS; both builds and Lint PASS (0 errors / 74 warnings).
artifact-audit.json: identical DEX; no BRouter/RD5 in product; map/traffic hashes unchanged.

BRouter 1.7.10 MIT: source archive SHA
6895a2607ca9c477797996f152455c9c9529135cad5748dfebdc1b9d65ade1ec.
101 Java sources release 11, test-only JAR. Official E105_N10.rd5 36005066 bytes,
SHA 875b1afcb7ee5c1f77d239c9743f2f5fb59179a08a68c6c867a2f6ce3bf66470.
NO-GO operational offline: RestrictionData.isValid only accepts generic restriction
key; conditional/vehicle restrictions not validated. PBF inventory found 1384
restriction:conditional + 5 motorcar conditional relations. Valhalla 3.7.0 evaluated,
not cross-built/JNI integrated. No fabricated graph or routes.

## Active final pipeline - DO NOT duplicate phone actions

exec session 12381 RUNNING: final emulator 3 real routes + network loss/restore +
stale-generation gate + offline voice -> installed audit -> S24 final 30 online +
30 BRouter feasibility + public geocoder -> guarded product UI -> installed audit ->
900-second phone observation --cold-start --require-foreground -> summarize -> reports.
All automated routing points are PUBLIC planning fixtures, never physical GPS.
Old revisions passed 30/30 + 30/30, but evidence must match FINAL APK SHA above.
Current pipeline overwrites final navigation-phone/emulator.json with tested hashes.

Emulator-only WiFi/mobile toggles authorized previously; restore both initial states.
Phone network/GPS never changed. User explicitly said phone may be reopened NOW
and reserved for 15 minutes after another app interrupted the first attempt.
Owned observer processes from earlier attempts were stopped, phone UI untouched.
Current observer must stop/save partial evidence if another app takes foreground.
DO NOT claim 15 minutes until >=900s with all ActivityManager samples foreground.
App diagnostic foreground can be stale; use ActivityManager, not stale diagnostics.
Prior incomplete observation metadata remains in output/phone-observation-blocked.json.

After emulator stage, update emulator installed audit/capture short on FINAL APK
without routing/search API overlap. Do not disturb phone's long observation.
Once final pipeline succeeds, regenerate reports if needed, replace this checkpoint
with final measured results, inspect/stage source/docs/small redacted JSON only,
commit locally. NO PUSH until user confirms the specific Phase 7.4 commit.

Build key C:/Users/vietm/.android/debug.keystore (never replace/uninstall).
R: is existing workspace alias; SDK/JDK/Gradle settings in Phase 7.4 README.
No .git hooks configured earlier. Raw logs/screenshots/UI XML/private names stay
ignored output/private; graph/JAR/PBF/cache stay ignored data. No device serials,
private GPS coordinates, speeds or CSV contents in published reports/commit.
