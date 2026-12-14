"""Render the handoff from measured summaries after the physical soak completes."""
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parent
OUT=ROOT/'output'
read=lambda name:json.loads((OUT/name).read_text(encoding='utf-8'))
runs=read('runtime-summary.json')
matrices=read('matrix-summary.json')
tests=read('unit-tests.json')
baseline=read('baseline-soak-analysis.json')
soak=runs['final-phone-soak']
assert 'measured_window_seconds' in soak['parameters'], 'Soak incomplete: do not publish a PASS'
fmt=lambda value: '—' if value is None else f'{value:.2f}'
def row(name,label):
    r=runs[name]
    return f"| {label} | {fmt(r['actual_sign_fps'])} | {fmt(r['actual_vehicle_fps'])} | {fmt(r['pipeline_p50_ms'])}/{fmt(r['pipeline_p95_ms'])} | {r['unique_confirmed_tracks']} | {r['tts_start']}/{r['tts_done']} |"

runtime_table='\n'.join(row(k,label) for k,label in [
    ('phone-baseline-valid','Checkpoint · CPU/CPU · target1'),
    ('phone-final3-awake','Worker chung · CPU/CPU · target3'),
    ('phone-final5-awake','Worker chung · CPU/CPU · target5'),
    ('phone-final-auto5','Worker chung · YOLO GPU/sign CPU · target5'),
    ('parallel-phone-auto5','Worker riêng · YOLO GPU/sign CPU · target5'),
    ('final-phone-soak','Bản cuối · soak15 phút · target5')])
grid=matrices['emulator-final-consensus-matrix']['configs']
grid_table='\n'.join(f"| {key} | {len(data['after']['reviewed_events_found'])}/6 | {data['after']['reviewed_wrong_label_tracks']} | {data['after']['unreviewed_tracks']} |" for key,data in grid.items())
latencies=soak['speech_latencies_ms']
start_delays=[x['confirmation_to_start_ms'] for x in latencies if 'confirmation_to_start_ms' in x]
speech_summary=(f"{min(start_delays)}–{max(start_delays)} ms" if start_delays else 'không có START; không đạt')
timing=[]
for event in soak['visibility_timing']:
    if event['first_confirmation_source_estimate_ms'] is None:continue
    timing.append(f"| {event['event']} | {event['onset_review_estimate_ms']} | {event['first_raw_available_source_estimate_ms']} | {event['first_confirmation_source_estimate_ms']} | {event['tts_start_source_estimate_ms']} |")
text=f'''# PHASE 6.9.1 — Fix slow sign detection and speech

Ngày 12–13/12/2026. Base `617832c`. Chỉ sửa pipeline biển báo và giọng đọc. APK nội bộ, weights và test video vẫn chỉ ở máy local.

## Kết quả và giới hạn

Soak S24 FE hoàn tất {soak['parameters']['measured_window_seconds']:.2f}s: **{fmt(soak['actual_sign_fps'])} FPS biển báo / {fmt(soak['actual_vehicle_fps'])} FPS phương tiện**, {soak['unique_confirmed_tracks']} track xác nhận, **{soak['tts_start']} START / {soak['tts_done']} DONE**, {soak['cancellations']} cancellation. Confirmation→START quan sát được: **{speech_summary}**. Đây là callback Android TTS thực, không phải xác nhận âm thanh đã được nghe/đánh giá phát âm.

Tốc độ yêu cầu5 không được dùng làm tốc độ thực. Không tuyên bố đạt5FPS hay nhận đúng đủ82 lớp ngoài thực tế. Video có biển nhỏ, các lần bắt được confidence cao rất ngắn và còn bỏ sót. Một số class23 trên biển tròn tối/phai chưa có ground truth đủ rõ; không tính chúng là TP hoặc FP đã chứng minh.

## Vì sao soak cũ không đọc

Log cũ có **{baseline['rows']} kết quả inference, {baseline['raw_detections']} raw detections trong {baseline['raw_nonempty_frames']} frame**, nhưng0 confirmed/0 utterance. Voice vi-VN offline đã chọn và tổng hợp probe thành công: không đủ căn cứ quy 0 utterance cho thiếu voice pack. Khi không có `ConfirmedSign`, TTS không được gọi.

Checkpoint chạy mặc định1Hz, yêu cầu3 quan sát liên tiếp, ngưỡng0,55 và IoU>0,15. Mất một mẫu reset hit; biển nhỏ di chuyển hơn một chiều rộng giữa các mẫu nên dễ mất identity. YOLO và sign chạy tuần tự, YOLO đi trước tăng tuổi input/sign latency. Các đoạn confidence cao trong video thường không đủ ba lần lấy mẫu liên tiếp. Log cũ không lưu box/score hoặc lý do gate nên không thể khôi phục chính xác từng rejection; replay và instrumentation mới là bằng chứng riêng, không giả làm log cũ.

Cooldown class60s, gap2,5s và hủy câu khi mất một frame là các vấn đề downstream: chúng làm bỏ/đứt câu sau khi đã có confirmation, **không giải thích trực tiếp0 confirmed tracks**.

## Thay đổi cuối

- Worker camera/vehicle giữ CameraX/PixelCopy, YOLO26n và ObjectTracker. Một worker biển báo riêng sở hữu duy nhất model/tensor/native context, dùng chung cho camera và video; không dùng model từ thread khác.
- Camera bulk-copy ba plane YUV vào buffer riêng, giữ position/limit/rowStride/pixelStride; đóng `ImageProxy` trên camera owner. Sign worker đọc bytes riêng. RGB math, rotation và nearest sampling giữ nguyên. Video có một bitmap snapshot riêng, copy đúng kích thước trước khi cho PixelCopy tái sử dụng bitmap gốc. Tối đa một input sign in flight, không backlog. Shutdown sau khi camera writes đã drain, close model trên sign owner.
- Target mặc định5Hz, CPU4 threads, GPU-auto/CPU fallback. GPU sign trên S24 FE load được OpenCL nhưng compile thất bại với dynamic tensor69; không gọi CPU fallback là benchmark GPU thành công. YOLO26n GPU hoạt động thực.
- Decoder quét output theo channel liên tục, bỏ quét finite trùng. NaN/Infinity, score ngoài range và box lỗi vẫn bị lọc. Không đổi input640, weights, NMS0,45 hoặc82 IDs/labels.
- Gate cuối: mỗi quan sát≥0,55, **hai quan sát**, span≥200ms, trung bình hai score≥0,70. Chờ bằng chứng mới khi gap>750ms; giữ identity qua occlusion ngắn tới3s. Ghép cùng class theo IoU/center/scale và dự đoán chuyển động; chỉ công bố box **vừa được quan sát**, không xuất box ngoại suy.
- Không reset hit chỉ vì một frame trống. Nhãn mâu thuẫn, out-of-order/session cũ, stale input bị loại. Bộ nhớ plane, bitmap và tensor tái sử dụng có ownership rõ.
- Chống đọc lặp theo track, bỏ khóa cả class60s. Cùng class ở vị trí/track mới được đọc. `onStart` mới đánh dấu đã đọc; xóa re-offer xảy ra trong khoảng REQUEST→START để không xếp lại cùng ID.
- Gap750ms sau DONE. Đọc tên ngắn, bỏ tiền tố. Không cắt utterance đang đọc chỉ vì frame sau không có biển. OFF/source/seek/pause đóng phiên và hủy active/pending; timeout/error engine vẫn fail closed.
- Raw overlay chỉ bật bằng debug flag, nhãn `RAW`, màu riêng và storage riêng; không đưa raw vào speech hoặc confirmed count.

```mermaid
flowchart LR
  C[CameraX / PixelCopy] --> V[Vehicle worker: YOLO26n + ObjectTracker]
  C --> B[Owned YUV planes / owned video bitmap]
  B --> S[Sign owner: one native call in flight]
  S --> R[Raw metrics]
  R --> T[Tracking + confidence consensus]
  T --> Q[Track queue]
  Q --> A[Offline TTS START / DONE]
```

GPS, YOLO26n, ObjectTracker và LaneDetector activation không bị sửa. Class54/55 vẫn có trong82 outputs nhưng không đọc trạng thái đèn, như checkpoint. Không phát hướng dẫn áp dụng cho xe/làn, không điều khiển xe, không train/tải model mới, không dùng API trả phí, không thêm INTERNET.

## Confidence / confirmation trước khi chọn

605 inference ONNX thật trên toàn bộ video ở media-time5Hz được replay qua production Kotlin tracker và snapshot tracker checkpoint. Không gọi replay này là Android FPS hoặc inference mới. GT thủ công chỉ gồm sáu lượt biển cấm đi ngược chiều và một tập nhãn sai đã review; **không phải mAP hay ground truth đầy đủ82 lớp**. Xem [video-review.json](video-review.json), [matrix-summary.json](output/matrix-summary.json).

| Cấu hình | Event đúng tìm được/6 | Track nhãn sai đã review | Track chưa có GT rõ |
|---|---:|---:|---:|
{grid_table}

Các hàng0,35/0,40/0,45/0,55 ×2/3 dùng gate score đơn để so trực tiếp; hàng candidate/production thêm mean0,70. Chọn0,55+2+mean0,70 vì giảm chờ nhưng không tăng nhãn sai đã review trong tập nhỏ này; hai track chưa rõ không được tính là đúng. Không chỉ hạ threshold để tạo thêm speech.

Đã thử thêm hysteresis: một peak≥0,75 cùng một quan sát hỗ trợ thấp hơn. Nó thêm nhầm bảng quảng cáo thành bus stop và không giải quyết đủ các replay raw từ S24 FE; **không chọn làm mặc định**. Chuyển sang giải quyết throughput/ownership thay vì ép đọc. Kết quả host và bốn replay native được giữ trong các thư mục `hysteresis-*`.

## S24 FE trước/sau

Model/backend, target và actual được giữ riêng. Các cửa sổ theo thứ tự cố định, không kiểm soát nhiệt độ/ambient hay randomize; không suy riêng tác dụng của từng biến từ toàn bộ chênh lệch. So sánh worker chung/riêng GPU+CPU là đối chứng gần hơn. Vehicle FPS cũng được báo cáo, không che tradeoff của phiên bản trung gian.

| Profile | Sign FPS thực | Vehicle FPS thực | Pipeline p50/p95 ms | Unique confirmed | START/DONE |
|---|---:|---:|---:|---:|---:|
{runtime_table}

Hai biển cùng class0, track khác nhau cách nhau khoảng14s đã có START/DONE ở `phone-final5-awake`, chứng minh bỏ class cooldown60s; không lấy đó làm bằng chứng mọi ID ngoài thực tế đều đúng. Lượt worker riêng cũng giữ inference phương tiện đều thay vì buộc chờ sign.

### Thời gian xuất hiện → raw → confirmation → START

Đơn vịms của media source. Onset là khoảng ước lượng review thô, không phải first-visible ground truth từng frame. Thời điểm publication/START quy đổi từ MediaPlayer position và monotonic clock, không phải decoder PTS hoặc audio first-sample. Chỉ lấy phiên video đầu tiên cho bảng; các vòng loop không được trộn vào thời gian source đầu.

| Event | Onset ước lượng | Raw sẵn sàng ước lượng | Confirmation | START |
|---|---|---:|---:|---:|
{chr(10).join(timing)}

`first_detection_to_start_ms` trong log là quan sát đầu được tracker nhận (trên gate), không đồng nghĩa frame raw đầu tiên0,25. Raw và tracking thời gian được giữ riêng ở [runtime-summary.json](output/runtime-summary.json).

## Cache audio và diagnostics

Thử TTS offline trực tiếp/cached WAV trên emulator đã ngắt mạng và khôi phục radio trong finally. Direct có START/DONE; prototype cache tạo WAV và có CACHE_HIT nhưng lượt hit không có START/DONE trong cửa sổ, bị cancellation khi đóng test. **Cache bị loại khỏi app cuối**, giữ code tham khảo ngoài source set trong `prototypes/`; không tuyên bố cache cải thiện startup. Bản prototype lưu là reference build, không tự nhận là byte-identical với mọi lượt exploratory.

Metrics mới: raw boxes/class/score; confidence rejection; invalid/duplicate rejection; tracking waiting, matched/new/expired IDs; consensus rejection; confirmed IDs/class và first-seen/confirmed elapsed times; stale/input dropped; queue cooldown rejection; REQUEST, START, DONE, CANCEL/reason. Tracking waiting bao gồm consensus rejection, không cộng chúng như các bucket độc lập. START đánh dấu thực từ engine, không đánh dấu lúc offer/request.

## Validation và phạm vi chứng minh

- JVM: **{tests['tests']-tests['skipped']} PASS, {tests['failures']} failure, {tests['errors']} error, {tests['skipped']} SKIP**. Skip là optional S2TLD traffic-light archive không được truyền vào task, không phải test sign bị bỏ qua. Bao gồm stride/buffer-position/owned-copy, di chuyển nhanh, occlusion, freshness/session, label changes, identity và REQUEST→START re-offer race.
- ARM64 + x86_64 `assembleDebug` thành công bằng JDK/SDK local, Gradle offline. Windows Unicode classpath cần alias ASCII tạm `P:`; lỗi môi trường ban đầu được giữ log, không gọi là test failure chức năng.
- Native fixture regression ba variants FP32/FP16/ONNX: **15TP/3FP/0FN** mỗi variant trên7 ảnh có nhãn,82 labels, ORT native maps xác minh. Không dùng ảnh lặp làm bằng chứng motion accuracy.
- Native video changing frames, live PixelCopy, camera YUV, OFF/ON/seek và default-OFF smoke có logs/report/screenshot trong output. Không coi `am start` hoặc MODEL_LOADED một mình là inference PASS. Lượt điện thoại Dozing được giữ như blocked/startup failed, không trộn thành FPS0 hay PASS.
- Profile emulator dưới áp lực RAM host có pipeline chậm/stale được giữ, không suy ra FPS S24. Gradle daemon được dừng trước phép đo runtime cuối. Full-MMR attempt bị dừng vì decoder quá chậm, không gắn nhãn completed.
- Native/Logcat kiểm FATAL EXCEPTION, fatal signal, ANR; health evidence đi kèm. Capture ảnh/log ở local; không publish video, camera screenshots, model weights, APK, signing keys hoặc `local.properties`.

APK cuối, ABI và hashes: [artifacts.json](output/artifacts.json). `signs691-arm64.apk` / `signs691-x86_64.apk` ở local output. Install-r giữ dữ liệu/certificate; không uninstall/clear data. Model/label hashes, critical-source guard và manifest permissions ghi riêng.

## Tái chạy

Từ repository root, dùng JDK17+, SDK37/Build-Tools36 đã cài. Key chỉ trỏ tới debug certificate local đang dùng, không chép vào repo.

```powershell
gradlew.bat --offline -PinternalVietnamSigns -PbenchmarkAbi=x86_64 testDebugUnitTest assembleDebug
gradlew.bat --offline -PinternalVietnamSigns -PbenchmarkAbi=arm64-v8a assembleDebug
python experiments/signs-6.9.1/run_harness.py --mode replay --run fresh-matrix --install
python experiments/signs-6.9.1/run_phone.py --serial <authorized-adb-serial> --source video --fps 5 --seconds 900 --voice --install --run fresh-soak
python experiments/signs-6.9.1/summarize.py
```

Physical helper yêu cầu serial explicit, kiểm đúng SM-S721B/ARM64/API37, không chọn thiết bị khác làm fallback, không đổi radio điện thoại. Emulator luôn `emulator-5554`. Xem [PROGRESS.md](PROGRESS.md) và các run JSON để phân biệt APK/candidate/profile; không relabel exploratory runs thành final artifacts.
'''
(ROOT/'REPORT.md').write_text(text,encoding='utf-8')
print('Wrote REPORT.md from completed measurements')
