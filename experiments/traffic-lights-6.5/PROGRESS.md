# Phase 6.5 – Pretrained Traffic Light Recognition

Checkpoint khôi phục: `c56053db0dce41174985bf59d005c7167d7f3b6b` (`main`, synced với `origin/main`)

## Trạng thái hoàn thành
- [x] **Phần A (Khôi phục & bảo toàn)**: Đọc `AGENTS.md`, `experiments/traffic-lights-6.4/REPORT.md`, `experiments/signs-6.4.2/REPORT.md`, `experiments/signs-6.4.3/REPORT.md`. Kiểm tra `git status`, `git diff`, `git log` (giữ nguyên submodule `experiments/vtsr-android-5.5/vendor/YOLOX` pre-existing dirty). Không sửa detector biển báo 82 lớp, `YOLO26n`, `ObjectTracker`, GPS, TTS; không bật `LaneDetector`; không thiết kế lại UI.
- [x] **Phần B (Tìm & đối chiếu pretrained model)**:
  - Nhóm ROI classifier: `AutowareFoundation/traffic_light_classifier` (`traffic_light_classifier_mobilenetv2_batch_1.onnx`, 8,93 MB, Apache-2.0, 11 lớp hỗ trợ `RED/YELLOW/GREEN/UNKNOWN` & mũi tên); `pgodlews/uk-traffic-lights-yolo11` (`cls-litstate5-v4-s-128.onnx`, 21,81 MB, AGPL-3.0); `Aniket200325/traffic_light_classification_mobilenetv3` (`tl_classifier.onnx`, 6,10 MB, MIT — chỉ 3 lớp, thiếu `UNKNOWN` & thiếu tài liệu mapping).
  - Nhóm detector trực tiếp / định vị box: `YOLO26n` COCO class 9 sẵn có trong app; `tinylens/traffic-sign-light-detector-small` (`model_quantized.onnx`, 7,11 MB, Apache-2.0); `AutowareFoundation/tensorrt_yolox` (`yolox_s_car_ped_tl_detector_960_960_batch_1.onnx`, 35,79 MB, Apache-2.0); `turingmotors/openlenda` (`openlenda_nano` 3,69 MB ONNX & `openlenda_tiny` 20,21 MB ONNX, Apache-2.0); `pgodlews/uk-traffic-lights-yolo11` (`lights3-v4-s-960x1280.onnx`, 38,27 MB, AGPL-3.0). Đối chứng bổ sung: `YOLO11s Vietnam` (`best.onnx` 2 lớp `Green Light=54`, `Red Light=55`).
- [x] **Phần C (Đánh giá độc lập)**:
  - Tìm thấy và xác thực `S2TLD-1080x1920.zip` (`c81b968f8c365415c5f76f2fbfa5503b0bccdcb7926e75abf472cbc52b07a5de`), kiểm tra 1.222/1.222 ảnh SHA-256 duy nhất (`dup_groups=0`), 2.435 crop XML hợp lệ (`RED=1234`, `YELLOW=75`, `GREEN=816`, `UNKNOWN=310`). Độc lập hoàn toàn với các model Nhật/Anh/Open Images.
  - Đánh giá trên tập test độc lập Việt Nam từ `split.json` `keep`: 67 ảnh, 86 box có nhãn (`RED=29`, `GREEN=57`; `80,2%` box `<20px`; 36 dọc / 26 vuông / 24 ngang). Quét `videotest/.mp4` (121 giây): 0 hit đèn giao thông.
  - ROI Classifier `Autoware MobileNetV2 (pad114 + xoay đèn dọc 90°)` đạt **93,02%** accuracy (Macro-F1 **0,8922**) trên S2TLD (vượt xa HSV **42,73%**) và **88,37%** trên tập test VN (precision Đỏ/Xanh 100%, 0 nhầm Đỏ<->Xanh), latency **2,98 ms p50 / 9,94 ms p95** trên PC CPU.
  - Tuy nhiên, đánh giá End-to-End cho thấy **tất cả các detector toàn khung hình pretrained đều chưa đạt ngưỡng định vị trên dữ liệu VN/S2TLD**: `YOLO26n` đạt `boxR=12,79%` / `boxP=15,28%` (`e2eF1=0,1392`) trên VN và `boxR=21,13%` trên S2TLD-100; `tinylens` `11,63%` VN; `Autoware YOLOX-s 960` `11,6%` VN; `OpenLenda-nano/tiny` `3,5%` VN; `UK lights3` `24,4%` VN (`AGPL-3.0`).
- [x] **Phần D & E (Quyết định tích hợp)**: Theo quy tắc *không tích hợp cưỡng ép khi model chưa đạt yêu cầu*, **giữ toàn bộ mã đánh giá ở `experiments/traffic-lights-6.5/`**, giữ nguyên `MainActivity.kt`, ghi rõ các blocker định vị box nhỏ Việt Nam (`80,2% < 20px`) và thiếu video MP4/ban đêm có nhãn.
- [x] **Phần F (Unit Test, Build & Emulator Smoke)**:
  - Chạy lại toàn bộ **28/28 unit test PASS, 0 failed, 0 skipped** (đã truyền `-PtrafficLightEvalZip=C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip`, gồm `TrafficLightDatasetEvaluationTest`).
  - Build `assembleDebug`: APK `193.306.359` bytes, SHA-256 `e2c0a52943b36bac324019fbadae7252a6295c5e82c78f422d467b445839dabe`, không có quyền `INTERNET` trong `apk-badging.txt`.
  - Smoke test `emulator-5554` (`x86_64`/API `37`): app khởi chạy bình thường, `fatal_or_anr=0`, `TOTAL PSS=126.991 KiB`, giữ nguyên UI không bật `LaneDetector`.
- [x] **Phần G (Lưu báo cáo & Git)**: Lưu log/báo cáo tại `experiments/traffic-lights-6.5/REPORT.md` và `output/`, bỏ qua weights/APK/PNG khỏi Git qua `.gitignore`, chuẩn bị commit và push lên `origin/main`.
