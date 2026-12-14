# Phase 7.0 — Vietnam traffic database research

Standalone Python experiment; no Android integration. Results and decision are in
[TRAFFIC_DATABASE_RESEARCH.md](../../TRAFFIC_DATABASE_RESEARCH.md).

## Reproduce (PowerShell)

Run from this directory. Relative PBF paths are intentional: libosmium's Windows
native file reader in this environment cannot open the accented absolute workspace path.

```powershell
$env:PYTHONUTF8='1'
python -m venv .venv
.venv/Scripts/python.exe -m pip install -r requirements.txt
.venv/Scripts/python.exe download.py
.venv/Scripts/python.exe research.py
.venv/Scripts/python.exe recover_boundary.py
.venv/Scripts/python.exe audit_boundaries.py
.venv/Scripts/python.exe -m unittest test_research -v
.venv/Scripts/python.exe evaluate.py
.venv/Scripts/python.exe validate_corridors.py
.venv/Scripts/python.exe verify.py
.venv/Scripts/python.exe write_report.py
```

`download.py` uses six concurrent ordinary public HTTP range downloads, checks
ETag consistency and the published MD5, and records SHA-256. Do not mix partial
chunks from different snapshots: archive/remove the local `data` directory before
downloading a new daily snapshot. `research.py` refuses to overwrite an existing DB.
Archive the local DB before rerunning extraction.
Use `download.py --url https://download.geofabrik.de/asia/vietnam-261213.osm.pbf`
to request the dated snapshot from this run, subject to Geofabrik retention; always
compare its hash to the saved download manifest rather than assuming equality.

`data/` (PBF), `.venv/`, `output/*.sqlite*`, HTML maps, logs and screenshots stay
local and are ignored by Git. Small JSON/CSV evidence is committed. Open
`output/traffic-map.html` for interactive layers. Geometry and popups are embedded;
Leaflet assets and OSM background tiles require network. SQLite lookup itself is offline.
The map shows at most 600 evidence rows per priority bounding box, plus speed ways;
it is not a national rendering or a claim of complete coverage.

## Schema and interpretation

- `roads`: OSM way IDs, full ordered node IDs/geometry, geodesic length, raw tags,
  explicit oneway/maxspeed fields, OSM edit timestamp, province by geometric midpoint.
- `road_index`, `feature_index`: SQLite RTree bounding boxes in WGS84; rectangle
  lookup only. Candidate distance and course filtering happen in Python.
- `features`: unique `(osm_type, osm_id, tag_key)` evidence, value, direction,
  optional linked way, representative coordinates, source, OSM edit timestamp.
  Multiple tags on an object are multiple evidence rows, not multiple physical signs.
- `relations`: complete restriction/enforcement member IDs, roles, raw tags.
  A resolved relation position may be a from-way midpoint; it is not a measured
  sign or camera location. Unresolved coordinates remain NULL.
- `node_road_links`: all shared-node links. A feature's single `road_id` is assigned
  only if that node belongs to exactly one stored road. Junction ambiguity is retained.
- `provinces`: assembled OSM admin-level-4 areas explicitly tagged `ISO3166-2=VN-*`.
  Administrative vintage comes from this snapshot, not a hard-coded 63/34 list.
- `metadata`: input SHA-256, PBF replication timestamp, generation time, ODbL attribution.

Deduplication removes repeat imports of the same OSM tag identity. It deliberately
does not merge nearby independent OSM objects: two carriageways, opposite-facing
signs, a sign node plus a way regulation, or a camera plus enforcement relation
can be distinct. Physical-object deduplication across sources remains unverified.

Coverage denominator is the sum of mapped motor-road **way lengths** in the extract,
including service roads and both separately mapped carriageways; excludes foot/cycle
paths, construction/proposed roads. This is not lane-km, centerline-km or percentage
of the real Vietnamese network. Speed numerator counts a way once if any of
`maxspeed`, `maxspeed:forward`, `maxspeed:backward` exists. Numeric subset accepts
plain numeric values only. Conditional/vehicle/lane tags are preserved separately
and do not count as unconditional coverage. A single directional tag does not mean
both travel directions are covered. No national legal default is synthesized.

Province totals use a road midpoint, without splitting cross-boundary ways; feature
totals use representative points. Priority city/Phan Rang totals use explicit urban
bounding boxes, not administrative city limits. Roads must be wholly inside these
boxes; points need only be inside. `UNASSIGNED`/`AMBIGUOUS`/`UNLOCATED` are retained.
National totals describe the Geofabrik extract, which may contain bordering objects.

`evaluate.match` projects each nearby polyline segment to local meters, filters
within 50 m and course within 45°, and sorts by distance + 0.2 × heading error.
It honors explicit oneway `yes/1/true/-1`, but does not implement roundabout implied
oneway, conditional access, vehicle exemptions, turn routing, bridge/tunnel levels,
GPS uncertainty, speed-dependent bearings, route history, or sign-facing semantics.
An unknown direction is not interpreted as both directions for warnings.

Replay chooses 100 deterministic real ways per priority area and the midpoint/course
of each longest segment. It checks candidate recall, top result, ambiguity and reverse
course exclusion for explicit oneways. These are consistency checks against OSM,
not GPS ground truth, sign accuracy or authorization to emit driving warnings.

## Sources checked on 2026-12-14

- [Geofabrik Vietnam](https://download.geofabrik.de/asia/vietnam.html) and
  [OpenStreetMap copyright](https://www.openstreetmap.org/copyright): downloaded;
  ODbL 1.0, © OpenStreetMap contributors. Distribution of a derived database needs
  attribution and applicable ODbL share-alike obligations. No completeness guarantee.
- [Mapillary export instructions](https://help.mapillary.com/hc/en-us/articles/4407521157138-Downloading-map-data-via-the-Mapillary-web-app):
  geographic map-feature export is available through signed-in UI/API; its terms,
  including commercial provisions, apply. No credentials supplied; no data imported.
  [Traffic Sign Dataset](https://www.mapillary.com/dataset/trafficsign) is a separate
  image-training dataset; landing page and terms required login in this session.
  Its [paper](https://arxiv.org/abs/1909.04422) describes academic research availability.
  Do not assume image-dataset rights authorize commercial offline map redistribution.
- [VNOpenmap](https://vnopenmap.pro.vn/): direct request returned HTTP 403. Public
  search index describes local GPS warnings and OSM-derived mapping. No open bulk
  warning-dataset endpoint or license was verified. App being free and OSM basemap
  attribution do not license its separately curated camera points. No APK unpacking,
  private endpoint probing or protection bypass was performed. Website's advertised
  counts are not imported, independently verified, or included in our measurements.
- [HCMC government announcement](https://tphcm.chinhphu.vn/nguoi-dan-duoc-tu-do-khai-thac-nhung-du-lieu-nao-cua-tphcm-101240806180006659.htm)
  identifies camera-location open data. [Official data portal](https://data.hochiminhcity.gov.vn/)
  links to [public open data](https://opendata.hochiminhcity.gov.vn/), which returned
  a human-verification challenge. Stopped there; no camera dataset downloaded.
  Dataset-specific license, coordinates, dates and enforcement types remain unverified.
- [Official HCMC traffic portal](https://www.giaothong.hochiminhcity.gov.vn/)
  and [guide](https://giaothong.hochiminhcity.gov.vn/Userguide/) expose monitoring
  cameras and speed-sign viewing. Viewing a camera does not prove speed/red-light
  enforcement or grant a bulk redistribution license. Not imported.
- [CSGT](https://www.csgt.vn/) and [VEC](https://www.duongcaotoc.com.vn/web/guest):
  official traffic information leads. No reusable national geocoded restriction/
  enforcement download with verified license was identified during this run.
  News, violation lookups and route kilometer descriptions are not GPS inventories;
  no guessed coordinates were generated.

No paid API was used; only OpenStreetMap data (Geofabrik plus the public OSM
boundary recovery below) is included in the experimental database.

### Boundary recovery

The clipped PBF contains 34 Vietnamese level-4 relations but initially assembled
only 33 polygons. `recover_boundary.py` fetches the full Khanh Hoa relation from
the public OpenStreetMap API under the same ODbL license. It refuses objects newer
than the PBF replication cutoff, requires a valid assembled polygon, and updates
province assignment only for points covered by that polygon. It stores source,
hash, timestamps and changed row counts in DB metadata and boundary-recovery.json.
No traffic point is added and no guessed polygon repair is used. After this step
all 34 province polygons are available. Other unresolved/border objects remain
explicitly unassigned. The public API XML stays in ignored `data/`.
