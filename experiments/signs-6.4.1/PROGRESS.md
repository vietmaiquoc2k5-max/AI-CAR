# Giai đoạn 6.4.1

Điểm bắt đầu `0dd8942`. Thư mục này lưu các kết quả của YOLO11s Vietnam.

| Hạng mục | Trạng thái |
|---|---|
| Kiểm kê | Đã đọc AGENTS.md, source app và harness 6.3. Có ONNX 82 lớp, ZIP gốc, ORT Android 1.32.0 và YOLO26n LiteRT. HSV dừng ở kết quả 6.4. |
| Quyền phân phối | Giữ weights trong thử nghiệm cục bộ. Model card ghi Apache-2.0 và dùng checkpoint COCO yolo11s.pt. Chính best.onnx ghi AGPL-3.0. Chưa xác nhận điều kiện phân phối chung với app. |
| Nhãn và ảnh | Đang đối chiếu ID và chuẩn bị đánh giá trực tiếp nhãn gốc của test split. |
| Android | Chờ detector, build và đo hai worker trên emulator-5554. |
| Video | Có videotest/.mp4, đang xác minh nguồn và nhãn. |
| App chính | Chờ quyền phân phối và kết quả kiểm thử video trước khi tích hợp. |

Nguồn đối chiếu ngày 10/12/2026 gồm [model card](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo), [điều khoản Ultralytics](https://www.ultralytics.com/license) và [dataset CC BY 4.0](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam). ONNX cục bộ có SHA-256 `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063`.

## Nhật ký khôi phục ngày 11/12/2026

- Đã khôi phục prompt A–F từ lịch sử ngày 10/12. Checkpoint cuối là `b16cef17`, chỉ có tệp tiến độ. Kết quả sáu lớp và benchmark ngày 10/12 thuộc 6.3. Bốn chỉnh sửa chưa commit trong submodule YOLOX đã có từ trước.
- Đã kiểm tra các tiến trình. Chỉ thấy dịch vụ Java/Gradle của IDE, chưa có build 6.4.1, download, benchmark hay emulator đang chạy. SHA-256 của ONNX và ZIP dữ liệu khớp với lượt trước. ZIP là `d8c8a777c691c15c15d72b1b2c9b0b2abd55090d1505dd3974f5fbab9ca2bbca`.
- FFprobe đọc được `videotest/.mp4` H.264 1920×1080, 30 FPS, 3.631 frame. Thư mục chỉ chứa MP4. Chưa có tài liệu nguồn, quyền dùng hoặc nhãn theo frame đi kèm.
- Chủ dự án xác nhận được dùng MP4 để kiểm thử nội bộ. Chưa có nhãn đối chứng cho video. Model card và metadata ONNX vẫn khác nhau về license.
- Đã đối chiếu 82 ID với bảng `classid.xlsx` trong ZIP và danh sách model. Bảng nhãn tiếng Việt dùng nghĩa tiếng Anh cho ID 31 (rẽ trái). Hai màu đèn là lớp riêng của model. Nhóm trong bảng phục vụ tra cứu. Test split gốc có 1.016 cặp ảnh/nhãn, 1.967 box thuộc 82 lớp. Danh sách sáu lớp ở 6.3 thiếu ảnh 3691.jpg.
- Đã chạy `testDebugUnitTest assembleDebug` trên bản sao ASCII của source app chính, với ZIP S²TLD sẵn có. Gradle thành công, 21 test, 0 lỗi, 0 bỏ qua. Đã xác nhận `emulator-5554` khởi động, x86_64, API 37. Bản đang cài dùng một chứng thư debug khác với cấu hình mặc định của lượt build này. Đã đối chiếu được chứng thư cục bộ tương ứng để cập nhật tại chỗ.
- Đã viết công cụ chấm test gốc và video, detector Android và harness có applicationId riêng. Đang chạy đánh giá trên PC và build harness. Video nội bộ có SHA-256 `d967a3ca16e0da46a457c527dc5207242dbd0ea50b6a2ee4b2a18b090314a613`.
