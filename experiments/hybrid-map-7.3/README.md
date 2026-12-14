# Phase 7.3 — Hybrid map foundation

Nâng cấp trực tiếp GPS Pilot Phase 7.2, cùng package `com.aidrive.gpspilot72`.
App chính `com.aidrive.assist` không thay đổi. Xem [kiến trúc](../../HYBRID_NAVIGATION_ARCHITECTURE.md),
[báo cáo](../../HYBRID_MAP_REPORT.md) và [checkpoint](../../CHECKPOINT.md).

## Build

Dùng JDK 25 hiện có cho Gradle 9.6/AGP 9.5.3, SDK 37, Build Tools 36.0.0.
Cần database/AAR/assets cũ Phase 7.2 đã chuẩn bị; không ghi đè chúng.

```powershell
# Alias ASCII phải còn trống và trỏ đúng repository; chỉ bỏ alias do mình tạo.
subst R: 'F:\Dự án cá nhân\AI Drive Assist'
# Dùng venv Phase 7.0 có osmium, shapely, requests; không cần model mới.
& experiments/traffic-database-7.0/.venv/Scripts/python.exe `
  R:/experiments/hybrid-map-7.3/prepare_map.py `
  --pbf R:/experiments/traffic-database-7.0/data/vietnam-latest.osm.pbf
& experiments/traffic-database-7.0/.venv/Scripts/python.exe `
  R:/experiments/hybrid-map-7.3/build_hybrid.py --abi arm64-v8a `
  --java '<JDK>/bin/java.exe' --sdk '<Android SDK>' `
  --gradle-home R:/.gradle-user-home --ascii-root R:/ `
  --debug-keystore '<keystore debug đã dùng cho Phase 7.2>'
```

`--abi x86_64 --instrumentation` tạo APK emulator và test APK. Script chạy unit
tests, assemble và Lint; xác minh ABI, quyền, SHA-256 của traffic DB/map trong APK.
Lưu keystore ngoài Git. Nếu chữ ký không khớp, dừng và tìm đúng key; không uninstall.
Không chạy `build_pilot.py` cũ cho Phase 7.3: script đó kiểm tra APK Phase 7.2 lịch sử.

Pipeline tạo **265 tile vector, zoom 7–14**, không lấy tile map từ máy chủ công cộng.
Nguồn là PBF Việt Nam Phase 7.0. Gói mặc định chỉ bbox đô thị
`[106.55, 10.65, 106.85, 10.90]`; không phải toàn địa giới TP.HCM. Gói ZIP,
tile, APK và bản sao asset `map-pilot.zip` không đưa lên Git.

Tái dùng pipeline với `--region`, `--admin-code`, `--name`, `--bbox`, `--minzoom`,
`--maxzoom`. Khi cập nhật, giữ region ID, tăng `--version` và cung cấp đúng
`--snapshot-utc`/`--updated-utc`. Cache trích xuất và ZIP của phiên bản mới được
lưu riêng; không ghi đè bản cũ. Đổi bbox/PBF mà giữ nguyên phiên bản sẽ bị từ chối.
Tên/mã hành chính không tạo ra polygon; phải kiểm chứng phạm vi trước khi công bố
gói tỉnh. Pipeline chưa ghép multipolygon relation nên mặt nước/rừng có thể thiếu.

## Cài cập nhật

Kiểm tra đúng thiết bị/ABI/API trước. S24 FE phải là `SM-S721B`, `arm64-v8a`.
Emulator chỉ dùng `emulator-5554`, `x86_64`. Dừng ghi hành trình trước khi cập nhật.

```powershell
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
adb -s <serial-đã-xác-minh> install -r output/ai-car-hybrid-7.3-arm64-v8a-debug.apk
adb -s <serial-đã-xác-minh> shell am start -n com.aidrive.gpspilot72/.MainActivity
```

Không uninstall/clear data, không dùng physical device làm phương án thay emulator.

## Sử dụng

1. Đọc thông báo quyền riêng tư khi mở lần đầu. AUTO ưu tiên online khi ổn định.
   OpenFreeMap nhận viewport để trả tile; follow có thể đặt viewport theo xe.
2. Vào **Cài đặt → Quyền GPS** để tự cấp vị trí chính xác khi dùng app. GPS vẫn dùng vệ tinh
   khi offline. Thiếu/cũ/yếu: hiện **Chưa xác định**, không suy luận tốc độ/đường.
3. Kéo/zoom/xoay bản đồ. Kéo dừng follow; **Về vị trí xe** bật lại. Nút hướng đổi
   Bắc ở trên/hướng xe; hướng xe cần GPS chuyển động. Điều khiển bên phải có thể
   cuộn trong màn hình ngang. **Sáng / Tối** đổi style.
4. Bấm **AUTO/ONLINE/OFFLINE** để chọn nguồn. OFFLINE chặn HTTP, dùng tile/glyph
   tại máy. Ngoài bbox gói sẽ có thông báo. ONLINE lỗi không âm thầm dùng offline.
5. **Gói offline**: xem vùng, chọn phiên bản cũ để rollback, nhập ZIP bằng SAF,
   xóa gói có xác nhận. Database giao thông và CSV cũ được giữ nguyên.
6. **34 tỉnh/thành** hiển thị danh mục/mã đã kiểm chứng và tình trạng có gói.
   Chưa có máy chủ phân phối: không có nút tải giả, tải WiFi hoặc cập nhật tự động.
7. **Tìm điểm** tìm tên đường/địa điểm OSM trong gói đã chọn bằng SQLite FTS5,
   có dấu hoặc không dấu (ví dụ `Nguyễn Huệ` / `nguyen hue`). Chọn kết quả để xem
   điểm đại diện hình học; chưa phải địa chỉ nhà đã xác minh. Tìm bằng tọa độ vẫn
   dùng được ở mọi vùng. Lịch sử/yêu thích lưu cục bộ; nhấn giữ bản đồ để lưu điểm.
   Gói cũ chưa có chỉ mục vẫn hiển thị bản đồ và tìm tọa độ. Tìm số nhà, geocoding
   online, tính tuyến, ETA và giọng nói tự động chưa khả dụng.
8. **GPS / Hành trình** giữ UI/log/export CSV Phase 7.2. Chỉ bắt đầu ghi khi người
   dùng bấm; rời app dừng ghi. CSV chứa vị trí riêng tư, không đưa lên Git.

## Kiểm thử tái lập

Sau `--abi x86_64 --instrumentation`, cài app/test APK bằng `install -r`, rồi:

```powershell
adb -s emulator-5554 shell am instrument -w `
  com.aidrive.gpspilot72.test/com.aidrive.gpspilot72.HybridMapInstrumentation
```

Runner chỉ cho emulator x86_64; thực sự đọc tile OSM, kiểm tra feature render,
OFFLINE/ONLINE, camera, dark và orientation. Không bơm GPS giả. Báo cáo runtime
ở external files `hybrid-validation.json`; chỉ lấy bản đã kiểm tra loại thông tin riêng.

`capture_device.py --adb <adb> --serial <serial> --kind emulator|phone --seconds 900`
theo dõi 15 phút foreground, lưu screenshot/Logcat/meminfo/gfxinfo/thermal/battery
trong `output/private/`, bị Git bỏ qua. Không tự đổi WiFi, airplane mode hoặc GPS.
Không dùng kết quả viewport/emulator như bằng chứng chạy xe thực địa.

Chỉ khi đã có sự đồng ý cho đổi mạng emulator, dùng
`test_network_loss.py --adb <adb> --allow-emulator-network-toggle`; script giữ và
khôi phục cả Wi-Fi/dữ liệu di động gốc. S24 FE không bị đổi mạng. Test runtime
cũng chạy FTS5 native với tên OSM thật, so sánh truy vấn có dấu/không dấu và kiểm
tra DB/CSV cũ giữ nguyên hash. Gói hiện tại chứa 60.542 mục tên, không có chỉ mục số nhà.
