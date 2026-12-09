# Giai đoạn 6.1 — GPS

Ngày kiểm thử: 2026-12-10

## Kết quả

- Tích hợp `LocationManager` với `GPS_PROVIDER`; không gọi dịch vụ mạng. Manifest vẫn không khai báo quyền Internet.
- Vận tốc lấy từ `Location.speed` (m/s), chỉ đổi sang km/h bằng hệ số 3,6 khi fix hợp lệ.
- Loại fix quá 5 giây, fix có độ chính xác vị trí trên 50 m, vận tốc thiếu/không hữu hạn và speed accuracy trên 5 m/s. Khi thiếu tín hiệu hoặc fix không hợp lệ, giao diện hiện “chưa xác định”.
- Hiển thị kết quả trong status card hiện có của camera/video. Có xin quyền vị trí chính xác; camera vẫn dùng được nếu người dùng từ chối.

## Kiểm thử

- Thiết bị: `emulator-5554`, x86_64, API 37. Không dùng thiết bị thật.
- Tuyến mô phỏng quanh TP.HCM: các điểm kinh độ 106.62970–106.63020, vĩ độ 10.82310; emulator nhận vận tốc 19.438 knots (xấp xỉ 10 m/s). Ứng dụng hiển thị `36.0 km/h`, vị trí `±5 m`, độ bất định vận tốc `±2 km/h`.
- Fix cache ban đầu cũ khoảng 4,2 giờ bị từ chối. Khi tắt Location trên emulator, giao diện hiện tốc độ chưa xác định và Logcat ghi `NO_SIGNAL`. Đã bật lại Location sau kiểm thử.
- `GpsSpeedValidatorTest`: 5/5 kiểm thử đạt, gồm đổi đơn vị, thiếu vận tốc, fix cũ, độ chính xác thấp, fix tương lai và không có tín hiệu.
- `assembleDebug`: đạt.
- Toàn bộ `testDebugUnitTest`: 16 kiểm thử, 15 đạt và 1 thất bại tại kiểm thử hiện có `LeadVehicleMotionMonitorTest.needsStableLeadVehicleBeforeReportingMovement` (dòng 29). Test và logic này không thuộc thay đổi GPS; không sửa trong giai đoạn này. Vì vậy toàn bộ test suite chưa đạt.
- Logcat đã rà soát không có `FATAL EXCEPTION` hoặc ANR của `com.aidrive.assist`.

Gradle test/build được gọi qua ổ đĩa tạm `Y:` vì test worker không đọc được classpath nằm dưới đường dẫn workspace có ký tự tiếng Việt. Mapping đã được gỡ sau khi chạy.

## Bằng chứng emulator

- [Screenshot tuyến GPS 36 km/h](gps-route.png)
- [Screenshot khi không có tín hiệu](gps-no-signal.png)
- [Hierarchy tuyến GPS](gps-route-hierarchy.xml)
- [Hierarchy không tín hiệu](gps-no-signal-hierarchy.xml)
- [Logcat đầy đủ của lượt chạy cuối](logcat.txt)
- [Logcat GPS khi không có tín hiệu](gps-no-signal-logcat.txt)

Ảnh camera là cảnh mặc định của emulator; không dùng ảnh đó để suy ra detections.
