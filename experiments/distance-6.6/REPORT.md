# Phase 6.6 — Realtime Vehicle Distance Estimation

Ngày: 12/12/2026. Base `e4ec6dca8d1b046b9ed7897d029f373a369c4285`. Implementation checkpoints: `c7069abe`, geometry/source guard `5a798446`. Final validation/report commit Phase 6.6: **`bd939d0a`**, đã push `origin/main` trước khi bắt đầu Phase 6.7.

**Quyết định: GIỮ TRONG EXPERIMENTS, không hiển thị khoảng cách theo mét trong app chính.** Người dùng xác nhận không có hiệu chuẩn camera hoặc khoảng cách đo thực và yêu cầu chủ động hoàn tất, rồi chuyển Phase 6.7. Module có inference thật và kiểm thử hợp đồng; chưa có bằng chứng để biến output metric của model thành khoảng cách phương tiện đáng tin cậy trên camera/video người dùng.

## 1. Kiểm kê và nguyên nhân giới hạn thử nghiệm cũ

Đã đọc AGENTS, README, MODEL_CARD, TRAFFIC_MODEL_RESEARCH; notices, report, JSON/CSV, log và mã PC/Android trong `experiments/depth`. Giữ nguyên mọi output cũ. Phase 6.5.1 tạm hoãn; YOLOX vẫn giữ bốn file dirty có sẵn, không stage/reset. Không sửa source/config app chính, GPS, YOLO26n, ObjectTracker, 82 class biển báo; không gọi LaneDetector.

Model DAV2 Metric VKITTI Small cũ có đúng hash `b6baf9e8...`, 98.906.752 bytes. Micro-KITTI cũ dùng 697 ảnh RGB **48×48**, GT LiDAR 360×360, MAE 16,291m, RMSE 21,357m, AbsRel 0,7861; không có GT instance phương tiện hoặc profile camera điện thoại. Benchmark emulator cũ đạt pipeline 0,592 FPS. Chưa xử lý association depth→vehicle/track, crop margins và calibration cho camera/video thật. Những dữ kiện này không đủ cho hiển thị khoảng cách; cũng không chứng minh model luôn sai trên ảnh độ phân giải gốc.

Không chạy lại toàn bộ 697 ảnh đã hoàn thành. Thay vào đó kiểm tra mới ba ảnh KITTI độ phân giải gốc đi kèm GT/intrinsic được tác giả Metric3D công bố. So sánh tiền xử lý cũ resize uint8 và ví dụ card hiện tại resize float: MAE 1,567 vs 1,569m trên cùng crop; khác biệt này không giải thích sai số lớn của bộ 48×48. Không median-scale hay fit scale trên GT test.

## 2. Ứng viên và lựa chọn

Nguồn, license, bytes, tensor, đơn vị, export và accelerator được ghi trong [CANDIDATES.md](CANDIDATES.md); metadata/hash ở `output/candidate-metadata.json`, `download-provenance.json`, `artifact-hashes.json`.

- **Đã chạy**: DAV2 Metric Outdoor Small LiteRT FP32; Metric3D V2 Small ONNX FP32 ở 518 và 280. Các depth model chạy **tuần tự**, session Metric3D được đóng trước DAV2.
- **Đã sàng lọc, chưa chạy**: UniDepth V2 ViT-S/14 (safetensors 136,78MB, CC-BY-NC-4.0, chưa có artifact Android đã kiểm chứng trong nguồn đã xem); Depth Pro (HEAD checkpoint 1,904GB, Apple license, không tải vì tài nguyên); MiDaS v2.1 Small (relative depth, không đủ điều kiện làm mét).
- **Nhanh nhất trong cấu hình PC đã đo**: Metric3D280, 3,61 service FPS; MAE 7,806m nên không chọn để lấy tốc độ bằng cách bỏ độ chính xác.
- **Chính xác nhất trong chẩn đoán mới**: DAV2, khoảng 1,57m MAE. Không xếp hạng các model chưa chạy hoặc tuyên bố kết quả này áp dụng cho Việt Nam.
- **Chọn DAV2 làm runner nghiên cứu chính** vì đã có LiteRT và sai số tốt hơn hai cấu hình Metric3D trong kiểm tra mới. Chưa đạt điều kiện tích hợp.

## 3. Ground truth và sai số mới

Ba RGB/GT lấy từ [KITTI demo chính thức của Metric3D](https://github.com/YvanYin/Metric3D/tree/main/data/kitti_demo), pinned repository revision và SHA-256 trong provenance. `test_annotations.json` cung cấp intrinsic từng ảnh và depth_scale=256. KITTI là dữ liệu đo bằng cảm biến, không phải prediction model khác; chỉ dùng nghiên cứu nội bộ theo [điều khoản KITTI](https://www.cvlibs.net/datasets/kitti/) CC-BY-NC-SA-3.0, không đưa ảnh/GT vào Git.

**Đây là ba ảnh demo, chưa xác nhận split/leakage với model, không phải benchmark held-out độc lập.** GT chỉ có sparse depth, không có GT class/box/ID phương tiện. Không dùng chúng làm calibration điện thoại/MP4. Crop center-square của cả hai model được ánh xạ chính xác vào cùng GT; vùng ngoài crop không có prediction. Metric3D dùng fx đã resize / 1000 theo upstream; không tự giả focal của camera người dùng.

| Cấu hình | MAE m | RMSE m | AbsRel | Median AE m | Invalid prediction trên GT |
|---|---:|---:|---:|---:|---:|
| DAV2 resize uint8, chẩn đoán cũ | 1,567 | 3,554 | 0,0580 | 0,472 | 0% |
| DAV2 resize float | **1,569** | **3,552** | **0,0582** | **0,477** | 0% |
| Metric3D518, de-canonical bằng intrinsic GT | 2,547 | 3,913 | 0,1221 | 1,502 | 0% |
| Metric3D280 | 7,806 | 9,501 | 0,4373 | 6,228 | 0% |

Tổng 100.353 pixel GT hợp lệ `(0,80]m`; prediction không clip để che sai số. Metric mới là pixel-weighted depth error, **không phải sai số khoảng cách từng xe**. [Chi tiết](output/pc-v1/metrics.json).

| Khoảng GT — DAV2 float | Pixel GT | MAE m | RMSE m | AbsRel | Median AE m |
|---|---:|---:|---:|---:|---:|
| 0–5m | 0 | N/A | N/A | N/A | N/A |
| 5–10m | 32.957 | 0,268 | 0,330 | 0,0331 | 0,232 |
| 10–20m | 38.330 | 0,720 | 1,199 | 0,0490 | 0,536 |
| 20–40m | 19.750 | 2,125 | 3,137 | 0,0745 | 1,218 |
| >40m, chỉ tới 80m | 9.316 | 8,485 | 10,427 | 0,1503 | 8,138 |

Chẩn đoán ROI detector dùng YOLO26n thật, đúng preprocessing black letterbox như app, confidence 0,35, NMS class-aware 0,45. Có 8 proposal phương tiện giữ lại, **5 ROI nằm ngoài crop depth**; chỉ 3 ROI đủ GT LiDAR. Median prediction trên đúng support GT: MAE **4,394m**, RMSE **6,808m**, AbsRel **0,0707**, Median AE **0,857m**. Box/class là prediction YOLO, không phải annotation xe chuẩn; không gọi đây là độ chính xác per-car. [Chi tiết](output/roi-diagnostic.json). Không đủ dữ liệu báo riêng xe máy/tải/buýt hay khoảng cách 0–5m, đêm, mưa, che khuất, camera khác. Video người dùng không có nhãn khoảng cách: accuracy mét và độ ổn định metric trên video **N/A**.

## 4. Hiệu chuẩn, tọa độ và định nghĩa khoảng cách

`CameraCalibrationProfile` ràng buộc với **loại nguồn + định danh nguồn + kích thước ảnh**; camera và video không dùng chung profile. Intrinsic phải thuộc ảnh đã rotate/crop/resize đúng; distortion phải được giải quyết, có provenance calibration. Video dùng fingerprint SHA-256 của file; không lấy CameraCharacteristics của máy chạy app áp cho video.

Lab đọc raw Camera2 intrinsic, focal mm, sensor size, active array, distortion và sensor orientation. Dữ liệu có/thiếu khác nhau giữa camera emulator, **không tự coi metadata là profile đã hiệu chuẩn**. Nominal FOV có thể suy từ `2*atan(sensorDimension/(2*focalMm))`, nhưng stream crop, zoom, distortion và rotation khiến nó không đủ để gán fx/cx cho frame. Cần thông tin sensor/capture crop và quy trình calibration thực; chưa tạo profile hợp lệ cho user camera/video.

Core có transform pixel rotation 0/90/180/270, center-square crop và undo letterbox, đã unit test. Android rotate bitmap camera trước cả detector/depth; YOLO trả box sau khi bỏ letterbox, nên sampler làm việc cùng hệ tọa độ upright. Crop margin bị loại, không kéo depth ra biên ảnh.

Hình học ground plane dùng intrinsic + **độ cao/pitch/roll đo thực**, giả thiết đường phẳng và contact point xác nhận; ray không cắt mặt phẳng hợp lệ trả UNKNOWN. Không có những dữ kiện này trong đầu vào thật, nên phương pháp chỉ có kiểm thử toán học synthetic, chưa có sai số thực. Không dùng kích thước ô tô/xe máy giả định.

Kết quả dự kiến là **axial depth z đến bề mặt nhìn thấy trong ROI**; không phải khoảng cách Euclidean tới tâm xe, không phải khoảng hở cản xe và không phải TTC. `MetricApproval` còn cần evidence ID khớp profile + model SHA; intrinsic đúng một mình không đủ phê duyệt model. Không có approval thực trong các ca chạy; UI luôn `-- m`.

## 5. VehicleDistanceEstimator và lịch xử lý

- Kết quả gắn track ID, class, source/session và timestamp. Chỉ car/motorcycle/bus/truck IDs 2/3/5/7; không lấy một pixel.
- Lấy grid tối đa khoảng 21×21 trong phần giữa box (x 25–75%, y 20–65%), giảm mặt đường/background; median và MAD kiểm tra độ phân tán. Yêu cầu tối thiểu 9 mẫu, ≥80% hợp lệ, giá trị hữu hạn `(0,1;80]`, MAD/median ≤0,25.
- Loại box nhỏ, ROI depth nhỏ, overlap đáng kể giữa xe, duplicate ID, ROI ra ngoài crop. Đây là heuristic ROI, không phải instance segmentation: không đảm bảo loại hết background/che khuất.
- EMA theo ID/class, reset khi mất track, missed frame, source/session đổi, seek, model đổi hoặc source timestamp lùi. Temporal outlier trả UNKNOWN và xóa lịch sử; không giữ số cũ thay thế model thất bại.
- TTL **1.500ms từ lúc nhận frame**; timestamp trong nguồn tách khỏi monotonic age. Camera sensor timestamp dùng để đồng bộ tracker, không trộn trực tiếp với clock xử lý. Tỷ lệ stale camera sensor-to-acquire chưa đo vì timebase/queue latency chưa được hiệu chuẩn.
- Một worker, CameraX `KEEP_ONLY_LATEST`, busy/rate gate 1Hz, không xếp hàng inference vô hạn; MP4 lấy frame tại vị trí thời gian hiện tại, bỏ qua frame không kịp xử lý. Lab MP4 dùng retriever lấy mẫu theo realtime, **không phải tích hợp MediaPlayer overlay của app chính**.
- Reuse depth input/pixel buffers, đóng tensors/session/model, inference ngoài UI thread, nguồn bật theo intent explicit; default OFF không nạp model. YOLO/sign chạy tuần tự khi ca kiểm thử yêu cầu, không có tất cả AI tự bật trong app.
- ObjectTracker source giữ nguyên; lab thử retention 2.500ms thay vì 700ms mặc định vì depth chậm. Thực tế khoảng giữa frame có thể lớn hơn cả 2.500ms: ID continuity và ổn định khoảng cách dài hạn chưa được xác nhận. Thiết kế production cần detector cadence riêng + association timestamp tin cậy trước khi xuất số.

## 6. Kiểm thử và performance

- **18/18 lab unit tests PASS**: profile-source/scale gate, plane math, rotation/letterbox/crop, per-track isolation, median robustness, overlap, malformed depth, stale/future/order, reset/loss, outlier, tiny/duplicate box và rate gate. Synthetic fixture chỉ chứng minh hợp đồng logic, không phải độ chính xác model.
- **28/28 main Android/JVM unit tests PASS**, 0 failed/error/skipped, gồm S2TLD archive thật. Tổng 46 tests. Main sources không đổi. Kết quả `unit-tests-lab-v4.json`, `unit-tests-main.json`.
- Lab `testDebugUnitTest assembleDebug` **BUILD SUCCESSFUL**; main `testDebugUnitTest assembleDebug` **BUILD SUCCESSFUL**, unit task đã buộc chạy lại. Một init script BOM lỗi được giữ log riêng trước khi sửa; không xóa kết quả cũ.
- APK riêng `com.aidrive.distancelab`, emulator-5554 **x86_64/API 37**. Thực hiện ORT Metric3D inference trên ba ảnh thật, xác nhận native maps `libonnxruntime.so`, đóng model rồi mới chạy DAV2. GPU DAV2 thử nhưng compile/warmup không hỗ trợ, fallback CPU. Không suy hiệu năng Samsung S24 FE từ emulator.
- Ca ngắn đã hoàn tất: depth-only fixture, MP4+depth+YOLO, MP4+depth+YOLO+82-class signs, CameraX+depth+YOLO, repeated enable/disable + forward/backward video seek. Camera emulator không có xe được phát hiện; không tạo detection giả để lấp test.
- Chuyển nguồn được kiểm tra bằng ca CameraX/MP4 riêng, lifecycle mới; core kiểm tra session mismatch/reset. **Chưa có chuyển nguồn live trong cùng UI app chính.** Bật/tắt là controller trong lab, không phải công tắc đã tích hợp.
- Kiểm tra toggle ghi nhận 4 lượt enable và 3 disable, nhiều reset seek; native PSS sau disable khoảng 150–152 nghìn KiB, sau idle khoảng 107 nghìn KiB, close cuối 144.315 KiB. Không chứng minh hết mọi memory leak chỉ từ vài vòng.

PC CPU 4 threads (3 ảnh, warmup mỗi ảnh, inference-only):

| Model | p50 ms | p95 ms | Service FPS | Sampled process RSS MiB |
|---|---:|---:|---:|---:|
| DAV2 float | 674,7 | 696,9 | 1,46 | 419,9 |
| Metric3D518 | 918,3 | 965,9 | 1,07 | 499,9 |
| Metric3D280 | 274,3 | 285,0 | 3,61 | 320,1 |

RSS là sampled process, không phải RAM riêng model; session trước được đóng nhưng allocator có thể giữ memory. Android đo riêng từ ca thực. Cold load tách khỏi steady state; không nâng depth lên 2–5 FPS khi cadence 1Hz còn chưa đáp ứng. Các ca ngắn đều vượt budget TTL ở frame có xe; việc loại stale là hành vi cần thiết, không làm giả tỷ lệ publish thành công.

### Kết quả Android cuối

[Tóm tắt đầy đủ](output/android-summary-final.json). Steady timing loại row nạp/reload model; completion FPS dùng timestamp hoàn tất thật, gồm khoảng trống decode/scheduling. Cold-load p95 vẫn lưu trong JSON.

| Run | Frames | Steady p50/p95 ms | Completion FPS | Peak frame PSS KiB | Stale vehicle attempts |
|---|---:|---:|---:|---:|---:|
| camera-vehicles-v1 | 6 | 3909/4067 | 0.250 | 506151 | N/A |
| camera-vehicles-v4-final | 3 | 3979/4012 | 0.245 | 516960 | N/A |
| fixture-depth-v1 | 4 | 3627/4194 | 0.258 | 458910 | N/A |
| fixture-depth-v4-final | 4 | 3708/3832 | 0.264 | 461685 | N/A |
| soak-15min-v1 | 168 | 3792/4021 | 0.187 | 506063 | 187/187 |
| toggles-seek-v1 | 4 | N/A | 0.050 | 511595 | 8/8 |
| video-signs-v1 | 5 | 4441/4569 | 0.197 | 675021 | 12/12 |
| video-vehicles-v1 | 5 | 3776/3828 | 0.185 | 498518 | 10/10 |

Lượt soak kéo dài **901.086ms**, **168 frame**, **187/187 vehicle-result attempts STALE (100%)**. Tất cả depth outputs hữu hạn, không phát giá trị mét. External sampled peak PSS **511.016 KiB** (~499 MiB); sau close cuối **144.808 KiB**. Không thấy PSS tăng không giới hạn trong cửa sổ này; không tuyên bố mọi memory leak đều vắng mặt.

Tám ca inference thành công có 0 FATAL EXCEPTION / 0 ANR trong log process đã lưu. System event buffer kiểm tra bổ sung trong Phase 6.7 cũng không có am_anr liên quan tới package distance/road. Final CameraX xác nhận camera ID **10**; default OFF không có model/inference log.

Final APK/18 tests ở revision crop/identity mới đã chạy fixture và CameraX thật. Soak dùng APK checkpoint trước; MP4 có kích thước chẵn nên không bị ảnh hưởng bởi sửa crop origin hoặc camera ID. Hash bản soak và bản cuối giữ riêng trong `artifact-hashes.json` / `artifact-hashes-v4.json`. Main tests 28/28, tổng 46 tests. Không dùng 15 phút distance làm bằng chứng kiểm tra độ bền cho road model.

Có main JVM tests và build lab trên host trong một phần soak; đây là timing quan sát có tải nền, không phải benchmark CPU độc quyền hay tốc độ S24 FE. Không nâng lên 2–5Hz. Video metric accuracy và temporal distance accuracy vẫn N/A do thiếu GT/calibration.

Lần mở ngay sau update APK bị SystemUI PackageUpdateActivity chặn trước khi có app PID; giữ failed-start riêng, retry hữu hạn và chạy thành công trong thư mục mới. Không uninstall/xóa dữ liệu hay kết quả cũ. APK badging chỉ x86_64, không INTERNET. Raw report/log/PSS/screenshot giữ local; chỉ aggregate/hash được commit.

**Phase 6.6 đã hoàn tất phần khả thi; integration vẫn BLOCKED.** Calibration, held-out vehicle-distance accuracy, realtime cadence/stale và temporal identity chưa đạt bằng chứng. Final commit `bd939d0a` đã push trước khi chuyển Phase 6.7.

## 7. Trạng thái tích hợp, blocker và chuyển tiếp

Không thêm công tắc, asset weights hoặc UI distance vào app chính. Không cảnh báo va chạm/khoảng cách an toàn, không TTC, không chỉ dẫn lái xe, không phát hành APK công khai. Không train hoặc paid API. Không cài lên điện thoại thật.

Blocker: thiếu calibration/pose của camera thật và video; thiếu bộ GT vehicle-instance/track/range độc lập đa điều kiện; lỗi xa >40m; crop mất 5/8 ROI demo; FPS/latency/stale không đáp ứng realtime; chưa xác minh identity và ổn định khoảng cách qua thời gian. Output finite không đồng nghĩa khoảng cách đúng. Approval/hiển thị mét vẫn bị khóa ở mức module.

Sau khi hoàn tất kiểm tra độ bền và push kết quả Phase 6.6, chuyển **Phase 6.7 – phân vùng mặt đường** theo chỉ đạo người dùng. Tái sử dụng YOLOPv2 segmentation-only đã có, kiểm tra ground-truth mask và license; giữ cách ly nếu chưa đủ bằng chứng, không gọi LaneDetector.

## 8. Chạy lại và phục hồi checkpoint

Chạy từ repo root với Python environment đã có (candidates venv + `PYTHONPATH=experiments/depth/.python-deps`). Model/data/assets/APK/venv/cache đều ignored. Mỗi output run mới dùng thư mục riêng; các evaluator từ chối overwrite output PC/summary đã tồn tại.

```powershell
python experiments/distance-6.6/fetch_candidates.py
python experiments/distance-6.6/evaluate_depth.py
python experiments/distance-6.6/evaluate_vehicle_rois.py
python experiments/distance-6.6/prepare_assets.py
.\gradlew.bat --offline -p experiments/distance-6.6/android testDebugUnitTest assembleDebug
.\experiments/distance-6.6/run_emulator.ps1 -Install -Source fixtures -Mode depth -Seconds 20 -Run fresh-fixtures
.\experiments/distance-6.6/run_emulator.ps1 -Source video -Mode vehicles -Seconds 900 -SeekEvery 60 -Run fresh-soak
python experiments/distance-6.6/summarize_android.py --out experiments/distance-6.6/output/fresh-summary.json
```

Trên Windows dùng ASCII subst drive cho wrapper và writable Android user home; ADB dùng `ANDROID_USER_HOME=C:\AndroidTestHome`, luôn `-s emulator-5554`. Để thêm PC run mới, đổi OUT sang thư mục chưa tồn tại; không ghi đè metric cũ. PROGRESS chứa các run hoàn tất và checkpoint; không làm lại phần đã xong khi resume.

