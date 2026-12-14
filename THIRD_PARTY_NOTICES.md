# Third-party notices

## Phase 7.3 standalone GPS Pilot

The pilot `com.aidrive.gpspilot72` uses MapLibre Native Android 12.3.1
([BSD-2-Clause](https://github.com/maplibre/maplibre-native/blob/android-v12.3.1/LICENSE.md)),
OkHttp 4.12.0 ([Apache-2.0](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt))
and official SQLite Android 3.55.0 ([public domain](https://www.sqlite.org/copyright.html)).
Pinned MapLibre/OkHttp license texts are bundled in the pilot's `assets/licenses/`.
Map/search data are OSM/Geofabrik under ODbL 1.0; Noto glyphs carry their OFL 1.1
license inside each generated map ZIP. See the full
[source and license register](HYBRID_NAVIGATION_ARCHITECTURE.md).
These pilot dependencies are not added to the main camera app.

## Phase 7.4 routing and search

Phase 7.4 pilot routing/search uses OSM data (ODbL), the OSRM/FOSSGIS public test
service and Nominatim under their service policies. Online requests require disclosure
and consent; the geocoder has no autocomplete. See [sources and restrictions](ROUTING_ENGINE_EVALUATION.md).
BRouter [1.7.10](https://github.com/abrensch/brouter/tree/v1.7.10) is MIT and is linked
only into instrumentation, with the original MIT license in its JAR/test assets.
Official BRouter RD5 test data derives from OSM/ODbL. Neither the BRouter engine
nor routing graph is included in the product APK. Existing MapLibre/OkHttp/SQLite
licenses remain applicable. Valhalla is evaluated only, not redistributed here.

## VTSR experimental image model

- Model: [liamxdev/vtsr](https://huggingface.co/liamxdev/vtsr), SHA-256 `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`.
- The upstream model card declares AGPL-3.0. Review the model card and its license before redistribution.
- Class mapping derived from the upstream model assets; the VTSR adapter and decoder are in `app/src/main/java/com/aidrive/assist/ai/VtsrImageSignRecognizer.kt`.
- Dataset provenance reported by the upstream card: Vietnam Traffic Sign Dataset v3, CC BY 4.0.

## ONNX Runtime Android

- Maven: `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`.
- License: MIT. Upstream source and license: [Microsoft ONNX Runtime](https://github.com/microsoft/onnxruntime).

The VTSR model is experimental and image-only in this app. It has no STOP class and does not distinguish numeric 40/50/60/80 speed-limit values. It must not produce driving instructions or safety alerts.
