# Phase 7.3 — Hybrid map & navigation foundation

Đã nâng cấp trực tiếp GPS Pilot `com.aidrive.gpspilot72`, không tạo project Android
mới và không tích hợp vào app chính. MapLibre Native + OpenFreeMap online, gói
vector OSM offline, AUTO/ONLINE/OFFLINE và tìm tên SQLite FTS5 đã chạy trên emulator
và S24 FE. Build hai ABI, 13 unit tests, Lint 0 errors, 34 warnings.

## Kết quả đã có bằng chứng

- Bản đồ online tại viewport TP.HCM/Hà Nội/Khánh Hòa; không giới hạn viewport trong code.
- Gói offline đô thị TP.HCM render vector thật, tên Việt, nước/cây xanh/tòa nhà theo
  dữ liệu OSM. Bbox `[106.55,10.65,106.85,10.90]`, zoom 7–14; **không phải toàn TP.HCM**.
- Chuyển nguồn giữ camera; OFFLINE 0 HTTP; AUTO fallback khi mất cả Wi-Fi/mobile
  data emulator và phục hồi online. Cả hai trạng thái mạng gốc được khôi phục.
- Gói map checksum/schema/native SQLite được xác minh trước kích hoạt; import lỗi
  giữ bản cũ; các phiên bản cũ có thể chọn lại. Danh mục tên/mã 34 tỉnh/thành.
- Tìm tên đường/địa điểm có dấu và không dấu: 60,542 mục OSM, native FTS5 và UI
  S24 đã chạy; một truy vấn UI ghi nhận 36 ms. Tọa độ,
  lịch sử và yêu thích lưu tại máy. Không geocoding số nhà hoặc tạo tuyến giả.
- S24 cập nhật `install -r`, không uninstall/clear data; DB/CSV cũ giữ nguyên hash.
  Không tự ghi hành trình hoặc bật cảnh báo/giọng nói.

## Bản giao

| APK local (không commit) | Byte | SHA-256 |
| --- | ---: | --- |
| `experiments/hybrid-map-7.3/output/ai-car-hybrid-7.3-arm64-v8a-debug.apk` | 103,357,194 | `c9276f78c45cce9823bda5a8e97f45f83da08be9953d41da05ccdb8b70bd5185` |
| `experiments/hybrid-map-7.3/output/ai-car-hybrid-7.3-x86_64-debug.apk` | 103,681,148 | `4495f8406bb7178228178fa062d7c1a034535f127176e6aec4a5a6cda684e804` |

ZIP map/search 30,915,301 byte (29.48 MiB), giải nén
63,260,059 byte; 60,542 mục tên, 265 tile, 63 dải glyph.
Traffic DB cũ tách riêng, giữ nguyên SHA-256; không dùng làm basemap/routing graph.

## Phạm vi chưa hoàn thành / chưa kiểm chứng

- S24 nhận 2 callback GPS, có mẫu fresh/non-mock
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
