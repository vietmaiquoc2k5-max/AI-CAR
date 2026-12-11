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
