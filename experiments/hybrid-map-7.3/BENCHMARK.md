# Benchmark Phase 7.3

| S24 FE / SM-S721B, ARM64, API 37 | Giá trị quan sát |
| --- | ---: |
| Thời lượng báo cáo | 911.3 giây |
| Mẫu foreground | 173 / 173 |
| Sự kiện crash/ANR · FATAL · restart tiến trình | 0 / False / False |
| PSS nhỏ nhất / lớn nhất trong mẫu | 112.35 / 380.82 MiB |
| HWUI frame / frame jank | 2534 / 778 |
| HWUI p50 / p95 | 7 / 26 ms |
| Activity launch đến first frame | 693 ms |
| Nhiệt độ pin cuối lượt (đơn vị 0.1°C) | 390 |
| Pin / USB powered cuối lượt | 100% / True |
| Android thermal status cuối lượt | 0 |
| Một truy vấn tên offline qua UI | 36 ms |

Số đo bao gồm thao tác mode, theme, tìm kiếm, bàn phím/dialog và thời gian idle.
Nguồn cờ foreground của lượt S24: App diagnostic snapshots;
đây là quan sát lấy mẫu, không phải trace liên tục mọi chuyển Activity.
HWUI **không phải FPS GPU của MapLibre GL**; chưa xác nhận mục tiêu 60 FPS.
Activity first-frame cũng không phải thời điểm toàn bộ tile đã tải xong. Callback
style-load trong app chỉ đo khâu style; chưa có đo end-to-end cold map hoặc mọi
chuyển nguồn. CPU/GPU utilization và năng lượng pin đường dài chưa đo đáng tin cậy.
Thiết bị cắm USB; nhiệt độ/thermal là snapshot cuối, không phải đỉnh cả hành trình.

Emulator dùng SwiftShader trên host đang có tải build; số HWUI của emulator không
đại diện S24 FE. Không có kết luận field-drive hoặc chứng minh không leak bộ nhớ
từ một lượt foreground. PSS/jank cần tối ưu và đo riêng pan/zoom trước tích hợp app chính.

`output/benchmark.json` chứa số liệu redacted; raw nằm ở `output/private/`.
`benchmark-foundation.json` / `android-phone-foundation.json` lưu lượt foundation
trước khi bổ sung FTS5 (906.8 giây, không crash/ANR). Đối chiếu JSON của lượt cuối
với SHA APK trong `installed-phone.json`; không suy rộng số đo sang bản build khác.
