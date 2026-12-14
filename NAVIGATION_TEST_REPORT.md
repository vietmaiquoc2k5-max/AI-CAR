# Phase 7.4 — Kiểm thử Android

## Kết quả có bằng chứng

| Kiểm tra | Kết quả |
| --- | --- |
| Unit tests / build hai ABI / Lint | 29 tests, 0 failures; build đạt; Lint 0 errors, 74 warnings |
| S24 online public fixtures | 30/30 có route geometry + distance/duration + maneuver thật; có HCM, Hà Nội, Đà Nẵng, Nha Trang, HCM–Biên Hòa, HCM–Vũng Tàu |
| S24 BRouter feasibility | 30/30 tính được tuyến; carMode/restrictions bật; **không thông qua gate operational offline** |
| Online search | 3 truy vấn công khai có kết quả; lặp query cache không thêm HTTP; UI sản phẩm có kết quả thật |
| Route trên offline basemap | Đạt native source feature và ảnh UI portrait S24; emulator xác minh ảnh ngang/dọc. S24 giữ geometry khi yêu cầu xoay nhưng ảnh ngang không hợp lệ, không dùng làm bằng chứng UI ngang |
| Network loss / recovery | Emulator tắt Wi-Fi + mobile theo consent, route giữ nguyên; khôi phục cả hai trạng thái ban đầu=True |
| OFFLINE routing | Không gọi online provider; không có graph operational thì báo unavailable, không tạo đường thẳng |
| Hủy tác vụ đang chờ / thu hồi consent | Ticket cũ không gọi HTTP dù gate được bật lại; generation guard trước worker và trước network call |
| GPS yếu/cũ / off-route | Unit fixtures và replay trên route thật; nhiều fix, hướng/accuracy, cooldown, không xác nhận từ một mẫu; chưa phải lái xe |
| Recalculation | Public moved-start OSRM request thật thành công=True; không phải GPS-triggered reroute field test |
| Product UI | Tính tuyến từ hai điểm công khai, hiển thị maneuver/ETA, tìm online, thu hồi consent giữ route, process restore preview-only=True |
| Cancel | Xóa route khỏi state/source; không tự ghi CSV hoặc bắt đầu dẫn đường sau restore |
| Dữ liệu cũ | S24 3 / emulator 11 tệp hash không đổi; không uninstall/clear data |
| Foreground ổn định | 907.2 giây, 0 crash/ANR, restart=False; không phải sustained driving/navigation |

## TTS tiếng Việt

Emulator đã ngắt mạng thật: voice network-required=false, synthesis_completed=
True, 107306 byte âm thanh. Đây là
probe tổng hợp file, không phát loa; chưa xác nhận nghe rõ maneuver khi lái xe.
S24 voice khai báo offline, synthesis_completed=True,
107292 byte **khi máy vẫn có mạng**; chưa xác minh offline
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
