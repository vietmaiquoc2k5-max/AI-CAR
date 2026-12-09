# Giai đoạn 5.2 — khảo sát model biển báo

Không có thay đổi nào trong `experiments/vtsr/`, Android app, YOLO26n, ObjectTracker, camera, MP4, TTS, manifest hoặc allowlist. Toàn bộ tệp mới ở đây và `experiments/candidates/vr-tsd/`.

## Kết luận

Chưa tìm thấy checkpoint pretrained nào có đủ cả sáu nhãn mục tiêu **và** quyền sử dụng model được công bố rõ. Checkpoint VR-TSD gần nhất: có P-102 và bốn class tốc độ riêng, chạy được trên PC, export ONNX thành công, nhưng thiếu STOP và không công bố license checkpoint/repository. Vì vậy chưa chọn checkpoint này để đóng gói.

## Model VR-TSD đã tải và chạy

- Repository: [LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition](https://github.com/LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition)
- Tải archive thật: `experiments/candidates/vr-tsd.zip` (64,577,746 bytes); checkpoint trong archive là `main/model/best.pt`.
- Checkpoint: [best.pt trên GitHub](https://github.com/LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition/blob/main/main/model/best.pt), 18,481,665 bytes.
- SHA-256 `.pt`: `a78013917ecb8bfcd3df42ba480a8df28a9ba939eb5c70cc2e2af9a88cf88247`.
- Metadata đọc trực tiếp từ checkpoint qua Ultralytics: `detect`, **40 class**. GitHub README mô tả dataset nghiên cứu là 58 class, trong khi trang Roboflow liên kết liệt kê 66 class; checkpoint voice demo thực tế chỉ có 40 class. Các class checkpoint gồm P-102 (`102-cam-di-nguoc-chieu`), tốc độ 40/50/60/80 riêng, và các lớp khác như P-106a, P-131a, W-205. Không có `STOP`/R-122.
- License: repo/archive không có tệp LICENSE và checkpoint không khai báo license riêng. Dataset VR-TSD được công bố CC BY 4.0, nhưng license dataset **không tự cấp quyền cho checkpoint**. Model dùng hệ sinh thái Ultralytics; cần làm rõ quyền sử dụng trọng số trước khi phân phối.
- Offline: inference trên ảnh cục bộ chạy được, không cần API hoặc mạng.
- ONNX: đã export thành công với Ultralytics 8.4.100 (local torch 2.13.0 CPU), `640x640`; artifact 12,270,026 bytes, SHA-256 `f5366288bea79236161afaa26f12a6a99d0073d4c4b36573ac779a2a829da702`. ONNX checker/runtime chạy qua.
- ONNX contract: `images` float32 `[1,3,640,640]`; `output0` float32 `[1,44,8400]` = 4 tọa độ + 40 scores. CPU provider ONNX Runtime 1.32.0 đã chạy được. TFLite chưa export/thử.

## Inference PC và so sánh VTSR

Ảnh `vrtsd_example_thumb.jpg` được tải từ trang ví dụ công khai của [dataset VR-TSD](https://universe.roboflow.com/vietnam-traffic-sign-recognition-benchmark/vr-tsd), trang dataset ghi CC BY 4.0. Đây là thumbnail 200×200 thuộc cùng dự án, nên chỉ dùng làm smoke test; không phải đánh giá độc lập và không có ground-truth box trong tệp thumbnail.

Trên cùng ảnh đó, ngưỡng confidence 0.25:

| Model/runtime | Detection thực tế | Confidence | Thời gian một lần gọi |
| --- | --- | ---: | ---: |
| VR-TSD `.pt` / PyTorch CPU | `205-duong-giao-nhau` | 0.8822 | 1,716.37 ms |
| VR-TSD ONNX / ORT CPU | `205-duong-giao-nhau` | 0.8822 | 2,548.94 ms |
| VTSR ONNX / ORT CPU | `W-205a` (giao nhau cùng cấp bên trái) | 0.9131 | 316.47 ms |

Hai model phân loại cùng biển cảnh báo giao nhau trong ảnh với mapping khác nhau. Thời gian trên là một lần gọi ở PC, có khởi tạo/warm-up trong đường đo và không phải benchmark công bằng/tối ưu. VTSR nhanh hơn trong lần đo này nhưng thiếu các class tốc độ tách riêng và STOP. Ảnh ví dụ VTSR khác cũng được chạy: VR-TSD phát hiện `131a-cam-do-xe` 0.9064 nhưng bỏ sót biển cấm xe tải; VTSR phát hiện `P-106a` 0.9928 và `P-131a` 0.9963 trên ảnh đó. Đây không phải đánh giá test-set.

Artifacts thực tế:

- `.pt` checkpoint: `experiments/candidates/vr-tsd/best.pt`
- `.onnx` đã export: `experiments/candidates/vr-tsd/best.onnx`
- `.pt` ảnh gắn nhãn/CSV/JSON: `experiments/candidates/vr-tsd/results/vrtsd_example_thumb_pt_*`
- ONNX ảnh gắn nhãn/CSV/JSON: `experiments/candidates/vr-tsd/results/vrtsd_onnx_*`
- So sánh VTSR trên cùng ảnh: `experiments/candidates/vr-tsd/results/vrtsd_example_thumb_run.json` (VTSR output/log), `experiments/candidates/vr-tsd/results/vrtsd_example_thumb_vtsr.png` (annotated)
- Runtime export thử nghiệm ở `experiments/candidates/.venv/`; môi trường PC lần đầu ở Python hệ thống chỉ đọc checkpoint/inference.

`infer.py`, `infer_onnx.py`, `compare_vtsr.py` và `run_vtsr_ort_compare.py` lưu kết quả thật, không tạo detection giả.

## Model Khoi0703 đã kiểm tra

- [Khoi0703/vn-traffic-sign](https://github.com/Khoi0703/vn-traffic-sign) archive tải được vào `experiments/candidates/khoi-vn-traffic-sign.zip` (1,483,672 bytes).
- Có code/config huấn luyện YOLO11 và quy trình export ONNX/OpenVINO; **không có `.pt`, `.onnx` hoặc `.tflite` checkpoint** trong archive đã kiểm tra. Checkpoint nằm trong thư mục `models/` bị `.gitignore`.
- README nêu 52 class, nhưng config/repo không cung cấp artifact có class metadata để xác minh mapping đầy đủ. README báo cáo test 320 ảnh/823 objects, 46/52 class có mẫu, nhưng đây là con số tác giả công bố, không phải kết quả mình chạy.
- Không thấy LICENSE trong archive/root repo. Dataset gốc được dẫn là Kaggle; quyền/license của source data cần kiểm tra riêng.
- Kết luận: không có pretrained weights để inference; chưa thể dùng ứng viên này.

## Dataset đủ sáu lớp để huấn luyện

[Traffic-sign-detection-VietNam trên Hugging Face](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam) công bố CC BY 4.0, 10,157 ảnh, 82 class, dữ liệu YOLO và archive tải được liệt kê là 905 MB. Metadata công bố các count object sau:

| Class nguồn | ID nguồn | Nhãn đích nội bộ | Count công bố |
| --- | ---: | --- | ---: |
| No Entry / Cấm đi ngược chiều | 0 | `NO_ENTRY` (display `P-102`) | 572 |
| Speed limit 40 km/h | 2 | `SPEED_LIMIT_40` | 360 |
| Speed limit 50 km/h | 39 | `SPEED_LIMIT_50` | 402 |
| Speed limit 60 km/h | 12 | `SPEED_LIMIT_60` | 750 |
| Speed limit 80 km/h | 41 | `SPEED_LIMIT_80` | 441 |
| Stop / Dừng lại | 64 | `STOP` | 127 |

Không quy `P-127` chung thành các tốc độ. Chỉ map class nguồn cụ thể ở bảng trên.

Giới hạn dataset: lớp STOP ít mẫu nhất; card ghi chỉ có 36 ảnh nền train và 2 ảnh nền cho mỗi validation/test. Trước huấn luyện cần kiểm tra tệp tải thật, annotation, ảnh trùng, nguồn/địa điểm/clip và quyền tái phân phối; bổ sung ảnh nền/negative có license rõ, chia tập theo video hoặc nhóm near-duplicate.

### Kế hoạch train/fine-tune

1. Lấy dataset CC BY 4.0, ghi attribution và lưu nguyên bản class map/manifest nguồn.
2. Audit labels và counts trên split thực, sửa annotation sai/nhầm STOP, phân nhóm theo clip/địa điểm trước khi split để tránh leakage.
3. Chỉ lọc sáu class trên và remap sang IDs nội bộ 0–5 như bảng; giữ ảnh không biển làm negative, bổ sung negatives phù hợp.
4. Fine-tune một detector nano trên PC, đánh giá per-class precision/recall/AP, confusion matrix, false positives và test video giữ riêng theo tuyến/clip. Đặc biệt đo STOP do chỉ có 127 object được công bố.
5. Export ONNX, so khớp inference `.pt` và ONNX trên bộ test; nếu định dùng TFLite, chạy export/validation riêng. Benchmark Android CPU trước, rồi thử accelerator.
6. Chốt license kiến trúc/training code và quyền checkpoint trước khi chọn artifact để phân phối. Ultralytics công bố model/code fine-tune theo AGPL-3.0 mặc định; nếu không phù hợp, chọn training stack/model có license tương thích trước khi train.

## Đề xuất Android

Chưa chọn model để tích hợp. Hướng kỹ thuật phù hợp nhất là huấn luyện model 6 class từ dataset CC BY 4.0 ở trên, export ONNX và chạy ONNX Runtime Android CPU trước; app hiện đã có contract cho `ONNX`, nhưng loader vẫn yêu cầu bundle sign + light và class hợp lệ. Tích hợp chỉ sau khi STOP được kiểm thử, license model được chấp nhận, artifact/contract được khóa và có đánh giá false positive trên video riêng.

ONNX Runtime Android có Java/Kotlin package; tài liệu gợi ý CPU trước với model lượng tử hóa và đánh giá accelerator theo thiết bị. TFLite là đường export được Ultralytics hỗ trợ qua TensorFlow SavedModel, nhưng chưa cần chọn nếu ONNX CPU đáp ứng latency/bộ nhớ.
