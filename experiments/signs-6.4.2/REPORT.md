# Giai đoạn 6.4.2 – Optimize Vietnam Traffic Sign AI

Đã chấm bảy biến thể chạy được trên cùng tập độc lập. Bản TFLite nén weights FP16 giảm kích thước từ 38,04 MB xuống 19,09 MB, giữ các số đếm TP/FP/FN và mAP50–95 làm tròn 83,41% của baseline 640. Hai kích thước nhỏ hơn làm giảm recall ở các lớp quan trọng. Detector tiếp tục ở phạm vi experiment vì quyền phân phối weights và độ chính xác video có nhãn còn mở.

Tập đánh giá còn 1.004 ảnh, 1.950 box, đủ đối chứng cho 82 lớp. Đã loại 11 ảnh test trùng SHA-256 với train/validation và một ảnh trùng trong test. Các số liệu này dùng tập độc lập mới. Danh sách ảnh và lý do loại được lưu để tái lập. [Split độc lập](split.json) · [Bảng so sánh](comparison.csv) · [Từng lớp](per-class-comparison.csv) · [Các lớp ưu tiên](priority-classes.csv)

| Model | Precision | Recall | F1 | mAP50 | mAP50–95 |
|---|---:|---:|---:|---:|---:|
| ONNX gốc 640 | 94,44% | 97,59% | 95,99% | 98,19% | 83,41% |
| ONNX graph optimization 640 | 94,44% | 97,59% | 95,99% | 98,19% | 83,41% |
| PT export ONNX 640 | 94,44% | 97,59% | 95,99% | 98,19% | 83,41% |
| PT export ONNX 512 | 94,67% | 95,64% | 95,15% | 97,13% | 82,33% |
| PT export ONNX 416 | 93,66% | 93,23% | 93,45% | 95,81% | 79,85% |
| TFLite FP32 640 | 94,44% | 97,59% | 95,99% | 98,19% | 83,41% |
| TFLite weights FP16 640 | 94,44% | 97,59% | 95,99% | 98,19% | 83,41% |

Precision, recall và F1 dùng micro aggregation tại confidence 0,25 và IoU 0,50. AP dùng score sàn 0,001, NMS theo lớp tại IoU 0,45 và 101 mức recall. Mọi bản dùng cùng bộ chấm của 6.4.1. Các tệp verified-report.json bổ sung runtime thực và hash split, giữ report.json gốc. Trong report TFLite gốc, trường onnxruntime là phiên bản thư viện mà bộ chấm import. Tệp verified-report.json ghi rõ LiteRT Interpreter 2.1.2. ONNX được chạy bằng ORT 1.32.0.

Baseline, graph optimization, PT export 640 và hai bản TFLite chạy được đều có 1.903 TP, 112 FP, 47 FN. Bản 512 có 85 FN, bản 416 có 132 FN. Chênh lệch AP rất nhỏ giữa FP16 và FP32 ở các chữ số sau phần làm tròn phản ánh thay đổi thứ tự confidence.

| Lớp | Recall 640 | Recall 512 | Recall 416 |
|---|---:|---:|---:|
| Cấm đi ngược chiều | 94,20% | 94,20% | 85,51% |
| Tốc độ 40 | 92,31% | 89,74% | 79,49% |
| Tốc độ 50 | 84,00% | 76,00% | 80,00% |
| Tốc độ 60 | 97,18% | 94,37% | 91,55% |
| Tốc độ 80 | 100,00% | 92,31% | 87,18% |
| Đèn đỏ | 82,76% | 72,41% | 62,07% |
| Đèn xanh | 89,47% | 85,96% | 78,95% |
| STOP | 100,00% | 100,00% | 100,00% |

STOP chỉ có 12 box trong tập độc lập. Các lớp hiếm vẫn cần dữ liệu hành trình độc lập. Với ưu tiên độ chính xác của giai đoạn này, giữ đầu vào 640 cho ứng viên tiếp theo. Việc giảm kích thước đầu vào cần được cân nhắc cùng mức bỏ sót biển tốc độ và tín hiệu đèn.

Checkpoint PT được tải bổ sung vì chưa có cục bộ. ONNX và ZIP đã tải từ các giai đoạn trước được tái sử dụng. Export 640/512/416 chạy được với output tương ứng [1,86,8400], [1,86,5376], [1,86,3549]. Bộ chấm kiểm tra đủ 82 tên lớp theo metadata. Graph optimization dùng ORT_ENABLE_EXTENDED, sau đó được chấm lại toàn tập. [Trạng thái export](export-status.json) · [So sánh tensor trên ảnh STOP](parity.json)

Đường chuyển đổi trực tiếp của onnx2tf tạo được FP32. Bản FP16 trực tiếp lỗi CONV_2D khi nạp trên PC và lỗi kiểu phần tử ở API Kotlin. Backend TensorFlow sau một sửa lỗi tương thích trong converter tạo được model chứa FlexSplitV, nhưng standalone LiteRT thiếu operator này. Các artifact đó được giữ như lần thử thất bại. Bản FP16 được chấm và benchmark dùng hằng số FP16 cùng các op DEQUANTIZE, giữ activation và I/O FP32. CPU giải nén weights về FP32. Chưa có số đo GPU ARM64. [Công cụ tạo FP16](make_fp16_weights.py) · [Ghi chú bản sửa converter](converter-patch.md) · [Tài liệu FP16 của Google](https://developers.google.com/edge/litert/conversion/tensorflow/quantization/post_training_float16_quant)

INT8 full-integer đã được thử với 64 ảnh train phủ đủ 82 lớp. Bộ 128 ảnh ban đầu chỉ phủ 66 lớp nên đã dừng. Converter từ chối strict full-integer tại attention MatMul vì toán hạng wa/model.10/m/m.0/attn/Split_output_1 phụ thuộc đầu vào. Chưa tạo được model INT8 có thể chạy để chấm. [Calibration được dùng](calibration-v2.json) · [Kiểm tra calibration](calibration-validation.json) · [Log INT8](tflite-int8-v2.log)

Harness Android dùng applicationId riêng com.aidrive.signs642, ORT Android 1.32.0 và LiteRT 2.3.0. Các mô hình được đo riêng từng worker và khi chạy đồng thời với YOLO26n, cùng MP4, cùng kích thước frame cấp vào 640×360 và cùng cửa sổ khoảng 20 giây. Bản seek đối chứng dùng getScaledFrameAtTime. Bản tối ưu dùng MediaCodec tuần tự, PTS thực và slot frame mới nhất.

Khởi tạo codec và model được đưa trước mốc bắt đầu đo. Luồng decode bỏ chuyển màu cho frame đã trễ và seek về keyframe để bắt kịp khi cần. Tần suất công bố frame được giới hạn 5 lần/giây, biển báo bắt đầu tối đa một lần/giây. Ngưỡng loại kết quả giữ nguyên 1.500 ms. Input/output tensor và các mảng output của ORT được dùng lại. LiteRT dùng lại TensorBuffer, input, pixels và mảng channel. API readFloat của LiteRT vẫn tạo mảng Java cho mỗi lần đọc. Bitmap mới chỉ được tạo ở kích thước thu nhỏ khi công bố frame.

MP4 là H.264, 1.920×1.080, 30 FPS, BT.709 limited range. Chuyển YUV sang RGB dùng color standard/range của track. Video đã được chủ dự án cho phép kiểm thử nội bộ từ 6.4.1. Chưa có nhãn theo frame để đánh giá precision hay recall trên video. [Metadata màu](video-color.json) · [Hash video trên emulator](output/android/input-sha256.txt)

Các lượt chẩn đoán đầu chạy cùng các tiến trình chấm ảnh/calibration trên máy chủ. Chúng cho thấy seek và tranh chấp CPU, nhưng latency chịu ảnh hưởng tải nền. Lượt cuối có prefix isolated chạy sau khi các tiến trình đó kết thúc. Mỗi case gồm sign_only, vehicle_only và both. Cả hai model vẫn ở RAM khi đo riêng worker, nên PSS là bộ nhớ tiến trình có cả hai model. Giá trị peak_sampled_pss_kib của vehicle_only chỉ phản ánh điểm lấy mẫu khi các model đã nạp. Bảng RAM cuối dùng chế độ both.

Trong lượt cuối đã hoàn tất, seek đối chứng có 11/18 kết quả quá hạn. Với MediaCodec và ORT 640 hai luồng, có 0/20 quá hạn, decode p50/p95 là 28/86 ms, sign pipeline p50/p95 là 283/876 ms. Worker phương tiện hoàn thành 4,90 lượt/giây, nguồn cấp AI đạt 5,00 frame/giây. Cấu hình ORT bốn luồng có 2/17 kết quả quá hạn. Đây là số đo một cửa sổ ngắn trên emulator.

Video trong cửa sổ đo làm nguồn frame cho các worker. Thời gian vẽ View ngoài màn hình được ghi riêng trong offscreen_view_draw_ms, áp dụng cho ảnh fixture. Camera FPS trên app chính đã được quan sát qua bảng DBG với camera ảo của emulator. Mẫu một giây khi máy chủ còn tải nền ghi Camera FPS 1, AI FPS 1 và inference 1.289,5 ms. Mẫu này đo callback analyzer với YOLO26n của app chính. [Ảnh camera](output/android/camera-fps3.png)

GPU đã được thử trước CPU. Log emulator ghi OpenCL không khả dụng và OpenGL lỗi GL_INVALID_ENUM. CPU fallback đã chạy được. NNAPI phân vùng được graph nhưng vượt timeout của harness. XNNPACK đang được kiểm tra với cấu hình thread pool theo tài liệu ORT. [NNAPI](https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html) · [XNNPACK](https://onnxruntime.ai/docs/execution-providers/Xnnpack-ExecutionProvider.html)

Đã chạy lại 21 unit test của app chính và assembleDebug trong bản sao ASCII có source trùng workspace. Gradle thành công, 0 lỗi và 0 bỏ qua. Ba test Python của bộ chấm cũng thành công. APK benchmark được kiểm thử trên emulator-5554, x86_64/API 37. APK ARM64 được chuẩn bị để kiểm thử sau khi chủ dự án cho phép. [Kết quả unit test](output/unit-tests/) · [Tiến độ](PROGRESS.md)

Model card ghi Apache-2.0, còn ONNX gốc ghi AGPL-3.0. Chưa xác lập quyền phân phối weights chung với app. Điều kiện tích hợp còn chờ xác nhận quyền sử dụng/phân phối và đánh giá video có nhãn. GPU ARM64 cần phép đo thực trên thiết bị được cho phép. Các bộ dữ liệu, weights, môi trường Python và APK được giữ cục bộ. [Kho model](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo) · [Điều khoản Ultralytics](https://www.ultralytics.com/license)

Có thể dựng APK bằng wrapper trong experiments/pretrained/yolo11s-vietnam/android-experiment, với các tùy chọn -PfullSignExperiment -PoptimizeSigns -PbenchmarkAbi=x86_64 assembleDebug. Đổi benchmarkAbi thành arm64-v8a để chuẩn bị APK ARM64. run_android.ps1 luôn dùng emulator-5554 và bỏ qua các case đã có JSON hoàn tất. compare.py từ chối ghi đè thư mục kết quả. Xem các tệp verified-report.json, model hash và PROGRESS.md trước khi tiếp tục một lượt bị gián đoạn.
