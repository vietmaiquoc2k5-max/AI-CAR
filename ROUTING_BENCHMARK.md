# Phase 7.4 — Số đo thực tế

S24 FE SM-S721B, ARM64/API 37, APK `e4ff0a0c1393b3ffbc2102ce70eb4c0bca49842142093f93d2b98451a4051d69`.
Chỉ tập public fixtures nhỏ, một client API mỗi lần, không load test.

| Phép đo | Số mẫu thành công | Min / median / p95 / max (ms) |
| --- | ---: | --- |
| OSRM online, thời gian execute + đọc body | 30/30 | 195 / 250.0 / 522 / 1709 |
| BRouter test-only, khởi tạo + tính tuyến | 30/30 | 119 / 483.0 / 981 / 988 |

p95 dùng nearest-rank. Online timing gồm mạng/dịch vụ, không gồm khoảng chờ rate
limiter và không phải phép đo server CPU. UI end-to-end một tuyến ghi nhận
837 ms; phép tính lại từ public điểm đã di chuyển trên tuyến
266 ms. Đây không phải reroute do GPS lái xe.
30 offline thử nghiệm gồm 25 cặp HCM và 5 lượt lặp; không có 30 oracle pháp lý.

- Graph `E105_N10.rd5`: 36,005,066 byte;
  SHA `875b1afcb7ee5c1f77d239c9743f2f5fb59179a08a68c6c867a2f6ce3bf66470`. Biên dịch core JAR 264,843 byte;
  engine và graph không đóng trong APK sản phẩm.
- PSS process test sau các truy vấn BRouter: đỉnh snapshot
  68.25 MiB. Không phải memory
  peak trong query hoặc chi phí cộng thêm của engine trong UI MapLibre.
- APK ARM64 103,390,030 byte; x86_64 103,713,984 byte.
- Quan sát foreground phone 907.2 giây / 174 mẫu,
  174 mẫu ActivityManager foreground. PSS sampled
  152.55–222.72 MiB.
- HWUI 1753 frames, 55 janky;
  p50/p95 5/11 ms. **Không phải FPS GPU MapLibre**.
- Activity launch first frame 337 ms,
  không phải map/DB sẵn sàng. Pin cuối 100%,
  USB powered True, nhiệt độ pin
  381 phần mười °C,
  thermal status cuối 0.
- Heartbeat mới ở 174/174 mẫu;
  độ tuổi diagnostic tối đa 0.648 giây.

Không suy ra thời lượng pin, memory leak, GPU FPS, nhiệt đường dài hoặc độ đúng
ETA từ quan sát ngắn. Không có driving ground truth. Emulator SwiftShader là
software rendering trên host; không so hiệu năng với S24 FE.
Nguồn: `experiments/hybrid-navigation-7.4/output/benchmark.json`, navigation-phone.json,
build/audit JSON. Raw gfxinfo/meminfo/battery/thermal nằm ignored private.
