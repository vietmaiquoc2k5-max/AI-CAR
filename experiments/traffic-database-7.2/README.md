# Phase 7.2 — Android Offline GPS Pilot

> Tài liệu và số đo dưới đây ghi nhận bản Phase 7.2 gốc. Phase 7.3 nâng cấp cùng
> project/package; Phase 7.4 tiếp tục thêm online routing. Build và sử dụng mã hiện tại theo
> [hướng dẫn Navigation 7.4](../hybrid-navigation-7.4/README.md). Script `build_pilot.py` gốc chỉ
> kiểm tra hợp đồng APK 7.2, không dùng để xác minh APK Hybrid mới.

Ứng dụng riêng `com.aidrive.gpspilot72`, tên **AI-CAR GPS Pilot 7.2**.
Gói mặc định **TP.HCM**, theo điều chỉnh của người dùng; không thay app AI-CAR.
Xem [báo cáo thực tế](../../ANDROID_OFFLINE_GPS_PILOT.md) và
[số đo có thể kiểm tra lại](output/measured-summary.json).

## Sử dụng

APK ARM64 cho Galaxy S24 FE nằm tại
`output/ai-car-gps-pilot-7.2-arm64-v8a-debug.apk` trên máy, không có trong Git.
Cài bằng `adb -s <serial-đã-xác-minh> install -r <APK>`; không uninstall/clear data.
Nếu báo xung đột chữ ký, dừng, giữ nguyên ứng dụng hiện có.

1. Mở app và chọn GPS chính xác, trong khi sử dụng ứng dụng.
2. App lấy `GPS_PROVIDER` khi đang mở: tốc độ km/h, tọa độ, độ chính xác và hướng.
3. Đường/giới hạn OSM chỉ hiển thị khi đủ điều kiện. Thiếu, cũ, hướng không chắc,
   nhiều đường phù hợp hoặc ở ngoài gói: **Chưa xác định**.
4. Bấm **Bắt đầu ghi**, rồi **Dừng ghi**. Rời app, khóa màn hình hoặc đổi gói sẽ
   dừng ghi; không tự tiếp tục. CSV lưu riêng trong `files/trips/`.
5. **Xuất CSV của hành trình gần nhất** mở trình chọn nơi lưu Android.
   CSV chứa vị trí thật, không đưa lên Git hoặc báo cáo công khai.

Không có cảnh báo quá tốc độ, giọng nói, camera hoặc quyền mạng/background GPS.
GPS có thể mất thời gian bắt vệ tinh; tốc độ thiếu không được tự đổi thành 0.

## Đổi tỉnh/thành

**Đổi gói dữ liệu** cho phép chọn gói đã nhập, hoặc nhập ZIP từ máy qua Android
Storage Access Framework. ZIP chứa đúng `manifest.json` và `traffic.sqlite`.
App kiểm tra schema 71, dung lượng (tối đa 500 MiB), SHA-256, SQLite quick_check,
RTree và vùng trong metadata trước khi kích hoạt. Gói cũ và CSV được giữ lại.
Gói lỗi không thay gói đang dùng. Chỉ nhập gói từ nguồn tin cậy: checksum kiểm
tra hỏng tệp, không xác thực nhà phát hành; chưa có chữ ký cập nhật tự động.

Tạo gói Khánh Hòa để nhập, giữ nguyên asset TP.HCM:

```powershell
python prepare_assets.py --region khanhhoa --package-only
```

File `output/khanhhoa-pilot72.zip` chỉ lưu cục bộ. Có thể dùng cùng lệnh cho `hcm`.
Thêm vùng khác cần chuẩn bị database schema 71 và manifest tương ứng; không
được chỉ đổi tên vùng của database cũ. Benchmark APK dùng bộ điểm của gói đi
kèm; khi benchmark gói khác phải tạo lại bộ điểm đúng vùng.

## Tái tạo build

Python 3.11+, JDK 17+, Android SDK 37/Build-Tools 36.0.0; root Gradle wrapper.
Cần các file Phase 7.1 `output/hcm.sqlite`, `output/khanhhoa.sqlite` và
`data/sqlite-android-3550000.aar` (được kiểm tra hash, không tải API trả phí).
AAR chính thức: https://www.sqlite.org/2026/sqlite-android-3550000.aar.
Nếu thiếu database, tái tạo bằng các script Phase 7.1; không tạo dữ liệu thay thế.

```powershell
python prepare_assets.py --region hcm
# Trên Windows nếu đường dẫn Unicode gây lỗi JUnit/aapt, dùng alias ASCII còn trống:
subst R: 'F:\Dự án cá nhân\AI Drive Assist'
python build_pilot.py --abi arm64-v8a --ascii-root R:/ `
  --java '<JDK>/bin/java.exe' --sdk '<Android SDK>' --gradle-home '<Gradle cache>'
# Chỉ bỏ alias do chính lượt build này tạo, sau khi các tiến trình build kết thúc:
subst R: /D
```

Script chạy unit tests + assembleDebug, xác minh ABI duy nhất, hash DB trong APK,
application ID và chỉ hai quyền vị trí. Biến thể `--abi x86_64` chỉ dùng emulator.
Gradle có cảnh báo đường dẫn/WindowInsets deprecated; xem báo cáo Lint thực tế.

## Kiểm thử trên thiết bị

`validate_device.py --adb <adb> --serial <serial> --kind phone --apk <APK>` chỉ
chấp nhận model SM-S721B ARM64; emulator yêu cầu `emulator-5554`, x86_64.
Không tự cấp quyền GPS cho điện thoại, không tự bắt đầu ghi, không đọc CSV riêng,
không đưa tọa độ hoặc serial vào JSON công khai. `--seconds 30` đo khi foreground.

`test_emulator_controls.py --adb <adb>` kiểm tra nút bắt đầu/dừng, dừng khi rời
app, bảo toàn CSV và mở/hủy SAF. Cấp quyền vị trí trên emulator trước khi chạy.
Không bơm tọa độ; mọi vị trí emulator vẫn được coi là dữ liệu thử, không là thực địa.

Test APK `assembleDebugAndroidTest -PpilotAbi=x86_64` dùng runner
`com.aidrive.gpspilot72.PackageValidationInstrumentation`. Đưa gói Khánh Hòa thật
vào external files của **app emulator**, cài test APK, chạy:

```powershell
adb -s emulator-5554 shell am instrument -w `
  com.aidrive.gpspilot72.test/com.aidrive.gpspilot72.PackageValidationInstrumentation
```

Test nhập gói thật TP.HCM ↔ Khánh Hòa, RTree, bảo toàn DB/CSV; ZIP lỗi checksum
và schema là fixture kiểm thử lỗi, không phải dữ liệu giao thông thực tế.
`summarize.py` tổng hợp JSON đã loại thông tin riêng và số đo gfxinfo cục bộ.
Ảnh chụp, logcat, meminfo, gfxinfo gốc nằm trong `output/private/`, bị Git bỏ qua.

## Nguồn và giới hạn

- OSM/Geofabrik, snapshot `2026-12-13T21:20:59Z`, ODbL 1.0;
  [ghi công và giấy phép](https://www.openstreetmap.org/copyright).
- [SQLite public domain](https://www.sqlite.org/copyright.html), AAR chính thức 3.55.0.
- Không dùng quy tắc tốc độ suy luận của Phase 7.1 để hiển thị giới hạn/cảnh báo.
- Bộ khớp đường theo một fix là thử nghiệm thận trọng; chưa có đánh giá độ chính
  xác với tuyến chạy thực tế có ground truth. Chưa là hệ thống dẫn đường/cảnh báo.
