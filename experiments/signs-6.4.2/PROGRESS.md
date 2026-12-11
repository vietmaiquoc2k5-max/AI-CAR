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
Hoàn tất đánh giá độc lập signs-512.
Hoàn tất đánh giá độc lập signs-416.
- ONNX 416 đã chấm đủ 1004 ảnh, mAP50-95 79,85%, FN 132. Recall đèn đỏ giảm từ 82,76% (640) xuống 72,41% (512) và 62,07% (416). STOP giữ 12/12 box. TFLite FP32 emulator đạt 15 TP/3 FP/0 FN, backend CPU. FP16 direct lỗi CONV_2D trên PC và Unsupported element type trên Kotlin, chưa coi là model chạy được. NNAPI đã phân vùng được graph nhưng vượt timeout benchmark. Đang thử tf_converter sau sửa lỗi producer Constant trong công cụ cục bộ.
- INT8 full-integer bị converter từ chối ở attention MatMul động (wa/model.10/m/m.0/attn/Split_output_1 không phải weights hằng). Đã giữ log và bộ calibration 64 ảnh/82 lớp. Đường tf_converter tạo FP16 nhưng có FlexSplitV, LiteRT standalone không nạp được. Đã tạo phương án FP16 chỉ nén hằng số weights, chèn DEQUANTIZE và giữ activation/I/O FP32. Bản này chạy được tensor trên PC, đang chấm đầy đủ và kiểm tra emulator.
Hoàn tất chấm TFLite float32.
- Emulator completed isolated-seek-control640-t2.
- Emulator completed isolated-baseline640-t2.
- Emulator completed isolated-baseline640-t4.
- Emulator completed isolated-optimized640-t2.
- Emulator completed isolated-pt640-t2.
- Emulator completed isolated-pt512-t2.
- Emulator completed isolated-pt416-t2.
- Emulator completed isolated-litert-fp32.
- Emulator completed isolated-litert-fp16.
- Đã hoàn tất 9 case isolated, mỗi case gồm sign_only/vehicle_only/both. Lượt cuối không có chấm ảnh/calibration nền. Seek đối chứng 11/18 stale, ORT640 t2 0/20 stale, t4 2/17. LiteRT FP32 và FP16 đều 0/20 stale, phương tiện xấp xỉ 5 lượt/s. Đang thử XNNPACK có trong API AAR, kiểm tra provider thực lúc chạy, rồi cập nhật APK ARM64 cuối.
- TEMP tiếp tục thiếu input yolo26n_w8a32.tflite sau khi khôi phục source. Đã hủy lượt XNNPACK dùng APK cũ, giữ APK với tên benchmark-pre-xnnpack-x86.apk. Chuyển build sang C:\AndroidTestHome\signs642-build-20261211, copy source/config và model từ workspace, không tải lại. Chín lượt isolated trước có report hợp lệ và không chạy lại.
- Emulator completed isolated-xnnpack640-t2.
- XNNPACK đã thực thi đủ ba chế độ trên emulator. Provider thực gồm CPU/NNAPI/XNNPACK/WEBGPU. Khi chạy đồng thời, sign p50/p95 242/344 ms, 20 calls, 0 stale; phương tiện xấp xỉ 5 lượt/s, PSS đỉnh lấy mẫu 420803 KiB. WebGPU có API trong AAR và đang được probe, có CPU fallback sau kiểm tra warm-up.
- Emulator completed isolated-webgpu640-t2.
- Đã hoàn tất 11 case isolated trên emulator. WebGPU có trong runtime nhưng khởi tạo báo No supported adapters, CPU fallback tiếp tục chạy đủ 20 lượt và 0 stale. XNNPACK chạy được với CPU fallback cho node không hỗ trợ. Đã đối chiếu timestamp, gate 1500 ms và chấm 7 ảnh của từng case. Đang build APK ARM64 cuối, hoàn thiện report và commit/push.
- Emulator completed offline-baseline640-t2.
- Emulator completed offline-litert-fp16.
- Khôi phục sau checkpoint ab87c742: các kết quả export/evaluation và 11 benchmark đã được commit ở checkpoint này. Emulator đã tắt; khởi động lại AVD Medium_Phone cổng 5554 để kiểm thử APK release có phép đo View đúng kích thước. Không có tiến trình export/benchmark/build đang chạy; giữ nguyên submodule YOLOX bẩn từ trước.
- Emulator completed release-baseline640-t2.
- Đã đối chiếu tensor TFLite với ONNX trên STOP: FP32 sai số tọa độ thô tối đa 0,00684 pixel, confidence 0,00000185; weights FP16 tương ứng 3,04163 pixel và 0,03238 trên toàn tensor. Box STOP sau confidence/NMS sai số chuẩn hóa tối đa 0,00008725; cả hai giữ class 64. Kết quả này là một fixture, đánh giá độ chính xác vẫn dựa trên đủ 1004 ảnh. Đã lưu tflite-parity.json và công cụ tái lập. Lần chạy đầu đặt nhầm dependency Python 3.14 vào venv 3.12; bỏ PYTHONPATH và chạy lại thành công, giữ cả log lỗi.
- Hoàn tất kiểm chứng APK release x86_64 trên emulator-5554: native ORT nạp được, fixture 15 TP/3 FP/0 FN; 3 mode hoàn tất, không FATAL/ANR. Sau khởi động lại emulator, sign_only 0/20 stale, both 2/19 stale, pipeline p50/p95 428/1582 ms, YOLO26n 3,60 lượt/s. Giữ số liệu này cùng isolated 0/20, không coi một lượt ngắn là bảo đảm độ ổn định. View offscreen 1080x2400 vẽ 22,82 ms.
- Xác nhận build release hai ABI thành công, không INTERNET, mọi thư viện ELF đúng x86_64/ARM64. ARM64 chỉ build/kiểm tra archive, chưa cài lên thiết bị. 21 unit test Android và 3 test Python đều pass. verify_final.py kiểm tra 14 case/42 mode, gate 1500 ms và PTS tăng; final-validation.json cùng release-apks.json lưu bằng chứng. App chính không đổi; submodule YOLOX giữ nguyên. Runner tạo thư mục dữ liệu khi cần và trả lỗi nếu benchmark thất bại.
- Các bước thử nghiệm/chuyển đổi có thể thực hiện đã hoàn tất. INT8 bị chặn bởi dynamic MatMul, GPU emulator không khởi tạo được, NNAPI timeout. Tích hợp tiếp tục bị chặn bởi quyền phân phối weights và thiếu ground truth video; mục tiêu sign 3–5 FPS chưa được xác minh. Đang chốt báo cáo và push checkpoint, không chạy lại các đánh giá đã hoàn thành.
- Checkpoint parity: 5d56b4063cbbd8d051e1b7854e54e6ac2ba34453. Đã bổ sung model-selection.csv ghép accuracy 82 class với latency inference/pipeline, FPS, RAM, kích thước và stale cho 11 cấu hình. REPORT.md ghi đầy đủ lỗi chuyển đổi, giới hạn GPU/emulator, biến thiên lượt release và bước tiếp theo. Kiểm tra cuối giữ nguyên code app chính và các thay đổi YOLOX cũ; chỉ lưu source, metadata, log, bảng và ảnh kiểm thử, không stage model/dataset/venv/APK. Build tái lập hiện dùng C:\AndroidTestHome\signs642-build-20261211 để tránh mất input trong TEMP.
