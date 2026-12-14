# Phase 7.1 — traffic data expansion and mobile optimization

See [TRAFFIC_DATABASE_EXPANSION.md](../../TRAFFIC_DATABASE_EXPANSION.md) for measured
results and GO/NO-GO. The main Android app and Phase7.0 database are unchanged.
No model is trained, no driving alert is issued, and no live GNSS is captured.

## Reproduce

Python 3.11+ standard library is sufficient. Run from this experiment directory.
The existing Phase7.0 Python environment may also be used. The source DB must match
SHA-256 `892f3329137791c325f4cf3578f848f73dd22453611d828c91ebe4dad16b2bae`.
Archive this experiment's generated databases before rebuilding; the builder
refuses to overwrite an existing DB. Do not modify the Phase7.0 source.

```powershell
$env:PYTHONUTF8='1'
python probe_sources.py
python catalogue.py
python compact.py --region pilot
python compact.py --region hcm
python compact.py --region khanhhoa
python preserve_tags.py
python finalize.py
python validate.py
python region_metrics.py
python test_phase71.py
python fetch_sqlite.py
```

Use `SQLITE_TMPDIR` on a drive with sufficient space, or the configured in-memory
temporary storage, when the system temporary drive is full. `preserve_tags.py`
also performs exhaustive tag roundtrips and VACUUM on these three experiment packs.
`finalize.py` creates a raw Phase7.0-format database with exactly the same selected
road/feature identities for a fair storage/performance comparison.

Android harness requires JDK17+, SDK37, Build-Tools36.0.0 and the root Gradle wrapper.
From the repository root:

```powershell
.\gradlew.bat -p experiments/traffic-database-7.1/android-harness assembleDebug
```

Then, from this experiment directory, with emulator-5554 booted:

```powershell
python android_runner.py --adb "$env:ANDROID_HOME/platform-tools/adb.exe"
```

It verifies x86_64/API37, installs only `com.aidrive.traffic71`, pushes the experiment
DB, checks its SHA-256, runs the replay, and saves actual report, Logcat and screenshot.
The harness has no network, camera or location permissions. Native Android framework
SQLite failed with `no such module: rtree` in the first run (saved separately).
The working harness uses the official public-domain SQLite3.55.0 Android AAR,
verified against the publisher's SHA3-256 and kept under ignored `data/`.
The runtime confirms SQLite version and ENABLE_RTREE; main app dependencies stay intact.
Only x86_64 was tested. These are emulator timings and real OSM geometry replays,
not field GPS, road sign accuracy, or production hardware performance.

In this session a private AVD/config/data directory on F: and a temporary ASCII
drive alias R: were needed because C: initially lacked free space. Original AVD
data was retained. No unrelated files were deleted.

## Database design and limits

- Pilot core: entire OSM Khánh Hòa and HCMC provinces, plus all mapped national
  motorway/motorway_link ways in the Vietnam extract, including possible border
  objects rather than a verified official expressway inventory. A fixed 100m bounding-box halo includes nearby
  parallel/service/crossing roads. Relation member-way closure is included separately.
- Province packs use the same halo/closure policy. `core` separates coverage from
  contextual halo geometry. Midpoint province assignment is inherited from Phase7.0.
- Ordered coordinates use zlib of uint32 vertex count plus little-endian float64
  lon/lat. Every source double and vertex is retained; no geometry simplification,
  resampling, quantization or lane merging is used.
- Ordered OSM node IDs use compressed JSON; relation members/roles and conditional
  rules are preserved. `complete=0` relations cannot be used as resolved turn rules.
- Road/feature RTree bounds are copied from Phase7.0. As in that DB, bounds are
  float32 with outward rounding; exact distance uses retained float64 geometry.
- Object tags are normalized once per OSM identity. Only six editor/import keys
  are discarded; all unknown semantic keys, fixme, survey/check dates, vehicle
  restrictions, bridge/tunnel/layer and lane/conditional tags remain available.
- `expansion` indexes additional existing raw OSM tags (toll, minspeed, axle/weight
  rating, lane access, conditional oneway) with review_status=unverified. Existing
  `(osm_type,osm_id,tag_key)` identities are excluded. These are not newly surveyed
  points, and do not increase measured maxspeed coverage.
- Objects with absent coordinates stay NULL. Surveillance stays distinct from
  enforcement cameras. A camera node and relation referencing its device are not
  counted as two physical cameras. Nearby signs are not merged by radius.
- Matching flags ambiguity, handles explicit/reverse/implied roundabout oneway,
  preserves level information, and blocks warning eligibility. Without a route,
  verified level or GNSS history, bridge/parallel-road ambiguity is unresolved.
  Candidate completeness is verified on the saved cases, not all possible positions
  or arbitrary locations outside the core/halo. A live client must gate package edges.

## Speed rules

`speed_rules.json` cites the official consolidated regulation and excludes the
December2026 draft. `rules.py` returns `direct_mapped`, `inferred` or `unknown`.
It never infers a legal speed from highway class, urban administrative polygons,
missing OSM tags, or a general motorway speed envelope. Default inference requires
explicit verified vehicle, non-expressway, absent-sign, signed built-up boundary
and road-layout context. Conditional/vehicle/lane limits fail closed when unresolved.
No inferred result can warn. Explicit OSM tags are not field-verified signs either;
all warning eligibility and package alerts remain false in this phase.

## Updates and rollback

```powershell
python update.py fetch-osm --check-only
python update.py fetch-osm
python update.py install output/pilot.sqlite output/package-manifest.json
python update.py rollback
```

The check/download commands can be invoked periodically by an existing scheduler;
this phase does not create a system scheduled task. Geofabrik full PBF updates go
to this experiment's ignored data directory and verify published MD5 plus SHA-256.
The Phase7.0 database is never updated in place. New PBF ingestion/review/packing
remains a separate stage; incremental OSC ingestion is not implemented here.
New release builds can use `compact.py --release-version <unique-version>`.
Reusing a version with a different checksum is rejected.

Package activation validates SHA-256, size, schema/user_version, source snapshot,
region, version, license metadata, RTree availability and integrity. It stages an
immutable release and atomically replaces one state file containing current and
previous pointers. A lock prevents concurrent activation. Rollback validates the
previous package before swapping state; failed updates do not replace current.
Interrupted pending files are never considered active. A stale lock requires manual
inspection after confirming no updater is running. Checksums detect corruption;
they are not publisher signatures. No production package host/signing/deployment
or power-loss hardware test is claimed. Tests of failure/rollback use explicit
operational fixtures and do not contribute traffic evidence.

## License and artifact policy

OSM-derived data: © OpenStreetMap contributors, ODbL1.0:
https://www.openstreetmap.org/copyright . Source snapshot/hash and attribution are
stored in metadata, build manifests and the report. SQLite runtime is public domain:
https://www.sqlite.org/copyright.html . No paid API is used.

`data/`, SQLite, AAR, APK, caches, emulator disks, screenshots and logs stay local.
Only source, documentation and small measured JSON/CSV evidence are committed.
