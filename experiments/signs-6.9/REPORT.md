# PHASE 6.9 — Vietnam traffic signs and Vietnamese speech

Ngày: 12/12/2026. Base9c32a563. Chỉ nội bộ, không train/tải lại model/API trả phí. Giữ YOLO26n/ObjectTracker/GPS và latest-frame CameraX/MP4; không bật lane/road/distance/light/collision modules.

**Đã triển khai phần nhận diện ổn định/tracking/giọng đọc và chuẩn bị APK x86_64 + ARM64. Samsung S24 FE chưa kết nối, nên mọi kiểm chứng trên điện thoại thật vẫn pending.** Các số đo emulator bên dưới không phải FPS, RAM, nhiệt độ hoặc khả năng GPU của S24 FE.

## Hành vi và mapping

- Reuse YOLO11s Vietnam LiteRT FP32 640, cùng FP16-weights và ONNX640 có sẵn; không giảm input, quantize thêm hoặc thay weights. Mapping82 ID/name đối chiếu trực tiếp với metadata ONNX gốc, hash nhãn tiếng Việt giữ nguyên `f3c073d8...`. ID54=Green Light, ID55=Red Light; giữ đủ82 ở detector nhưng loại hai ID này khỏi giọng nói vì phase đèn đang tạm hoãn.
- `VietnamSignTracks` là tracker riêng, không đi qua ObjectTracker/COCO và không gán làn. Global greedy IoU một-một, ID riêng cho nhiều biển cùng lớp; lọc dữ liệu không hữu hạn, confidence<0,55; dedup không cho cùng vùng gần như trùng tạo hai track khác nhãn. Cần ba quan sát nhất quán, span>=350ms. Nhãn đổi hoặc mất quan sát phải xác nhận lại. Chỉ công bố box vừa quan sát, không ngoại suy biển không thấy. TTL1500ms và source-order/session được giữ.
- Confidence0,25/NMS0,45 của detector raw giữ nguyên cho chấm model; gate0,55/ba quan sát dành cho UI/giọng, không phải tuyên bố precision tuyệt đối. False positive có thể nhất quán qua nhiều frame; temporal confirmation không thay cho GT.
- Overlay dùng stable track ID, vẫn hiển thị tên tiếng Việt/confidence trong UI hiện có. Source/seek/replay/OFF/pause hủy state cũ. Không suy biển áp dụng cho xe hoặc làn nào, không phát hướng dẫn rẽ/dừng/đổi tốc độ.

## TTS tiếng Việt trên thiết bị

- Công tắc riêng **mặc định OFF mỗi lần mở app**, âm lượng0–100%, tốc độ0,5–1,5x; volume/rate được nhớ trong preferences riêng. Âm thanh video độc lập. Bổ sung trong trang Cài đặt hiện có, không đổi cấu trúc UI.
- Chọn chính xác locale vi-VN, voice không yêu cầu network, không có `notInstalled` hoặc `networkTts`. Không gọi setLanguage để tạm chọn default/network voice trước khi setVoice; xác minh voice sau chọn. Tổng hợp thử ra WAV cục bộ, kiểm RIFF/WAVE và dữ liệu>44bytes trước khi cho đọc.
- Không có voice/dữ liệu hoặc probe thất bại: hiện trạng thái và thông báo khi người dùng bật giọng; có nút mở cài đặt Android, không tự tải dữ liệu hay đổi sang voice mạng. Recheck sau khi quay lại app. [Voice API](https://developer.android.com/reference/android/speech/tts/Voice), [engine features](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine).
- Chỉ nhận `ConfirmedSign`, đọc dạng **“Nhận diện biển báo: <tên>”**. Không đọc confidence thấp/chưa xác nhận, không khẳng định tốc độ được phép hoặc áp dụng cho ego lane. Hàng đợi tối đa3, chọn event mới còn1500ms; không giữ tên biển đã mất. Một utterance một lúc; gap2500ms, cooldown mỗi class60s, chống lặp cùng track. Cooldown bắt đầu ở callback engine onStart thật, không đánh dấu chỉ vì detector thấy biển.
- Track đang đọc phải tiếp tục được thấy còn hạn; mất/hết TTL thì dừng. Reset nguồn/seek/OFF/pause hủy cả active và queue. Không dùng TTS này cho thông báo xe trước hay va chạm. Engine lỗi không chuyển sang giọng online.
- Flag network=false và WAV khi còn mạng là kiểm khả năng API; cần kiểm tổng hợp/phát khi đã ngắt mạng và nghe trên loa thật. Không gọi callback onStart là bằng chứng chất lượng phát âm hoặc người nghe đã nghe đủ câu.

## Model, buffer và lịch chạy

- LiteRT giữ Environment/CompiledModel/TensorBuffer và input/pixels/letterbox bitmap; dùng một owner worker, giữ model khi đổi CameraX/MP4 hoặc bật/tắt. API readFloat vẫn cấp mảng Java mỗi inference; không tuyên bố zero-allocation.
- FP16 là weights nén19.092.352bytes, SHA `9a55d960...`; activation và I/O vẫn FP32. FP32 38.040.040bytes SHA `27f008b9...`; ONNX gốc38.055.211bytes SHA `9c171487...`. Không dùng các artifact FP16 lỗi từ conversion trước.
- ONNX640 dùng XNNPACK2threads, ORT1thread, tắt spinning, CPU fallback cho node không hỗ trợ; direct input/output tensor, pinned output và raw/pixels/bitmap tái sử dụng. Nhánh camera ONNX chuyển ImageProxy sang bitmap trước normalize/rotate, còn cấp bitmap tạm; không đánh đồng preprocessing camera với LiteRT YUV direct hoặc khẳng định zero-copy.
- Worker shared admission ưu tiên frame mới khi biển báo tới hạn, giảm YOLO-only work dư xuống budget khoảng5Hz. Không sửa model YOLO26n/ObjectTracker; vẫn chạy native tuần tự, KEEP_ONLY_LATEST và một PixelCopy in flight. Target biển báo1/2/3/5FPS có thể chọn; phải đọc completion FPS thực, không lấy target làm số đo.
- LiteRT thử GPU bằng compile/warmup, CPU fallback. Có thêm đường phục hồi sign GPU nếu run ném lỗi; branch runtime recovery cần GPU thật để kiểm thêm. PixelCopy dùng vị trí MediaPlayer gần đúng, không cung cấp decoder PTS chính xác; freshness vẫn1500ms ở publish/draw, không chứng minh box đồng bộ frame chuyển động nhanh.

## Unit test, build, fixture regression

- All45 JVM tests PASS, 0 failed/error/skipped, gồm17 test mới về tracking/queue/offline voice eligibility và test archive S2TLD cục bộ sẵn có. Không tải archive. Synthetic unit inputs chỉ kiểm logic, không được coi là detection/GT thật.
- APK internal x86_64 và arm64-v8a build offline, ABI/hash/model-label hashes được kiểm riêng. App ID `com.aidrive.assist.internal`, weights chỉ vào generated debug assets; không commit APK/weights/dataset/cache. Không có INTERNET trong merged manifest.
- Install đầu bị certificate mismatch. Không uninstall hoặc clear data; đối chiếu public certificate của APK6.4.3 với local debug key sẵn có rồi dùng property `internalDebugStoreFile` cập nhật install-r thành công. Không chép/commit khóa.
- Native fixture: cả FP32, FP16-weights và ONNX-XNNPACK đạt **15TP/3FP/0FN** trên cùng7 ảnh manual GT (confidence0,25, IoU0,50). Đây là regression nhỏ, không phải mAP mới hoặc xác nhận video có nhãn. Mapping đủ82 và ORT native library maps được xác minh.
- Ba lần inference thật lặp lại mỗi fixture: trước khi đủ ba quan sát chưa có confirmed tracks, tới quan sát3 tối đa5 track đồng thời. Biển cùng lớp ở hai vị trí có ID riêng trong unit; still sequence không phải GT cho ID-switch của video. Các FP của model có thể cũng được xác nhận trên ảnh tĩnh; không gọi năm track là năm biển đúng tuyệt đối.

## Sự cố emulator cần giữ riêng

Profile ban đầu: renderer host/NVIDIA, YOLO26n GPU, sign GPU compile thất bại rồi CPU fallback. Hai cửa sổ FP32 có nhiều stale; sau cửa sổ thứ hai, force-stop app bị timeout30s. Shell echo/console timeout8s dù get-state còn device. Case `video-fp32-2` là **failed cleanup, không PASS**. Không quy nguyên nhân chắc chắn cho app/GPU khi chưa có bằng chứng; cùng loại mất phản hồi đã xuất hiện ở6.7.1.

Lưu toàn bộ log/probe/host command và số đo xấu. Khởi động lại đúng Medium_Phone port5554, giữ userdata, đổi renderer sang SwiftShader và dùng đối chứng CPU cho hai detector. Đây là hai biến thay đổi cùng lúc, không chứng minh riêng CPU hay renderer là nguyên nhân. Không trộn số liệu với profile GPU cũ hoặc suy GPU S24 FE từ renderer software. Default điện thoại vẫn GPU-auto/CPU-fallback; debug CPU override chỉ dùng đối chứng.

Completed emulator evidence follows; S24 FE validation remains pending. See S24_FE_TEST_GUIDE.md.

## Controlled CPU / SwiftShader matrix

| Variant | Target FPS | Actual sign FPS | Vehicle FPS | Pipeline p50/p95 ms | Stale | Peak PSS KiB |
|---|---:|---:|---:|---:|---:|---:|
| fp32 | 1 | 0.896 | 1.793 | 818/1002 | 0/21 (0.00%) | 342190 |
| fp32 | 2 | 1.190 | 1.190 | 743/1003 | 1/28 (3.57%) | 330970 |
| fp32 | 3 | 1.334 | 1.335 | 688/869 | 1/30 (3.33%) | 331255 |
| fp32 | 5 | 1.142 | 1.142 | 751/1109 | 1/28 (3.57%) | 341657 |
| fp16 | 1 | 0.876 | 1.795 | 783/990 | 1/21 (4.76%) | 339029 |
| fp16 | 2 | 0.572 | 0.572 | 891/5242 | 4/15 (26.67%) | 327064 |
| fp16 | 3 | 1.097 | 1.097 | 821/1062 | 0/26 (0.00%) | 326359 |
| fp16 | 5 | 1.178 | 1.178 | 762/962 | 1/28 (3.57%) | 327990 |
| onnx | 1 | 0.808 | 1.570 | 842/1387 | 2/19 (10.53%) | 425662 |
| onnx | 2 | 1.068 | 1.068 | 695/1377 | 2/26 (7.69%) | 419104 |
| onnx | 3 | 1.211 | 1.211 | 707/1298 | 3/31 (9.68%) | 422049 |
| onnx | 5 | 1.129 | 1.129 | 742/1227 | 1/30 (3.33%) | 421614 |

Đây là12 cửa sổ khoảng20giây, thứ tự variant/rate cố định, không phải so sánh ngẫu nhiên có confidence interval. P50/p95 loại lượt đầu, stale vẫn gồm lượt đầu; FPS từ timestamp completion thật. Observer dumpsys và tải host có thể ảnh hưởng. Không xóa spike FP16 target2. Cấu hình ONNX có XNNPACK được thêm vào session và CPU fallback; chưa có node-provider profile mới trong6.9 để khẳng định mọi node dùng XNNPACK.

Giữ **FP32 640 / target1Hz** làm cấu hình mặc định tạm thời: cửa sổ này không stale, vehicle throughput tốt hơn khi ép sign3–5Hz. FP16 chưa cho lợi ích latency/RAM ổn định dù file nhỏ hơn; không chọn chỉ vì nén weights. Đây là lựa chọn cho điều kiện emulator có sẵn, **chưa chốt cấu hình tối ưu S24 FE**. Short windows đều không có confirmed track trên MP4; không gọi số frame raw/published là số biển nhận đúng. Không đổi input/model để làm đẹp FPS.

## Offline voice đã quan sát

Lượt `verified-offline-speech`: Android báo airplane mode1, Wi-Fi0, mobile data0 và **Active default network: none**. Voice `vi-VN-language`, localevi-VN, network_required=false, không mang cờnotInstalled/networkTts được chọn; WAV probe hợp lệ. Ba quan sát thực từ STOP fixture tạo track xác nhận, engine ghi **START session1 track1 class64 lúc19:02:49.275**, rồi **DONE lúc19:02:51.396** (~2,121s). Đây là callback thực của utterance “Nhận diện biển báo: Dừng lại”, không phải audio hoặc prediction giả. Không có lần đọc lại sau OFF/ON và reset session trong cửa sổ30s. Probe/speech đều khi không có default network.

Lượt trước (`final-offline-speech`) có START rồi OFF rất sớm; giữ riêng, không dùng nó để chứng minh đã đọc trọn câu. Lượt mới có DONE mới cung cấp bằng chứng hoàn tất ở mức engine. Chưa nghe/đánh giá phát âm trên loa S24 FE. Trường hợp thiếu voice pack thật chưa được gây ra trên emulator vì có giọng cài sẵn; không xóa dữ liệu giọng để tạo ca lỗi. Unit eligibility kiểm các trường hợp network/missing/locale sai; UI missing-data branch chưa được tuyên bố là native missing-pack PASS.

MP4 offline có toggles mỗi3s và seek mỗi7s đã hoàn tất; CameraX offline35s cũng hoàn tất. Native helper luôn ràng buộc emulator-5554/x86_64/API37 và giữ userdata. Trạng thái radio trước/trong/sau lưu riêng, wrapper khôi phục trongfinally. Không tắt mạng của điện thoại thật.

Phạm vi giao diện: thay đổi áp dụng cho biển báo trực tiếp CameraX/MP4. Luồng VTSR56-class kiểm ảnh tĩnh cũ giữ nguyên và không đi vào hàng đợi giọng mới; không trộn mapping56 với82. Các ảnh fixture debug dùng YOLO11s82 đúng như chấm ở trên.

## Soak offline15 phút và giới hạn còn lại

Lượt `verified-offline-soak` chạy **902,04giây cửa sổ quan sát**, MP4 H.2641920x1080/30FPS được loop, hai modelCPU trên SwiftShader, voice opt-in ON, **785 kết quả sign**. Completion **0,870FPS sign / 1,530FPS vehicle**, pipeline p50/p95 **852/1172ms**. Có **8/785 stale (1,02%)**, **0 stale được publish**. Raw model có thể trả danh sách rỗng; số frame accepted không phải số biển nhận đúng.

Peak sampled app PSS **345.581KiB (~337,5MiB)**; median10 mẫu đầu/cuối **333.143,5/336.902KiB**, chênh~3,67MiB. PSS chỉ của tiến trình app, không cộng serviceTTS hoặc host emulator; cửa sổ15 phút không chứng minh leak-free/thermal stability trên điện thoại. Battery/thermal lấy từ dịch vụ mô phỏng và giữ raw local, **không phải nhiệt CPU/GPU S24 FE**. Không ghi nhiệt điện thoại giả; phone temperature=N/A.

**Toàn bộ clip này vẫn0 frame có biển được xác nhận và0 utterance sign**, dù inference liên tục; không hạ confidence/giảm số quan sát để ép tiếng nói. Vì vậy, hiện chưa có bằng chứng nhận diện/track/giọng hiệu quả trên MP4 hành trình này. Khả năng detector/tracker/TTS được chứng minh riêng trên fixture có nhãn và logic tests; chưa có motion-video GT, chưa chấm ID-switch hay recall live, không được gọi là hoàn thiện kiểm chứng ngoài thực tế. Chức năng tiếp tục ở phạm vi nội bộ opt-in.

Sau soak, rà soát phát hiện ticket generation của sign phải chụp **lúc yêu cầu PixelCopy**, không chụp muộn lúc worker bắt đầu. Đã sửa bằng truyền snapshot generation qua callback/worker, để frame cũ không mang generation mới sau toggle/seek. Sửa này không đổi model, tensor, ngưỡng hoặc lịch chạy; được build/unit-test lại và kiểm native toggle/seek có trọng tâm. Lượt15 phút trên APK trước thay đổi ticket nhỏ này được giữ hash riêng, không gán nhầm là soak của APK sửa sau cùng. Không lặp toàn bộ ma trận đã đo.

Samsung S24 FE chưa kết nối: chưa cài APK, chưa đo GPU/CPU ARM64 thực, CameraX/MP4 thật, nhiệt/throttling/RAM thật, voice engine/phát âm trên loa hoặc soak15 phút trên S24. APK ARM64 chỉ được build/ABI-check; không lấy số x86 thay thế. Hướng dẫn nối máy và protocol kiểm sau nằm trong S24_FE_TEST_GUIDE.md. Vấn đề emulator host-GPU cleanup vẫn chưa có root cause; CPU/software là workaround quan sát, không phải sửa driver hoặc chứng minh GPU Samsung.

## Kết quả bản sửa cuối và bàn giao

Bản ticket cuối đã chạy lại toàn45 unit test (0 failure/error/skipped), build x86_64/ARM64, install-r thành công rồi kiểm native35s với toggle3s/seek7s. Kết quả công bố không có frame stale. Settings smoke hiển thị riêng công tắc voice OFF, volume70%, rate1,0x và target1FPS; không thay bố cục toàn app. Default launch cuối không load sign model, không START speech. Slider được render; chất lượng/tác động âm lượng-tốc độ trên loa S24 vẫn cần kiểm theo hướng dẫn.

Available am_anr buffer sau restart software có0 event liên quan app;16 exit-info entries hiện lưu đều USER REQUESTED/FORCE STOP từ runner. Không dùng buffer sau reboot để phủ nhận ca host-GPU hang trước đó. Các log/native report/screenshot/PSS/battery/thermal giữ local; Git chỉ nhận source, tài liệu, hashes và aggregate. Hash MP4 trên emulator khớp file local gốc.

- [Aggregate cuối](output/comparison.json), [fixture scores](output/fixture-scores.json), [mapping82](output/mapping-audit.json).
- [Offline voice proof](output/offline-voice-validation.json), [ANR/device scope](output/anr-device-summary.json), [GPU failure](output/gpu-stall-summary.json).
- [APK/units/hashes cuối và hash soak riêng](output/final-build-validation.json), [hash APK ma trận trước](output/comparison-control-apk.json), [nguồn video](output/video-provenance.json).
- [S24 FE test guide](S24_FE_TEST_GUIDE.md). APK ARM64 cục bộ `output/signs69-arm64-v8a.apk`; không được upload/commit/phân phối weights hoặc APK. Key cục bộ không nằm trong Git.

Quyền sử dụng/phân phối weights vẫn theo ghi nhận6.4.3/6.4.2 (model card Apache2, ONNX metadata AGPL3 chưa được làm rõ); task chỉ cho thử nghiệm nội bộ, không tự kết luận quyền phân phối. Không train model hoặc tải model mới. YOLO26n/ObjectTracker/GPS source giữ nguyên; dirty YOLOX vẫn4file+36/-11 và không stage.

## Tái lập có chọn lọc

Dùng JBR17+, SDK37/BuildTools36, wrapper tại repo, ASCII subst W: và Gradle cache local như phase trước. Model/fixtures dùng local từ6.4.2; không gọi fetch/train. Khi cần cập nhật bản internal đã cài, truyền `-PinternalDebugStoreFile=<existing-local-debug.keystore>` đúng certificate, không commit key. Mỗi run/output mới, không ghi đè bằng chứng cũ.

```powershell
.\gradlew.bat --offline -PinternalVietnamSigns -PbenchmarkAbi=x86_64 -PinternalDebugStoreFile=<local-key> -PtrafficLightEvalZip=<existing-local-S2TLD.zip> testDebugUnitTest assembleDebug
.\gradlew.bat --offline -PinternalVietnamSigns -PbenchmarkAbi=arm64-v8a -PinternalDebugStoreFile=<local-key> assembleDebug
python experiments/signs-6.9/run_emulator.py --source video --variant fp32 --fps 1 --vehicle-backend CPU --sign-backend cpu --seconds 20 --run fresh-video
python experiments/signs-6.9/check_offline.py --prefix fresh --soak-seconds 900
python experiments/signs-6.9/analyze.py --out experiments/signs-6.9/output/fresh-summary.json
```

Build output phải chép đúng ABI vào local filenames mà runner sử dụng trước install; xem scripts/build-validation, không dùng APK ARM64 cho emulatorx86. Runner cố ý chỉ thao tác emulator-5554 và từ chối physical ABI. Không reset Git, uninstall app, clear data hoặc tạo metrics/detections giả để hoàn tất checklist. **Phần kiểm chứng S24 FE và nhận diện ổn định trên motion-video vẫn chưa hoàn thành**, dù phần triển khai và kiểm thử khả thi đã được lưu đầy đủ.
