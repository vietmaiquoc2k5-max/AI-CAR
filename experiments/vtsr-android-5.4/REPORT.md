# AI Drive Assist — Giai đoạn 5.4

## Kết luận

- **PASS:** model VTSR đã được chạy thật bằng ONNX Runtime Android 1.32.0 trên Samsung Galaxy S24 FE (SM-S721B, serial R5CY81PADTF).
- **PASS:** 7 ảnh có nguồn CC BY 4.0; mỗi ảnh được chạy 5 lượt warm-up và 30 lượt đo.
- **PASS:** APK thử nghiệm riêng được build, cài và chạy; báo cáo inference cùng Logcat đã được lưu. Ứng dụng chính và kết quả 5.3 được giữ nguyên.
- **PASS:** `:app:testDebugUnitTest` và `:app:assembleDebug` đều thành công; APK mới đã được kiểm tra tồn tại.
- **PASS trên emulator x86_64/API 37 (bổ sung):** APK thử nghiệm VTSR 5.4 cài và khởi chạy trên `emulator-5554`; ONNX Runtime nạp model và hoàn tất inference đủ 7 ảnh × 30 lượt đo sau 5 warm-up mỗi ảnh. Báo cáo, Logcat và ảnh chụp emulator được lưu dưới `output/emulator-x86_64-*`.
- **PASS ổn định tiến trình trong lần chạy emulator:** không thấy `FATAL EXCEPTION` hoặc `ANR in` trong Logcat đã lưu. Kết quả detection giữ nguyên số liệu model thực; benchmark tổng hợp TP=8, FP=3, FN=7.
- **Không đạt yêu cầu class:** checkpoint không có class tốc độ 40/50/60/80 riêng hoặc STOP. P-127 chỉ là class tốc độ tối đa chung.
- Đây là smoke test trên 7 ảnh, không phải đánh giá accuracy đại diện. Không phát cảnh báo hay chỉ dẫn giao thông.

### Xác minh bổ sung trên Android Emulator

Lần chạy bổ sung ngày 2026-11-24 dùng APK `vtsr-android-5.4-debug.apk` trên `sdk_gphone64_x86_64`, ABI `x86_64`, Android API 37. `libonnxruntime.so` và JNI native load thành công qua ứng dụng; log ghi `Model loaded bytes=3367466 inputs=[images] outputs=[output0]`. Benchmark thực hoàn tất cả bảy trường hợp và ghi báo cáo trong app. Tổng định vị object trên bộ smoke là TP=8, FP=3, FN=7; các giới hạn class đích nêu ở trên vẫn áp dụng. Đây là emulator, nên latency không dùng để thay thế benchmark thiết bị thật.

- JSON inference: `output/emulator-x86_64-benchmark-report.json`
- Logcat: `output/emulator-x86_64-logcat.txt` (không có `FATAL EXCEPTION` hoặc `ANR in`)
- Ảnh màn hình sau khi benchmark hoàn tất: `output/emulator-x86_64-result.png`

Ứng dụng chính không được cài hoặc sửa trong lần xác minh này. `LaneDetector` không được bật; không phát sinh cảnh báo hay kết quả giả.

## Model contract đã kiểm tra trước khi chạy

- Checkpoint: `liamxdev/vtsr` / `vtsr_int8.onnx`, 3,367,466 byte; SHA-256 `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`.
- Input `images`: float32 `[1,3,640,640]`, NCHW; RGB resize về 640×640, chuẩn hóa `/255`.
- Output `output0`: float32 `[1,60,8400]`; 4 tọa độ YOLO xywh và 56 điểm lớp.
- Decode: confidence 0.25, NMS theo lớp IoU 0.45.
- Mapping thực tế: P-102 ở model class 1; P-127 ở class 17. Mapping không có tốc độ 40/50/60/80 riêng và không có STOP/R-122.
- Trạng thái kiểm thử cho mục tiêu: P-102 `SUPPORTED`; tốc độ 40/50/60/80 và STOP `UNSUPPORTED`; không suy tốc độ từ P-127.

## Bộ ảnh và quyền sử dụng

Ảnh được lấy từ test split của [`star092304/Traffic-sign-detection-VietNam`](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam), dataset card khai báo [**CC BY 4.0**](https://creativecommons.org/licenses/by/4.0/). Chú thích gốc, ID lớp, SHA-256 ảnh và nguồn được giữ trong `dataset_manifest.json`. Các ảnh overlay là bản chuyển thể có vẽ box/confidence; ghi nhận nguồn dataset theo CC BY 4.0.

| Trường hợp | Ảnh | Nhãn ground truth liên quan |
|---|---|---|
| Tốc độ 40 | `speed_40_0468.jpg` | Speed limit 40, Pedestrian Crossing |
| Tốc độ 50 | `speed_50_2914.jpg` | 2× Speed limit 50, Bus Stop, Sharp Right Turn |
| Tốc độ 60 | `speed_60_6418.jpg` | Speed limit 60 và 4 biển khác |
| Tốc độ 80 | `speed_80_3715.jpg` | Speed limit 80 |
| P-102 | `P-102_1010.jpg` | No Entry, Turn Right Only |
| STOP | `STOP_3478.jpg` | Stop |
| Không có biển | `NO_SIGN_1705.jpg` | Không có object |

## Kết quả từng ảnh

Các box, class ID, class code, confidence và tọa độ pixel của lần đo cuối được lưu đầy đủ trong `output/device-benchmark-report.json`. Ảnh overlay tương ứng trong `output/annotated/` được vẽ từ chính JSON này; box đỏ là output model, confidence ghi cạnh box. Ảnh không detection được đánh dấu `NO DETECTIONS`.

| Ảnh | Detection Android (class, confidence) | Object localization TP/FP/FN (IoU ≥ 0.50) | Đánh giá class mục tiêu |
|---|---|---:|---|
| Tốc độ 40 | P-127 0.529 | 1/0/1 | `UNSUPPORTED`: box generic trùng vị trí biển 40; không tính là nhận diện đúng tốc độ 40 |
| P-102 | Không có | 0/0/2 | P-102 được hỗ trợ nhưng bỏ sót biển No Entry (FN); biển rẽ phải cũng bị bỏ sót |
| Tốc độ 50 | P-127 0.395; P-102 0.374; P-127 0.311; W-201b 0.305 | 2/2/2 | `UNSUPPORTED`: 1 box P-127 khớp một trong hai biển 50, nhưng tốc độ cụ thể chưa được nhận diện; P-102 là FP |
| STOP | Không có | 0/0/1 | `UNSUPPORTED`; bỏ sót STOP (FN) |
| Tốc độ 80 | Không có | 0/0/1 | `UNSUPPORTED`; bỏ sót tốc độ 80 (FN) |
| Tốc độ 60 | W-207b 0.966; P-127 0.928; P-130 0.893; S-509a 0.784; P-117 0.779; W-245a 0.252 | 5/1/0 | `UNSUPPORTED`: box P-127 khớp vị trí biển 60 nhưng không suy ra class tốc độ 60 |
| Không có biển | Không có | 0/0/0 | Không có FP trên mẫu âm duy nhất |

Tổng object localization trên mọi class và mọi ground-truth object: **TP=8, FP=3, FN=7**. Đây là chỉ số định vị object không phân biệt class, không phải class accuracy. Với đúng sáu nhóm mục tiêu, model không có class riêng cho 5 nhóm ngoài P-102: speed 40/50/60/80 và STOP đều `UNSUPPORTED`; tổng 5 biển tốc độ cụ thể và 1 STOP bị bỏ sót theo class đích. P-102 có class nhưng bị bỏ sót trên ảnh P-102 và bị dự đoán nhầm trên ảnh speed 50: **P-102 TP=0, FP=1, FN=1**. Confidence chỉ là độ tin cậy dự đoán, không được dùng làm accuracy.

## Latency trên Galaxy S24 FE

Mỗi ảnh: 5 warm-up bị loại + 30 lượt đo. `session.run` chỉ tính thời gian ONNX; `pipeline` tính resize/chuẩn hóa/tạo tensor + ONNX + decode/NMS và **không** gồm lần đọc/giải mã file ảnh ban đầu. Đơn vị ms; percentile tính riêng trên 30 lượt của ảnh đó.

| Ảnh | ONNX median / p90 / p95 | Pipeline median / p90 / p95 |
|---|---:|---:|
| Tốc độ 40 | 73.01 / 74.62 / 74.76 | 87.43 / 95.57 / 97.31 |
| P-102 | 73.30 / 75.03 / 75.76 | 87.10 / 96.21 / 96.31 |
| Tốc độ 50 | 74.66 / 75.29 / 75.40 | 88.36 / 94.45 / 94.57 |
| STOP | 75.39 / 76.59 / 76.64 | 95.14 / 97.82 / 99.77 |
| Tốc độ 80 | 75.26 / 76.64 / 77.15 | 88.99 / 97.21 / 98.26 |
| Tốc độ 60 | 75.09 / 75.86 / 76.37 | 89.11 / 96.26 / 98.41 |
| Không có biển | 75.14 / 76.45 / 76.60 | 89.14 / 98.64 / 98.97 |

Đọc/giải mã ảnh một lần mất khoảng 3.7–5.1 ms và được báo riêng trong JSON. Logcat có ba lượt benchmark hoàn tất; session median tăng từ khoảng 46–64 ms ở lượt đầu lên 73–75 ms ở lượt cuối. Nguyên nhân (nhiệt độ, xung CPU hay tải nền) không được đo; bảng trên dùng lượt hoàn tất cuối và không gộp các lượt. Không thấy `FATAL EXCEPTION` trong log đã lưu.

## APK và ONNX Runtime native

- APK: `experiments/onnx-android-test-5.4/output/vtsr-android-5.4-debug.apk`, **156,228,206 byte** (156.23 MB thập phân / 148.9 MiB); SHA-256 `79CC36FDDB14D81524A50F8ED2719ADF7A9F5D769E0FB8297A16630728E63BDF`.
- ONNX Runtime native libraries tổng cộng **150,722,628 byte** trong APK; chiếm khoảng 96.5%. APK thử nghiệm chứa đồng thời đủ 4 ABI và các `.so` đang để uncompressed.
- Đối chiếu APK 5.3 giữ nguyên: `experiments/onnx-android-test/output/vtsr-android-test-debug.apk` là **168,254,446 byte**. Hai APK chứa cùng tổng 150,722,628 byte native libs. ZIP 5.3 có khoảng **12.77 MB** padding/gap ngoài payload của các entry (entry payload nén cộng lại 155,481,025 byte); ZIP 5.4 chỉ chênh khoảng 0.10 MB so với tổng payload entry. Như vậy dung lượng lớn chủ yếu đến từ đủ bốn bộ thư viện ORT, còn phần chênh 5.3→5.4 chủ yếu là padding trong APK 5.3; đây không phải model VTSR phình to.
- Kiểm tra `zipalign -c -v 4` thành công cho cả APK 5.3 và 5.4.

| ABI | `libonnxruntime.so` | `libonnxruntime4j_jni.so` | Tổng |
|---|---:|---:|---:|
| arm64-v8a | 36,307,776 | 91,808 | 36,399,584 |
| armeabi-v7a | 25,791,800 | 60,780 | 25,852,580 |
| x86 | 43,328,148 | 83,892 | 43,412,040 |
| x86_64 | 44,970,176 | 88,248 | 45,058,424 |

Phần lớn dung lượng do bốn bản ONNX Runtime native cùng nằm trong một APK universal; model ONNX chiếm 3,367,466 byte chưa nén. Hướng giảm tải phù hợp là phát hành Android App Bundle hoặc ABI splits để mỗi thiết bị tải đúng ABI, đồng thời giữ universal APK hoặc phát hành các split đủ ABI để không loại hỗ trợ tùy tiện. ARM64-only APK thử nghiệm có thể nhỏ hơn khoảng 114 MB, nhưng đây không phải đề xuất bỏ các ABI khỏi phân phối.

## Checkpoint ứng viên cho bước sau

Checkpoint VR-TSD trong kết quả 5.2 đã được tải và chạy trên PC: `.pt` 18,481,665 byte, SHA-256 `a78013917ecb8bfcd3df42ba480a8df28a9ba939eb5c70cc2e2af9a88cf88247`; ONNX export 12,270,026 byte, SHA-256 `f5366288bea79236161afaa26f12a6a99d0073d4c4b36573ac779a2a829da702`. Metadata thật có 40 class, gồm P-102 và tốc độ 40/50/60/80 riêng nhưng không có STOP. Repo/checkpoint không công bố license rõ, nên không đủ điều kiện đóng gói.

[`neitpm/traffic-sign-yolo11-benchmark`](https://huggingface.co/neitpm/traffic-sign-yolo11-benchmark) có checkpoint YOLO11n baseline [`yolo11n_baseline_best.pt`](https://huggingface.co/neitpm/traffic-sign-yolo11-benchmark/resolve/main/models/yolo11n_baseline_best.pt) được model card liệt kê (khoảng 5.5 MB), và card khai báo **MIT** cho model/config. Cấu hình lớp [`vrtsd.yaml`](https://huggingface.co/neitpm/traffic-sign-yolo11-benchmark/blob/main/configs/vrtsd.yaml) có 58 lớp; mapping được khảo sát có P-102 cùng các class tốc độ cụ thể 40/50/60/80; không thấy class STOP. Model card mô tả cách chạy local bằng Ultralytics sau khi tải weights, nên có thể chạy offline khi đã tải model và dependencies.

Giới hạn: card không công bố license rõ cho dataset VR-TSD-2/raw images; vì vậy quyền dùng checkpoint trong sản phẩm chưa được xác minh đầy đủ. Chưa tải checkpoint này trong giai đoạn 5.4, chưa chạy inference, chưa export ONNX/TFLite và chưa thay checkpoint hiện tại. Không xem đây là ứng viên tích hợp Android đạt yêu cầu đầy đủ.

Các repo Việt Nam khác đã khảo sát cũng chưa qua cổng kiểm tra: [`Khoi0703/vn-traffic-sign`](https://github.com/Khoi0703/vn-traffic-sign) mô tả YOLO11n 52 lớp và checkpoint `best.pt` khoảng 5.5 MB, nhưng model nằm trong `models/` bị loại khỏi git, class mapping sáu mục tiêu không được nêu trong README và repo không có license được khai báo; [`LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition`](https://github.com/LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition) mô tả weights 40 lớp nhưng không có license file hoặc mapping đầy đủ trong README. Vì vậy chưa có checkpoint thay thế nào xác minh đủ quyền, byte trọng số và cả sáu class mục tiêu.

Đề xuất tốt hơn cho bước kế: fine-tune và đánh giá riêng trên dataset CC BY 4.0 đang dùng, vốn có đủ sáu nhãn mục tiêu (P-102 ID 0: 572 boxes; speed 40 ID 2: 360; speed 50 ID 39: 402; speed 60 ID 12: 750; speed 80 ID 41: 441; STOP ID 64: 127). Giữ nguyên nghĩa nhãn gốc, kiểm tra split/đếm lớp/attribution, đặc biệt xem xét STOP là lớp ít mẫu nhất, rồi xuất và benchmark một checkpoint riêng. Việc huấn luyện hoặc đổi model chưa được thực hiện ở 5.4.

## Tệp kết quả

- `output/device-benchmark-report.json` — box, tọa độ, class, confidence, ground truth và latency đầy đủ.
- `output/device-benchmark-logcat.txt` — logcat các lượt chạy trên điện thoại.
- `output/annotated/` — 7 ảnh overlay từ detection thật.
- Ảnh overlay: [speed 40](output/annotated/speed_40_0468_android.jpg), [P-102](output/annotated/P-102_1010_android.jpg), [speed 50](output/annotated/speed_50_2914_android.jpg), [STOP](output/annotated/STOP_3478_android.jpg), [speed 80](output/annotated/speed_80_3715_android.jpg), [speed 60](output/annotated/speed_60_6418_android.jpg), [ảnh không có biển](output/annotated/NO_SIGN_1705_android.jpg).
- `dataset_manifest.json` — nguồn ảnh, annotation, mapping mục tiêu và hash.
- `render_device_detections.py` — script dựng lại ảnh overlay từ report; không chạy inference.
- `../onnx-android-test-5.4/README.md` và `THIRD_PARTY_NOTICES.md` — cấu hình app độc lập và license notices.
- APK: `../onnx-android-test-5.4/output/vtsr-android-5.4-debug.apk`.

## Ghi chú kiểm tra ADB cuối lượt

Trong lần chạy benchmark, ADB đã kết nối tới `R5CY81PADTF` và app đã cài/chạy, như Logcat và file báo cáo lấy từ sandbox ứng dụng xác nhận. Khi gọi lại `adb devices -l` ở bước chốt, adb trên môi trường hiện tại lỗi khởi tạo thư mục `\.android` (`Permission denied`), nên trạng thái kết nối ngay lúc chốt chưa được xác nhận lại. Lỗi kiểm tra lại này không làm mất kết quả benchmark đã lưu.
