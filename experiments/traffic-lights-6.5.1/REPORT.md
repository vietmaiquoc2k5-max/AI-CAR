# Phase 6.5.1 – Hybrid Traffic Light Recognition

Ngày: 12/12/2026. Base: `b307af1a`.

**Quyết định: CHƯA ĐẠT ĐIỀU KIỆN TÍCH HỢP. Giữ module trong `experiments/traffic-lights-6.5.1/`.**

Đã triển khai và chạy inference thật pipeline YOLO11s Vietnam → Autoware MobileNetV2, cùng ablation YOLO26n và hợp nhất hai detector. Hợp nhất giúp tìm thêm đèn vàng nhưng recall vàng chỉ đạt **13/75 (17,33%)** trên S2TLD; trên VN precision giảm mạnh. Thiếu video thực có nhãn và tập ban đêm được xác nhận. Không nối pipeline vào CameraX/MP4 của app chính; không tạo công tắc hay sửa UI khi điều kiện tích hợp chưa đạt.

## 1. Phạm vi và cách triển khai

- Đọc `AGENTS.md` và [báo cáo 6.5](../traffic-lights-6.5/REPORT.md); bắt đầu từ HEAD `b307af1a`.
- Giữ nguyên bốn file thay đổi tồn đọng của submodule YOLOX: `tools/export_onnx.py`, `yolox/core/trainer.py`, `yolox/data/datasets/coco.py`, `yolox/evaluators/coco_evaluator.py` (36 dòng thêm / 11 dòng xóa). Không stage submodule.
- `adapters.py` tái sử dụng các adapter đã kiểm chứng ở 6.5, tách khỏi code tự chạy và các model không liên quan. `hybrid.py` khởi tạo đúng ba pretrained model cục bộ, không train/fine-tune.
- YOLO11s chỉ lấy proposal class **54/55**, YOLO26n chỉ lấy COCO class **9**. Confidence cố định **0,25**, không tìm ngưỡng tối ưu trên test. Nhãn màu của detector không được sử dụng để gán trạng thái.
- Clip box vào ảnh, loại box rỗng/không hữu hạn, NMS độc lập class/model với IoU **0,45** trước khi phân loại. Hợp nhất loại 19/164 proposal trên VN và 162/1.259 trên S2TLD.
- ROI dọc `h > 1,2*w` xoay **90° CCW**; resize giữ tỷ lệ và pad **114** giữa ảnh `224×224`, RGB/CHW, mean `[123.675,116.28,103.53]`, std `[58.395,57.12,57.375]`.
- Autoware có Softmax sẵn: lấy argmax probability, không Softmax lần hai. Mapping lamp labels sang RED/YELLOW/GREEN/UNKNOWN; các nhãn mũi tên đỏ map RED. Dùng raw gate `0,0` theo cấu hình đã kiểm chứng 6.5. UNKNOWN là output của classifier, không thay thế cho việc thiếu vị trí. **Không có box → danh sách kết quả rỗng**, không suy trạng thái hay giữ màu cũ.
- Android lab riêng `com.aidrive.hybridlab`, x86_64, ORT CPU + LiteRT CPU. Canvas Android và OpenCV dùng bộ resize khác nhau; kết quả Android đo riêng, không coi bit-exact với Python.
- Không thay đổi bất kỳ source/config app chính nào: 82 class biển báo, GPS, YOLO26n, ObjectTracker giữ nguyên; không bật LaneDetector, không thêm cảnh báo/chỉ dẫn lái xe. Không gọi API trả phí hay dịch vụ inference.

## 2. Dữ liệu và cách chấm

[Hashes](output/sha256.json) xác nhận đúng weights/archives cục bộ đã có. Autoware SHA-256 `455b71b3...`, YOLO11s `9c171487...`, YOLO26n `15c3726c...`. Weights không commit. Mâu thuẫn metadata license YOLO11s nêu ở phase 6.5 chưa được giải quyết; không phân phối weights/APK.

- **VN test**: 67 ảnh / 86 box (RED 29, GREEN 57), dùng `split.json/keep` đã loại trùng train/val ở phase 6.4.2. Không có GT vàng/UNKNOWN. Đây là ảnh cùng nguồn dữ liệu VN, không đại diện cho mọi miền triển khai. Evaluator này chỉ lấy ảnh có nhãn đèn; chưa đánh giá false alarm trên tập âm tính rộng.
- **Toàn bộ S2TLD**: 1.222 ảnh / **2.435 box hợp lệ**: RED 1.234, YELLOW 75, GREEN 816, UNKNOWN 310. Loại một box XML không có diện tích; không dùng crop GT làm đầu vào detector/classifier end-to-end.
- Chạy detector trên toàn khung hình, classifier chỉ thấy ROI dự đoán. Ghép một-một theo confidence rồi IoU **≥0,50**, không dùng màu để ghép. State sai vẫn tính sai end-to-end, box bỏ sót luôn tính FN. E2E F1 = `2*correct_state_matches/(prediction_count+GT_count)`.
- Mỗi GT có nhóm state, cạnh ngắn `<20px`, ảnh có một/nhiều đèn được gán nhãn, độ sáng ROI trung bình HSV V `<70`. Tên JSON `multi_cluster` chỉ biểu thị ảnh có nhiều GT đèn, **không xác nhận cụm nào điều khiển làn nào**. `dark_roi_proxy` không phải nhãn ban đêm.
- Predictions và GT từng ảnh giữ cục bộ trong `output/predictions.jsonl`; chỉ commit metric tổng hợp, không commit ảnh/nhãn dataset.

## 3. Kết quả end-to-end trên ảnh

Mọi hàng đều dùng Autoware sau detector, kể cả hàng YOLO11s.

| Dữ liệu | Proposal | TP / FP / FN vị trí | Precision vị trí | Recall vị trí | Accuracy trạng thái trên box khớp | E2E F1 |
|---|---|---:|---:|---:|---:|---:|
| VN | YOLO11s 54/55 | 75 / 12 / 11 | 86,21% | 87,21% | 92,00% | **0,7977** |
| VN | YOLO26n 9 | 14 / 63 / 72 | 18,18% | 16,28% | 100% | 0,1718 |
| VN | Union + NMS | 76 / 69 / 10 | 52,41% | 88,37% | 92,11% | **0,6061** |
| S2TLD | YOLO11s 54/55 | 192 / 134 / 2.243 | 58,90% | 7,89% | 98,96% | 0,1376 |
| S2TLD | YOLO26n 9 | 530 / 403 / 1.905 | 56,81% | 21,77% | 99,25% | 0,3124 |
| S2TLD | Union + NMS | 569 / 528 / 1.866 | 51,87% | 23,37% | 99,12% | **0,3194** |

[Toàn bộ metric và confusion matrix](output/metrics.json). Các số mới là kết quả chạy hiện tại, không chép lại các số YOLO26n ở 6.5. Tập S2TLD mới là toàn bộ 1.222 ảnh, không phải subset 100 ảnh trước đây.

Trên VN, 6/75 box YOLO11s khớp trở thành UNKNOWN (5 đỏ, 1 xanh); không có nhầm Đỏ↔Xanh trên các box khớp. Do đó không thể dùng accuracy crop GT 88,37% hay nhãn trực tiếp YOLO11s ở phase 6.5 để tuyên bố pipeline hybrid tốt hơn. Trên S2TLD union vẫn có **1 GREEN→RED**, **1 UNKNOWN→RED**, 3 RED→UNKNOWN trong box khớp; 309/310 UNKNOWN không được định vị.

## 4. Nhóm khó và điều kiện tích hợp

| Nhóm | YOLO11s → AW: đúng state / GT | Union → AW: đúng state / GT |
|---|---:|---:|
| Vàng S2TLD | 2/75 (2,67%) | **13/75 (17,33%)** |
| Đèn nhỏ VN `<20px` | 53/69 (76,81%) | 54/69 (78,26%) |
| Đèn nhỏ S2TLD `<20px` | 27/892 (3,03%) | 127/892 (14,24%) |
| Nhiều đèn trong ảnh VN | 21/35 (60,00%) | 22/35 (62,86%) |
| Nhiều đèn trong ảnh S2TLD | 170/2.091 (8,13%) | 480/2.091 (22,96%) |
| ROI tối VN, proxy | 2/2 | 2/2 |
| ROI tối S2TLD, proxy | 0/2 | 0/2 |

YOLO26n mang lại 11 GT vàng được tìm thêm so với YOLO11s, nhưng union không vượt số vàng của riêng YOLO26n (13). Union vẫn bỏ sót 62 đèn vàng, làm tăng FP VN từ 12 lên 69 và thêm chi phí chạy detector. Không chọn union làm mặc định.

**Ban đêm: chưa đủ bằng chứng.** Chỉ có 2 ROI tối ở mỗi tập; tối ở ROI không đồng nghĩa cảnh ban đêm. Không tạo ảnh làm tối rồi coi là dữ liệu đêm thật.

**Video có nhãn: BLOCKED.** Không tìm thấy annotation video thực trong đầu vào hiện có. `videotest/.mp4` chưa có GT đèn; việc model cũ không phát hiện không chứng minh video không có đèn. Không gán nhãn video bằng prediction, không tạo slideshow/clip từ ảnh rồi gọi là kiểm thử MP4 thực. Đã thêm `evaluate_video.py` để chấm video thật khi có JSON frame-index và provenance gán nhãn; chưa chạy thành công mục này vì thiếu nhãn. Chưa xác minh chuyển màu, rung, seek, dropout, nhiều cụm qua thời gian hay liên kết đèn với làn.

Không có ngưỡng nghiệm thu định lượng mới do người dùng chỉ định; không tự tuyên bố PASS. Các thiếu hụt trực tiếp ở vàng/nhỏ/đêm/video đủ để giữ quyết định chưa tích hợp.

## 5. FPS, latency, RAM, stale

Python ORT CPU 4 threads + LiteRT CPU 4 threads; warmup detector thật một lần, không tính load model. Chi phí detector đo một lần/ảnh và được dùng chung khi so ablation, classifier đo riêng mỗi mode; không cache prediction từ phase cũ.

| Dữ liệu / pipeline | p50 ms | p95 ms | Service FPS (1 / mean latency) |
|---|---:|---:|---:|
| VN / YOLO11s → AW | 182,9 | 255,8 | 5,38 |
| VN / union → AW | 318,7 | 424,2 | 3,07 |
| S2TLD / YOLO11s → AW | 179,3 | 325,5 | 5,14 |
| S2TLD / union → AW | 312,8 | 505,1 | 2,98 |
| Emulator / YOLO11s → AW | 177,5 | 336,2 | 4,72 |
| Emulator / union → AW | 262,0 | 424,3 | 3,43 |

Python sampled process peak RSS **436,53 MiB**, gồm ba runtime/model và ảnh VN nạp trong process. Có build/emulator chạy đồng thời trong một phần lượt đo PC; các latency PC là số quan sát trong phiên, không phải benchmark độc quyền CPU hay tốc độ điện thoại.

Emulator chạy 12 fixture thật (4 VN + 8 S2TLD gồm cả RED/YELLOW/GREEN/UNKNOWN), hai vòng, **48 kết quả pipeline**. Loại vòng 0 khỏi bảng timing. Max sampled PSS vòng đo: YOLO11s **395.375 KiB**, union **400.915 KiB**; cả ba model vẫn được load trong process, không phải RAM cô lập từng model. Subset nhỏ dùng để xác nhận Android inference, không thay thế full dataset. [Tóm tắt emulator](output/emulator-summary.json).

**Stale-result rate CameraX/MP4: N/A**, không ghi 0 vì chưa có integration/consumer thật. Fixture synchronous có 0/12 kết quả vượt budget 1.500ms ở cả hai mode trong vòng đo; đây chỉ là **budget-exceedance**, không phải tỷ lệ stale video. Python YOLO26n riêng VN có 1/67 lượt vượt budget; các mode VN/union không có lượt vượt. Hàm kiểm tra source/session/TTL đã có unit test nhưng chưa được nối vào app. Các FPS trên là service FPS offline, không phải FPS CameraX hay tốc độ phát MP4.

## 6. Unit test, APK và emulator

- **6/6 Python unit tests PASS**: NMS chéo lớp/model, box lỗi/clip, không box không classifier, source/session/TTL, state chỉ từ ROI, metric phạt state sai/định vị thiếu.
- **28/28 Android/JVM unit tests PASS, 0 skipped/failures/errors**, gồm S2TLD với property ZIP thật. [Kết quả](output/unit-tests.json).
- Main `testDebugUnitTest assembleDebug`: **BUILD SUCCESSFUL**. Lab `assembleDebug`: **BUILD SUCCESSFUL**. JBR 25.0.4, Gradle 9.6.0, SDK 37 / Build-Tools 36.0.0; dependency lấy cache local, build offline.
- Các trở ngại build đã xử lý: batch wrapper trên đường dẫn Unicode → subst ASCII trong cùng session; đặt Android user home được phép ghi; align dependency cached với graph app chính; bỏ UTF-8 BOM khỏi XML manifest.
- Lab cài/launch trên **emulator-5554 x86_64/API 37** thành công, ONNX native `/lib/x86_64/libonnxruntime.so` và JNI hiện trong `/proc/self/maps`, inference hoàn tất, **0 FATAL EXCEPTION / 0 ANR** trong log process được lưu. Screenshot `output/emulator.png`, raw report `output/emulator-report.json`, logcat và PSS samples giữ cục bộ.
- Main APK build mới ban đầu bị `INSTALL_FAILED_UPDATE_INCOMPATIBLE` vì khóa debug workspace khác khóa bản cũ. Không uninstall hay xóa dữ liệu. Ký lại bản build bằng debug keystore kiểm thử hiện có rồi **install thành công**; hash bản build và bản ký lại lưu riêng trong [apk-metadata.json](output/apk-metadata.json). Smoke trước khi install thành công được giữ với prefix `preexisting-main`, không dùng làm bằng chứng bản mới.
- Smoke bản main mới: **0 FATAL EXCEPTION / 0 ANR**, TOTAL PSS **122.354 KiB**, không có log module hybrid. [Tóm tắt](output/main-smoke-summary.json), screenshot/log giữ cục bộ.
- Badging cả hai APK xác nhận không có permission `INTERNET`. Không dùng điện thoại thật. Main smoke chỉ kiểm tra khởi động; không tuyên bố chạy lại mọi tính năng biển báo/GPS/tracker vì source của chúng không đổi.

## 7. Chạy lại và artifact

Chạy từ repository root, dùng Python có `numpy`, `opencv-python`, `onnxruntime`, `ai_edge_litert`, `psutil` (phiên này dùng `.venv` candidates + `PYTHONPATH=experiments/depth/.python-deps`, không cài thêm package):

```powershell
python experiments/traffic-lights-6.5.1/test_hybrid.py
python experiments/traffic-lights-6.5.1/evaluate.py
python experiments/traffic-lights-6.5.1/prepare_assets.py
.\gradlew.bat --offline -p experiments/traffic-lights-6.5.1/android assembleDebug
.\experiments/traffic-lights-6.5.1/run_emulator.ps1
python experiments/traffic-lights-6.5.1/summarize_emulator.py
.\gradlew.bat --offline '-PtrafficLightEvalZip=C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip' testDebugUnitTest assembleDebug
# Khi có video + nhãn thật:
python experiments/traffic-lights-6.5.1/evaluate_video.py video.mp4 human_labels.json
```

Trên máy này cần ASCII subst drive cho wrapper Windows và Android user home hợp lệ như ghi trong PROGRESS. `prepare_assets.py` tạo assets cục bộ bị ignore; không đưa vào release hoặc app chính. Script emulator chỉ scope `-s emulator-5554`; dùng thư mục output mới nếu cần giữ nguyên nhiều lần chạy.

Commit chỉ gồm mã thí nghiệm, PROGRESS, REPORT, hashes, metric tổng hợp và badging. Không commit weights/APK/archives/ảnh/annotation dataset/cache/keystore. Không reset Git. Công việc còn chặn: video có nhãn thực (đặc biệt vàng/chuyển màu/đêm), dữ liệu đêm xác nhận, khắc phục recall vị trí vàng/đèn nhỏ bằng pretrained có sẵn trước khi xét tích hợp OFF trong app chính.
