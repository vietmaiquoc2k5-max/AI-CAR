# PHASE 6.7.1 — Optimize drivable-area experiments

Ngày: 12/12/2026. Base: `c7254af`. Chỉ đánh giá nội bộ; không train, tải lại model, paid API hoặc cài điện thoại thật.

Đã thay seek từng frame bằng MediaCodec streaming trong APK thử nghiệm **com.aidrive.roadlab**, mặc định OFF. Giữ YOLOPv2 Letterbox, pad114 và TTL **1500 ms**. Mask xanh pha 32% với ảnh nguồn là dự đoán phân vùng, không chứng nhận vùng lái xe an toàn.

**Chưa tích hợp app chính.** Streaming sau phục hồi emulator đã cải thiện rõ; nhưng sự cố treo toàn emulator chưa xác định nguyên nhân và quyền triển khai checkpoint chưa được làm rõ. Kết quả soak/chạy chung cuối cùng và quyết định được cập nhật ở phần dưới. Giữ nguyên GPS, tracking, YOLO26n, 82 class biển báo, UI app chính; không gọi LaneDetector. Khoảng cách, đèn giao thông và cảnh báo va chạm tiếp tục tạm hoãn.

## Thay đổi đã thực hiện

- Tái sử dụng đúng ONNX segmentation-only 90.981.578 bytes, SHA `dfbe824671123783dc7695ec19337f9d491e2eb46464089671e2c8e5e3c1f5ce`. Không đổi weights, tensor 640x384, letterbox pad114, crop logits/resize trước argmax. Không phát output lane/detection của YOLOPv2.
- MediaExtractor đọc tuần tự, MediaCodec giải mã YUV. Không dùng MediaMetadataRetriever hoặc seek để lấy từng frame. Seek chỉ thực hiện khi kiểm thử điều hướng chủ động hoặc loop EOS; flush codec và tăng session.
- Decoder chạy thread riêng, tiếp tục tiêu thụ video theo PTS; inference chạy worker nền riêng. Tối đa một frame pending, ba bitmap RGB trong pool, một IntArray chuyển YUV dùng lại. Chuyển RGB theo yêu cầu khi worker sẵn sàng; bỏ frame không cần thay vì xếp hàng. CameraX tiếp tục KEEP_ONLY_LATEST.
- Mốc tuổi MP4 là **deadline phát của PTS trên elapsedRealtime**, gồm decode/chờ/inference/các model cùng tải/overlay/PSS. Không đổi acquisition sang lúc decode xong. Camera dùng mốc acquisition trước chuyển ảnh; chưa đo exposure-to-acquisition. Giữ deadline cứng 1500ms ở producer, kiểm lại tuổi/session trước setImageBitmap, xóa mask tại acquisition+1500ms. Không nới TTL hoặc reset tuổi lúc render.
- Reuse direct FloatBuffer/OnnxTensor, logits và mask output trên một owner worker. Result ONNX đóng mỗi lượt. Overlay bitmap dành cho UI độc lập; giữ duy nhất last prediction để xuất PNG sau stop, không ghi ảnh trong vòng đo.
- NNAPI hardware request dùng CPU_DISABLED, không FP16; CPU fallback khi tạo session hoặc run ném lỗi. Profile provider của lượt inference đầu để phân biệt request với thực thi thật. CPU vẫn mặc định. Runtime-error fallback chưa được kích hoạt trong ca NNAPI thành công; không tạo lỗi/kết quả giả để tuyên bố đã kiểm chứng nó.
- Chế độ co_run load và thực thi thật **YOLOPv2 + YOLO26n + YOLO11s Vietnam** trên cùng frame, tuần tự trên owner worker; gọi ObjectTracker nguyên bản. Chỉ kiểm freshness sau toàn bộ workload. Nguồn detector/tracker được Copy vào generated build, không sửa app chính. Đây là phép đo tải của lab, chưa phải benchmark scheduling/tracking/GPS của app chính.
- Sửa hai lỗi phát hiện qua pilot: lượt polling rỗng tiêu tốn rate budget; polling trong lúc chuyển RGB phát thêm demand cũ. Thêm kiểm readiness và trạng thái atomic idle/requested/converting. Giữ nguyên output pilot để đối chiếu.

## Độ chính xác: regression nhỏ có nhãn

Không lặp lại benchmark 289 ảnh. Chọn trước **6 ảnh KITTI road manual GT**, ảnh đầu và giữa của UM/UMM/UU, không chọn theo score. 48 lượt inference CPU native, xuất last mask từng ảnh; so với PC trên cùng PNG input đã fit trong 640x384. GT resize nearest-neighbor, red validity/blue road, bỏ void.

| Chỉ số trên 6 ảnh, độ phân giải input native | Android CPU | PC cùng input |
|---|---:|---:|
| Road IoU | 76,2051% | 76,2051% |
| Dice | 86,4959% | 86,4959% |
| Precision | 87,6158% | 87,6158% |
| Recall | 85,4043% | 85,4043% |

Mask Android/PC trùng từng pixel trên sáu input. NNAPI và co_run chỉ kiểm thêm ảnh số 0: mask cũng trùng CPU. Đây là kiểm regression buffer/backend trên mẫu nhỏ, không chứng minh accuracy toàn bộ model, đêm/mưa/Việt Nam hoặc video chuyển động. **Không so trực tiếp 76,21% này với 84,84% trên 289 ảnh full-resolution của 6.7.** Không báo accuracy trên camera/MP4 không có GT. Chi tiết: [labeled-regression.json](output/labeled-regression.json), [input hashes](output/local-inputs.json).

## Hiệu năng và sự cố phải giữ lại

Ca trước khi phục hồi emulator: MP4 final-stream-cpu 27 frame/45s, pipeline p50/p95 1227/2128ms, 10/27 stale (37,04%), 16 UI calls. Co-run ảnh số 0: 7 frame, 7/7 stale, 0 UI calls. Không xóa các ca xấu hoặc gộp chúng với số liệu sau phục hồi.

NNAPI: profile ghi NnapiExecutionProvider, nhưng log biên dịch trên **nnapi-reference**, không phải bằng chứng GPU. Hai frame, cả hai stale, lượt sau khoảng 3585ms pipeline. Mask ảnh số 0 vẫn trùng CPU. Không chọn backend này làm mặc định, không tuyên bố tăng tốc GPU cho YOLOPv2. YOLO26n thực sự chọn LiteRT GPU và YOLO11s Vietnam fallback CPU trong ca co-run; hai backend này được báo riêng.

Sau co-run, thao tác mở CameraX khiến emulator mất phản hồi shell/Logcat/console dù get-state còn device. Probe echo/pidof/Logcat timeout 12s, console timeout 10s; scoped reconnect không khôi phục được. Chưa có bằng chứng đủ để quy nguyên nhân cho code app, NNAPI, LiteRT GPU, camera hoặc driver host. Không gọi ca này PASS hoặc tuyên bố toàn phase không ANR. Lưu probe/host command/process logs tại output local. Khởi động lại đúng AVD Medium_Phone port5554, **không wipe userdata**, cùng cấu hình GPU; thêm timeout từng lệnh ADB và timeout binary export để suite không treo vô hạn.

Sau phục hồi, cùng APK, CameraX 34 frame/35s, 0 stale, 33 UI calls; MP4 42 frame/45s, 0 stale, 42 UI calls. Co-run MP4 có 3 seek/reset: 41 frame/45s, 1 stale, 37 UI calls. Trình bày số liệu riêng theo trạng thái emulator; không quy toàn bộ chênh lệch cho thay đổi thuật toán hoặc suy hiệu năng điện thoại từ emulator.

## Final native measurements after emulator recovery

| Run | Frames | Pipeline p50/p95 ms | Completion FPS | Stale all | UI calls | Peak frame PSS KiB |
|---|---:|---:|---:|---:|---:|---:|
| final-camera-recovered | 34 | 373/461 | 1.003 | 0/34 (0.00%) | 33 | 336106 |
| final-stream-recovered | 42 | 433/531 | 0.930 | 0/42 (0.00%) | 42 | 332728 |
| final-stream-co-seek | 41 | 804/1038 | 0.905 | 1/41 (2.44%) | 37 | 565459 |
| final-stream-co-soak | 275 | 777/897 | 0.917 | 3/275 (1.09%) | 268 | 571301 |
| final-camera-co | 35 | 699/759 | 0.992 | 0/35 (0.00%) | 34 | 565188 |
| final-stream-eos | 19 | 426/511 | 0.940 | 0/19 (0.00%) | 16 | 333190 |

Pipeline gồm tiền xử lý, inference, các detector cùng tải nếu bật, decode mask, overlay và PSS sample; tuổi MP4 còn gồm decode/chờ nguồn. Lượt đầu bị loại khỏi p50/p95 steady timing nhưng **vẫn tính trong stale rate**. FPS lấy khoảng cách completion thật, không lấy FPS decoder hoặc 1000/inference_ms. Gate đích 1Hz, không tuyên bố segmentation 30FPS. Các lệnh dumpsys/PSS có thể ảnh hưởng tải emulator. Thời gian khởi tạo model không nằm trong pipeline từng frame.

Soak: **300.385ms = 300,385 giây**, 275 frame, 7 lần reset codec/session (seek và/hoặc EOS), 3 stale (1,09%), 268 UI calls. Peak frame PSS **571.301KiB (~557,9MiB)**; external sampled peak **564.051KiB**. Median frame PSS lượt 2–31 / 30 lượt cuối: **550.554/552.883KiB**; tăng khoảng 2,3MiB trong cửa sổ này, chưa đủ kết luận leak-free hoặc thermal stability. Không đo RAM riêng GPU host hoặc suy RAM điện thoại. CameraX co-run tiếp theo hoàn tất, sự cố treo cũ không tái hiện ở chuỗi này.

EOS: remux bốn giây đầu của MP4 đã có bằng ffmpeg stream-copy, không tạo ảnh/video hoặc GT giả, không reencode model input. Chạy 20 giây: 19 inference, 5 EOS reset, 0 stale, 16 UI calls. Đây là kiểm vòng đời decoder/session, không phải GT video chuyển động. [Nguồn clip](output/loop-clip-provenance.json).

**0 stale UI-call** trong 15 ca native cuối hoàn tất (530 inference frame, có frame lặp). Producer reject khác với accepted_for_publication và UI-call; kết quả thuộc session cũ hoặc hoàn tất sau stop không được render. UI-call đo tại setImageBitmap, không phải xác nhận SurfaceFlinger presentation. Các ca thành công có 0 FATAL EXCEPTION/native fatal trong log đã lưu. Event buffer sau phục hồi có 0 am_anr liên quan roadlab; 16 exit-info entries còn lưu đều FORCE STOP của test runner. Không dùng buffer sau reboot để phủ nhận sự cố treo trước đó. Xem [aggregate cuối](output/android-summary.json), [ANR/exit summary](output/anr-exit-summary.json), [ca thất bại](output/emulator-stall-summary.json).

## Unit test, build, cấu hình và quyết định

- **15/15 lab JVM tests PASS:** bổ sung ownership latest slot, polling khi producer đang convert, PTS deadline/seek/loop, reuse mask và buffer shape; giữ các kiểm argmax/crop/nonfinite/session/TTL. **3/3 Python GT metric tests PASS.** Đây là test logic, không thay cho accuracy model.
- Main JVM: **27 PASS, 1 SKIPPED**, 0 failure/error. Test S2TLD dataset không được cấp archive ở lượt này để không lặp benchmark đèn giao thông đang tạm hoãn. Không dùng số 28/28 của phase trước cho lần chạy này. Tổng thực thi **45 test PASS**, 1 dataset test skipped. [Kết quả](output/unit-tests.json).
- Lab `testDebugUnitTest assembleDebug` và root `testDebugUnitTest assembleDebug` đều BUILD SUCCESSFUL offline. Lỗi khai báo Kotlin trong lần build đầu đã sửa và build lại; log được giữ. APK cuối install/launch/infer thật, SHA ở [validated-apk.json](output/validated-apk.json). Không sửa Kotlin sau lượt build/native validation cuối.
- APK lab chỉ x86_64, API37 emulator; manifest không có INTERNET. Camera ID thật **10**. Hai lần launch không extras xác minh **default OFF**, không load/run segmentation, không có inference log; lượt sau EOS trả về OFF cuối cùng. Không cài điện thoại thật. Ảnh mask/overlay, screenshot, log, PSS, raw reports và APK giữ local/ignored.
- **Hiệu năng streaming đã cải thiện sau phục hồi; vẫn giữ module trong experiments. Chưa thêm toggle hoặc weights vào app chính.** Cần xác định nguyên nhân/lặp kiểm có kiểm soát ca treo toàn emulator trước khi xác nhận gate ổn định; cửa sổ soak năm phút thành công không xóa ca lỗi trước đó. Quyền triển khai checkpoint chưa được làm rõ từ nguồn tác giả. NNAPI trên emulator chọn reference driver, chưa chứng minh YOLOPv2 chạy GPU; cần backend/device phù hợp nếu tiếp tục GPU validation.
- [MODEL_NOTICE.md](MODEL_NOTICE.md) lưu nguồn/giới hạn quyền. Code MIT không tự chứng minh quyền checkpoint; issue #71 còn mở. Chỉ nghiên cứu nội bộ, không phân phối weights hoặc APK. Chưa có GT video/Việt Nam/đêm/mưa để xác nhận chất lượng theo chuyển động; sáu ảnh regression không đại diện các điều kiện này.
- Giữ app chính/GPS/ObjectTracker/YOLO26n/82 class biển báo/UI nguyên trạng. Không bật LaneDetector, traffic light, distance hoặc collision alert. Không hướng dẫn lái xe hoặc gọi mask là safe corridor.

## Chạy lại có chọn lọc

Dùng venv candidates hiện có (NumPy/OpenCV/ORT), không chạy fetch_inputs hoặc evaluate toàn bộ 289 ảnh. Model và KITTI ZIP phải có sẵn từ phase trước. `prepare_local.py` chỉ đọc/copy local và kiểm SHA; không có network path. Chọn Run/output mới để giữ các phép đo cũ.

```powershell
python experiments/road-surface-6.7.1/prepare_local.py
.\gradlew.bat --offline -p experiments/road-surface-6.7/android testDebugUnitTest assembleDebug
.\gradlew.bat --offline testDebugUnitTest assembleDebug
.\experiments/road-surface-6.7.1/run_emulator.ps1 -Install -Source video -Seconds 45 -Run fresh-stream
.\experiments/road-surface-6.7.1/run_emulator.ps1 -Source video -Seconds 300 -CoRun -SeekEvery 45 -Run fresh-soak
.\experiments/road-surface-6.7.1/run_emulator.ps1 -Source camera -Seconds 35 -CoRun -Run fresh-camera
.\experiments/road-surface-6.7.1/run_emulator.ps1 -Source fixtures -Fixture 0 -Seconds 8 -Ep nnapi -Run fresh-nnapi
.\experiments/road-surface-6.7.1/check_default.ps1 -Run fresh-off
```

Build Windows dùng JDK Android Studio jbr, ASCII subst drive W:, GRADLE_USER_HOME=.gradle-user, Android SDK local và writable .android-build-home như phase trước. ADB luôn `-s emulator-5554`, ANDROID_USER_HOME=C:\AndroidTestHome. `--prefix`/`--out` của summarize_android.py tạo aggregate mới; evaluate_selected.py chỉ chấm sáu final-cpu-gt case đã lưu, không benchmark toàn tập. GitHub chỉ nhận source, tài liệu, hashes và aggregate; không reset Git hoặc stage submodule YOLOX tồn đọng.

Phạm vi UI: lab hiển thị **frame lấy mẫu kèm mask** trong ImageView hiện có, khoảng 1Hz; không phải overlay liên tục lên PreviewView/MediaPlayer của app chính. Khi được mở gate tích hợp, cần nối PTS/session/transform vào preview hiện có và kiểm lại workload/lifecycle thực tế; không dùng kết quả viewer này để tuyên bố đã hoàn tất phần đó. Không thiết kế lại UI app chính trong phase này.
