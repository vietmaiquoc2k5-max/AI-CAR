# Giai đoạn 6.4.1

Điểm bắt đầu `0dd8942`. Thư mục này lưu các kết quả của YOLO11s Vietnam.

| Hạng mục | Trạng thái |
|---|---|
| Kiểm kê | Đã đọc AGENTS.md, source app và harness 6.3. Có ONNX 82 lớp, ZIP gốc, ORT Android 1.32.0 và YOLO26n LiteRT. HSV dừng ở kết quả 6.4. |
| Quyền phân phối | Giữ weights trong thử nghiệm cục bộ. Model card ghi Apache-2.0 và dùng checkpoint COCO yolo11s.pt. Chính best.onnx ghi AGPL-3.0. Chưa xác nhận điều kiện phân phối chung với app. |
| Nhãn và ảnh | Hoàn tất 82 ID và đánh giá trên 1.016 ảnh, 1.967 box. mAP50 98,17%, mAP50–95 83,34%. |
| Android | APK riêng đã chạy hai worker, nạp ORT x86_64 và hoàn tất benchmark trên emulator-5554. Bảy ảnh có 15 TP, 3 FP, 0 FN. |
| Video | Đã chạy MP4 được phép dùng nội bộ trên PC và emulator. Thiếu đối chứng theo frame. Bộ chấm nhận tệp nhãn khi có. |
| App chính | Đã build, chạy 21 unit test, thử camera/MP4 và tắt/bật nhận diện phương tiện. Tích hợp YOLO11s chờ quyền phân phối, đối chứng video và cải thiện độ trễ. |

Nguồn đối chiếu ngày 10/12/2026 gồm [model card](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo), [điều khoản Ultralytics](https://www.ultralytics.com/license) và [dataset CC BY 4.0](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam). ONNX cục bộ có SHA-256 `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063`.

## Nhật ký khôi phục ngày 11/12/2026

- Đã khôi phục prompt A–F từ lịch sử ngày 10/12. Checkpoint cuối là `b16cef17`, chỉ có tệp tiến độ. Kết quả sáu lớp và benchmark ngày 10/12 thuộc 6.3. Bốn chỉnh sửa chưa commit trong submodule YOLOX đã có từ trước.
- Đã kiểm tra các tiến trình. Chỉ thấy dịch vụ Java/Gradle của IDE, chưa có build 6.4.1, download, benchmark hay emulator đang chạy. SHA-256 của ONNX và ZIP dữ liệu khớp với lượt trước. ZIP là `d8c8a777c691c15c15d72b1b2c9b0b2abd55090d1505dd3974f5fbab9ca2bbca`.
- FFprobe đọc được `videotest/.mp4` H.264 1920×1080, 30 FPS, 3.631 frame. Thư mục chỉ chứa MP4. Chưa có tài liệu nguồn, quyền dùng hoặc nhãn theo frame đi kèm.
- Chủ dự án xác nhận được dùng MP4 để kiểm thử nội bộ. Chưa có nhãn đối chứng cho video. Model card và metadata ONNX vẫn khác nhau về license.
- Đã đối chiếu 82 ID với bảng `classid.xlsx` trong ZIP và danh sách model. Bảng nhãn tiếng Việt dùng nghĩa tiếng Anh cho ID 31 (rẽ trái). Hai màu đèn là lớp riêng của model. Nhóm trong bảng phục vụ tra cứu. Test split gốc có 1.016 cặp ảnh/nhãn, 1.967 box thuộc 82 lớp. Danh sách sáu lớp ở 6.3 thiếu ảnh 3691.jpg.
- Đã chạy `testDebugUnitTest assembleDebug` trên bản sao ASCII của source app chính, với ZIP S²TLD sẵn có. Gradle thành công, 21 test, 0 lỗi, 0 bỏ qua. Đã xác nhận `emulator-5554` khởi động, x86_64, API 37. Bản đang cài dùng một chứng thư debug khác với cấu hình mặc định của lượt build này. Đã đối chiếu được chứng thư cục bộ tương ứng để cập nhật tại chỗ.
- Đã viết công cụ chấm test gốc và video, detector Android và harness có applicationId riêng. Đang chạy đánh giá trên PC và build harness. Video nội bộ có SHA-256 `d967a3ca16e0da46a457c527dc5207242dbd0ea50b6a2ee4b2a18b090314a613`.

### Tiếp tục sau commit 8acae753

- Khôi phục yêu cầu A–F ngày 10/12. Git main đi trước origin/main 3 commit. Thay đổi bên ngoài phase là 4 tệp trong submodule YOLOX. Không có tiến trình tải, Gradle wrapper hoặc đánh giá PC đang chạy. Emulator-5554 đang online, x86_64/API 37, chưa có package com.aidrive.signs641.
- SHA-256 của ONNX, ZIP và MP4 khớp báo cáo. Hai lượt chạy PC đã hoàn tất: 1.016 ảnh, 1.967 box và 122 frame video nội bộ. Đã tìm thấy APK thử nghiệm và log build trong bản sao ASCII ở TEMP, tạo sau commit 8acae753. Bước tiếp theo là đối chiếu bản build và chạy inference trên emulator.
- Đã đối chiếu source và asset của bản sao ASCII với workspace, log assembleDebug thành công và XML của 21/21 unit test. APK com.aidrive.signs641 đã cài trên emulator-5554. SHA-256 của video trên emulator khớp bản gốc. FullSignBenchmark đã khởi chạy.
- Cả 3 test Python đều chạy thành công với các thư viện ORT cục bộ. Lần chạy emulator đầu tiên lỗi ClassNotFoundException ngay khi tạo FullSignBenchmark. Manifest có activity nhưng APK thiếu bytecode của Kotlin source set bổ sung. Đang sửa cấu hình build riêng của experiment và giữ log lỗi.
- Đã kiểm đếm lại từng nhãn gốc và prediction JSONL, bổ sung bảng 82 lớp với số ảnh và số box. ZIP có 10 ảnh test trùng byte với train, một ảnh trùng val và một cặp trùng trong test. Đã build lại APK thành công sau khi sửa cấu hình Kotlin và tên view bị trùng. APK chính đã cập nhật tại chỗ trên emulator và CameraX đã mở camera sau.
- Lần chạy sau khi sửa Kotlin đã tạo được ORT session nhưng phép kiểm tra /proc/self/maps thiếu tên thư viện (APK nạp trực tiếp). Benchmark dừng trước khi ghi kết quả. Đang đóng gói thư viện dạng trích xuất cho riêng bản benchmark để xác minh native library bằng tên thật.
- Đã kiểm tra app chính chuyển CameraX → MP4 nội bộ qua trình chọn tệp → CameraX. Log VideoAI_TIMING xác nhận inference và tracking trên video. Ảnh emulator ghi hai trạng thái Bật nhận diện và AI đang bật. Đã xác nhận DEX có FullSignBenchmark và APK mới chứa hai thư viện ORT x86_64 được đóng gói để trích xuất.
- Commit `c518519e` lưu bản sửa harness. Lần cuối PID 6068 ghi COMPLETE. Đã lưu JSON, Logcat, event buffer và ảnh màn hình. Đã kiểm tra timestamp tăng dần và 34/36 kết quả quá 1.500 ms được loại đúng. YOLO11s đạt 0,79 lượt/s, YOLO26n đạt 0,81 lượt/s. Đỉnh PSS lấy mẫu 421.824 KiB.
- Đã chấm 7 ảnh trên emulator bằng nhãn đối chứng gốc, kiểm tra nhãn tiếng Việt và tọa độ. [Báo cáo tổng hợp](REPORT.md) ghi rõ các lỗi đã sửa, nguồn dữ liệu, quyền sử dụng và các bước tích hợp còn chờ.
- Đã push các commit triển khai và kiểm thử lên GitHub. git ls-remote xác nhận origin/main tại commit báo cáo 3fe4dec9ca54153e50a24452ecd516c07e89ee5d. APK, weights và video nội bộ nằm cục bộ. Bốn thay đổi cũ của submodule YOLOX vẫn ở working tree.
