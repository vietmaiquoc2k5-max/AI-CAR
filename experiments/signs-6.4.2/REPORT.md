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

GPU đã được thử trước CPU. Log emulator ghi OpenCL không khả dụng và OpenGL lỗi GL_INVALID_ENUM. CPU fallback đã chạy được. NNAPI phân vùng được graph nhưng vượt timeout của harness. XNNPACK chạy đủ ba chế độ, dùng hai luồng XNNPACK, một luồng ORT và tắt spinning; node không hỗ trợ có CPU fallback. WebGPU có trong registry runtime nhưng khởi tạo báo `No supported adapters`, sau đó chạy bằng CPU. Không có bằng chứng GPU chạy thành công trên emulator. [NNAPI](https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html) · [XNNPACK](https://onnxruntime.ai/docs/execution-providers/Xnnpack-ExecutionProvider.html)

Đã chạy lại 21 unit test của app chính và assembleDebug trong bản sao ASCII có source trùng workspace. Gradle thành công, 0 lỗi và 0 bỏ qua. Ba test Python của bộ chấm cũng thành công. APK benchmark được kiểm thử trên emulator-5554, x86_64/API 37. APK ARM64 được chuẩn bị để kiểm thử sau khi chủ dự án cho phép. [Kết quả unit test](output/unit-tests/) · [Tiến độ](PROGRESS.md)

Model card ghi Apache-2.0, còn ONNX gốc ghi AGPL-3.0. Chưa xác lập quyền phân phối weights chung với app. Điều kiện tích hợp còn chờ xác nhận quyền sử dụng/phân phối và đánh giá video có nhãn. GPU ARM64 cần phép đo thực trên thiết bị được cho phép. Các bộ dữ liệu, weights, môi trường Python và APK được giữ cục bộ. [Kho model](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo) · [Điều khoản Ultralytics](https://www.ultralytics.com/license)

Có thể dựng APK bằng wrapper trong experiments/pretrained/yolo11s-vietnam/android-experiment, với các tùy chọn -PfullSignExperiment -PoptimizeSigns -PbenchmarkAbi=x86_64 assembleDebug. Đổi benchmarkAbi thành arm64-v8a để chuẩn bị APK ARM64. run_android.ps1 luôn dùng emulator-5554 và bỏ qua các case đã có JSON hoàn tất. compare.py từ chối ghi đè thư mục kết quả. Xem các tệp verified-report.json, model hash và PROGRESS.md trước khi tiếp tục một lượt bị gián đoạn.

Đã hoàn tất 11 case isolated, tổng cộng 33 cửa sổ đo. Bảng dưới là chế độ chạy cùng YOLO26n; latency là toàn pipeline biển báo, FPS là số lượt worker hoàn thành mỗi giây. Sign worker được giới hạn bắt đầu một lượt/giây nên các số FPS này không chứng minh mục tiêu biển báo 3–5 FPS. Cột RAM là PSS đỉnh lấy mẫu của cả tiến trình. Mỗi case có bảy ảnh fixture có nhãn trước khi đo video; các bản 640 đạt 15 TP/3 FP/0 FN, bản 512 đạt 14/2/1, bản 416 đạt 14/4/1. [Toàn bộ chế độ và thời gian từng khâu](android-comparison.csv) · [Bảng chọn model gồm accuracy, latency, RAM, kích thước và stale](model-selection.csv)

| Cấu hình | Sign p50/p95 ms | Sign FPS | YOLO26n FPS | Quá hạn | PSS KiB |
|---|---:|---:|---:|---:|---:|
| Seek đối chứng 640 t2 | 421/945 | 0,87 | 1,21 | 11/18 | 424892 |
| ONNX gốc 640 t2 | 283/876 | 1,00 | 4,90 | 0/20 | 396079 |
| ONNX gốc 640 t4 | 545/1945 | 0,81 | 3,52 | 2/17 | 393105 |
| Graph optimized 640 t2 | 1184/2247 | 0,75 | 2,80 | 6/15 | 403552 |
| PT export 640 t2 | 501/1842 | 0,90 | 4,00 | 5/18 | 402416 |
| PT export 512 t2 | 152/233 | 1,00 | 5,00 | 0/20 | 323172 |
| PT export 416 t2 | 95/145 | 1,00 | 5,00 | 0/20 | 290364 |
| LiteRT FP32 640 CPU | 296/352 | 1,00 | 5,00 | 0/20 | 335961 |
| LiteRT weights FP16 640 CPU | 350/502 | 1,00 | 5,00 | 0/20 | 344656 |
| ONNX gốc 640 XNNPACK | 242/344 | 1,00 | 5,00 | 0/20 | 420803 |
| WebGPU probe → CPU 640 | 348/431 | 1,00 | 5,00 | 0/20 | 416098 |

ONNX 416 nhanh nhất trong phép đo pipeline này nhưng mAP50–95 giảm 3,56 điểm phần trăm so với 640, recall đèn đỏ còn 62,07%. Trong nhóm giữ độ chính xác 640, XNNPACK có pipeline p50 thấp nhất và giữ YOLO26n gần 5 lượt/s; LiteRT FP32 có PSS thấp hơn, p95 tương đương. Cả hai là ứng viên cho benchmark ARM64 sau khi được phép. FP16 phù hợp khi ưu tiên kích thước lưu trữ, chưa cho thấy lợi thế latency CPU. Không chọn graph optimization hay tăng ORT lên bốn luồng dựa trên các kết quả hiện có. Chưa chọn detector để phát hành hoặc tích hợp vào app chính.

Phân tách khi chạy đồng thời, p50/p95 tính bằng ms:

| Cấu hình | Decode/chuyển màu | Preprocessing | Inference | Postprocessing |
|---|---:|---:|---:|---:|
| Seek đối chứng | 688/1961 | xem CSV | xem CSV | xem CSV |
| ONNX gốc 640 t2 | 28/86 | 50/169 | 238/755 | 1,7/8,1 |
| ONNX 640 XNNPACK | 24/35 | 48/58 | 194/295 | 1,5/2,9 |
| LiteRT weights FP16 | xem CSV | 7,6/10,1 | 338/491 | 3,2/4,9 |

Các percentile của từng khâu không cộng trực tiếp thành percentile pipeline. Tỷ lệ quá hạn 94,4% của giai đoạn trước chịu tác động của seek/decode và tranh chấp CPU, cộng với thời gian model; không thể quy toàn bộ cho inference. Đối chứng seek cùng điều kiện giai đoạn này là 61,1%, không dùng nó thay thế số lịch sử. Tăng thread làm giảm hiệu năng đồng thời trong lượt đo ngắn hiện tại. Các lượt isolated là một lần đo/case, chưa đủ kết luận độ ổn định nhiệt hay thống kê dài hạn.

Phép đo `offscreen_view_draw_ms` trong 11 lượt isolated dùng canvas 640×640 nên cắt View lớn hơn; chỉ giữ như dữ liệu chẩn đoán cũ. APK release sửa canvas bằng đúng kích thước View và được kiểm thử lại riêng. Đây vẫn là vẽ ảnh fixture ngoài màn hình, không đo render video hay CameraX của detector biển báo. CameraX/MP4 app chính chưa tích hợp do điều kiện phát hành còn mở.

Phụ thuộc AAR tự thêm quyền INTERNET vào manifest hợp nhất. Manifest experiment đã loại quyền này bằng `tools:node="remove"`; `aapt2 dump badging` xác nhận cả hai APK release không có INTERNET. Hai lượt `offline-baseline640-t2` và `offline-litert-fp16` đã hoàn tất ba chế độ sau thay đổi manifest. APK release cuối bổ sung sửa phép đo View; hash, ABI và kiểm thử được lưu riêng, không ghi đè artifact cũ. [APK x86_64](output/android/benchmark-release-x86_64.apk) · [APK ARM64 chưa chạy thiết bị](output/android/benchmark-release-arm64-v8a.apk)

Kích thước, SHA-256 và trạng thái cả các artifact chuyển đổi thất bại nằm trong [model-artifacts.csv](model-artifacts.csv). ONNX gốc 38,06 MB, TFLite FP32 38,04 MB, weights FP16 19,09 MB (MB thập phân). Quyền dữ liệu theo kho nguồn cần giữ attribution CC BY 4.0 khi sử dụng/phân phối dữ liệu; điều này không giải quyết mâu thuẫn license weights. Không commit dataset hoặc weights. [Kho dữ liệu nguồn](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam)

Bước tiếp theo: xác minh quyền weights với nguồn phát hành, bổ sung ground truth video độc lập, rồi xin phép benchmark APK ARM64 trên thiết bị cụ thể. Cần kiểm chứng sign scheduler 3–5 FPS và nhiệt/RAM dài hạn trước khi cân nhắc tích hợp thử nghiệm mặc định OFF. LaneDetector, cảnh báo lái xe, GPS, tracking và giao diện app chính không có thay đổi trong giai đoạn này.

Kiểm tra parity bổ sung trên ảnh STOP dùng cùng letterbox, RGB, confidence và NMS. FP32 có sai số tuyệt đối tối đa tọa độ tensor 0,00684 pixel và score 0,00000185; weights FP16 có 3,04163 pixel và 0,03238. Đây là cực đại trên mọi candidate, gồm cả candidate bị loại. Sau NMS, box STOP của FP16 lệch chuẩn hóa tối đa 0,00008725, confidence lệch 0,00004542, giữ class 64. Cả hai input NHWC float32 [1,640,640,3], output [1,86,8400]. Kết quả một ảnh này bổ sung kiểm tra cấu trúc; các bảng accuracy phía trên vẫn dùng đủ 1.004 ảnh. [Tensor và box parity](tflite-parity.json) · [Công cụ](check_tflite_parity.py)

Lượt xác nhận release sau khi khởi động lại emulator: bảy ảnh fixture 15 TP/3 FP/0 FN, sign_only 20 lượt/0 stale; both 19 lượt/2 stale, pipeline p50/p95 428/1582 ms, phương tiện 3,60 lượt/s, nguồn frame 4,35 FPS, PSS đỉnh 374684 KiB. Lượt này là regression độc lập, không thay thế bảng isolated; biến thiên cho thấy chưa đủ bằng chứng ổn định. View offscreen đúng 1080×2400 có thời gian vẽ 22,82 ms cho fixture. ORT native nạp thành công; log không có FATAL EXCEPTION, Fatal signal hay ANR. [Report release](output/android/release-baseline640-t2.json) · [Log](output/android/release-baseline640-t2-log.txt) · [Ảnh emulator](output/android/release-baseline640-t2.png)

Kiểm toán cuối xác nhận 14 case Android đã hoàn tất (11 isolated, 2 offline, 1 release), 42 mode; PTS tăng và mọi sample chỉ giữ detections khi tuổi ≤1500 ms. Không có FATAL/ANR trong log của các case hoàn tất. 21 test Android không lỗi/bỏ qua, ba test Python chạy lại thành công. Hai APK release đã đối chiếu SHA-256, quyền manifest và ELF của từng thư viện native. [Kiểm toán](final-validation.json) · [Metadata APK cuối](output/android/release-apks.json) · [Script kiểm toán](verify_final.py)

Checkpoint khôi phục thực tế là `ab87c742d6d18cf424feb7c0d97c2e3144a1219e`, chứa các kết quả sau `7d7f1b48`. Checkpoint parity là `5d56b4063cbbd8d051e1b7854e54e6ac2ba34453`. Commit hoàn thiện regression và báo cáo được tạo tiếp trên main; SHA đã push cuối được ghi trong kết quả bàn giao và tra bằng `git log -1`.
