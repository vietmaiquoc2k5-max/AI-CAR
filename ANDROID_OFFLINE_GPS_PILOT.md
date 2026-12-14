# Phase 7.2 — Android Offline GPS Pilot

Ngày thực hiện: 14/12/2026. Baseline: `17a10e793e48366d43997021934c625ab642bd1b`.

**Đã build, cài và mở ứng dụng riêng trên Samsung Galaxy S24 FE (SM-S721B),
ARM64-v8a, API 37, page size 4096 byte. Gói cuối là TP.HCM theo
điều chỉnh của người dùng. GPS thật hoạt động. GO cho thử nghiệm thu log có kiểm
soát; NO-GO cho cảnh báo giao thông/quá tốc độ hoặc tích hợp vào app chính.**

## Sản phẩm và dữ liệu

- Package `com.aidrive.gpspilot72`, tên **AI-CAR GPS Pilot 7.2**; không ghi đè
  `com.aidrive.assist`, không sửa camera/YOLO/tracking/lane hoặc train model.
- APK cục bộ: `experiments/traffic-database-7.2/output/ai-car-gps-pilot-7.2-arm64-v8a-debug.apk`.
  Dung lượng **56,479,565 byte (56.48 MB)**; debug-signed, chỉ ARM64.
- SHA-256 APK: `2724385a70839eb6a0481d891c71ff252f247223550ec20e2d7fc39576e456fe`.
- Database Phase 7.1 `hcm.sqlite`: **100,282,368 byte (100,28 MB)**,
  giữ nguyên hình học float64, hướng, quy tắc và RTree; không chỉnh DB nguồn.
- SHA-256 DB: `dbc1fa5ce892de651262765407d150faf4c80aedee9a0b1094b9bad61807b17f`.
- Snapshot OSM `2026-12-13T21:20:59Z`, schema 71; 211.846 road ways,
  209.046 core + 2.800 halo, 63.851 feature rows, 1.601 restriction relations.
  Đây là số bản ghi trong gói Phase 7.1, không phải số biển đã kiểm chứng thực địa.
- Khánh Hòa không còn được bundle trong APK cuối. DB/nghiên cứu cũ và bản copy
  đã cài trước đó được giữ nguyên. Có thể nhập lại gói vùng qua chức năng đổi gói.

Nguồn là OSM qua [Geofabrik Việt Nam](https://download.geofabrik.de/asia/vietnam.html),
theo [ODbL và ghi công OpenStreetMap](https://www.openstreetmap.org/copyright).
SQLite Android AAR 3.55.0 chính thức thuộc [public domain](https://www.sqlite.org/copyright.html);
đối chiếu SHA3-256 đã ghi ở Phase 7.1. Không lấy dữ liệu Mapillary/API trả phí.
APK, database, AAR, ZIP gói vùng, cache và dữ liệu GPS riêng đều không vào Git.

## Hành vi ứng dụng

Lấy GNSS qua Android `LocationManager.GPS_PROVIDER` khi app foreground; không
dùng network/fused provider, không cần tài khoản hoặc mạng cho truy vấn. APK chỉ
có FINE/COARSE_LOCATION, không INTERNET, background location, camera hoặc quyền
đọc toàn bộ bộ nhớ. Người dùng tự cấp GPS chính xác trong hộp thoại Android.
Chưa kiểm thử cold start GNSS trong airplane mode; không tự thay đổi mạng/GPS
của điện thoại. Không có cảnh báo quá tốc độ, TTS hay giọng nói tự động.

Giao diện hiển thị tốc độ GPS km/h nếu `hasSpeed`, tọa độ, sai số GPS được Android
báo, hướng di chuyển và tên/ref đường. Không biến tốc độ thiếu thành 0. Fix cũ
quá 8 giây, mock hoặc thiếu quyền/GPS sẽ trở về **Chưa xác định**.

Khớp đường cần accuracy ≤20 m, tốc độ ≥2 m/s, bearing và bearing accuracy ≤25°.
Truy vấn RTree 50 m, chiếu lên từng đoạn hình học và kiểm tra chiều OSM; chỉ chấp
nhận core, khoảng cách ≤15 m, lệch hướng ≤25°. Đường song song trong biên sai số,
giao khác tầng gần nhau, hướng conditional/reversible/không hỗ trợ đều bị từ chối.
Đây là heuristics một fix, chưa phải map matching chuỗi hành trình đã đánh giá.

Chỉ đọc `maxspeed` số hoặc `maxspeed:forward/backward` phù hợp hướng; không đoán
theo highway class, luật mặc định hoặc tag `VN:urban`. Qualifier điều kiện/làn/xe
chưa giải quyết, chuỗi đơn vị không hỗ trợ và giá trị ngoài (0,120] đều trả về
**Chưa xác định**. Tag OSM được ghi rõ là chưa xác minh biển thực địa.

## Ghi hành trình và đổi gói

**Bắt đầu ghi / Dừng ghi** điều khiển CSV riêng trong `files/trips/`.
Ghi tọa độ, thời điểm fix, elapsed realtime, accuracy, tốc độ/hướng và cờ dữ liệu
có/thiếu, mock/provider, OSM road ID/name, tag tốc độ, snapshot và thời gian query.
Mỗi mẫu được flush; stop sync tệp. Không ghi tự động khi mở app; rời app/khóa
màn hình/đổi gói sẽ dừng. Mỗi lần ghi tạo tệp mới, không xóa CSV cũ.
SAF cho phép xuất CSV gần nhất tới vị trí người dùng chọn. Sao lưu/di chuyển dữ
liệu app được loại trừ bằng manifest và dataExtractionRules; CSV xuất thủ công
ở ngoài app do người dùng quản lý.

**Đổi gói dữ liệu**: chọn gói đã cài hoặc nhập ZIP cục bộ gồm manifest và SQLite.
Kiểm tra giới hạn dung lượng, SHA-256, schema, metadata vùng, quick_check và RTree
trước khi đổi. Gói đang dùng được giữ nếu nhập lỗi; có thể chọn lại bản cũ.
Không ghi đè database/log cũ. Checksum không thay thế chữ ký nhà phát hành;
chưa có cập nhật mạng tự động. Hướng dẫn và script tạo gói:
[README Phase 7.2](experiments/traffic-database-7.2/README.md).

## Số đo truy vấn thực tế

SQLite native **3.55.0**, ENABLE_RTREE=1,
RTree load thành công, quick_check OK, mở read-only với 211.846 road index rows.
S24 FE thực tế dùng page 4 KiB; chưa xác nhận thiết bị page 16 KiB.

120 điểm được lấy xác định từ hình học OSM thật: 40 đường đô thị,
40 ref QL và 40 motorway, lặp 3 lượt. Way nguồn có trong tập ứng viên đúng hướng:
**120/120** trên ARM64; mỗi nhóm 40/40.
Đây là kiểm tra query/hình học, **không phải độ chính xác GPS hay chứng minh
khớp đúng đường trên hành trình thực**. Cache LRU 256 road, số đo gộp cold/warm.

| Thiết bị | Truy vấn | Lượt | p50 ms | p95 ms | p99 ms | Max ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| S24 FE ARM64 | RTree feature bbox 200 m | 360 | 0.109 | 0.866 | 1.622 | 3.524 |
| S24 FE ARM64 | Ứng viên đường 50 m + giải nén hình học | 360 | 0.685 | 5.921 | 8.593 | 9.687 |
| Emulator x86_64 | RTree feature bbox 200 m | 360 | 0.902 | 5.365 | 14.070 | 33.192 |
| Emulator x86_64 | Ứng viên đường 50 m + giải nén hình học | 360 | 10.913 | 69.918 | 115.957 | 280.638 |

Emulator chạy trên máy phát triển có công việc build đồng thời; số đo chậm và
tail latency cao được giữ nguyên, không dùng để suy ra hiệu năng điện thoại.

## GPS, giao diện và RAM trên điện thoại

- Mẫu quan sát foreground: **15**; callback GPS từ
  103 đến 112;
  14 mẫu quan sát có fix mới không mock.
- Có 3 mẫu quan sát có bearing. Một số fix thiếu
  hướng/di chuyển đủ nhanh hoặc accuracy không đạt nên đường/giới hạn vẫn chưa
  xác định. Chưa có tuyến chạy có ground truth; không tính độ chính xác map matching.
- Query live quan sát được (ms): `[]`.
  Đây là mẫu ít, không phải benchmark hành trình hay p95 thực địa.
  Lượt HCM trước bản cuối có một mẫu query live 8,494 ms, được giữ cùng SHA APK
  tương ứng trong [số đo ban đầu](experiments/traffic-database-7.2/output/phone-hcm-initial.json).
- RAM PSS trong cửa sổ đo: trung bình **79.0 MiB**,
  min **75.9**, max **82.0 MiB**.
- Choreographer trung bình **86.7 Hz**;
  số lượt OnDraw trung bình **2.1 FPS**,
  khoảng **1.0–3.0 FPS**.
  Nhịp callback không phải FPS vẽ; màn hình số liệu cập nhật theo fix/tick,
  khi tương tác có nhiều lần vẽ hơn. Không tuyên bố UI luôn đạt 60/120 FPS.
- Android gfxinfo: 374 frames, janky **26 (6.95%)**,
  p95 frame time **10 ms**; gồm startup/tương tác trong lượt đo.
- Không quan sát FATAL EXCEPTION/ANR của app trong cửa sổ kiểm tra.
- Chênh đồng hồ thiết bị so với máy đo khoảng **14245 giây**.
  Không tự sửa đồng hồ người dùng. Cần kiểm tra đồng bộ thời gian trước khi đối
  chiếu CSV với video; khoảng cách thời gian nội bộ dùng elapsed realtime.

Ảnh chụp giao diện, logcat, gfxinfo, meminfo đã lưu cục bộ trong
`experiments/traffic-database-7.2/output/private/`. Không công bố tọa độ,
ảnh có thông tin cá nhân, serial điện thoại hoặc CSV hành trình.

## Độ phủ tag tại TP.HCM

Giữ nguyên gói Phase 7.1, không bổ sung quan sát thực địa. Đường trung tâm OSM
có thể gồm hai carriageway riêng; chiều dài không phải quãng đường chạy xe đã đo.
Phạm vi core theo phép chọn vùng của Phase 7.1, không suy ra từ GPS điện thoại.

| Nhóm | Road ways core | Chiều dài km | Chiều dài có bất kỳ tag maxspeed |
| --- | ---: | ---: | ---: |
| Toàn bộ core | 209,046 | 37,642.50 | 6.14% |
| Nhóm đường đô thị | 119,126 | 26,165.65 | 5.85% |
| Có ref QL | 1,558 | 681.15 | 42.98% |
| OSM motorway | 243 | 200.31 | 97.33% |

Tag có thể có điều kiện, không parse được hoặc chưa được xác minh. Tỷ lệ trên
**không phải tỷ lệ đường đủ điều kiện hiển thị giới hạn hoặc phát cảnh báo**.
“Đường đô thị” là nhóm highway để lấy mẫu, không xác định pháp lý khu đông dân cư.
Quốc lộ theo ref chứa QL, cao tốc theo motorway; chưa xác minh phân loại thực địa.

## Kiểm thử và quyết định

- `9` unit tests đạt, 0 failure/error: fix stale/mock/thiếu speed,
  accuracy/hướng, tốc độ explicit/directional/conditional, đường song song,
  giao khác tầng và CSV không tự ghi/không ghi đè.
- Emulator API 37 x86_64: install/launch, native RTree, bộ điểm TP.HCM đạt
  120/120 ứng viên; không dùng GPS emulator làm thực địa.
- UI emulator: start/stop, tự dừng khi rời app, giữ CSV cũ, tạo hai hành trình
  riêng, mở/hủy trình xuất SAF đều đạt. Mẫu GPS emulator là dữ liệu thử.
- Instrumentation: 6 nhóm kiểm tra đạt — nhập gói thật TP.HCM ↔ Khánh Hòa,
  RTree cả hai, bảo toàn DB/CSV, từ chối checksum/schema lỗi. Fixture ZIP lỗi
  chỉ kiểm tra đường lỗi, không tạo biển/đường giả làm bằng chứng.
- Android Lint: 0 error; warnings: `{'OldTargetApi': 1, 'ChromeOsAbiSupport': 1, 'MissingApplicationIcon': 1, 'SetTextI18n': 21}`.
  Target SDK 35 chạy trên API 37 đã đo; APK chỉ ARM64 nên không phục vụ ChromeOS;
  giao diện Việt đơn ngữ và icon mặc định còn là giới hạn của pilot.
- Main Android source, cấu hình gốc và thay đổi submodule YOLOX có sẵn được giữ nguyên.

**GO:** thử nghiệm thủ công thu log ở TP.HCM với gói HCM, so sánh đường nội thành,
quốc lộ, cao tốc, đường gom và nút khác tầng bằng bằng chứng độc lập; gói đổi vùng
offline đã hoạt động. **NO-GO:** phát cảnh báo, giọng nói tự động, xác nhận tốc độ
pháp lý hoặc tích hợp app chính. Chưa có ground truth hành trình, độ phủ tag đô
thị thấp, chưa đo pin/nhiệt hoặc GNSS cold start offline hoàn toàn.

Nguồn số đo: [JSON tổng hợp](experiments/traffic-database-7.2/output/measured-summary.json),
[phone](experiments/traffic-database-7.2/output/phone-validation.json),
[emulator](experiments/traffic-database-7.2/output/emulator-validation.json),
[kiểm tra gói](experiments/traffic-database-7.2/output/package-tests.json).
API được đối chiếu: [Location](https://developer.android.com/reference/android/location/Location),
[Choreographer.FrameCallback](https://developer.android.com/reference/android/view/Choreographer.FrameCallback).
