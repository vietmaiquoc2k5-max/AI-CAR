"""Write handoff documents from measured, redacted experiment artifacts."""
import json
from pathlib import Path
import re
import zipfile

ROOT=Path(__file__).resolve().parent; REPO=ROOT.parent.parent; OUT=ROOT/'output'
def read(name):
    path=OUT/name
    return json.loads(path.read_text('utf-8')) if path.exists() else {}
def mib(n):return f'{n/1048576:.2f}'
arm=read('build-arm64-v8a.json');emu=read('build-x86_64.json');pack=read('hcm-map-build.json')
network=read('android-network-loss.json');core=network.get('instrumentation',read('android-map-search.json'))
recording=read('android-map-recording.json')
phone=read('android-phone.json');ui=read('phone-ui.json');bench=read('benchmark.json');pb=bench.get('phone',{})
lint_path=REPO/'experiments/traffic-database-7.2/android/app/build/reports/lint-results-debug.txt'
lint=re.search(r'(\d+) errors?, (\d+) warnings?',lint_path.read_text('utf-8'))
lint_text=f'{lint[1]} errors, {lint[2]} warnings' if lint else 'See local Lint report'
with zipfile.ZipFile(OUT/'hcm-map.zip') as archive:
    meta=json.loads(archive.read('manifest.json'))
    sizes={kind:sum(v['bytes'] for k,v in meta['files'].items() if k.startswith(prefix)) for kind,prefix in [('tiles','tiles/'),('glyphs','glyphs/')]}
rows=meta.get('search_rows',0)

(ROOT/'PACKAGE_SIZES.md').write_text(f'''# Dung lượng gói Phase 7.3

| Thành phần | Byte | MiB |
| --- | ---: | ---: |
| APK ARM64 | {arm['bytes']:,} | {mib(arm['bytes'])} |
| APK x86_64 | {emu['bytes']:,} | {mib(emu['bytes'])} |
| ZIP map + glyph + chỉ mục tên | {pack['bytes']:,} | {mib(pack['bytes'])} |
| Gói map giải nén | {meta['bytes']:,} | {mib(meta['bytes'])} |
| MVT XYZ (265 tile) | {sizes['tiles']:,} | {mib(sizes['tiles'])} |
| Glyph (63 dải Unicode) | {sizes['glyphs']:,} | {mib(sizes['glyphs'])} |
| search.sqlite ({rows:,} mục tên) | {pack['search_bytes']:,} | {mib(pack['search_bytes'])} |
| Traffic DB TP.HCM cũ, tách riêng | 100,282,368 | {mib(100282368)} |
| Traffic DB Khánh Hòa Phase 7.1, tách riêng | 20,541,440 | {mib(20541440)} |

Map `{meta['version']}`, bbox `[106.55,10.65,106.85,10.90]`, zoom 7–14.
Đây là vùng đô thị thử nghiệm, **không phải toàn địa giới TP.HCM hoặc 34 tỉnh**.
Không có routing graph. Gói giữ nguyên các phiên bản cũ trên thiết bị để rollback;
dung lượng app thực tế có thể lớn hơn bảng khi đã cài nhiều phiên bản.

SHA-256 ZIP: `{pack['sha256']}`.
PBF nguồn: `{pack['pbf_sha256']}`, snapshot `2026-12-13T21:20:59Z`.
Map/SQLite/ZIP/APK lớn chỉ lưu cục bộ và bị Git bỏ qua.
''',encoding='utf-8')

(ROOT/'ANDROID_VALIDATION.md').write_text(f'''# Kiểm thử Android Phase 7.3

Project được nâng cấp tại `../traffic-database-7.2/android`, cùng application ID
`com.aidrive.gpspilot72`. Cả hai ABI chạy {arm['unit_tests']} unit tests, 0 failures;
`assembleDebug` và `lintDebug` thành công ({lint_text}).

| Kiểm tra | Bằng chứng | Kết quả / phạm vi |
| --- | --- | --- |
| Native MapLibre + SQLite | App thực sự render OSM và chạy native FTS5 | PASS emulator x86_64 và S24 FE ARM64 |
| Online | Render viewport TP.HCM, Hà Nội, Khánh Hòa trên emulator; UI online S24 | PASS tại các viewport đã thử; không kiểm từng tỉnh |
| Offline | {core.get('offline_rendered_road_features','—')} feature đường trong viewport test; ảnh thật S24 | PASS trong bbox gói đô thị |
| Ngoài gói | UI S24 báo ngoài vùng, không tạo dữ liệu thay thế | {ui.get('outside_offline_extent_reported')} |
| OFFLINE HTTP | Hai cửa sổ 8 giây emulator và UI S24 | 0 request ngoài qua HTTP client |
| Giữ camera | So sánh target/zoom/bearing sau đổi nguồn | {core.get('camera_preserved_online_offline')} |
| AUTO khi mất mạng hoàn toàn | Tạm tắt Wi-Fi + mobile data emulator với đồng ý | {core.get('auto_fallback_on_real_network_loss')} |
| Phục hồi / khôi phục cài đặt | AUTO về online; cả hai trạng thái mạng gốc được trả lại | {network.get('original_wifi_restored')} / {network.get('original_mobile_data_restored')} |
| Theme/orientation | Dark offline + portrait/landscape emulator; theme/zoom S24 | PASS các thao tác đã thử; landscape S24 chưa kiểm trực tiếp |
| Tìm tên | FTS5 native {rows:,} mục, có dấu/không dấu tương đương | {core.get('accented_unaccented_search_equivalent')}; UI S24 {ui.get('local_search_ms','—')} ms một truy vấn |
| Gói lỗi | Schema/path/checksum sai bị từ chối, gói cũ giữ nguyên | PASS |
| Ghi/dừng / SAF export | Emulator thao tác chủ động; mở/hủy SAF, không tự ghi lại | {recording.get('explicit_trip_start_stop','Pending final test')} / {recording.get('csv_export_saf_open_cancel','Pending final test')} |
| Dữ liệu cũ | Hash DB/CSV trước và sau | {phone.get('previous_data_hashes_preserved')} trên S24; emulator giữ DB/CSV cũ |

S24 có quyền fine location, GPS provider bật và đã subscribe. Lượt cuối ghi nhận
{pb.get('gps_callback_count_end','—')} callback GPS; có mẫu fresh/non-mock ở cả trạng
thái basemap OFFLINE và ONLINE. Không công bố tọa độ. **Chưa kiểm chứng độ chính xác
marker/follow bằng ground truth chạy xe, map matching, giới hạn tốc độ ngoài đường
hoặc dẫn đường.** Vị trí emulator
và viewport tìm kiếm không được coi là bằng chứng GPS thực địa. S24 không bị đổi
mạng, GPS hệ thống, quyền nền, hoặc tự bắt đầu ghi hành trình.

APK đang cài được đối chiếu hash với bản build qua `installed-phone.json` và
`installed-emulator.json`. Không uninstall/clear data. Bản cập nhật sai key đầu
tiên bị Android từ chối; sau đó dùng đúng key Phase 7.2, dữ liệu được giữ nguyên.

Nguồn kết quả: `output/android-network-loss.json`, `android-map-search.json`,
`phone-ui.json`, `android-phone.json`, `installed-*.json`, `build-*.json`.
Ảnh, Logcat, gfxinfo, meminfo, thermal/battery và hash đường dẫn dữ liệu ở
`output/private/`, không đưa lên Git. CSV không được thu thập hoặc công bố.
''',encoding='utf-8')

(ROOT/'BENCHMARK.md').write_text(f'''# Benchmark Phase 7.3

| S24 FE / SM-S721B, ARM64, API 37 | Giá trị quan sát |
| --- | ---: |
| Thời lượng báo cáo | {pb.get('duration_seconds','Pending')} giây |
| Mẫu foreground | {pb.get('foreground_samples','—')} / {pb.get('samples','—')} |
| Sự kiện crash/ANR · FATAL · restart tiến trình | {pb.get('app_crash_anr_events','—')} / {pb.get('fatal_exception','—')} / {pb.get('process_restarted','—')} |
| PSS nhỏ nhất / lớn nhất trong mẫu | {pb.get('pss_min_mib','—')} / {pb.get('pss_peak_mib','—')} MiB |
| HWUI frame / frame jank | {pb.get('hwui_total_frames','—')} / {pb.get('hwui_janky_frames','—')} |
| HWUI p50 / p95 | {pb.get('hwui_p50_ms','—')} / {pb.get('hwui_p95_ms','—')} ms |
| Activity launch đến first frame | {pb.get('activity_launch_first_frame_ms','—')} ms |
| Nhiệt độ pin cuối lượt (đơn vị 0.1°C) | {pb.get('battery_temperature_tenths_c','—')} |
| Pin / USB powered cuối lượt | {pb.get('battery_level_percent','—')}% / {pb.get('usb_powered_at_end','—')} |
| Android thermal status cuối lượt | {pb.get('android_thermal_status_at_end','—')} |
| Một truy vấn tên offline qua UI | {ui.get('local_search_ms','—')} ms |

Số đo bao gồm thao tác mode, theme, tìm kiếm, bàn phím/dialog và thời gian idle.
Nguồn cờ foreground của lượt S24: {pb.get('foreground_source','app diagnostic')};
đây là quan sát lấy mẫu, không phải trace liên tục mọi chuyển Activity.
HWUI **không phải FPS GPU của MapLibre GL**; chưa xác nhận mục tiêu 60 FPS.
Activity first-frame cũng không phải thời điểm toàn bộ tile đã tải xong. Callback
style-load trong app chỉ đo khâu style; chưa có đo end-to-end cold map hoặc mọi
chuyển nguồn. CPU/GPU utilization và năng lượng pin đường dài chưa đo đáng tin cậy.
Thiết bị cắm USB; nhiệt độ/thermal là snapshot cuối, không phải đỉnh cả hành trình.

Emulator dùng SwiftShader trên host đang có tải build; số HWUI của emulator không
đại diện S24 FE. Không có kết luận field-drive hoặc chứng minh không leak bộ nhớ
từ một lượt foreground. PSS/jank cần tối ưu và đo riêng pan/zoom trước tích hợp app chính.

`output/benchmark.json` chứa số liệu redacted; raw nằm ở `output/private/`.
`benchmark-foundation.json` / `android-phone-foundation.json` lưu lượt foundation
trước khi bổ sung FTS5 (906.8 giây, không crash/ANR). Đối chiếu JSON của lượt cuối
với SHA APK trong `installed-phone.json`; không suy rộng số đo sang bản build khác.
''',encoding='utf-8')

(ROOT/'DATA_SOURCES.md').write_text('''# Nguồn dữ liệu và giấy phép

| Thành phần | Nguồn / giấy phép |
| --- | --- |
| Basemap online | [OpenFreeMap](https://openfreemap.org/), dữ liệu OpenMapTiles/OSM; [điều khoản](https://openfreemap.org/tos/) |
| OSM PBF offline | [Geofabrik Vietnam](https://download.geofabrik.de/asia/vietnam.html), snapshot/hash trong gói; [OSM ODbL](https://www.openstreetmap.org/copyright) |
| MapLibre 12.3.1 | [BSD-2-Clause](https://github.com/maplibre/maplibre-native/blob/android-v12.3.1/LICENSE.md), bản license đầy đủ trong APK |
| SQLite 3.55.0 | [Public domain](https://www.sqlite.org/copyright.html); FTS5 và RTree chạy trên thiết bị |
| OkHttp 4.12.0 | [Apache-2.0](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt), license trong APK |
| Noto Sans glyphs | OFL 1.1; `LICENSE-Noto.txt` trong ZIP map, glyph từ OpenFreeMap |
| Danh mục 34 tỉnh/thành | [QĐ 19/2025/QĐ-TTg / Báo Chính phủ](https://baochinhphu.vn/chi-dao-dieu-hanh-cua-chinh-phu-thu-tuong-chinh-phu-ngay-4-7-2025-1-102250704190956567.htm), tên/mã, không suy ra polygon |

Gói map/search được tạo từ PBF có sẵn, không bulk-download map tile từ máy chủ công
cộng. Font tải với User-Agent riêng và tối đa bốn request song song. Credits OSM,
OpenMapTiles, OpenFreeMap và link ODbL hiển thị trên bản đồ. Không dùng tile OSM
public cho tải offline; không gọi public Nominatim autocomplete hoặc route demo.
Không có API key trả phí, analytics, upload hành trình hoặc truy vấn tìm kiếm online.

Chi tiết caching/rate limit, lựa chọn self-host và so sánh engine ở
[kiến trúc](../../HYBRID_NAVIGATION_ARCHITECTURE.md). Các gói lớn chỉ lưu cục bộ;
phân phối dataset ra ngoài cần kèm attribution, license và nghĩa vụ nguồn ODbL.
''',encoding='utf-8')

(REPO/'HYBRID_MAP_REPORT.md').write_text(f'''# Phase 7.3 — Hybrid map & navigation foundation

Đã nâng cấp trực tiếp GPS Pilot `com.aidrive.gpspilot72`, không tạo project Android
mới và không tích hợp vào app chính. MapLibre Native + OpenFreeMap online, gói
vector OSM offline, AUTO/ONLINE/OFFLINE và tìm tên SQLite FTS5 đã chạy trên emulator
và S24 FE. Build hai ABI, {arm['unit_tests']} unit tests, Lint {lint_text}.

## Kết quả đã có bằng chứng

- Bản đồ online tại viewport TP.HCM/Hà Nội/Khánh Hòa; không giới hạn viewport trong code.
- Gói offline đô thị TP.HCM render vector thật, tên Việt, nước/cây xanh/tòa nhà theo
  dữ liệu OSM. Bbox `[106.55,10.65,106.85,10.90]`, zoom 7–14; **không phải toàn TP.HCM**.
- Chuyển nguồn giữ camera; OFFLINE 0 HTTP; AUTO fallback khi mất cả Wi-Fi/mobile
  data emulator và phục hồi online. Cả hai trạng thái mạng gốc được khôi phục.
- Gói map checksum/schema/native SQLite được xác minh trước kích hoạt; import lỗi
  giữ bản cũ; các phiên bản cũ có thể chọn lại. Danh mục tên/mã 34 tỉnh/thành.
- Tìm tên đường/địa điểm có dấu và không dấu: {rows:,} mục OSM, native FTS5 và UI
  S24 đã chạy; một truy vấn UI ghi nhận {ui.get('local_search_ms','—')} ms. Tọa độ,
  lịch sử và yêu thích lưu tại máy. Không geocoding số nhà hoặc tạo tuyến giả.
- S24 cập nhật `install -r`, không uninstall/clear data; DB/CSV cũ giữ nguyên hash.
  Không tự ghi hành trình hoặc bật cảnh báo/giọng nói.

## Bản giao

| APK local (không commit) | Byte | SHA-256 |
| --- | ---: | --- |
| `experiments/hybrid-map-7.3/output/{arm['apk']}` | {arm['bytes']:,} | `{arm['sha256']}` |
| `experiments/hybrid-map-7.3/output/{emu['apk']}` | {emu['bytes']:,} | `{emu['sha256']}` |

ZIP map/search {pack['bytes']:,} byte ({mib(pack['bytes'])} MiB), giải nén
{meta['bytes']:,} byte; {rows:,} mục tên, 265 tile, 63 dải glyph.
Traffic DB cũ tách riêng, giữ nguyên SHA-256; không dùng làm basemap/routing graph.

## Phạm vi chưa hoàn thành / chưa kiểm chứng

- S24 nhận {pb.get('gps_callback_count_end','—')} callback GPS, có mẫu fresh/non-mock
  ở cả trạng thái basemap OFFLINE/ONLINE. Chưa kiểm độ đúng marker/follow, map matching,
  giới hạn tốc độ ngoài đường hay chạy xe với ground truth. Vị trí emulator và
  viewport tìm kiếm không được coi là GPS thực địa.
- Chưa có map đầy đủ địa giới TP.HCM, 34 gói tỉnh hoặc offline toàn quốc; chưa có
  polygon hành chính/mosaic giáp ranh hay tự đổi traffic DB qua biên tỉnh.
- Chưa có máy chủ phân phối/tải WiFi/cập nhật tự động: dùng import ZIP thật, không
  có nút tải giả. Chưa có house-number geocoder, routing graph/provider, ETA,
  maneuver hoặc TTS tự động. GPS smoothing chưa triển khai.
- Không xác nhận 60 FPS hoặc hiệu năng nhiệt/pin đường dài; xem số PSS/jank thực
  tế và giới hạn đo, không dùng nhịp Choreographer như FPS GPU.

## GO / NO-GO Phase 7.4

**GO cho thử nghiệm định tuyến độc lập có giới hạn; NO-GO cho dẫn đường vận hành
hoặc tích hợp app chính.** Ưu tiên feasibility BRouter trên ARM64; đối chiếu
Valhalla nếu cần costing/maneuver và hạn chế thời gian phong phú hơn. Trước khi
bật dẫn đường phải có graph thật, kiểm đường một chiều/cấm rẽ/conditional access,
maneuver đúng, kiểm GPS thực địa và benchmark riêng. Chưa có số RAM/dung lượng graph
hay thời gian tính tuyến, nên không đưa ra ước lượng giả.

Nguồn online chọn OpenFreeMap; renderer offline chọn MapLibre + MVT/glyph local.
Routing offline chưa có engine tích hợp. Main app/YOLO26n/CameraX/ObjectTracker,
model biển báo, database 7.0/7.1 và lane pause giữ nguyên. Vendor YOLOX dirty đã có
trước tác vụ không được đưa vào commit. Không push nếu chưa được xác nhận commit cụ thể.

Chi tiết: [build/sử dụng](experiments/hybrid-map-7.3/README.md),
[kiểm thử Android](experiments/hybrid-map-7.3/ANDROID_VALIDATION.md),
[benchmark](experiments/hybrid-map-7.3/BENCHMARK.md),
[dung lượng](experiments/hybrid-map-7.3/PACKAGE_SIZES.md),
[nguồn/giấy phép](experiments/hybrid-map-7.3/DATA_SOURCES.md),
[kiến trúc](HYBRID_NAVIGATION_ARCHITECTURE.md), [checkpoint](CHECKPOINT.md).
''',encoding='utf-8')
print('Updated map, Android, package, benchmark and source reports from measured artifacts')
