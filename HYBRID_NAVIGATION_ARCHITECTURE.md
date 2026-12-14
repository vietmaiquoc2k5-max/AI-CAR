# Phase 7.3 — Hybrid map and navigation foundation

> This document records the Phase 7.3 foundation. The current pilot adds Phase 7.4
> online routing/search and visual navigation trials; see
> [navigation report](HYBRID_NAVIGATION_REPORT.md) and
> [engine evaluation](ROUTING_ENGINE_EVALUATION.md). Map and routing modes are now
> independent: map OFFLINE blocks renderer HTTP; routing/search OFFLINE blocks
> provider HTTP. Previously accepted routes remain local. BRouter is test-only,
> operational offline routing and automatic navigation speech remain disabled.

The existing `experiments/traffic-database-7.2/android` project remains the owner
of `com.aidrive.gpspilot72`. This is not integrated into `com.aidrive.assist`.

## Data boundaries

| Data | Owner | Purpose | Cannot substitute for |
| --- | --- | --- | --- |
| OSM MVT XYZ + local glyphs, schema 73 | MapPackageStore | Map display | A routing graph or traffic evidence |
| SQLite/RTree schema 71 | Existing PackageStore/RoadDatabase | Conservative road/maxspeed lookup | Basemap or complete routing graph |
| Future engine-specific graph | OfflineRoutingProvider | Legal vehicle route search | Basemap |
| Local CSV | Existing TripLogger | Explicit foreground trip recording | Online telemetry |

MapView owns its renderer and loads only visible vector tiles from disk/HTTP.
Offline package manifests are small metadata in memory; full regional geometry
is never loaded as a single Android GeoJSON. Preparation on PC may use more RAM.

## Source selection

`HybridPolicy` is pure Kotlin. OFFLINE can only select a local package; ONLINE
never silently falls back; AUTO requires eight healthy seconds before online
recovery and falls back immediately on connectivity/service failure. Validated
Android network connectivity and HTTP service health are separate signals.

`HybridMapPanel` uses a bounded OkHttp client: 8 s connect, 10 s read, 15 s call,
no automatic connection retry. Service probes run off the UI thread: 60 s when
healthy, 30 s for the first failures, then 120 s. The native renderer reuses the
same HTTP factory. OFFLINE atomically denies HTTP, cancels pending calls, switches
to a fully local style/glyph/tile tree and overrides native connectivity. Native
cached resources may still render; no external URL exists in the offline style.
Previously sent requests cannot be undone. Airplane-mode testing needs user consent.

Style changes occur only when source, selected package or theme changes. Camera
position, zoom, bearing and tilt are restored after style load. GPS subscription
and CSV logger are owned by MainActivity and remain independent of map services.
Gesture camera movement turns follow off. Recenter/follow and north/heading-up
use GPS bearing only above 2 m/s. A stale or rejected fix hides the marker; no
road snapping or implied speed is introduced. Map marker uses raw GPS; smoothing
is deferred until accuracy/motion validation is available.

All MapView lifecycle callbacks are forwarded. MainActivity retains its existing
foreground GPS and stop-recording-on-background behavior. Import, hashing and
database queries run on serialized workers; UI receives metadata updates.

## Local package lifecycle

Schema 73 ZIP: `manifest.json`, `tiles/z/x/y.pbf`, `glyphs/Noto Sans Regular/range.pbf`,
font license, and optional `search.sqlite` (search schema 1).
Manifest includes region/name, official admin code, bbox, version/update date,
source/snapshot/license, min/max zoom, uncompressed bytes and each file's SHA-256.
Directory/path traversal, duplicate entries, unexpected paths, schema mismatch,
oversized archives/files, missing files and checksum mismatch are rejected.

Import stages a new directory, verifies every file, then renames it into immutable
versioned storage. Active selection is committed only after success. Existing
versions are retained; choosing one is rollback. Reimport revalidates an existing
version. The search index also passes native SQLite quick_check, row count and an
actual FTS5 query before activation. App process interruption leaves only a `pending-*` directory, never an
active half-package. A later cleanup UI is still needed for orphaned staging.
Checksums detect corruption, **not publisher authenticity**: only import trusted ZIPs.
No download server/catalogue has been configured and no fake download controls exist.

The official 34-region catalogue contains names/codes only. Map coverage is the
installed package's bbox, not a claim of verified administrative polygons.
GPS may choose another installed overlapping package. Polygon boundary matching,
adjacent-package mosaic, automated traffic-package selection, multi-package download
and nationwide offline generation remain follow-up work. A bbox may include empty
areas or other administrative regions; a package label never proves legal boundaries.

## Search

The PBF-derived map package now includes 60,542 named OSM geometry records in an
optional SQLite FTS5 index. Names, roads, POIs, parks, buildings and named water
features are searched locally. Vietnamese queries use Unicode NFD, remove combining
marks and map đ→d; original display names remain intact. User text becomes at most
eight quoted literal prefix tokens, preventing FTS operators from changing query
semantics. The implementation uses [FTS5](https://sqlite.org/fts5.html), with no
online autocomplete or geocoder dependency.

Queries run on the map worker with read-only SQLite handles, bounded results and
stale-result rejection when activity/package/query changes. Selected results pan
the camera; the vehicle marker continues to use GPS. Coordinate search is global;
name search is limited to the selected installed package. Older map packages keep
working with coordinate search even if they lack an index. Native FTS and accented/
unaccented equivalence are validated separately from PC index creation.

Points are actual OSM node coordinates or representative points derived from way/
polygon geometry; they are not verified house addresses. House-number/address
geocoding is not implemented. Search history (30 entries) and favorites are local,
and existing coordinate-only history entries remain readable. Long-press can save
a map point. Queries/history are excluded from diagnostic reports and uploads.

[Public Nominatim policy](https://operations.osmfoundation.org/policies/nominatim/)
requires application identification, attribution, cached user-triggered searches
and an aggregate limit of 1 request/s; it prohibits client-side autocomplete.
Use a self-hosted/configurable endpoint for sustained use. Do not silently send
the user's current GPS as a search bias.

## Routing evaluation and Phase 7.4 decision

| Engine | License | Android ARM64 assessment | Vehicle/constraints | Offline graph, RAM and timing |
| --- | --- | --- | --- | --- |
| [OSRM](https://github.com/Project-OSRM/osrm-backend) | BSD-2-Clause | Server-oriented C++; NDK/JNI port needed, not an Android SDK | car Lua profile, one-way/turn restrictions; conditional restrictions require extraction/config validation | Not generated or measured here; graph is separate from MVT |
| [Valhalla](https://github.com/valhalla/valhalla) | MIT | C++ cross-compilation/JNI and dependency work; no ARM64 integration proven here | auto costing, restrictions and maneuver generation; time-dependent behavior needs Vietnam fixtures | Tiled graph supports offline architecture; no local size/RAM/time result |
| [GraphHopper](https://github.com/graphhopper/graphhopper#mobile-apps) | Apache-2.0 | Current project no longer officially supports offline mobile; legacy Android example is not evidence for current builds | car/restrictions with version-specific profiles | Current Java/runtime portability must be proven; no local graph or timing |
| [BRouter](https://github.com/abrensch/brouter) | MIT | Existing Java Android app; strongest low-porting-cost candidate | Configurable profiles including car; one-way/restriction behavior and conditional access need profile-specific tests | RD5 segments are independent regional data; no Vietnam graph benchmark in this phase |

Graph size, peak RAM, route time, maneuver correctness and conditional restrictions
depend on engine version/profile/region. **No invented estimates are supplied.**
Every candidate requires current version pinning, actual Vietnam graph creation,
an ARM64 device run and routes with known one-way/turn/conditional restrictions.

Prefer a BRouter ARM64 feasibility spike for low integration cost; compare Valhalla
if time-dependent vehicle restrictions and maneuver quality require it. OSRM is a
reasonable self-hosted online provider. Public demo endpoints are not a production
dependency and no experimental route is shown in this APK.

`RoutingProvider`, `OnlineRoutingProvider`, `OfflineRoutingProvider` and
`HybridRoutingManager` describe truthful outcomes and explicit online consent.
No concrete routing provider is configured. AUTO may fallback to an installed
offline engine; ONLINE never fabricates a result. Preserve accepted route geometry
separately from map style when implementation begins.

`NavigationInstruction`, `TurnInstruction`, `VoiceNavigationManager` are contracts
only. A future Android Vietnamese TTS implementation must require verified maneuvers,
handle audio focus/ducking, volume, mute and cancellation. Automatic turn speech,
collision/traffic alerts and vehicle control remain disabled.

## Online data and licenses (checked 14 December 2026)

- [OpenFreeMap](https://openfreemap.org/), global OpenMapTiles/OSM coverage; no API key,
  public service has no SLA. [Quick start](https://openfreemap.org/quick_start/) documents
  mobile use. Liberty/dark are online styles. Requests identify AI-CAR GPSPilot 7.3.
- [OpenFreeMap terms](https://openfreemap.org/tos/) and quick start currently limit
  each user-initiated offline download to 3,000 tiles/50 MB and four parallel requests.
  This implementation never bulk-downloads public map tiles; PC packages come from
  the existing Geofabrik PBF. For production self-host tile data and style/glyph/sprite
  resources, or obtain explicit provider permission for different use.
- [OpenStreetMap copyright](https://www.openstreetmap.org/copyright): ODbL 1.0;
  attribution remains visible. Redistribution of derived databases requires license
  compliance and source/data availability; large packages remain local in this repo.
- [OSMF tile policy](https://operations.osmfoundation.org/policies/tiles/): no offline
  bulk downloads from tile.openstreetmap.org; that endpoint is not used.
- MapLibre Native 12.3.1: BSD-2-Clause, pinned in Gradle; third-party dependencies
  retain their licenses. SQLite official AAR: public domain. OkHttp: Apache-2.0.
- The pilot has only fine/coarse location plus Internet/network-state platform
  permissions. AndroidX also declares an app-local signature permission to protect
  dynamic receivers; it does not grant another runtime capability. The map SDK's
  WiFi-state permission is explicitly removed from the merged manifest.
- Noto Sans glyphs: SIL OFL 1.1, served by OpenFreeMap. Include the font license
  when distributing offline packages beyond this local experiment.
- [Administrative catalogue](https://baochinhphu.vn/chi-dao-dieu-hanh-cua-chinh-phu-thu-tuong-chinh-phu-ngay-4-7-2025-1-102250704190956567.htm):
  QĐ 19/2025/QĐ-TTg, names/codes only; boundary geometry is not inferred from names.

Online map requests reveal the viewport and source IP to the provider; follow
mode may center that viewport on the vehicle. The first-use notice explains this.
No analytics, account, paid key or trip upload is added. Exact coordinates, raw
Logcat, screenshots and CSV are kept in ignored private output.
