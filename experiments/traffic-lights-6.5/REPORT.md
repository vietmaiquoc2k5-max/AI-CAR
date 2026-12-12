# Phase 6.5 – Pretrained Traffic Light Recognition Report

**Quyết định: TỪ CHỐI TÍCH HỢP APP CHÍNH (Blocked at full-frame localization — giữ ở `experiments/traffic-lights-6.5/`).**

Bản thử nghiệm cho thấy **bộ phân loại trạng thái ROI** `AutowareFoundation/traffic_light_classifier` (`MobileNetV2`, Apache-2.0) đạt độ chính xác rất cao và đủ nhẹ cho Android (`93,02%` trên S2TLD so với `42,73%` của HSV, `88,37%` trên tập test Việt Nam với `0` lỗi Đỏ↔Xanh, `2,98 ms` p50/ROI). Tuy nhiên, **khâu phát hiện box đèn toàn khung hình** ở cả hai phương án (kể cả `YOLO26n` COCO class 9 đang chạy trong app và các detector pretrained từ Open Images / Autoware / Nhật / Anh) đều đạt recall và precision quá thấp trên ảnh đường phố Việt Nam (`12,79%` recall / `15,28%` precision với `YOLO26n`), cộng thêm chưa có video MP4 Việt Nam có đèn giao thông và mẫu ban đêm đủ lớn. Theo nguyên tắc không tích hợp cưỡng ép và không train model mới, mã nguồn app chính ([MainActivity.kt](../../app/src/main/java/com/aidrive/assist/MainActivity.kt)) và detector 82 biển báo Phase 6.4.3 được giữ nguyên vẹn.

---

## 1. Nguồn dữ liệu và kiểm tra trùng lặp

1. **S²TLD 1080×1920** (`C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip`, SHA-256 `c81b968f8c365415c5f76f2fbfa5503b0bccdcb7926e75abf472cbc52b07a5de`):
   - `1.222` ảnh / `1.222` XML, kiểm tra SHA-256 cho `1.222/1.222` ảnh duy nhất (`0` nhóm trùng lặp).
   - Phân bố nhãn XML gốc: `red=1.235` (`1.234` crop hợp lệ trong evaluator Python; JVM evaluator dùng `2.436`), `green=816`, `yellow=75`, `wait_on=306`, `off=4` (`wait_on` + `off` map sang `UNKNOWN` theo [TrafficLightDatasetEvaluationTest.kt](../../app/src/test/java/com/aidrive/assist/ai/TrafficLightDatasetEvaluationTest.kt)).
   - Cơ cấu crop S2TLD (`2.435` crop): hướng `vertical=902`, `horizontal=1.340`, `square=193`; kích thước `small_<20px=892`, `medium_20_39px=1.153`, `large_>=40px=390`; độ sáng `normal_v>=70=2.433`, `dark_v<70=2` (chủ yếu ban ngày).
   - Nguồn ảnh đường phố Trung Quốc — hoàn toàn độc lập với tập Nhật Bản (Autoware / OpenLenda), Anh (UK YOLO11) và Open Images (tinylens).
2. **Tập test độc lập Việt Nam** (lọc từ [split.json](../signs-6.4.2/split.json) `keep` — đã loại ảnh trùng train/val của `traffic-sign-detection-vietnam.zip`):
   - `67` ảnh có nhãn đèn giao thông (lớp `54=Green Light`, `55=Red Light`), tổng **`86` box** (`57` Đèn xanh, `29` Đèn đỏ; không có nhãn Vàng hay UNKNOWN).
   - Kích thước box VN rất nhỏ: **`69/86` (`80,2%`) `< 20 px`**, `15/86` (`17,4%`) `20–39 px`, chỉ `2/86` (`2,3%`) `>= 40 px`; hướng `vertical=36`, `square=26`, `horizontal=24`.
3. **Video dashcam Việt Nam cục bộ** (`videotest/.mp4`, 121,0 giây, 30 FPS):
   - Quét bằng `YOLO11s Vietnam` (`best.onnx`, 1 frame/giây) cho **`0` phát hiện** class `54/55`. Video này không chứa đèn giao thông nên không dùng làm bằng chứng MP4 cho đèn.

---

## 2. Danh sách Pretrained Model đã tải kiểm chứng

*Toàn bộ weights giữ cục bộ trong `experiments/traffic-lights-6.5/models/` (gitignored), không đưa lên Git.*

| Ứng viên | Vai trò | Định dạng / Kích thước | License | SHA-256 (file chính) | Hỗ trợ lớp |
|---|---|---|---|---|---|
| `AutowareFoundation/traffic_light_classifier` (`mobilenetv2_batch_1`) | ROI Classifier | ONNX `8,93 MB` | **Apache-2.0** | `455b71b3b20d3a96aa0e49f32714ba50421f668a2f9b9907c30b1346ac8a3703` | 11 lớp (`green`, `red`, `yellow`, `unknown`, mũi tên) |
| `Aniket200325/traffic_light_classification_mobilenetv3` (`tl_classifier`) | ROI Classifier | ONNX `6,10 MB` | MIT | `c44247970b6f594c1f66eddf857b2e5f6582297af1b1b43007894d5323659ac0` | 3 lớp (`green/red/yellow`), thiếu `UNKNOWN` & mapping gốc |
| `pgodlews/uk-traffic-lights-yolo11` (`cls-litstate5-v4-s-128`) | ROI Classifier | ONNX `21,81 MB` | **AGPL-3.0** | `6796451f1fbb2111e5e9c5fc725d33c921f1b389b97c12fbc74da735ad278348` | 5 lớp (`amber`, `green`, `none_lit`, `red`, `red_amber`) |
| `YOLO26n` (`yolo26n_w8a32.tflite` sẵn có) | Box Proposer (Phương án 1) | TFLite W8A32 | Xem manifest app | — | COCO class `9` (`traffic light`) |
| `tinylens/traffic-sign-light-detector-small` (`model_quantized`) | Box Proposer (Phương án 1b) | ONNX INT8 `7,11 MB` | **Apache-2.0** | `556855eb8c445446203a15737363631c72197544a4d5f2777ba0b543f3139c7f` | 2 lớp (`sign`, `light`), không phân biệt màu |
| `AutowareFoundation/tensorrt_yolox` (`yolox_s_car_ped_tl_detector_960`) | Box Proposer (Phương án 1c) | ONNX `35,79 MB` | **Apache-2.0** | `0b8478553f2f0374a1236e65f669f11335b1fea7756ca7bcdfcf9646657ed594` | `BACKGROUND`, `traffic_light`, `pedestrian_traffic_light` |
| `turingmotors/openlenda` (`openlenda_nano` / `tiny` 416) | Direct Detector (Phương án 2a) | PyTorch → ONNX `3,69 / 20,21 MB` | **Apache-2.0** | `6c5acf19...` / `a13148fb...` (PTH) | 8 lớp (`red`, `green`, `yellow`, `empty`, mũi tên, `other`) |
| `pgodlews/uk-traffic-lights-yolo11` (`lights3-v4-s-960x1280`) | Direct Head Detector (Phương án 2b) | ONNX `38,27 MB` | **AGPL-3.0** | `a210397fc07a640c1fbddb869526845af158650b63eff7fc89bbfc1a00d779db` | `signal_head`, `ped_signal`, `signal_back` |
| `YOLO11s Vietnam` (`best.onnx` sẵn có) | Đối chứng bổ sung | ONNX `38,06 MB` | Apache-2.0 / AGPL-3.0 | `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063` | Chỉ `54=Green Light`, `55=Red Light` |

---

## 3. Kết quả chấm ROI Crop (so với HSV baseline 42,73%)

### 3.1. S2TLD Ground-Truth Crops (`2.435` crop, `2.436` cho HSV 6.4)

| Mô hình / Tiền xử lý | Accuracy | Macro-F1 | Recall `RED` | Recall `YELLOW` | Recall `GREEN` | Recall `UNKNOWN` |
|---|---:|---:|---:|---:|---:|---:|
| **HSV Phase 6.4 Baseline** (2.436 crop) | **42,73%** | — | 21,21% | 97,33% | 49,02% | 98,71% |
| `Autoware MV2` (RGB resize thẳng) | 63,37% | 0,6281 | 70,3% | 90,7% | 50,9% | 62,3% |
| `Autoware MV2` (RGB pad114 giữ tỷ lệ) | 87,15% | 0,7939 | 83,2% | 97,3% | 93,8% | 82,9% |
| **`Autoware MV2` (pad114 + xoay đèn dọc 90° CCW, raw)** | **93,02%** | **0,8922** | **94,73%** | **98,67%** | **93,75%** | **82,90%** |
| `Autoware MV2` (`pad114 + rot90`, ngưỡng `0,60`) | **91,99%** | **0,8874** | 92,1% | 98,7% | 93,1% | 87,1% |
| `Autoware MV2` (`pad114 + rot90`, ngưỡng `0,70`) | **90,31%** | **0,8735** | 89,1% | 97,3% | 92,0% | 89,0% |
| `MobileNetV3-MIT` (ngưỡng `0,70`) | 53,10% | 0,4269 | 50,2% | 68,0% | 67,2% | 24,2% |
| `UK YOLO11s-cls128` (`raw`) | 55,81% | 0,3709 | 41,0% | 70,7% | 98,0% | 0,0% |
| `UK YOLO11s-cls128` (`gate=0,55`) | 51,99% | 0,3640 | 34,0% | 62,7% | 97,4% | 1,3% |

**Nhận xét kỹ thuật quan trọng cho `Autoware MobileNetV2`**:
1. ONNX của Autoware đã có sẵn Softmax ở lớp cuối (tổng output = `1,0`; ảnh đen toàn phần trả về lớp `unknown` với xác suất `0,999996`).
2. Do model được TIER IV fine-tune trên đèn ngang Nhật Bản, việc giữ tỷ lệ (`pad=114`) và **xoay 90° ngược chiều kim đồng hồ cho crop dọc (`h > 1,2×w`)** đưa vị trí đèn trên cùng (`Đỏ`) về bên trái, nâng accuracy từ `63,37%` → `87,15%` → **`93,02%`**.
3. **Confusion matrix `Autoware MV2 (pad114+rot90, gate=0)` trên S2TLD** (hàng = GT, cột = Dự đoán):
   - `RED` (`1.234`): `[1.169 RED, 30 YELLOW, 2 GREEN, 33 UNKNOWN]` (`P=93,22%`, `R=94,73%`, `F1=0,9397`)
   - `YELLOW` (`75`): `[0 RED, 74 YELLOW, 0 GREEN, 1 UNKNOWN]` (`P=71,15%`, `R=98,67%`, `F1=0,8268`)
   - `GREEN` (`816`): `[41 RED, 0 YELLOW, 765 GREEN, 10 UNKNOWN]` (`P=98,58%`, `R=93,75%`, `F1=0,9611`)
   - `UNKNOWN` (`310`): `[44 RED, 0 YELLOW, 9 GREEN, 257 UNKNOWN]` (`P=85,38%`, `R=82,90%`, `F1=0,8412`; riêng `wait_on`: `256/306 UNKNOWN`, `off`: `1/4 UNKNOWN`, `3/4 RED`)
4. **Phân nhóm S2TLD (`Autoware MV2`)**: dọc (`902`) `97,34%`, ngang (`1.340`) `90,30%`, vuông (`193`) `91,71%`; nhỏ `<20px` (`892`) `90,02%`, vừa `20–39px` (`1.153`) `94,97%`, lớn `>=40px` (`390`) `94,10%`; ánh sáng thường (`2.433`) `93,01%`, rất tối `V<70` (`2`) `100%` (mẫu tối quá ít, chưa đủ kết luận ban đêm).
5. **Tốc độ ROI trên PC CPU** (ONNX Runtime `CPUExecutionProvider`, 200 lần chạy `224×224`): **`p50 = 2,98 ms`**, **`p95 = 9,94 ms`**, mean `4,27 ms`.

### 3.2. Tập test độc lập Việt Nam (`86` crops từ `67` ảnh)

| Mô hình / Tiền xử lý | Accuracy | Precision `RED` | Recall `RED` | Precision `GREEN` | Recall `GREEN` | Ghi chú |
|---|---:|---:|---:|---:|---:|---|
| **HSV Baseline** (cùng logic 6.4) | **82,56%** | 100,0% | 68,97% (`20/29`) | 100,0% | 89,47% (`51/57`) | `15` mẫu về `UNKNOWN` |
| **`Autoware MV2` (`pad114+rot90`)** | **88,37%** | **100,0%** | **72,41%** (`21/29`) | **100,0%** | **96,49%** (`55/57`) | **`0` nhầm Đỏ↔Xanh**, `10` mẫu về `UNKNOWN` |
| `UK YOLO11s-cls128` (`raw`) | 86,05% | 100,0% | 65,52% | 100,0% | 96,49% | `AGPL-3.0`, rớt mạnh trên S2TLD `wait_on` |
| `MobileNetV3-MIT` (`gate=0,70`) | 48,84% | 66,67% | 20,69% | 70,59% | 63,16% | Thiếu `UNKNOWN` |

---

## 4. So sánh End-to-End: Phương án 1 vs Phương án 2

Đánh giá khớp box tại **IoU ≥ 0,50** trên toàn bộ **`67` ảnh Việt Nam (`86` box)** và **`100` ảnh S2TLD phân tầng (`194` box)** trong [detector_eval_report.json](output/detector_eval_report.json):

| Phương án / Pipeline | Dataset | Box Precision | Box Recall | Matched State Acc | E2E F1 | License chính |
|---|---|---:|---:|---:|---:|---|
| **P1: `YOLO26n (0.25)` + `Autoware MV2`** | **VN test** | **15,28%** (`11/72`) | **12,79%** (`11/86`) | **100,0%** (`11/11`) | **0,139** | App COCO + Apache-2.0 |
| P1b: `tinylens (0.35)` + `Autoware MV2` | VN test | 9,71% (`10/103`) | 11,63% (`10/86`) | 100,0% | 0,106 | Apache-2.0 |
| P1c: `Autoware YOLOX-s 960` + `Autoware MV2` | VN test | 8,3% (`10/121`) | 11,6% (`10/86`) | 100,0% | 0,097 | Apache-2.0 |
| P2a: `OpenLenda-nano / tiny 416` | VN test | 9,7% / 13,0% | **3,5% / 3,5%** | 66,7% | 0,034 / 0,037 | Apache-2.0 |
| P2b: `UK lights3-960×1280` + `cls128` | VN test | 20,6% | 24,4% | 100,0% | 0,223 | **AGPL-3.0** |
| Đối chứng: `YOLO11s VN` (2 lớp 54/55) | VN test | 86,2% | 87,2% | 100,0% | 0,867 | Chỉ Đỏ/Xanh, không Vàng/UNKNOWN |
| **P1: `YOLO26n (0.25)` + `Autoware MV2`** | **S2TLD-100** | **55,41%** (`41/74`) | **21,13%** (`41/194`) | **100,0%** (`41/41`) | **0,306** | App COCO + Apache-2.0 |
| P1b: `tinylens (0.35)` + `Autoware MV2` | S2TLD-100 | 41,07% (`46/112`) | 23,71% (`46/194`) | 100,0% | 0,301 | Apache-2.0 |
| P1c: `Autoware YOLOX-s 960` + `Autoware MV2` | S2TLD-100 | 19,2% (`39/203`) | 20,1% (`39/194`) | 97,4% | 0,191 | Apache-2.0 |
| P2a: `OpenLenda-nano / tiny 416` | S2TLD-100 | 3,8% / 17,6% | 1,0% / 3,1% | 0% / 16,7% | 0,000 / 0,009 | Apache-2.0 |
| P2b: `UK lights3-960×1280` + `cls128` | S2TLD-100 | 36,5% | 29,4% | 91,2% | 0,297 | **AGPL-3.0** |
| Đối chứng: `YOLO11s VN` (2 lớp 54/55) | S2TLD-100 | 63,3% | **9,8%** | 100,0% | 0,170 | Rớt mạnh ngoài VN, thiếu Vàng/UNKNOWN |

### Phân tích Blocker khiến chưa tích hợp vào app chính
1. **Độ phủ & độ chính xác định vị box quá thấp trên đèn Việt Nam (`80,2%` box `< 20 px`)**: `YOLO26n` COCO class 9 (đã hạ xuống `0,25` so với ngưỡng `0,35` mặc định của app) bỏ sót `87,2%` đèn Việt Nam (`75/86`) và tạo `61/72` (`84,7%`) box sai/lệch (`e2eF1 = 0,139`). Cả `tinylens` (`11,6%`), `Autoware YOLOX-s 960` (`11,6%`), `OpenLenda` (`3,5%`) và `UK lights3` (`24,4%`) đều không vượt qua được ngưỡng này khi không train/fine-tune.
2. **Đối chứng `YOLO11s Vietnam` không thay thế được detector đèn chuẩn**: Dù đạt `e2eF1 = 0,867` trên tập test VN cùng bộ dữ liệu, model này **chỉ có 2 lớp** (`Green Light`, `Red Light`), hoàn toàn thiếu `YELLOW` và `UNKNOWN`, tụt còn `9,8%` recall trên S2TLD, và đang mang mâu thuẫn license `AGPL-3.0 / Apache-2.0`.
3. **Thiếu dữ liệu kiểm thử MP4 và ban đêm Việt Nam**: `videotest/.mp4` không có đèn giao thông; S2TLD chỉ có `2` crop tối (`V<70`); `vn_test` là ảnh tĩnh không có nhãn Vàng/UNKNOWN nên chưa kiểm chứng được ổn định đa khung hình trên video Việt Nam thật.

---

## 5. Kiểm thử Unit Test, Build APK và Emulator Smoke

- **Unit Tests (`--rerun-tasks -PtrafficLightEvalZip=C:\Users\vietm\AppData\Local\Temp\S2TLD-1080x1920.zip testDebugUnitTest`)**:
  - Kết quả tại [output/unit-tests/](output/unit-tests/): **28/28 tests PASSED, 0 failures, 0 errors, 0 skipped** (gồm cả `TrafficLightDatasetEvaluationTest` với S2TLD ZIP SHA-256 `c81b968f...`).
- **Build Debug APK (`assembleDebug`)**:
  - `BUILD SUCCESSFUL`, APK chuẩn `193.306.359` bytes, SHA-256 `e2c0a52943b36bac324019fbadae7252a6295c5e82c78f422d467b445839dabe`.
  - [apk-badging.txt](output/apk-badging.txt): package `com.aidrive.assist`, `application-debuggable`, không có quyền `android.permission.INTERNET`.
- **Emulator Smoke (`emulator-5554`, `x86_64`/API `37`)**:
  - Cài đặt và khởi chạy `com.aidrive.assist/.MainActivity` thành công, giữ nguyên trạng thái tắt mặc định & không bật `LaneDetector`.
  - `fatal_or_anr = 0` trong [smoke-logcat.txt](output/smoke-logcat.txt), `TOTAL PSS = 126.991 KiB` trong [smoke-meminfo.txt](output/smoke-meminfo.txt), chụp màn hình sạch `smoke-main-app.png`.

## 6. Đề xuất bước tiếp theo (sau khi được phép)
Nếu tiếp tục ở pha sau (khi cho phép fine-tune hoặc dùng model mới): giữ nguyên **classifier `Autoware MobileNetV2` (`pad114 + rot90`, Apache-2.0)** đã chứng minh `93,02%` S2TLD / `88,37%` VN / `2,98 ms` p50, và giải quyết khâu **box detector** bằng cách thu thập/gán nhãn tập video MP4 giao thông Việt Nam (ngày + đêm + Vàng + mũi tên) và fine-tune một head detector nhẹ Apache-2.0 (`YOLOX` / `D-FINE` / `RT-DETR`) ở input `>= 640–960 px` cho đèn nhỏ `<20px`.
