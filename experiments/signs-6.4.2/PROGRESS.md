# Giai đoạn 6.4.2

Checkpoint a7dc4a9963000503806958dce4d46ccd526a9da6. Đã đọc AGENTS.md và báo cáo 6.4.1. Chỉ có thay đổi cũ trong submodule YOLOX.

Đang kiểm kê export, tạo split độc lập và đo baseline/graph optimization. Harness cũ giải mã ngẫu nhiên getFrameAtIndex trước khi công bố frame, vì vậy tuổi kết quả bao gồm thời gian seek/decode và chờ worker. Đang chuẩn bị phép đo riêng từng thành phần, giữ ngưỡng 1500 ms.
- Đã xác nhận emulator x86_64/API 37 và không có build/evaluation trùng. Checkpoint PT chưa có cục bộ, đã tải đúng best.pt từ kho nguồn. Python có torch, ultralytics, ONNX và ORT, thiếu TensorFlow/onnx2tf. Tập độc lập và baseline đang chạy. Harness riêng đo decode, preprocessing, inference, postprocessing và ba chế độ sign_only/vehicle_only/both đang chuẩn bị.
- Đã export PT thành ONNX 640/512/416, thực thi tensor lần lượt [1,86,8400], [1,86,5376], [1,86,3549]. Đã tạo ONNX graph optimization EXTENDED. Split độc lập có 1004 ảnh, loại 11 ảnh trùng train/val và 1 ảnh trùng test. GPU emulator từng báo OpenCL unavailable và GL_INVALID_ENUM, CPU fallback đã hoạt động.
