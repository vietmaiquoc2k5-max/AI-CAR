# AI-CAR Hybrid Navigation 7.4

Tiếp tục project `../traffic-database-7.2/android`, package `com.aidrive.gpspilot72`.
Không tạo app mới hoặc tích hợp vào `com.aidrive.assist`. Version 3 / 7.4-navigation.

## Sử dụng

1. Mở **Tìm điểm**. Chọn offline/tọa độ, online Việt Nam hoặc lịch sử/yêu thích.
   Online chỉ gửi từ khóa khi bấm tìm và đồng ý disclosure. Không autocomplete.
2. Chọn kết quả hoặc nhấn giữ map, chọn **Xuất phát từ đây** / **Đến đây**.
   Có thể dùng GPS hiện tại nếu có fix mới và accuracy đủ tốt. Tọa độ/địa điểm
   đại diện cần kiểm tra lại điểm dừng/lối vào.
3. **Tính tuyến** và đọc disclosure hai điểm gửi đến endpoint. Tuyến thật màu xanh,
   tổng chiều dài, thời gian theo mô hình tốc độ; không có traffic trực tiếp.
4. **Tuyến / cài đặt**: xem bước, chọn tuyến thay thế nếu engine trả về, đổi nguồn
   định tuyến AUTO/ONLINE/OFFLINE, đổi endpoint HTTPS, thu hồi consent hoặc hủy tuyến.
5. **Bắt đầu thử** chỉ dành cho kiểm tra có kiểm soát. Chờ nhiều fix xác nhận;
   GPS yếu/mất/không rõ sẽ dừng cập nhật hướng dẫn. Chưa chứng minh lane/level map matching.
   Rời app sẽ tạm dừng; mở lại yêu cầu bắt đầu lại, không tự bật dẫn đường/ghi CSV.
6. **Thử giọng Việt** là probe thủ công, không phải maneuver đang dẫn đường.
   Không tự tải voice; automatic TTS luôn tắt.

**Bản đồ / nguồn** mở các nút hướng xe, sáng/tối, AUTO/ONLINE/OFFLINE bản đồ và
quản lý gói map. Nhóm này thu gọn mặc định; phần thông tin GPS thu nhỏ khi xoay ngang.

Nguồn bản đồ và định tuyến độc lập. Map OFFLINE chỉ chặn mạng của renderer; để
chặn cả định tuyến/tìm online, đặt nguồn định tuyến OFFLINE. Tuyến online đã tính
vẫn xem được trên map offline. Khi không có graph đạt kiểm chứng, thông báo rõ;
không vẽ đường thẳng giả. Xem [giới hạn engine](../../ROUTING_ENGINE_EVALUATION.md).

## Build Windows

Dùng Java/SDK/SQLite AAR/cache và **debug key hiện có** theo Phase 7.3. Không đổi key,
uninstall hoặc clear data khi signature mismatch. Cần SDK 37, Build-Tools 36.0.0.
Các lệnh dưới chạy từ root; `R:` là alias do bạn tạo sau khi kiểm tra chưa bị dùng.

```powershell
subst R: 'F:\Dự án cá nhân\AI Drive Assist'
python experiments/hybrid-navigation-7.4/prepare_brouter.py --jdk 'C:\Program Files\Android\Android Studio\jbr' --ascii-root R:/
python experiments/hybrid-navigation-7.4/prepare_fixtures.py
python experiments/hybrid-navigation-7.4/build_navigation.py --abi x86_64 --java 'C:\Program Files\Android\Android Studio\jbr\bin\java.exe' --sdk 'C:\Users\vietm\AppData\Local\Android\Sdk' --gradle-home R:/.gradle-user-home --ascii-root R:/ --debug-keystore C:/Users/vietm/.android/debug.keystore --instrumentation
```

Đổi `--abi arm64-v8a` để build S24 FE. Helper chạy unit tests, assembleDebug, lint
và có thể tạo APK instrumentation. `prepare_brouter.py` pin source archive; tải
một graph chính thức, chỉ đóng gói trong **test APK**. APK sản phẩm không có engine
hoặc graph offline vận hành. Map/search ZIP 7.3 và traffic database giữ nguyên hash.
Nếu thiếu map assets/SQLite AAR, làm theo README Phase 7.3; không tự tạo dữ liệu thay thế.

## Kiểm thử

```powershell
python experiments/hybrid-navigation-7.4/run_validation.py --adb 'C:\Users\vietm\AppData\Local\Android\Sdk\platform-tools\adb.exe' --serial emulator-5554 --kind emulator --count 3 --apk experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-x86_64-debug.apk --tests experiments/hybrid-navigation-7.4/output/navigation-tests.apk
```

`--allow-emulator-network-toggle` chỉ dùng sau khi được phép đổi mạng emulator;
runner lưu/khôi phục Wi-Fi/mobile data trong finally. Không dùng cờ đó trên phone.
S24 dùng `--kind phone --count 30`, serial tự cung cấp, đúng model SM-S721B/ARM64;
không đưa serial vào báo cáo/Git. Cài `adb install -r`, không xóa dữ liệu.
Chỉ chạy public API tests tuần tự, một thiết bị tại một thời điểm. Tập public
fixtures không phải GPS lái xe hoặc oracle pháp lý.

`capture_device.py` đo trạng thái foreground/DB/CSV và HWUI; `audit_installed.py`
đối chiếu SHA APK trên máy. Tọa độ/route cache, raw logs, ảnh, UI dumps, hash tên tệp
riêng tư nằm cục bộ và không commit. `summarize_validation.py` tạo kết quả nhỏ.
Thêm `--cold-start` để đo lần mở process của pilot đang không ghi CSV (không phải
cold boot/cache của cả thiết bị); `--seconds 900` để quan sát tối thiểu 15 phút.

Báo cáo root: `HYBRID_NAVIGATION_REPORT.md`, `ROUTING_ENGINE_EVALUATION.md`,
`ROUTING_BENCHMARK.md`, `NAVIGATION_TEST_REPORT.md`, `CHECKPOINT.md`.
Không push cho đến khi người dùng xác nhận commit Phase 7.4 cụ thể.

Dùng `--require-foreground` khi đo 15 phút trên phone: nếu ứng dụng khác chiếm foreground hai mẫu liên tiếp, script lưu phần đo dở rồi dừng, không tự kéo pilot trở lại. Chỉ đo lại khi máy sẵn sàng.
