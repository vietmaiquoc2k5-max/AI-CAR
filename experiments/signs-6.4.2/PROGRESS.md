# Giai đoạn 6.4.2

Checkpoint a7dc4a9963000503806958dce4d46ccd526a9da6. Đã đọc AGENTS.md và báo cáo 6.4.1. Chỉ có thay đổi cũ trong submodule YOLOX.

Đang kiểm kê export, tạo split độc lập và đo baseline/graph optimization. Harness cũ giải mã ngẫu nhiên getFrameAtIndex trước khi công bố frame, vì vậy tuổi kết quả bao gồm thời gian seek/decode và chờ worker. Đang chuẩn bị phép đo riêng từng thành phần, giữ ngưỡng 1500 ms.
- Đã xác nhận emulator x86_64/API 37 và không có build/evaluation trùng. Checkpoint PT chưa có cục bộ, đã tải đúng best.pt từ kho nguồn. Python có torch, ultralytics, ONNX và ORT, thiếu TensorFlow/onnx2tf. Tập độc lập và baseline đang chạy. Harness riêng đo decode, preprocessing, inference, postprocessing và ba chế độ sign_only/vehicle_only/both đang chuẩn bị.
- Đã export PT thành ONNX 640/512/416, thực thi tensor lần lượt [1,86,8400], [1,86,5376], [1,86,3549]. Đã tạo ONNX graph optimization EXTENDED. Split độc lập có 1004 ảnh, loại 11 ảnh trùng train/val và 1 ảnh trùng test. GPU emulator từng báo OpenCL unavailable và GL_INVALID_ENUM, CPU fallback đã hoạt động.
- Build harness thất bại khi zipflinger nén native libraries do Java heap space. Đang build ABI x86_64 riêng với heap tăng. Source lần đầu đã commit bb2568a. Chuyển đổi TFLite đang kiểm tra dependency chính xác, onnx2tf 2.6.9 đòi NumPy 2.2.6 trên Python 3.14.
- Lượt profiling getScaledFrameAtTime đã hoàn tất trên emulator. Decode p50 khi chạy hai model là 2264 ms, inference biển báo p50 khoảng 1778 ms. Cả 6 kết quả quá hạn. Chạy riêng biển báo inference p50 khoảng 971 ms. Đang thay seek ngẫu nhiên bằng MediaCodec tuần tự, giữ timestamp PTS thực và xuất tối đa 5 frame/s kích thước 640x360, giữ ngưỡng 1500 ms.
- MediaCodec tuần tự đã hoàn tất, giảm decode/conversion p50 xuống khoảng 109 ms khi chạy đồng thời. Luồng chuyển YUV vẫn xử lý cả frame đã trễ nên backlog PTS tăng. Đang bỏ chuyển đổi màu cho frame đã chậm trên 200 ms để giải mã bắt kịp timeline. Đây là bỏ frame đầu vào, ngưỡng loại kết quả vẫn 1500 ms. Đã bổ sung nạp 512/416 với kiểm tra SHA-256.
Hoàn tất đánh giá độc lập optimized-640.
- Unit test và assembleDebug app chính đã chạy thành công trong bản sao ASCII (task test được chạy lại). Bản latest-frame đầu bỏ quá nhiều frame trong lúc decoder chậm, lộ lỗi tính percentile trên tập rỗng. Đã giữ log thất bại, sửa báo cáo số lượt 0/null và bổ sung seek keyframe khi PTS chậm để tránh tích lũy backlog. Đang build lại.
- Emulator ho?n t?t final640-t2.
- Emulator ho?n t?t final640-t4.
- Emulator ho?n t?t final512-t2.
- APK benchmark ARM64 đã build thành công, lưu output/android/benchmark-arm64.apk. Đây là artifact chuẩn bị, chưa có phép đo GPU ARM64. TFLite FP32 chạy được trên PC, input NHWC [1,640,640,3], output [1,86,8400]. FP16 cũng đã tạo thành công. INT8 đang calibration, chưa có kết quả.
Hoàn tất đánh giá độc lập signs-640.
- Emulator ho?n t?t final416-t2.
- Đã hoàn tất baseline, graph-optimized và PT-export 640 trên 1004 ảnh. Cả ba đạt cùng TP/FP/FN và mAP với ngưỡng đang dùng. Đang chấm 512/416. Bốn cấu hình Android 640 t2/t4, 512 t2, 416 t2 đã hoàn tất nhưng toàn bộ kết quả video quá hạn trong tải nền hiện tại. Calibration INT8 đã qua bước thu dải giá trị và đang ghi các biến thể.
