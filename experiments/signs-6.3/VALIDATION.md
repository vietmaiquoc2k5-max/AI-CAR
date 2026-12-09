# Giai đoạn 6.3 — nhận diện biển báo Việt Nam

**Kết quả: chưa tích hợp vào app chính.** YOLO11s Vietnam là ứng viên duy nhất trong ba model có đủ sáu class yêu cầu và cho kết quả ảnh tốt trên tập held-out. Chưa có video giao thông Việt Nam kèm nhãn theo frame để kiểm tra luồng MP4/camera; quyền phân phối weights YOLO11s cũng chưa được xác nhận đầy đủ. Vì vậy model và harness được giữ trong `experiments/`.

Không huấn luyện model mới, không gọi API trả phí, không gán lớp tốc độ từ dự đoán tổng quát và không phát cảnh báo.

## So sánh ứng viên

Các phép đo độ chính xác chính dùng ngưỡng confidence `0.25`, IoU ghép nhãn `0.50`. Kết quả trên bảy ảnh có nhãn được dùng để so sánh nhanh cùng nhóm biển, không đại diện cho hiệu năng ngoài thực tế.

| Model | Class cần dùng | License / nguồn | Dung lượng model | Kết quả trên ảnh có nhãn | Latency | RAM emulator |
|---|---|---|---:|---|---|---|
| VTSR INT8 | 56 class. Có P-102 và P-127 chung; không có STOP hoặc class riêng cho 40/50/60/80. | AGPL-3.0 theo model card và metadata ONNX. | ONNX 3,367,466 B (3.37 MB). | Emulator, 7 ảnh: **0 TP / 0 FP / 7 FN** cho sáu class đích. P-102 có trong model nhưng bị bỏ sót ở ảnh P-102; P-127 không được tính thành class tốc độ chính xác. | Existing emulator run, full pipeline p50 mỗi ảnh nằm trong 523–842 ms; p95 mỗi ảnh 967–1,635 ms. | Chưa được ghi trong report VTSR. |
| VR-TSD | 40 class. Có P-102 và các class chính xác 40/50/60/80; **không có STOP**. | Repository/checkpoint không khai báo license model rõ ràng. Dataset có giấy phép riêng; giấy phép dataset không tự cấp quyền dùng weights. | ONNX 12,270,026 B (12.27 MB); PT 18,481,665 B (18.48 MB). | Cùng 7 ảnh có nhãn, PC CPU: **4 TP / 0 FP / 3 FN**, precision 1.00, recall 0.571. Không hỗ trợ STOP. | Một lượt đầu, chưa warm-up: median 362 ms/ảnh, min 295 ms, max 4,937 ms; loại trừ thời gian nạp model. Một thumbnail smoke run cũ mất 2,549 ms; không so trực tiếp với lượt bảy ảnh. | Chưa chạy trên emulator; không có số RAM. |
| YOLO11s Vietnam | 82 class. Có đủ P-102, STOP, tốc độ 40/50/60/80. | Model card khai báo Apache-2.0. Card nói model dùng `yolo11s.pt` pretrained; grant và license của weights nền/derivative cần được chủ model xác nhận trước khi phân phối. | ONNX 38,055,211 B (38.06 MB). | Tập test đầy đủ 1,015 ảnh: **243 TP / 21 FP / 14 FN**, precision 0.9205, recall 0.9455. Bảy ảnh đích trong benchmark đồng thời: **7 / 1 / 0**. STOP chỉ có 12 box trong tập test. | PC CPU, toàn bộ split: pipeline p50 119.05 ms, p95 207.11 ms. Emulator khi chạy cùng YOLO26n: sign pipeline p50 324.14 ms, p95 1,451.13 ms; 1.38 infer/s. | Khi chạy cùng YOLO26n: PSS baseline 36,742 KiB; cả hai model đã nạp 181,488 KiB; đỉnh lấy mẫu 393,653 KiB (~384 MiB). VTSR/VR-TSD chưa có số RAM trên emulator. |

Latency VTSR/VR-TSD/YOLO11s ở trên không phải một benchmark phần cứng đồng nhất: VTSR là report emulator có sẵn, VR-TSD là một lượt PC chưa warm-up, còn YOLO11s có cả lượt PC và emulator. Không dùng số latency từ một thumbnail PC để suy ra tốc độ Android.

### Kết quả YOLO11s theo class trên toàn bộ test split

| Class | TP | FP | FN | Precision | Recall |
|---|---:|---:|---:|---:|---:|
| Cấm đi ngược chiều / P-102 | 65 | 6 | 4 | 0.9155 | 0.9420 |
| Giới hạn tốc độ 40 | 36 | 2 | 3 | 0.9474 | 0.9231 |
| Giới hạn tốc độ 50 | 22 | 2 | 5 | 0.9167 | 0.8148 |
| Giới hạn tốc độ 60 | 69 | 9 | 2 | 0.8846 | 0.9718 |
| Giới hạn tốc độ 80 | 39 | 2 | 0 | 0.9512 | 1.0000 |
| STOP | 12 | 0 | 0 | 1.0000 | 1.0000 |

STOP có 12 box nên mẫu còn nhỏ. YOLO11s vẫn có FP trên P-102, tốc độ 40/50/60/80; số liệu này không đủ để bật cảnh báo lái xe.

## Kiểm thử và bằng chứng

- Tập ảnh: test split được gắn nhãn của `star092304/Traffic-sign-detection-VietNam`, license dataset CC BY 4.0; 1,015 ảnh, 257 box thuộc sáu class đích. Script chỉ đánh giá ảnh trong test split và ghép theo class + IoU.
- Video: không tìm thấy file video trong repository; dataset archive hiện có cũng có **0 file video**. Không có nhãn theo frame để đối chứng, vì vậy chưa kiểm thử độ chính xác theo thời gian trên MP4 hoặc video camera.
- Emulator: `emulator-5554`, `sdk_gphone64_x86_64`, ABI x86_64, API 37. APK app chính đã build, cài và chạy trên emulator; YOLO26n GPU và camera path đã được xác minh từ Logcat. Không dùng điện thoại thật.
- Kiểm thử đồng thời: harness riêng chạy YOLO26n LiteRT GPU và YOLO11s ONNX Runtime CPU trong cùng process, mỗi model một worker, trên bảy ảnh tĩnh đã gắn nhãn. Lượt cuối hoàn tất sau 152.0 s. YOLO26n: 1,110 frame, 7.30 FPS, pipeline p50 81.38 ms / p95 245.34 ms. YOLO11s: 210 lần đo, pipeline p50 324.14 ms / p95 1,451.13 ms, 1.38 infer/s. Harness đo detector trên ảnh tĩnh, không chạy CameraX hoặc ObjectTracker; không dùng các số này làm FPS của app camera.
- Unit test: `testDebugUnitTest --rerun-tasks` **PASS**, 16 test, 0 failure/error/skip.
- Build app chính: `assembleDebug` **PASS**. SHA-256 APK `E5E97C72EF96981658593B8765AB0A578B6B47AA24354DD879CE2372DC34C731`.
- APK harness thử nghiệm cũng build và chạy trên emulator. Logcat không có `FATAL EXCEPTION` hoặc ANR; ONNX Runtime có một JNI telemetry warning không chặn inference.
- Main app không thay đổi: YOLO26n, ObjectTracker, GPS và thiết kế UI giữ nguyên; LaneDetector không được bật.

Báo cáo máy tính: [`output/pc-validation-20261210/report.md`](output/pc-validation-20261210/report.md), [`report.json`](output/pc-validation-20261210/report.json), và [`vrtsd-seven-image-report.json`](output/pc-validation-20261210/vrtsd-seven-image-report.json). Kết quả Android và ảnh chụp nằm trong [`output/android-validation-20261210/`](output/android-validation-20261210/); VTSR emulator report cũ ở [`experiments/vtsr-android-5.4/output/emulator-x86_64-benchmark-report.json`](../vtsr-android-5.4/output/emulator-x86_64-benchmark-report.json).

Nguồn công khai: [VTSR model card](https://huggingface.co/liamxdev/vtsr), [VR-TSD repository](https://github.com/LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition), [YOLO11s Vietnam model card](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo), [Ultralytics licensing FAQ](https://docs.ultralytics.com/help/FAQ/), [dataset card](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam).

## Quyết định và blocker

YOLO11s thắng trên test ảnh vì bao phủ đủ class và đạt recall 0.9455 trên split đã gắn nhãn. Chưa tích hợp vì thiếu video Việt Nam có nhãn đối chứng theo frame và chưa xác nhận quyền phân phối weights từ model card/base checkpoint. Giữ YOLO11s cùng mã đo kiểm trong `experiments/`; không đưa weights vào app chính hoặc commit weights lên GitHub.

Để tiếp tục tích hợp cần có video Việt Nam được phép sử dụng, nhãn bounding box theo frame cho P-102, STOP, 40/50/60/80, và xác nhận bằng văn bản quyền phân phối weights của YOLO11s cùng model nền. Sau đó cần chạy lại test video/camera đồng thời trên emulator và đánh giá kết quả trước khi bật tính năng.
