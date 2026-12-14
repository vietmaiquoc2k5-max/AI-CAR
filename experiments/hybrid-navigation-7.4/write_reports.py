"""Generate handoff reports from measured final JSON; no estimated results or private coordinates."""
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parent
REPO=ROOT.parent.parent

def read(name): return json.loads((ROOT/'output'/name).read_text('utf-8'))
def write(name,text): (REPO/name).write_text(text.strip()+'\n',encoding='utf-8')

def main():
    bench=read('benchmark.json'); phone=bench['phone']; routes=bench['routing']['phone']
    tests=read('navigation-phone.json'); emulator=read('navigation-emulator.json'); ui=read('phone-ui.json')
    arm=read('build-arm64-v8a.json'); x86=read('build-x86_64.json'); inputs=read('brouter-inputs.json')
    assert tests['tested_apk_sha256']==arm['sha256'] and emulator['tested_apk_sha256']==x86['sha256']
    assert read('installed-phone.json')['installed_apk_sha256']==arm['sha256']
    assert phone['app_crash_anr_events']==0 and not phone['fatal_exception']
    assert not phone['process_restarted'] and phone['logging_active_samples']==0 and phone['previous_data_hashes_preserved'] is True
    assert phone['duration_seconds']>=900 and phone['samples']>0 and phone['foreground_samples']==phone['samples'], 'Do not claim 15-minute foreground stability without complete observations'
    assert phone['fresh_diagnostic_samples']==phone['samples'], 'Do not accept stale app status as stability evidence'
    assert emulator.get('network_validated_during_loss') is False and emulator.get('network_validated_after_restore') is True
    assert emulator.get('network_settings_restored') is True
    assert tests.get('cancelled_queued_generation_zero_http') is True and emulator.get('cancelled_queued_generation_zero_http') is True
    assert all(row['car_mode'] and row['turn_restrictions_enabled'] for row in tests['offline_feasibility_routes'])
    on=routes['online_routes']; off=routes['offline_feasibility_routes']
    write('HYBRID_NAVIGATION_REPORT.md',f'''
# Phase 7.4 — Kết quả Hybrid Navigation

Đã nâng cấp trực tiếp `experiments/traffic-database-7.2/android`, package
`com.aidrive.gpspilot72`, version 3 / 7.4-navigation; cài cập nhật S24 FE bằng
`install -r` với debug key hiện có. Không tạo app mới, không sửa app AI-CAR chính.

## Hoàn thành và đã chạy

- Tìm online Việt Nam qua Nominatim khi bấm nút và đồng ý; cache, giới hạn request,
  endpoint tự host; giữ FTS5 offline 60.542 mục, tọa độ, lịch sử và yêu thích.
- Tuyến ô tô OSRM thật: điểm xuất phát chọn hoặc GPS mới, đích từ map/tìm kiếm,
  geometry xanh, marker hai đầu, zoom toàn tuyến, chiều dài, thời gian, danh sách
  maneuver/tên đường và tuyến thay thế nếu engine trả về. ETA theo mô hình tốc độ,
  không phải giao thông thời gian thực. Endpoint HTTPS cấu hình được, không API key.
- Disclosure/consent riêng cho từ khóa và hai điểm route/GPS reroute; thu hồi
  được. Không upload CSV/lịch sử. Test tự động chỉ gửi public planning fixtures.
  Generation ticket được chụp trước khi xếp hàng; tác vụ đã hủy không được gửi HTTP
  sau khi một yêu cầu mới bật lại mạng. Test stale route/search ticket xác nhận 0 HTTP.
- Nguồn bản đồ và định tuyến tách biệt; giữ tuyến online trên map offline,
  giữ camera/route khi đổi style hoặc mất mạng. OFFLINE routing không gọi mạng;
  graph chưa đạt kiểm chứng sẽ báo rõ. Không có fallback offline vận hành.
- Chế độ theo tuyến **thử nghiệm** có maneuver từ engine, tiến độ/khoảng cách/
  thời gian còn lại/giờ đến theo mô hình khi nhiều GPS fix được xác nhận; stale,
  weak và ambiguous GPS tạm dừng hướng dẫn. Lệch tuyến cần nhiều mẫu di chuyển,
  cooldown 30 giây; giữ tuyến cũ đến khi có tuyến mới. Chưa kiểm chứng lái xe.
- Khôi phục local session chỉ là preview; không tự bắt đầu dẫn đường hoặc ghi CSV.
  Rời app tạm dừng theo tuyến. TTS tự động luôn tắt; có probe thủ công tiếng Việt.

## Kết quả thiết bị

Build ARM64/x86_64, **{arm['unit_tests']} unit tests**, Lint
{bench['lint']['errors']} errors / {bench['lint']['warnings']} warnings.
S24 FE ARM64/API 37: **{on['available']}/{on['attempted']} tuyến online** và
**{off['available']}/{off['attempted']} tuyến BRouter feasibility** có geometry thật.
Đây là availability/engine smoke test, không phải PASS về pháp lý từng đường/rẽ.
UI sản phẩm đã tự nhập public origin/destination, tính tuyến, mở maneuver, tìm
online, thu hồi consent và restart để kiểm restore preview-only. Không gửi GPS
phone tới router. {tests['old_files_hashed']} tệp DB/CSV cũ giữ hash.

Quan sát APK cuối {phone['duration_seconds']} giây, {phone['samples']} mẫu;
{phone['app_crash_anr_events']} crash/ANR, fatal={phone['fatal_exception']},
restart={phone['process_restarted']}, ghi tự động={phone['logging_active_samples']} mẫu.
Đây là foreground map/route preview có GPS subscription, không phải lái xe liên tục.
Lượt quan sát ghi nhận {phone.get('gps_callback_count_end')} callback GPS mới;
không dùng lượt đo này để xác nhận theo xe hoặc GPS thực địa.

## Giới hạn và GO / NO-GO

**GO xem trước tuyến online và thử nghiệm replay có kiểm soát. NO-GO dẫn đường ô tô
vận hành, TTS tự động hoặc tích hợp app chính.**
BRouter 1.7.10 đã chạy trên ARM64 nhưng conditional/vehicle restrictions và maneuver
chưa đạt gate; engine/graph chỉ nằm trong APK test, không có trong APK sản phẩm.
Valhalla 3.7.0 là ứng viên tiếp theo, chưa có JNI/graph Android được chứng minh.
Map offline vẫn chỉ là vùng đô thị TP.HCM 7.3; không có routing graph vận hành,
gói 34 tỉnh/liên vùng hoặc offline toàn Việt Nam. Chưa có oracle cấm rẽ/cấm quay
đầu/access theo giờ, lane/level map matching, reroute thực địa hoặc accuracy maneuver
được ground truth xác nhận. Không tuyên bố 60 FPS hay ETA traffic trực tiếp.

## APK cục bộ, không commit

| ABI | Byte | SHA-256 |
| --- | ---: | --- |
| ARM64 | {arm['bytes']:,} | `{arm['sha256']}` |
| x86_64 | {x86['bytes']:,} | `{x86['sha256']}` |

Đường dẫn `experiments/hybrid-navigation-7.4/output/ai-car-hybrid-7.4-<ABI>-debug.apk`.
SHA APK trên hai thiết bị đã đối chiếu với build. DEX hai ABI giống nhau; map/search
ZIP và traffic DB giữ hash Phase 7.3. Main app/models/CameraX/tracker, DB 7.0/7.1,
trip cũ và lane pause giữ nguyên. YOLOX dirty có trước không đưa vào commit.

[Build/sử dụng](experiments/hybrid-navigation-7.4/README.md) ·
[Engine/nguồn/điều khoản](ROUTING_ENGINE_EVALUATION.md) ·
[Kiểm thử](NAVIGATION_TEST_REPORT.md) · [Benchmark](ROUTING_BENCHMARK.md).
''')
    write('ROUTING_BENCHMARK.md',f'''
# Phase 7.4 — Số đo thực tế

S24 FE SM-S721B, ARM64/API 37, APK `{arm['sha256']}`.
Chỉ tập public fixtures nhỏ, một client API mỗi lần, không load test.

| Phép đo | Số mẫu thành công | Min / median / p95 / max (ms) |
| --- | ---: | --- |
| OSRM online, thời gian execute + đọc body | {on['available']}/{on['attempted']} | {on['min_ms']} / {on['median_ms']} / {on['p95_ms']} / {on['max_ms']} |
| BRouter test-only, khởi tạo + tính tuyến | {off['available']}/{off['attempted']} | {off['min_ms']} / {off['median_ms']} / {off['p95_ms']} / {off['max_ms']} |

p95 dùng nearest-rank. Online timing gồm mạng/dịch vụ, không gồm khoảng chờ rate
limiter và không phải phép đo server CPU. UI end-to-end một tuyến ghi nhận
{ui.get('route_ms')} ms; phép tính lại từ public điểm đã di chuyển trên tuyến
{routes['public_fixture_recalculation_ms']} ms. Đây không phải reroute do GPS lái xe.
30 offline thử nghiệm gồm 25 cặp HCM và 5 lượt lặp; không có 30 oracle pháp lý.

- Graph `{inputs['graph']}`: {inputs['graph_bytes']:,} byte;
  SHA `{inputs['graph_sha256']}`. Biên dịch core JAR {inputs['jar_bytes']:,} byte;
  engine và graph không đóng trong APK sản phẩm.
- PSS process test sau các truy vấn BRouter: đỉnh snapshot
  {routes['offline_test_process_pss_after_queries_peak_mib']} MiB. Không phải memory
  peak trong query hoặc chi phí cộng thêm của engine trong UI MapLibre.
- APK ARM64 {arm['bytes']:,} byte; x86_64 {x86['bytes']:,} byte.
- Quan sát foreground phone {phone['duration_seconds']} giây / {phone['samples']} mẫu,
  {phone['foreground_samples']} mẫu ActivityManager foreground. PSS sampled
  {phone['pss_min_mib']}–{phone['pss_peak_mib']} MiB.
- HWUI {phone.get('hwui_total_frames')} frames, {phone.get('hwui_janky_frames')} janky;
  p50/p95 {phone.get('hwui_p50_ms')}/{phone.get('hwui_p95_ms')} ms. **Không phải FPS GPU MapLibre**.
- Activity launch first frame {phone.get('activity_launch_first_frame_ms')} ms,
  không phải map/DB sẵn sàng. Pin cuối {phone.get('battery_level_percent')}%,
  USB powered {phone.get('usb_powered_at_end')}, nhiệt độ pin
  {phone.get('battery_temperature_tenths_c')} phần mười °C,
  thermal status cuối {phone.get('android_thermal_status_at_end')}.
- Heartbeat mới ở {phone.get('fresh_diagnostic_samples')}/{phone['samples']} mẫu;
  độ tuổi diagnostic tối đa {phone.get('max_diagnostic_age_seconds')} giây.

Không suy ra thời lượng pin, memory leak, GPU FPS, nhiệt đường dài hoặc độ đúng
ETA từ quan sát ngắn. Không có driving ground truth. Emulator SwiftShader là
software rendering trên host; không so hiệu năng với S24 FE.
Nguồn: `experiments/hybrid-navigation-7.4/output/benchmark.json`, navigation-phone.json,
build/audit JSON. Raw gfxinfo/meminfo/battery/thermal nằm ignored private.
''')
    voice=emulator.get('vietnamese_voice',{}); phone_voice=tests.get('vietnamese_voice',{})
    write('NAVIGATION_TEST_REPORT.md',f'''
# Phase 7.4 — Kiểm thử Android

## Kết quả có bằng chứng

| Kiểm tra | Kết quả |
| --- | --- |
| Unit tests / build hai ABI / Lint | {arm['unit_tests']} tests, 0 failures; build đạt; Lint {bench['lint']['errors']} errors, {bench['lint']['warnings']} warnings |
| S24 online public fixtures | {on['available']}/{on['attempted']} có route geometry + distance/duration + maneuver thật; có HCM, Hà Nội, Đà Nẵng, Nha Trang, HCM–Biên Hòa, HCM–Vũng Tàu |
| S24 BRouter feasibility | {off['available']}/{off['attempted']} tính được tuyến; carMode/restrictions bật; **không thông qua gate operational offline** |
| Online search | 3 truy vấn công khai có kết quả; lặp query cache không thêm HTTP; UI sản phẩm có kết quả thật |
| Route trên offline basemap | Đạt native source feature và ảnh UI portrait S24; emulator xác minh ảnh ngang/dọc. S24 giữ geometry khi yêu cầu xoay nhưng ảnh ngang không hợp lệ, không dùng làm bằng chứng UI ngang |
| Network loss / recovery | Emulator tắt Wi-Fi + mobile theo consent, route giữ nguyên; khôi phục cả hai trạng thái ban đầu={emulator.get('network_settings_restored')} |
| OFFLINE routing | Không gọi online provider; không có graph operational thì báo unavailable, không tạo đường thẳng |
| Hủy tác vụ đang chờ / thu hồi consent | Ticket cũ không gọi HTTP dù gate được bật lại; generation guard trước worker và trước network call |
| GPS yếu/cũ / off-route | Unit fixtures và replay trên route thật; nhiều fix, hướng/accuracy, cooldown, không xác nhận từ một mẫu; chưa phải lái xe |
| Recalculation | Public moved-start OSRM request thật thành công={tests.get('public_fixture_recalculation_available')}; không phải GPS-triggered reroute field test |
| Product UI | Tính tuyến từ hai điểm công khai, hiển thị maneuver/ETA, tìm online, thu hồi consent giữ route, process restore preview-only={ui.get('process_restore_preview_only')} |
| Cancel | Xóa route khỏi state/source; không tự ghi CSV hoặc bắt đầu dẫn đường sau restore |
| Dữ liệu cũ | S24 {tests['old_files_hashed']} / emulator {emulator['old_files_hashed']} tệp hash không đổi; không uninstall/clear data |
| Foreground ổn định | {phone['duration_seconds']} giây, {phone['app_crash_anr_events']} crash/ANR, restart={phone['process_restarted']}; không phải sustained driving/navigation |

## TTS tiếng Việt

Emulator đã ngắt mạng thật: voice network-required=false, synthesis_completed=
{voice.get('synthesis_completed')}, {voice.get('audio_bytes')} byte âm thanh. Đây là
probe tổng hợp file, không phát loa; chưa xác nhận nghe rõ maneuver khi lái xe.
S24 voice khai báo offline, synthesis_completed={phone_voice.get('synthesis_completed')},
{phone_voice.get('audio_bytes')} byte **khi máy vẫn có mạng**; chưa xác minh offline
bằng ngắt mạng phone. Không tự tải voice/đổi cài đặt hệ thống.
UI thử thủ công có volume, mute, audio focus và stop/shutdown; automatic navigation
speech luôn tắt. Audio focus trong tình huống có cuộc gọi/nhạc chưa kiểm chứng.

## Những kiểm tra chưa được coi PASS

Đường một chiều/cấm rẽ/cấm quay đầu/access/conditional, cao tốc/quốc lộ/đường gom,
cầu vượt/hầm và đúng level chưa có bộ oracle theo OSM IDs, thời điểm và biển thực địa.
Hai tuyến liên tỉnh có geometry thật không tự chứng minh mọi loại đường trong tuyến
đã hợp lệ. Chưa có tỷ lệ maneuver đúng hoặc map matching khác tầng được đo.
GPS field drive, arrival, GPS-triggered reroute, navigation qua mạng chập chờn trong
xe và voice maneuver thực tế chưa được kiểm chứng. UI begin thử nghiệm không làm
cho những gate này thành PASS. Offline fallback routing/liên vùng chưa khả dụng.

## Tái lập và riêng tư

Lệnh trong [README](experiments/hybrid-navigation-7.4/README.md). Runner yêu cầu
`allow_public_fixture_requests=true`; cờ đổi mạng chỉ cho emulator. Không tiêm GPS
vào LocationManager. Source/geometry fixture công khai tách biệt với GPS thật.
Phone/emulator APK được hash trên thiết bị; báo cáo nhỏ không có serial, tọa độ GPS,
road/speed/trip contents. Raw screenshot/log/UI XML giữ ignored private, không commit.
''')
    print('Generated HYBRID_NAVIGATION_REPORT.md, ROUTING_BENCHMARK.md, NAVIGATION_TEST_REPORT.md from final measured JSON')

if __name__=='__main__': main()
