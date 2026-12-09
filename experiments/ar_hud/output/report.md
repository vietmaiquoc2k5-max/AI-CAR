# Giai đoạn 1 — kiểm chứng AR HUD

- Thiết bị: emulator-5554, ABI x86_64, API 37; không cài lên thiết bị vật lý.
- Input: videotest/.mp4, 65,578,656 bytes, SHA-256 D967A3CA16E0DA46A457C527DC5207242DBD0EA50B6A2EE4B2A18B090314A613.
- Kết quả: MP4 chạy offline; YOLO26n inference thật, Logcat có detection Car/Person, box hợp lệ và track ID ổn định qua frame. Không tự tạo detection.
- Mẫu HUD lúc chạy: Video FPS 8, AI FPS 8, inference 58.3 ms; đây là ảnh chụp một thời điểm trên emulator.
- Tóm tắt xử lý video trong Logcat: 12-09 01:33:11.540 I/VideoAI_SUMMARY( 8429): frames=1062 wallAverageAiFps=8.8 p95ProcessingMs=107.0 idSwitchCandidates=47
- RAM process lúc lấy mẫu: TOTAL PSS:   130103            TOTAL RSS:   259592       TOTAL SWAP PSS:       35. Emulator không đại diện hiệu năng hoặc nhiệt trên điện thoại thật.
- Đã kiểm tra: dừng/tạm dừng video, cài đặt HUD, DBG riêng có FPS/AI FPS/latency. Khi video dừng, FPS về 0; khoảng cách vẫn “Chưa xác định”.
- Thanh điều khiển media Android mặc định đã bỏ để không che HUD.
- Crash/ANR matches trong Logcat hiện có: 0.
- Ảnh: hud-live-inference.png, hud-debug-paused.png. Log đã lọc: logcat.txt.
