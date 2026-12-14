# Phase 7.4 — Đánh giá engine định tuyến

## Quyết định

Online chọn OSRM HTTP API v1, mặc định endpoint ô tô thử nghiệm
`https://routing.openstreetmap.de/routed-car`, có thể đổi base HTTPS trong ứng dụng.
Offline đã biên dịch và chạy BRouter **1.7.10** trong APK instrumentation của chính
pilot; **chưa đăng ký OfflineRoutingProvider vận hành**. Map offline 7.3 tiếp tục hoạt động.

| Engine | Bằng chứng / giới hạn | Quyết định |
| --- | --- | --- |
| OSRM / FOSSGIS | Endpoint công khai [công bố](https://routing.openstreetmap.de/about.html) backend 5.27.1 và profile car toàn cầu. Dùng geometry/steps/distance/duration/alternatives thật qua API v1. Không kiểm soát được phiên bản server hoặc snapshot. | Dùng thử online; cấu hình tự host cho vận hành. Không có SLA, traffic trực tiếp hoặc bảo đảm conditional theo giờ. |
| BRouter 1.7.10 | MIT; 101 Java source của 5 module core biên dịch release 11; chạy cùng process instrumentation trên Android, không cần cài app BRouter. Graph RD5 thật; benchmark riêng bên dưới. | NO-GO offline ô tô vận hành vì restriction/conditional chưa đạt. |
| Valhalla 3.7.0 | [Source](https://github.com/valhalla/valhalla/tree/3.7.0), C++/MIT; auto costing, maneuver và time-dependent restriction là hướng thay thế cần kiểm tra. NDK có sẵn nhưng chưa có JNI, dependency cross-build, tile builder hoặc artifact ARM64 đã kiểm chứng trong pilot. | Ứng viên Phase 7.5; chưa đo graph/RAM/route time. Không coi nghiên cứu là tích hợp thành công. |

## BRouter: graph thật, giới hạn thật

[Source tag](https://github.com/abrensch/brouter/tree/v1.7.10) archive SHA-256:
`6895a2607ca9c477797996f152455c9c9529135cad5748dfebdc1b9d65ade1ec`.
Script `prepare_brouter.py` kiểm SHA trước biên dịch. JAR/graph chỉ là dependency
**androidTest**; không có trong APK sản phẩm. License MIT kèm test assets/JAR.

[Graph chính thức](https://brouter.de/brouter/segments4/) `E105_N10.rd5` có
36.005.066 byte, SHA-256
`875b1afcb7ee5c1f77d239c9743f2f5fb59179a08a68c6c867a2f6ce3bf66470`.
Phạm vi 105–110°E, 10–15°N, gồm vùng thử TP.HCM và vùng khác; **không phải gói địa
giới TP.HCM**. OSM/ODbL; không dùng map tiles hay traffic SQLite làm graph.
RD5 hiện tải từ nguồn chính thức, không tạo lại từ PBF Việt Nam trong phase này.
Nguồn cập nhật có thể đổi; giữ SHA của bản đã đo, không nhận bản mới như cùng snapshot.

Profile `car-vario.brf` gốc đặt `validForCars=true`, không bật beeline hoặc offroad.
Test xác nhận runtime car mode và considerTurnRestrictions. Có đường đi không đồng
nghĩa đã chứng minh luật đường một chiều/cấm rẽ/access/đường khác tầng đúng.

[RestrictionData.isValid](https://github.com/abrensch/brouter/blob/v1.7.10/brouter-map-creator/src/main/java/btools/mapcreator/RestrictionData.java)
chỉ trả hợp lệ cho khóa `restriction`, trong khi các khóa conditional/vehicle-specific
cần được xử lý riêng. Đây là blocker cụ thể, không thể sửa bằng hiển thị polyline.
Chưa chứng minh via-way restrictions, cấm quay đầu, conditional access hay maneuver
đúng ở các nút giao Việt Nam. Không bật graph này làm nguồn fallback tự động.

PBF Việt Nam có sẵn được tái sử dụng cho **kiểm kê tag thực tế** bằng
`audit_restrictions.py`; kết quả nhỏ ở
`experiments/hybrid-navigation-7.4/output/pbf-restriction-inventory.json`.
Kiểm kê này không phải bộ oracle kiểm chứng đường đi. Cần xây fixture relation/way
cụ thể, thời điểm và vehicle class, rồi đối chiếu graph/route trước khi thông qua.

## Điều khoản và dữ liệu online

[FOSSGIS policy](https://routing.openstreetmap.de/about.html): User-Agent nhận diện,
attribution, link sửa bản đồ, tối đa một request/giây, không scraping/heavy usage.
Pilot cách request ít nhất 1,5 giây, một worker, timeout 25 giây, không tự retry HTTP,
hủy request cũ và bỏ kết quả quá hạn. Bộ thử nghiệm dùng tập điểm OSM công khai nhỏ;
không tải graph từ route API hoặc benchmark tải đồng thời. Nhà cung cấp có thể lưu
hai tọa độ trong log; app thông báo và yêu cầu đồng ý trước route/GPS reroute.

[Nominatim policy](https://operations.osmfoundation.org/policies/nominatim/): người
phát triển đã chủ động đồng ý dùng công cộng cho thử nghiệm nội bộ trong phiên này.
App chỉ gửi khi bấm tìm, không autocomplete/reverse liên tục, không gửi GPS bias,
cache tối đa 50 truy vấn trong bảy ngày, HTTPS endpoint thay đổi được. Cần đồng ý
trong app trước gửi từ khóa; không gửi địa chỉ riêng tư. Public geocoder chỉ dùng
**một client đang hoạt động tại một thời điểm**. Rate limit của dịch vụ tính tổng
toàn ứng dụng; nhiều máy/người dùng cần proxy giới hạn tập trung hoặc tự host.

Thông tin địa điểm là dữ liệu OSM, có thể là điểm đại diện của đường/khu vực;
không coi kết quả address là số nhà đã kiểm chứng. Attribution/ODbL và link sửa bản đồ
hiển thị trên map. Không hardcode token hoặc dùng API trả phí.

## Điều kiện chuyển sang dẫn đường thực địa

Chỉ GO cho xem trước tuyến và replay thử nghiệm. NO-GO cho dẫn đường ô tô vận hành
hoặc tích hợp app chính cho đến khi có oracle restriction/maneuver, so sánh GPS thực
địa tại đường song song/khác tầng, kiểm reroute và kiểm hiệu năng dài hạn. Automatic
TTS vẫn tắt; không có cảnh báo va chạm/tốc độ/camera chưa xác minh.
