# Nhận diện 82 lớp giao thông Việt Nam · giai đoạn 6.4.1

YOLO11s Vietnam được đánh giá trong ứng dụng thử nghiệm riêng. Hai điều kiện để đưa vào AI Drive Assist còn mở là quyền phân phối weights cùng ứng dụng và độ chính xác trên video giao thông Việt Nam có nhãn. CameraX và trình phát MP4 của app chính tiếp tục dùng cấu hình đã phát hành ở giai đoạn 6.4.

## Ảnh có đối chứng

Đánh giá CPU bằng ONNX Runtime 1.32.0 trên toàn bộ 1.016 ảnh của test split gốc. Cả 82 ID có nhãn đối chứng, tổng cộng 1.967 box. Bảng CSV có số ảnh chứa mỗi lớp, số box, TP/FP/FN, precision, recall, F1 và AP của từng lớp. Một ảnh có thể đóng góp vào nhiều lớp. [Bảng 82 lớp](output/test-20261211/per-class.csv) · [Báo cáo JSON](output/test-20261211/report.json) · [Ánh xạ ID và nhóm](assets/classes.json)

| Precision (micro) | Recall (micro) | F1 (micro) | mAP50 | mAP50–95 |
|---:|---:|---:|---:|---:|
| 94,38% | 97,41% | 95,87% | 98,17% | 83,34% |

Ở confidence 0,25 và IoU đối chứng 0,50, model nhận đúng 1.916 box, dư 114 và bỏ sót 51. Pipeline letterbox RGB 640×640, NMS theo lớp tại IoU 0,45. AP dùng ngưỡng score sàn 0,001 và 101 mức recall, lấy trung bình trên các lớp. p50/p95 toàn bộ pipeline PC là 164,59/1.110,67 ms mỗi ảnh.

- Đèn đỏ (ID 55) có F1 thấp nhất, 72,73%, với 8 lần bỏ sót và 10 dự đoán dư trên 32 box thật. Biển cấm xe buýt (44) có F1 80,00% trên 10 box. Biển giới hạn 50 km/h (39) có F1 86,27%, bỏ sót 5 trong 27 box.
- 17 lớp có dưới 10 box. Đường có camera giám sát (11) và đường không bằng phẳng (77) chỉ có 3 box mỗi lớp. Hai lớp đèn đỏ/xanh thuộc danh mục của YOLO11s. Thử nghiệm HSV đã dừng ở giai đoạn 6.4.
- So sánh SHA-256 của ảnh có cùng CRC và kích thước trong ZIP phát hiện 10 ảnh test trùng byte với train, một ảnh trùng val và một cặp trong test (3680.jpg, 3691.jpg). Các số liệu trên giữ nguyên split công bố. Mức tổng quát hóa sang hành trình độc lập vẫn cần đo.

## Video nội bộ

Video được chủ dự án cho phép dùng để kiểm thử nội bộ. MP4 H.264 dài 3.631 frame, 1.920×1.080, 30 FPS. SHA-256 là `d967a3ca16e0da46a457c527dc5207242dbd0ea50b6a2ee4b2a18b090314a613`. PC lấy mẫu mỗi 30 frame từ frame 0, ghi 24 dự đoán trên 122 frame. Chưa có nhãn đối chứng theo frame để tính precision, recall hoặc mAP. [Báo cáo video](output/video-20261211/report.json)

Khi có nhãn, chạy từ root bằng môi trường Python đã có NumPy, OpenCV và ONNX Runtime. Thư mục output phải mới để bảo toàn lần chạy trước.

```powershell
$env:PYTHONPATH=(Resolve-Path experiments/pretrained/yolo11s-vietnam/.python-deps).Path
python experiments/signs-6.4.1/evaluate.py --video videotest/.mp4 --annotations reviewed.json --output experiments/signs-6.4.1/output/video-reviewed
```

Tệp JSON chứa `video_sha256` và mảng `frames`. Mỗi phần tử có `index` bắt đầu từ 0 theo thứ tự trình chiếu và `boxes`. Mỗi box có `class_id` (0–81) và `xyxy` chuẩn hóa về [0,1] theo kích thước frame. Chỉ đưa vào các frame đã rà đủ mọi box. Dùng mảng rỗng cho frame đã xác nhận không có đối tượng. Công cụ chỉ chấm các frame đã rà.

## Điều kiện sử dụng

Model card ghi Apache-2.0 và nêu checkpoint nền YOLO11s pretrained. Metadata của chính tệp ONNX ghi AGPL-3.0. Chưa xác lập quyền phân phối weights với cấu hình phát hành của app. Bản thử nghiệm sử dụng weights có sẵn trên máy. Dataset có giấy phép CC BY 4.0. [Model card](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo) · [Điều khoản Ultralytics](https://www.ultralytics.com/license) · [Dataset của star092304](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam)

## Android và hai worker

APK thử nghiệm `com.aidrive.signs641` chạy trên `emulator-5554`, x86_64, API 37. Report của tiến trình ghi nhận `libonnxruntime.so` và `libonnxruntime4j_jni.so`. Bảy ảnh và toàn bộ nhãn đi kèm khớp với ảnh và tệp nhãn trong ZIP gốc. Chấm tất cả các lớp xuất hiện ở IoU 0,50 thu được **15 TP, 3 FP, 0 FN**. Ảnh âm tính có 0 dự đoán. Ảnh 6418.jpg có 5 box khớp. Ảnh chụp hiển thị ảnh test này cùng nhãn tiếng Việt và confidence. [Kết quả từng ảnh](output/android-20261211/image-score.json) · [Ảnh emulator](output/android-20261211/experiment.png)

Worker giải mã MP4 dùng timestamp trình chiếu và giữ một frame mới nhất cho hai worker suy luận. Worker biển báo dùng chu kỳ tối thiểu 1.000 ms và loại kết quả có tuổi trên 1.500 ms, tính từ thời điểm frame cần xuất hiện đến khi inference xong. YOLO26n dùng LiteRT CPU. Trong cửa sổ 45,69 giây, bộ giải mã cung cấp 38 frame. Bảng ghi số lần suy luận hoàn thành mỗi giây thực. [Report gốc, kích thước frame và timestamp](output/android-20261211/report.json)

| Worker | Số lượt | Lượt/giây | Latency p50 | Latency p95 |
|---|---:|---:|---:|---:|
| YOLO11s biển báo | 36 | 0,79 | 889 ms | 1.396 ms |
| YOLO26n phương tiện | 37 | 0,81 | 297 ms | 684 ms |

PSS của tiến trình là 52.205 KiB trước nạp model, 349.734 KiB sau khi nạp cả hai và 421.824 KiB ở đỉnh lấy mẫu (~412 MiB). Có 34/36 kết quả biển báo quá cũ (94,4%). Hai frame còn hạn đều có 0 dự đoán. Trên cấu hình emulator và cách giải mã này, kết quả đến quá chậm để dùng cho lớp phủ trực tiếp. Cần một phép đo mới khi thay đổi nguồn frame hoặc backend.

## Build và kiểm tra hồi quy

- App chính đã chạy `testDebugUnitTest assembleDebug` trong bản sao đường dẫn ASCII có source trùng workspace. Có 21 test thành công, 0 lỗi, 0 bỏ qua. Ba unit test Python của bộ chấm cũng thành công. Module APK thử nghiệm khai báo `testDebugUnitTest NO-SOURCE`; việc xác minh module này dựa trên inference trên emulator. [Kết quả test Android](output/android-20261211/main-unit-tests.txt) · [Build app chính](output/android-20261211/main-build.txt)
- Với app chính, đã cài APK debug cập nhật tại chỗ, mở CameraX, chọn MP4 nội bộ qua trình chọn tệp, xác nhận xử lý frame và tracking, quay lại camera rồi tắt/bật nhận diện phương tiện. Ảnh lưu ghép hai trạng thái của cùng lần thử. [Trạng thái AI](output/android-20261211/main-ai-toggle.png) · [Log camera và MP4](output/android-20261211/main-smoke-log.txt)
- Lần chạy harness đầu tiên thiếu activity trong DEX. Khi đã biên dịch activity, lần thứ hai dừng ở bước kiểm tra tên thư viện native. Commit `c518519e` sửa source set Kotlin, tên view và chế độ đóng gói native libraries cho riêng harness. Lần cuối ghi `COMPLETE` tại PID 6068. Log của PID này và event buffer trong lần chạy không ghi nhận FATAL EXCEPTION hoặc ANR của harness. [Log lần cuối](output/android-20261211/experiment-logcat.txt) · [Event buffer, gồm lỗi lần đầu](output/android-20261211/experiment-events.txt)
- APK thử nghiệm đã đo có tên cục bộ `signs641-native-debug.apk`, SHA-256 `af678feb1e4e7871d9ae70fa334411842510847ade28cd70fe04bb74526b88d1`. APK chính là `main-debug.apk`, SHA-256 `64785ca815797c7f2d404720b6c289f495cf633a8e2c2e297d6558f6dfa2b677`. Cả hai nằm trong `output/android-20261211/` ở workspace. Git chỉ lưu source và bằng chứng kiểm thử.
- YOLO11s vẫn nằm trong experiment. Công tắc biển báo trực tiếp, kiểm thử tích hợp CameraX/MP4 và bài chạy 15 phút của YOLO11s trong app chính chờ đủ điều kiện tích hợp. Lượt smoke test công tắc ở trên áp dụng cho AI phương tiện.

Để dựng lại, dùng wrapper của `experiments/pretrained/yolo11s-vietnam/android-experiment` với `-PfullSignExperiment assembleDebug`. Xác minh serial, ABI và API, cài APK thử nghiệm, chép MP4 nội bộ vào `/sdcard/Android/data/com.aidrive.signs641/files/phase641.mp4`, rồi mở activity `com.aidrive.signs641/com.aidrive.yolo11sexperiment.FullSignBenchmark`. Tên report nằm trong dòng `Signs641: COMPLETE` của Logcat. Có thể chấm report bằng `python experiments/signs-6.4.1/score_android.py <report.json>` với cùng môi trường Python của bộ chấm PC.
