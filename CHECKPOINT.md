# Phase 7.3 checkpoint — implementation and validation complete

Baseline: main `8968fa004dc654fd3354645689455922d59c1bc5`, verified against origin.
Pre-existing dirty `experiments/vtsr-android-5.5/vendor/YOLOX` is preserved; never stage it.
Main app, models, CameraX/tracker, lane pause, Phase 7.0/7.1 DBs and old trips are unchanged.

## Current product

Existing `experiments/traffic-database-7.2/android`, same `com.aidrive.gpspilot72`,
versionCode 2 / 7.3-hybrid. MapLibre 12.3.1, OpenFreeMap online, local MVT/glyph map,
AUTO/ONLINE/OFFLINE, raw GPS marker, follow/recenter/heading, light/dark, local
package import/delete/rollback and official 34-region names/codes. No routing
provider/graph or automatic voice. GPS/trip details remain available.

Native FTS5 name search: Vietnamese accent folding, coordinates, local history and
favorites. Urban HCM map version `7.3-20261214-fts1`: 60,542 named OSM records,
265 tiles, 63 glyph ranges; bbox `[106.55,10.65,106.85,10.90]`, zoom 7–14. Not the
whole HCM administrative area or nationwide offline coverage. Map/routing/traffic
are separate data types; no traffic DB is used as the basemap or a routing graph.

## Final local APKs (ignored)

- `experiments/hybrid-map-7.3/output/ai-car-hybrid-7.3-arm64-v8a-debug.apk`
  SHA-256 `c9276f78c45cce9823bda5a8e97f45f83da08be9953d41da05ccdb8b70bd5185`.
- `experiments/hybrid-map-7.3/output/ai-car-hybrid-7.3-x86_64-debug.apk`
  SHA-256 `4495f8406bb7178228178fa062d7c1a034535f127176e6aec4a5a6cda684e804`.
- ZIP `experiments/hybrid-map-7.3/output/hcm-map.zip`
  SHA-256 `64eb22182774f03c2ce2ee285dba0677aa94641cd2ca0cfbed41cb19d409f1c9`.

Both installed APKs were hashed on device and match audited builds.
Build/use instructions: `experiments/hybrid-map-7.3/README.md`.

## Validation

Both ABI builds, 13 unit tests, assembleDebug and Lint pass (0 errors).
Emulator verifies real HCM/Hanoi/Khánh Hòa rendering, offline road features,
FTS5/accent equivalence, camera retention, themes/orientation, package rejection,
explicit CSV start/stop, SAF open/cancel and no automatic recording after resume.
Old 3 databases and 7 CSVs remain hash-identical. Full real network loss triggers
AUTO fallback/recovery. User explicitly approved emulator WiFi and mobile-data
changes; both original settings were restored. S24 connectivity/GPS settings unchanged.

S24 FE SM-S721B ARM64/API 37: install -r, real online/offline/zoom/theme/outside-extent
UI and name search (36 ms one observed query). Final APK observed for 911.3 seconds,
0 crash/ANR/restart, old 3 files preserved, no automatic recording. Two physical
GPS callbacks, fresh/non-mock samples in OFFLINE and ONLINE basemap states. No
coordinates exported; no ground-truth driving/accuracy validation. PSS sampled
112.35–380.82 MiB; HWUI p50/p95 7/26 ms. HWUI is not MapLibre GPU FPS; no 60 FPS claim.

Small redacted JSON evidence is in `experiments/hybrid-map-7.3/output/`. Raw logs,
screenshots, UI XML, private filenames/hashes and thermal/battery data are under
ignored `output/private/`. CSV contents were not copied/published.

Reports: `HYBRID_MAP_REPORT.md`, `HYBRID_NAVIGATION_ARCHITECTURE.md`; experiment
`ANDROID_VALIDATION.md`, `BENCHMARK.md`, `PACKAGE_SIZES.md`, `DATA_SOURCES.md`.
`write_reports.py` regenerates them from measured, redacted JSON.

## Continuation

Use the existing Phase 7.2 key via `--debug-keystore`; never generate a replacement
or uninstall on signature mismatch. Correct local key:
`C:/Users/vietm/.android/debug.keystore` (not workspace `.android/debug.keystore`).
Build helper uses --no-daemon/--max-workers=2. Unicode Windows paths require an
ASCII alias verified in the same shell; only remove aliases created for this task.
PBF cache signatures guard bbox/PBF changes; increase --version and supply actual
snapshot/update UTC to create a separate package version.

Initial offline rendering stalled on missing glyph dependencies; all required
ranges now bundled and actual rendered-feature tests pass. Style parsing alone is
not a render PASS. AndroidX local signature receiver permission is retained; SDK
ACCESS_WIFI_STATE is removed. Pinned license texts are in pilot assets.

Next: scoped BRouter ARM64 feasibility experiment; compare Valhalla if needed.
NO-GO for operational navigation/main integration until real graph, one-way/turn/
conditional restrictions, maneuvers, field GPS and performance gates pass. Full
HCM/34-region datasets, boundary polygons/mosaic, automatic traffic-package choice
and a distribution server remain unfinished.

Review/commit source, docs and small results only. Never stage APK/PBF/SQLite/tiles/
fonts/cache/private captures/keys. No push until the user confirms the specific commit.