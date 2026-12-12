# Phase 6.4.3 – Internal Vietnam traffic sign integration

Tích hợp detector LiteRT FP32 640 vào CameraX và MP4 cho thử nghiệm cá nhân nội bộ. Công tắc biển báo sẵn có mặc định OFF mỗi lần mở app; model tải theo yêu cầu, dùng lại một instance giữa camera và video. Đây là bản thử nghiệm có điều kiện, chưa phải detector đủ chứng nhận cho cảnh báo lái xe hoặc phân phối.

Build nội bộ dùng `-PinternalVietnamSigns`, application ID `com.aidrive.assist.internal`, tách dữ liệu với app đang có. Gradle chép weights từ các experiment cục bộ vào assets debug được sinh trong build; không đưa weights vào Git. Build thông thường không có tùy chọn này và source set release không đóng gói hai model biển báo mới. APK nằm trong thư mục output cục bộ, bị Git ignore. Manifest hợp nhất loại INTERNET kể cả quyền do AAR thêm. Metadata 82 lớp được giữ nguyên bytes và kiểm tra SHA-256.

## Model và phạm vi sử dụng

| Artifact | SHA-256 |
|---|---|
| LiteRT FP32 640, 38.040.040 bytes | `27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734` |
| ONNX 640 đối chứng, chỉ dùng trong debug check | `9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063` |
| Metadata 82 class | `f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae` |

Chủ dự án cho phép thử nghiệm cá nhân nội bộ. Ghi nhận license chưa thay đổi: model card Apache-2.0, metadata ONNX gốc AGPL-3.0. Phạm vi nội bộ của tác vụ không giải quyết mâu thuẫn quyền weights. Không tải model/dataset mới, huấn luyện hoặc dùng API trả phí. Không chọn 416 hay INT8. [Ghi nhận nguồn/quyền và accuracy độc lập 6.4.2](../signs-6.4.2/REPORT.md) · [Kho model](https://huggingface.co/star092304/traffic-sign-detection-vietnam-yolo)

## Cách tích hợp

- `VietnamTrafficSignDetector` sở hữu Environment, CompiledModel, TensorBuffer, input float/pixels và bitmap letterbox tái sử dụng. GPU được thử bằng warm-up thực, CPU fallback khi GPU không chạy được. Shape/type bắt buộc: input RGB/NHWC float32 `[1,640,640,3]`, output float32 `[1,86,8400]`. Confidence mặc định 0,25, class-wise NMS IoU 0,45; API cho phép truyền hai ngưỡng.
- Bitmap MP4 dùng Canvas lọc ảnh, padding 114, chia 255. Camera YUV420 được lấy mẫu trực tiếp vào letterbox, xử lý row/pixel stride, xoay đúng 0/90/180/270 và trả box về hệ tọa độ raw ImageProxy. Camera dùng lấy mẫu nearest và quy đổi YUV limited-range BT.601; chưa xác minh màu của mọi camera thật. Không khẳng định parity preprocessing camera với ảnh RGB độc lập.
- Toàn bộ native calls và close chạy trên `cameraExecutor`. Module sign và YOLO26n có state/result riêng, chạy tuần tự để không mượn ImageProxy/bitmap qua worker khác. CameraX KEEP_ONLY_LATEST và MP4 một PixelCopy đang xử lý được giữ nguyên; không thêm hàng đợi frame. Không recycle bitmap mà inference đang dùng. LiteRT `readFloat()` vẫn cấp phát một mảng output mỗi inference.
- Biển báo có scheduler tối đa khoảng một lần/giây, hoạt động khi AI phương tiện OFF. Metadata và decoder không đi qua enum sáu loại của traffic module cũ. Toàn bộ 82 ID dùng tên Việt từ metadata đã xác minh, không ánh xạ qua class COCO hoặc tracker phương tiện.
- Box sign dùng lớp overlay riêng, confidence và count. Expiry 1500 ms được kiểm tra trước preprocessing, lúc công bố và lúc vẽ, kể cả khi không có frame tiếp theo. Stream generation vô hiệu hóa kết quả khi tắt switch, đổi nguồn, dừng hoặc seek. MP4 đối chiếu vị trí phát hiện tại; rewind hoặc jump lớn giữa hai tick UI xóa kết quả cũ. Thời gian chờ worker dài không được coi tự động là seek của biển báo.
- Camera giữ image timestamp nguồn và OutputTransform cùng frame. MP4 giữ vị trí VideoView tại lúc yêu cầu PixelCopy và đồng hồ monotonic để kiểm tra tuổi. PixelCopy không cung cấp decoder PTS chính xác; vị trí MediaPlayer là xấp xỉ frame hiển thị. Đây vẫn là giới hạn của pipeline MP4 hiện có, đặc biệt khi chuyển động nhanh. Box chỉ là hiển thị thử nghiệm có giới hạn tuổi, không dùng cho cảnh báo.

GPS, `Yolo26nDetector`, `ObjectTracker`, `LaneDetector` và logic cảnh báo phương tiện không được sửa. Sign module không gọi LaneDetector/TTS hoặc phát cảnh báo lái xe. Giao diện giữ cấu trúc hiện có; chỉ nối switch biển báo, bổ sung số đếm và metrics vào vùng debug sẵn có.

## Kiểm thử và bằng chứng

Đã build APK debug x86_64 trong `C:\AndroidTestHome\signs643-build-20261211`, dùng SDK 37 và cache Gradle hiện có. Build đầu bị AGP từ chối SourceSet provider; đã sửa dependency assets, giữ log lỗi. Lượt unit đầu có một test S2TLD optional bị skip vì thiếu property ZIP; đã tìm được ZIP cục bộ để chạy lại toàn bộ, không tải mới. Kết quả cuối và APK được lưu riêng trong `output/final` sau sửa lỗi seek, giữ nguyên output ban đầu.

Debug Activity kiểm thử suy luận LiteRT và ONNX thật trên cùng bảy fixture. Cả hai đạt 15 TP / 3 FP / 0 FN tại confidence 0,25, matching IoU 0,50. Đây là tập regression nhỏ; không phải phép đo mAP mới cho integration. Đủ 82 label/id được xác minh trên runtime; unit test kiểm tra decoder trả đủ 82 ID, NMS riêng từng class, letterbox, rotation và stale/session/seek.

Fixture NO_SIGN có 0 detection; hai bản mô phỏng sáng 0,25× và 1,75× vẫn 0. STOP ở hai mức sáng này vẫn nhận class 64 (confidence của lượt đầu tương ứng 0,9303 và 0,9211). Ảnh đen tổng hợp có 0 detection. Các biến đổi tổng hợp này không chứng minh khả năng chạy đêm, mưa, chói sáng thật hoặc mọi cảnh không có biển báo.

Các lượt đầu trên emulator đã hoàn tất MP4 trước CameraX, từng chế độ biển báo riêng và cùng phương tiện. Lượt chụp hình bổ sung khi tải nền khác có kết quả đầu 2829 ms bị loại; một ảnh chụp không kịp box được giữ với tên `video-sign-capture-missed`. Không dùng ảnh đó làm bằng chứng hiển thị thành công. Trong điều tra này đã tìm ra việc seek sign phụ thuộc khoảng cách giữa các frame được chọn; đã sửa sang tick UI và kiểm thử lại trong `output/final`.

## Benchmark cuối

Bộ test và regression sau bản sửa `playDemo()` (`7dee53d9`, để `aiEnabled = vehicleRecognitionEnabled && modelReady` thay vì ép `true`) đã hoàn tất trong [output/final-v4/](output/final-v4/integration-comparison.json):

- **Build & Unit Test sau sửa**: Build thường `testDebugUnitTest assembleDebug` và build nội bộ `-PinternalVietnamSigns -PbenchmarkAbi=x86_64` đều thành công (Studio JBR `25.0.4`, Gradle `9.6.0`, SDK `37`; APK nội bộ `109.448.282` bytes, SHA-256 `49b04b7cb9e64cc26ad4ccc84c73cb7d6311ced5c86065daa3fcdde79174ac11`, không có quyền `INTERNET` trong [apk-badging.txt](output/final-v4/apk-badging.txt)). `27/28` unit test passed, `0` failed, `1` skipped (`TrafficLightDatasetEvaluationTest` bị skip do máy hiện không có archive S2TLD ZIP ngoài; bộ [output/final/unit-tests-final/](output/final/unit-tests-final/) trước đó đã chạy đủ `28/28` khi cấp archive S2TLD).
- **Default OFF & Fixtures (`final-v4`)**: `default` ghi nhận `0` lần nạp model biển báo hay `VideoAI_TIMING`, HUD giữ nguyên ẩn toàn bộ nút/trạng thái làn đường (`LaneDetector` = `0` tham chiếu trong `MainActivity.kt`). `fixtures` đạt `15 TP / 3 FP / 0 FN` (IoU `0,50`, confidence `0,25`) trên cả LiteRT (CPU fallback) và ONNX đối chứng, đủ 82 nhãn tiếng Việt, `NO_SIGN` 0,25×/1,75× và ảnh đen trả `0` detection, `STOP_3478.jpg` 0,25× (`0,9303`) & 1,75× (`0,9211`) ra class `64` (`Dừng lại`).
- **Kết quả emulator 6 chế độ (`output/final-v4/integration-comparison.json`)** (Android Emulator `emulator-5554`, `x86_64`/API `37`, `0` `FATAL EXCEPTION` / `ANR in `):

| Case | Calls / Published | Stale | Sign FPS (source / completion) | Pipeline p50 / p95 (ms) | Pub age p50 / p95 (ms) | Max PSS (KiB) | YOLO26n (`VideoAI_TIMING`) |
|---|---|---|---|---|---|---|---|
| `video-both` | `26 / 26` | `0` (`0,0%`) | `0,960 / 0,976` | `419 / 689` | `419 / 689` | `317.240` | `162` (GPU) |
| `video-sign-only` | `29 / 29` | `0` (`0,0%`) | `0,976 / 0,984` | `345 / 481` | `345 / 482` | `298.593` | `0` (tắt đúng) |
| `camera-both` | `28 / 28` | `0` (`0,0%`) | `0,940 / 0,971` | `485 / 673` | `490 / 677` | `302.715` | CameraX hoạt động |
| `camera-sign-only` | `27 / 27` | `0` (`0,0%`) | `0,981 / 1,002` | `434 / 523` | `439 / 523` | `289.426` | CameraX vehicle OFF |

*(Lưu ý lịch sử: [output/final/](output/final/integration-comparison.json) chạy trước khi build lại sửa `playDemo()`, nên `video-sign-only` ở lượt đó vẫn chạy `VideoAI_TIMING` 168 lần; `final-v4` xác nhận bản sửa đã tắt hoàn toàn `VideoAI_TIMING=0` khi vehicle AI OFF. Ảnh chụp trực quan bổ sung `output/final-v4/video-sign-only-detection.png` xác nhận hiển thị `Đối tượng: 0 · Biển báo: 2` với box, độ tin cậy và nhãn tiếng Việt trên MP4, trong đó có 1 cảnh báo dương tính giả ở ngưỡng `0,40` và 1 biển giới hạn tốc độ `0,35`.)*

Mỗi case chạy khoảng 25 giây sau lần công bố đầu tiên, lấy PSS bằng dumpsys khoảng mỗi hai giây. Sign FPS là tốc độ hoàn thành giữa bản ghi đầu/cuối, không phải FPS render hoặc camera sensor. Pipeline tính từ callback camera/yêu cầu PixelCopy tới hết sign decode, bao gồm thời gian worker chờ/chạy YOLO trước sign. Publication age còn gồm chờ UI. Camera callback age không đo được toàn bộ độ trễ sensor trước callback. RAM là toàn bộ tiến trình; YOLO vẫn được nạp khi worker phương tiện OFF.

Đối chiếu 6.4.2 phải giữ giới hạn: harness cũ cấp frame 640×360, hai worker có thể chạy đồng thời, còn app hiện dùng kích thước nguồn thực và worker native tuần tự. Log mới ghi YOLO26n selected backend GPU đã nạp và chạy inference, sign GPU compile thất bại và dùng CPU. Vì backend và pipeline khác, không kết luận tốc độ cải thiện chỉ từ so sánh hai giai đoạn. Mục tiêu sign 3–5 FPS chưa được kiểm chứng; scheduler hiện giới hạn khoảng 1 FPS.

## Tệp thay đổi và tái lập

Source/config:

- `.gitattributes`: giữ bytes metadata có hash.
- `app/build.gradle.kts`: build private debug assets, application ID nội bộ, chọn ABI và property metadata cho unit test.
- `app/src/main/AndroidManifest.xml`: loại INTERNET từ manifest hợp nhất.
- `app/src/main/assets/vietnam_sign_classes.json`: metadata đã kiểm chứng.
- `app/src/main/java/com/aidrive/assist/ai/VietnamTrafficSignDetector.kt`: adapter LiteRT riêng.
- `app/src/main/java/com/aidrive/assist/ai/VietnamSignGeometry.kt`: decoder, transform, quy tắc freshness.
- `app/src/main/java/com/aidrive/assist/MainActivity.kt`: switch, scheduler, CameraX/MP4, overlay hết hạn, metrics; debug-only launch hooks.
- `app/src/test/java/com/aidrive/assist/ai/VietnamSignGeometryTest.kt`: bảy unit test.
- `app/src/debug/AndroidManifest.xml` và `app/src/debug/java/com/aidrive/assist/SignIntegrationCheckActivity.kt`: regression thực và ONNX đối chứng, chỉ source set debug.
- `experiments/signs-6.4.3/`: progress/report, runner PowerShell, analyzer và kết quả/log/ảnh kiểm thử; APK bị ignore.

```powershell
./gradlew.bat --offline -PinternalVietnamSigns -PbenchmarkAbi=x86_64 `
  -PtrafficLightEvalZip=<existing-local-S2TLD.zip> testDebugUnitTest assembleDebug
./experiments/signs-6.4.3/run_emulator.ps1 -Run final -Case fixtures
```

Runner chỉ sử dụng `emulator-5554`, không ghi đè case đã có. Model/dataset phải có sẵn tại các đường dẫn của 6.4.2. Lệnh analyze dùng Python có dependency evaluator đã cài cục bộ, nhận tên run tùy chọn. Không commit/publish APK, model, dataset, venv hoặc cache.

## Giới hạn còn lại

Chưa có ground truth theo frame của MP4, chưa có kiểm thử camera thật/ARM64, chưa có stress test nhiệt hoặc chạy dài. Các phép đo emulator không suy ra hiệu năng điện thoại. Quyền phân phối weights còn mở. Chỉ cho phép dùng opt-in debug nội bộ; giữ default OFF và không phát cảnh báo từ detector. Nếu các giới hạn này không đáp ứng nhu cầu sử dụng, tiếp tục giữ tính năng OFF trong app và dùng experiment riêng để đánh giá.
