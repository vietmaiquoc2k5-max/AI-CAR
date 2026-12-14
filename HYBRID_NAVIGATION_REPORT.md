# Phase 7.4 — Kết quả Hybrid Navigation

Đã nâng cấp trực tiếp `experiments/traffic-database-7.2/android`, package
`com.aidrive.gpspilot72`, version 3 / 7.4-navigation; cài cập nhật S24 FE bằng
`install -r` với debug key hiện có. Không tạo app mới, không sửa app AI-CAR chính.

## Hoàn thành và đã chạy

- Tìm online Việt Nam qua Nominatim khi bấm nút và đồng ý; cache, giới hạn request,
  endpoint tự host; giữ FTS5 offline 60.542 mục, tọa độ, lịch sử và yêu thích.
- Tuyến ô tô OSRM thật: điểm xuất phát chọn hoặc GPS mới, đích từ map/tìm kiếm,
  geometry xanh, marker hai đầu, zoom toàn tuyến, chiều dài, thời gian, danh sách
  maneuver/tên đường và tuyến thay thế nếu engine trả về. ETA theo mô hình tốc độ,
  không phải giao thông thời gian thực. Endpoint HTTPS cấu hình được, không API key.
- Disclosure/consent riêng cho từ khóa và hai điểm route/GPS reroute; thu hồi
  được. Không upload CSV/lịch sử. Test tự động chỉ gửi public planning fixtures.
  Generation ticket được chụp trước khi xếp hàng; tác vụ đã hủy không được gửi HTTP
  sau khi một yêu cầu mới bật lại mạng. Test stale route/search ticket xác nhận 0 HTTP.
- Nguồn bản đồ và định tuyến tách biệt; giữ tuyến online trên map offline,
  giữ camera/route khi đổi style hoặc mất mạng. OFFLINE routing không gọi mạng;
  graph chưa đạt kiểm chứng sẽ báo rõ. Không có fallback offline vận hành.
- Chế độ theo tuyến **thử nghiệm** có maneuver từ engine, tiến độ/khoảng cách/
  thời gian còn lại/giờ đến theo mô hình khi nhiều GPS fix được xác nhận; stale,
  weak và ambiguous GPS tạm dừng hướng dẫn. Lệch tuyến cần nhiều mẫu di chuyển,
  cooldown 30 giây; giữ tuyến cũ đến khi có tuyến mới. Chưa kiểm chứng lái xe.
- Khôi phục local session chỉ là preview; không tự bắt đầu dẫn đường hoặc ghi CSV.
  Rời app tạm dừng theo tuyến. TTS tự động luôn tắt; có probe thủ công tiếng Việt.

## Kết quả thiết bị

Build ARM64/x86_64, **29 unit tests**, Lint
0 errors / 74 warnings.
S24 FE ARM64/API 37: **30/30 tuyến online** và
**30/30 tuyến BRouter feasibility** có geometry thật.
Đây là availability/engine smoke test, không phải PASS về pháp lý từng đường/rẽ.
UI sản phẩm đã tự nhập public origin/destination, tính tuyến, mở maneuver, tìm
online, thu hồi consent và restart để kiểm restore preview-only. Không gửi GPS
phone tới router. 3 tệp DB/CSV cũ giữ hash.

Quan sát APK cuối 907.2 giây, 174 mẫu;
0 crash/ANR, fatal=False,
restart=False, ghi tự động=0 mẫu.
Đây là foreground map/route preview có GPS subscription, không phải lái xe liên tục.
Lượt quan sát ghi nhận 0 callback GPS mới;
không dùng lượt đo này để xác nhận theo xe hoặc GPS thực địa.

## Giới hạn và GO / NO-GO

**GO xem trước tuyến online và thử nghiệm replay có kiểm soát. NO-GO dẫn đường ô tô
vận hành, TTS tự động hoặc tích hợp app chính.**
BRouter 1.7.10 đã chạy trên ARM64 nhưng conditional/vehicle restrictions và maneuver
chưa đạt gate; engine/graph chỉ nằm trong APK test, không có trong APK sản phẩm.
Valhalla 3.7.0 là ứng viên tiếp theo, chưa có JNI/graph Android được chứng minh.
Map offline vẫn chỉ là vùng đô thị TP.HCM 7.3; không có routing graph vận hành,
gói 34 tỉnh/liên vùng hoặc offline toàn Việt Nam. Chưa có oracle cấm rẽ/cấm quay
đầu/access theo giờ, lane/level map matching, reroute thực địa hoặc accuracy maneuver
được ground truth xác nhận. Không tuyên bố 60 FPS hay ETA traffic trực tiếp.

## APK cục bộ, không commit

| ABI | Byte | SHA-256 |
| --- | ---: | --- |
| ARM64 | 103,390,030 | `e4ff0a0c1393b3ffbc2102ce70eb4c0bca49842142093f93d2b98451a4051d69` |
| x86_64 | 103,713,984 | `fa5bed00213fe2b36c5af13918d27489713abd169b5016f6d0babfe0044bd4d5` |

Đường dẫn `experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-<ABI>-debug.apk`.
SHA APK trên hai thiết bị đã đối chiếu với build. DEX hai ABI giống nhau; map/search
ZIP và traffic DB giữ hash Phase 7.3. Main app/models/CameraX/tracker, DB 7.0/7.1,
trip cũ và lane pause giữ nguyên. YOLOX dirty có trước không đưa vào commit.

[Build/sử dụng](experiments/hybrid-navigation-7.4/README.md) ·
[Engine/nguồn/điều khoản](ROUTING_ENGINE_EVALUATION.md) ·
[Kiểm thử](NAVIGATION_TEST_REPORT.md) · [Benchmark](ROUTING_BENCHMARK.md).
