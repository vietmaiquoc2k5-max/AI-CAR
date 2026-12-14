# Kiểm thử Android Phase 7.3

Project được nâng cấp tại `../traffic-database-7.2/android`, cùng application ID
`com.aidrive.gpspilot72`. Cả hai ABI chạy 13 unit tests, 0 failures;
`assembleDebug` và `lintDebug` thành công (0 errors, 34 warnings).

| Kiểm tra | Bằng chứng | Kết quả / phạm vi |
| --- | --- | --- |
| Native MapLibre + SQLite | App thực sự render OSM và chạy native FTS5 | PASS emulator x86_64 và S24 FE ARM64 |
| Online | Render viewport TP.HCM, Hà Nội, Khánh Hòa trên emulator; UI online S24 | PASS tại các viewport đã thử; không kiểm từng tỉnh |
| Offline | 8902 feature đường trong viewport test; ảnh thật S24 | PASS trong bbox gói đô thị |
| Ngoài gói | UI S24 báo ngoài vùng, không tạo dữ liệu thay thế | True |
| OFFLINE HTTP | Hai cửa sổ 8 giây emulator và UI S24 | 0 request ngoài qua HTTP client |
| Giữ camera | So sánh target/zoom/bearing sau đổi nguồn | True |
| AUTO khi mất mạng hoàn toàn | Tạm tắt Wi-Fi + mobile data emulator với đồng ý | True |
| Phục hồi / khôi phục cài đặt | AUTO về online; cả hai trạng thái mạng gốc được trả lại | True / True |
| Theme/orientation | Dark offline + portrait/landscape emulator; theme/zoom S24 | PASS các thao tác đã thử; landscape S24 chưa kiểm trực tiếp |
| Tìm tên | FTS5 native 60,542 mục, có dấu/không dấu tương đương | True; UI S24 36 ms một truy vấn |
| Gói lỗi | Schema/path/checksum sai bị từ chối, gói cũ giữ nguyên | PASS |
| Ghi/dừng / SAF export | Emulator thao tác chủ động; mở/hủy SAF, không tự ghi lại | True / True |
| Dữ liệu cũ | Hash DB/CSV trước và sau | True trên S24; emulator giữ DB/CSV cũ |

S24 có quyền fine location, GPS provider bật và đã subscribe. Lượt cuối ghi nhận
2 callback GPS; có mẫu fresh/non-mock ở cả trạng
thái basemap OFFLINE và ONLINE. Không công bố tọa độ. **Chưa kiểm chứng độ chính xác
marker/follow bằng ground truth chạy xe, map matching, giới hạn tốc độ ngoài đường
hoặc dẫn đường.** Vị trí emulator
và viewport tìm kiếm không được coi là bằng chứng GPS thực địa. S24 không bị đổi
mạng, GPS hệ thống, quyền nền, hoặc tự bắt đầu ghi hành trình.

APK đang cài được đối chiếu hash với bản build qua `installed-phone.json` và
`installed-emulator.json`. Không uninstall/clear data. Bản cập nhật sai key đầu
tiên bị Android từ chối; sau đó dùng đúng key Phase 7.2, dữ liệu được giữ nguyên.

Nguồn kết quả: `output/android-network-loss.json`, `android-map-search.json`,
`phone-ui.json`, `android-phone.json`, `installed-*.json`, `build-*.json`.
Ảnh, Logcat, gfxinfo, meminfo, thermal/battery và hash đường dẫn dữ liệu ở
`output/private/`, không đưa lên Git. CSV không được thu thập hoặc công bố.
