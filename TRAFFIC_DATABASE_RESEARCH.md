# Phase 7.0 — Vietnam Traffic Database Research

Ngày nghiên cứu: 14/12/2026. Baseline: `9d5b04ce`, nhánh `main`.

**GO cho thử nghiệm GPS offline tiếp theo; NO-GO tích hợp cảnh báo giao thông vào app chính ở thời điểm này.**
Đã tải và xử lý toàn bộ bản trích Việt Nam của Geofabrik, tạo SQLite/RTree,
thống kê, bản đồ HTML và benchmark thực tế. Không sửa source Android, không xóa
module biển báo, không thay đổi camera/YOLO/tracking và không bật LaneDetector.

## Nguồn, giấy phép và quyền truy cập

| Nguồn | Kết quả thực tế | Giấy phép / quyết định |
| --- | --- | --- |
| [OSM qua Geofabrik Việt Nam](https://download.geofabrik.de/asia/vietnam.html) | Tải thành công 335,640,986 byte; MD5 khớp công bố | [ODbL 1.0](https://www.openstreetmap.org/copyright), © OpenStreetMap contributors; nguồn đường và điểm cảnh báo của DB |
| [OSM API — relation Khánh Hòa đầy đủ](https://api.openstreetmap.org/api/0.6/relation/1887959/full) | Khôi phục polygon bị thiếu khi lắp ghép từ PBF; kiểm tra timestamp từng đối tượng không mới hơn snapshot | Cùng dữ liệu OSM / ODbL; chỉ bổ sung ranh giới, không thêm điểm cảnh báo |
| [Mapillary geographic map features](https://help.mapillary.com/hc/en-us/articles/4407521157138-Downloading-map-data-via-the-Mapillary-web-app) | Có xuất GeoJSON qua UI đăng nhập, API/SDK cho vùng lớn; chưa có tài khoản/token trong phiên này | Theo Terms of Use, gồm điều khoản thương mại; chưa xác minh quyền phân phối lại offline, không nhập |
| [Mapillary Traffic Sign Dataset](https://www.mapillary.com/dataset/trafficsign) | Trang dataset và terms trả yêu cầu đăng nhập; đây là tập ảnh huấn luyện riêng với map features | [Bài báo](https://arxiv.org/abs/1909.04422) mô tả cung cấp cho nghiên cứu học thuật; không coi là kho biển GPS Việt Nam hay giấy phép thương mại |
| [VNOpenmap](https://vnopenmap.pro.vn/) | HTTP 403 trực tiếp; chỉ đọc thông tin website qua chỉ mục tìm kiếm | Chưa tìm được bulk dataset/giấy phép riêng cho điểm cảnh báo; không nhập, không lấy số quảng cáo làm số đo |
| [Cổng dữ liệu TP.HCM](https://data.hochiminhcity.gov.vn/) | Trang chính vào được; link công khai [opendata](https://opendata.hochiminhcity.gov.vn/) trả xác minh người dùng | Dừng ở challenge; chưa tải bộ camera hoặc xác minh license cấp dataset |
| [Cổng giao thông TP.HCM](https://www.giaothong.hochiminhcity.gov.vn/) | Có thông tin xem camera/biển tốc độ | Chưa xác minh bulk download và quyền tái phân phối; camera quan sát chưa chứng minh chức năng phạt nguội |
| [Cục CSGT](https://www.csgt.vn/), [VEC](https://www.duongcaotoc.com.vn/web/guest) | Đã tìm nguồn chính thức; chưa xác định gói quốc gia có GPS và license tái sử dụng | Tin tức, tra cứu vi phạm và lý trình km không tự chuyển thành điểm GPS |

[Thông tin Chính phủ về dữ liệu mở TP.HCM](https://tphcm.chinhphu.vn/nguoi-dan-duoc-tu-do-khai-thac-nhung-du-lieu-nao-cua-tphcm-101240806180006659.htm)
là đầu mối chính thức đáng tiếp tục cho dữ liệu vị trí camera. Không vượt CAPTCHA,
không giải mã APK, không dò endpoint riêng, không dùng API trả phí.
Giấy phép nền OSM trong VNOpenmap không tự cấp quyền lấy tập camera do ứng dụng đó biên tập.
Khi phân phối DB dẫn xuất OSM phải thực hiện attribution và nghĩa vụ ODbL áp dụng;
chưa trộn nguồn có giấy phép không rõ vào DB này.

## Snapshot và khả năng tái lập

- URL tải: `https://download.geofabrik.de/asia/vietnam-latest.osm.pbf`.
- Snapshot OSM: `2026-12-13T21:20:59Z`; HTTP Last-Modified: `Mon, 14 Dec 2026 00:18:01 GMT`.
- SHA-256: `fc36f230256fd4976afb099940aef5ae3c1879baf64dc5993f89847ecfa64c07`.
- MD5: `81a4a997e6a68ec2426c7ddccca68bd7` (bằng file `.md5` của Geofabrik).
- Thời gian trích xuất, tạo ranh giới và gán tỉnh: 1145.78 giây cho lần chạy hoàn tất.
- Khôi phục và gán lại ranh giới Khánh Hòa: 5.88 giây (không gồm thời gian tải API).
- SQLite: 2,199,117,824 byte = 2097.24 MiB.
- Đối tượng bỏ qua do hình học: `{}`;
  lỗi tạo polygon được callback báo: `[]`.

Lệnh và schema: [README thí nghiệm](experiments/traffic-database-7.0/README.md).
PBF/SQLite/HTML/log/ảnh giữ local trong thư mục thí nghiệm và bị Git ignore.
Chỉ code, tài liệu, JSON/CSV nhỏ được push. Không có token/API key trong kết quả.

## Số lượng thực tế toàn bản trích

| Đối tượng | Số lượng |
| --- | --- |
| roads | 2796752 |
| features | 276908 |
| relations | 4061 |
| provinces | 34 |


| Loại bằng chứng / tag | Số dòng |
| --- | --- |
| access_or_dimension | 79030 |
| barrier | 39821 |
| enforcement_unknown | 2 |
| give_way | 19 |
| oneway | 90849 |
| overtaking | 454 |
| speed_camera | 43 |
| speed_enforcement | 31 |
| speed_limit | 46907 |
| speed_limit_qualified | 6340 |
| stop | 11 |
| surveillance_unknown | 300 |
| traffic_sign | 812 |
| traffic_signals | 8251 |
| turn_restriction | 4038 |


Đây là **dòng bằng chứng tag**, không phải số biển vật lý. Có 221,868
đối tượng OSM khác nhau trong features; một đối tượng có nhiều tag có thể tạo nhiều dòng.
`access_or_dimension` bao gồm cả giá trị cho phép, không chỉ lệnh cấm.
Đường một chiều cần xem giá trị `yes/1/true/-1`; `oneway=no` được giữ như dữ liệu gốc.
`surveillance_unknown` không được gọi là camera phạt nguội hay camera tốc độ.
Camera tốc độ dạng node và relation enforcement có thể mô tả cùng thiết bị; không cộng
hai nhóm để tuyên bố số camera vật lý duy nhất. Không suy đoán chức năng từ sự tồn tại camera.

### Các nhóm yêu cầu

| Nhóm | Bằng chứng có trong snapshot |
| --- | --- |
| Giới hạn tốc độ | 46907 dòng maxspeed cơ bản; xem độ phủ chiều dài bên dưới |
| Camera tốc độ | 43 dòng highway=speed_camera; 31 dòng enforcement tốc độ |
| Camera vượt đèn đỏ | 0 dòng enforcement=traffic_signals; không đại diện toàn bộ phạt nguội |
| Enforcement chưa rõ loại | 2 |
| Cấm đi vào / cấm rẽ / quay đầu | {"stop": 3, "no_entry": 7, "no_left_turn": 1} |
| Hạn chế rẽ dạng relation/tag | {"no_left_turn": 959, "no_u_turn": 781, "no_right_turn": 577, "no_straight_on": 174, "no_left_turn @ (06:00-22:00)": 152, "no_right_turn @ (06:00-22:00)": 145, "no_straight_on @ (06:00-22:00)": 135, "only_straight_on": 65, "only_right_turn": 46, "no_u_turn @ (06:00-22:00)": 40, "no_left_turn @ (06:00-09:00,16:00-19:00)": 39, "no_right_turn @ (06:00-09:00,16:00-19:30)": 34, "no_left_turn @ (06:00-09:00,16:00-19:30)": 28, "no_left_turn @ (06:00-08:00,16:00-18:00)": 25, "no_straight_on @ (06:00-09:00,16:00-19:30)": 24, "only_left_turn": 22, "no_straight_on @ (Mo-Fr 16:00-19:30)": 22, "no_straight_on @ (Mo-Fr 06:00-09:00)": 21, "no_straight_on @ (Fr 19:00-23:59; Sa-Su 00:00-23:59)": 21, "no_straight_on @ (06:00-09:00,16:00-19:00)": 21, "no_u_turn @ (06:00-08:00,16:00-18:00)": 19, "no_right_turn @ (06:00-08:00,16:00-18:00)": 19, "no_left_turn @ (16:00-19:00)": 19, "no_straight_on @ (06:00-08:00,16:00-18:00)": 18, "no_left_turn @ (06:00-09:00,16:00-20:00)": 18, "no_right_turn @ (Fr 19:00-23:59; Sa-Su 00:00-23:59)": 17, "no_left_turn @ (06:00-08:00,16:00-19:00)": 15, "no_right_turn @ (06:00-09:00)": 13, "no_left_turn @ (16:00-19:30)": 12, "no_right_turn @ (06:00-09:00,16:00-19:00)": 11, "no_left_turn @ (Fr 19:00-23:59; Sa-Su 00:00-23:59)": 11, "no_u_turn @ (06:00-09:00,16:00-19:30)": 10, "no_u_turn @ (06:00-09:00,16:00-19:00)": 10, "no_right_turn @ (16:00-19:00)": 9, "no_straight_on @ (Fr-Su 18:00-23:59)": 8, "no_straight_on @ (06:00-08:00,16:00-20:00)": 8, "no_left_turn @ (06:00-20:00)": 8, "no_left_turn @ (06:00-08:00,16:00-20:00)": 8, "no_u_turn @ (06:00-09:00,16:00-20:00)": 7, "no_u_turn @ (06:00-08:00,16:00-19:00)": 7, "no_straight_on @ (15:00-17:00)": 7, "no_right_turn @ (Fr-Su 18:00-23:59)": 7, "no_right_turn @ (06:00-08:00,16:00-20:00)": 7, "no_left_turn @ (17:00-19:00)": 7, "no_left_turn @ (16:00-18:00)": 7, "no_u_turn @ (06:00-20:00)": 6, "no_straight_on @ (16:00-19:00)": 6, "no_right_turn @ (16:00-18:00)": 6, "no_left_turn @ (07:00-08:30, 16:00-18:30)": 6, "no_left_turn @ (06:00-09:00)": 6, "no_straight_on @ (06:30-19:30)": 5, "no_right_turn @ (22:00-05:00)": 5, "no_right_turn @ (16:00-19:30)": 5, "no_left_turn @ (Mo-Fr 06:00-09:00,16:00-19:30)": 5, "no_left_turn @ (Fr-Su 18:00-23:59)": 5, "no_left_turn @ (06:00-21:00)": 5, "no_left_turn @ (06:00-08:30,16:00-20:30)": 5, "only_u_turn": 4, "no_u_turn @ (16:00-19:00)": 4, "no_u_turn @ (06:00-09:00,16:00-18:00)": 4, "no_u_turn @ (05:00-20:00)": 4, "no_straight_on @ (22:00-05:00)": 4, "no_straight_on @ (06:00-08:00, 16:00-18:00)": 4, "no_right_turn @ (20:00-06:00,09:00-16:00)": 4, "no_right_turn @ (07:00-08:30, 16:00-18:30)": 4, "no_right_turn @ (06:00-08:00,11:00-13:00,16:00-18:00)": 4, "no_left_turn @ (06:30-19:30)": 4, "no_left_turn @ (06:00-08:00,11:00-13:00,16:00-18:00)": 4, "no_left_turn @ (06:00-08:00, 16:00-18:00)": 4, "no_straight_on @ (20:00-06:00,09:00-16:00)": 3, "no_straight_on @ (06:30-09:00,16:00-20:00)": 3, "no_straight_on @ (06:00-20:00)": 3, "no_straight_on @ (06:00-18:00)": 3, "no_straight_on @ (06:00-08:00,11:00-13:00,16:00-18:00)": 3, "no_straight_on @ (06:00-08:00, 15:30-17:00)": 3, "no_right_turn @ (Mo-Fr 06:00-07:00,16:00-17:00)": 3, "no_right_turn @ (Fr-Sa 18:30-23:59; Sa-Su 00:00-02:00)": 3, "no_right_turn @ (15:00-17:00)": 3, "no_right_turn @ (06:00-20:00)": 3, "no_right_turn @ (06:00-09:00; 16:00-19:30)": 3, "no_right_turn @ (06:00-09:00,16:00-20:00)": 3, "no_right_turn @ (06:00-08:30,16:00-20:30)": 3, "no_right_turn @ (06:00-08:30,16:00-18:30)": 3, "no_right_turn @ (06:00-08:00, 15:30-17:00)": 3, "no_left_turn @ 06:00-22:00": 3, "no_left_turn @ (16:00-20:00)": 3, "no_left_turn @ (15:00-17:00)": 3, "no_left_turn @ (07:00-08:00,17:00-18:00)": 3, "no_left_turn @ (06:30-08:30,16:00-18:00)": 3, "no_left_turn @ (06:00-09:00, 16:00-20:00)": 3, "no_left_turn @ (06:00-09:00, 16:00-19:00)": 3, "no_left_turn @ (06:00-08:00,17:00-20:00)": 3, "no_left_turn @ (06:00-08:00,16:30-18:30)": 3, "only_straight_on @ (height&gt;4)": 2, "only_right_turn @ (height &gt;4.1)": 2, "no_u_turn @ (17:00-19:00)": 2, "no_u_turn @ (15:00-18:00)": 2, "no_u_turn @ (06:30-08:30,16:30-18:30)": 2, "no_u_turn @ (06:00-21:00)": 2, "no_u_turn @ (06:00-15:00)": 2, "no_straight_on @ (Sa-Su 00:00-02:00,18:30-23:59)": 2, "no_straight_on @ (Fr-Su 18:30-23:59)": 2, "no_straight_on @ (Fr 19:00-23:59; Sa-Su 06:00-23:59)": 2, "no_straight_on @ (23:00-04:00)": 2, "no_straight_on @ (16:00-18:00)": 2, "no_straight_on @ (07:00-09:00,16:00-18:00)": 2, "no_straight_on @ (07:00-08:30, 16:00-18:30)": 2, "no_straight_on @ (07:00-08:00,17:00-18:00)": 2, "no_straight_on @ (06:00-19:00)": 2, "no_straight_on @ (06:00-09:00; 16:00-19:30)": 2, "no_straight_on @ (06:00-08:30,16:00-18:30)": 2, "no_straight_on @ (06:00-08:00,16:00-19:00)": 2, "no_straight_on @ (06:00-07:00,11:00-12:00,16:30-18:00)": 2, "no_straight_on @ (00:00-06:00,08:00-17:00,19:00-23:59)": 2, "no_right_turn @ (weight &gt; 7.5)": 2, "no_right_turn @ (Sa-Su 18:00-24:00)": 2, "no_right_turn @ (Mo-Su 06:00-09:00,16:00-19:00)": 2, "no_right_turn @ (Mo-Sa 06:00-07:00,11:00-12:00,16:30-18:00)": 2, "no_right_turn @ (16:00-22:00)": 2, "no_right_turn @ (06:30-09:00,16:00-20:00)": 2, "no_right_turn @ (06:00-18:00)": 2, "no_right_turn @ (06:00-09:00, 16:00-19:00)": 2, "no_right_turn @ (06:00-08:00,16:00-19:00)": 2, "no_right_turn @ (06:00-07:00,11:00-12:00,16:30-18:00)": 2, "no_right_turn @ (05:45-22:00)": 2, "no_left_turn @ (Sa-Su 00:00-02:00,18:30-23:59)": 2, "no_left_turn @ (Mo-Fr 06:00-07:00,16:00-17:00)": 2, "no_left_turn @ (Fr-Su 18:30-23:59)": 2, "no_left_turn @ (Fr-Sa 18:30-23:59; Sa-Su 00:00-02:00)": 2, "no_left_turn @ (22:00-05:00)": 2, "no_left_turn @ (16:00-22:00)": 2, "no_left_turn @ (15:00-18:00)": 2, "no_left_turn @ (06:30-08:30,16:30-19:30)": 2, "no_left_turn @ (06:30-08:30,16:30-18:30)": 2, "no_left_turn @ (06:00-08:30,16:30-18:00)": 2, "no_left_turn @ (06:00-08:30,16:00-18:30)": 2, "no_left_turn @ (06:00-08:00,16:30-19:30)": 2, "no_left_turn @ (06:00-08:00,11:00-13:00,16:30-18:00)": 2, "no_left_turn @ (06:00-08:00, 15:30-17:00)": 2, "only_straight_on @ (06:00-08:00,16:00-18:00)": 1, "only_right_turn @ (06:30-08:30,16:30-18:00)": 1, "only_right_turn @ (06:00-08:00,16:00-18:00)": 1, "only_right_turn @ (06:00-08:00,10:30-13:30,16:30-18:30)": 1, "no_u_turn @ (weight&gt;3.5)": 1, "no_u_turn @ (6:00-22:00)": 1, "no_u_turn @ (16:00-20:00)": 1, "no_u_turn @ (07:00-09:00,14:00-16:00)": 1, "no_u_turn @ (06:00-09:00,15:00-19:00)": 1, "no_u_turn @ (06:00-09:00, 16:00-19:00)": 1, "no_u_turn @ (06:00-09:00)": 1, "no_u_turn @ (06:00-08:00,16:30-18:30)": 1, "no_u_turn @ (06:00-08:00, 16:00-18:00)": 1, "no_straight_on @ (weight&gt;3.5)": 1, "no_straight_on @ (Mo-Sa 11:15-11:45,16:30-17:30)": 1, "no_straight_on @ (Mo-Fr 06:30-07:00, 10:30-11:00, 16:30-17:30)": 1, "no_straight_on @ (Fr-Sa 18:30-23:59; Sa-Su 00:00-02:00)": 1, "no_straight_on @ (Fr 18:00-23:59; Sa 00:00-23:59; Su 00:00-23:59)": 1, "no_straight_on @ (18:00-23:59, 00:00-03:00)": 1, "no_straight_on @ (17:00-20:00)": 1, "no_straight_on @ (16:30-19:00)": 1, "no_straight_on @ (16:00-22:00)": 1, "no_straight_on @ (16:00-20:00)": 1, "no_straight_on @ (11:00-13:00,16:00-18:00)": 1, "no_straight_on @ (11:00-12:00,17:00-18:00)": 1, "no_straight_on @ (08:30-10:30, 14:30-16:30)": 1, "no_straight_on @ (07:00-20:00)": 1, "no_straight_on @ (07:00-08:30,10:30-11:30,16:00-18:00)": 1, "no_straight_on @ (07:00-08:00,16:00-17:00)": 1, "no_straight_on @ (06:00-09:00,16:00-21:00)": 1, "no_straight_on @ (06:00-09:00, 16:00-20:00)": 1, "no_straight_on @ (06:00-09:00, 16:00-19:30)": 1, "no_straight_on @ (06:00-09:00, 16:00-19:00)": 1, "no_straight_on @ (06:00-08:00,16:30-18:30)": 1, "no_straight_on @ (05:45-22:00)": 1, "no_straight_on @ (05:00-22:00)": 1, "no_right_turn @ 06:00-22:00": 1, "no_right_turn @ (weight&gt;3.5)": 1, "no_right_turn @ (Sa-Su 00:00-02:00,18:30-23:59)": 1, "no_right_turn @ (Mo-Fr 06:30-07:00, 10:30-11:00, 16:30-17:30)": 1, "no_right_turn @ (Fr-Su 19:00-23:59)": 1, "no_right_turn @ (Fr-Su 18:30-23:59)": 1, "no_right_turn @ (Fr 19:00-23:59; Sa-Su 06:00-23:59)": 1, "no_right_turn @ (Fr 18:00-23:59; Sa 00:00-23:59; Su 00:00-23:59)": 1, "no_right_turn @ (21:00-06:00)": 1, "no_right_turn @ (20:00-06:00, 09:00-16:00)": 1, "no_right_turn @ (18:00-23:59, 00:00-03:00)": 1, "no_right_turn @ (17:00-20:00)": 1, "no_right_turn @ (17:00-19:00)": 1, "no_right_turn @ (17:00-18:00)": 1, "no_right_turn @ (16:30-19:30)": 1, "no_right_turn @ (16:30-19:00)": 1, "no_right_turn @ (16:00-20:00)": 1, "no_right_turn @ (11:00-12:00,17:00-18:00)": 1, "no_right_turn @ (08:30-10:30, 14:30-16:30)": 1, "no_right_turn @ (07:00-09:00,16:00-18:00)": 1, "no_right_turn @ (07:00-08:00,16:00-17:00)": 1, "no_right_turn @ (06:30-19:30)": 1, "no_right_turn @ (06:30-12:00)": 1, "no_right_turn @ (06:30-08:00)": 1, "no_right_turn @ (06:30-07:30,10:30-13:30,16:00-17:30)": 1, "no_right_turn @ (06:00-19:00)": 1, "no_right_turn @ (06:00-12:00,15:00-21:00)": 1, "no_right_turn @ (06:00-12:00, 15:00-21:00))": 1, "no_right_turn @ (06:00-09:00; 16:30-19:30)": 1, "no_right_turn @ (06:00-09:00, 16:00-20:00)": 1, "no_right_turn @ (06:00-09:00, 16:00-19:30)": 1, "no_right_turn @ (06:00-09:00, 16:00-19:00 )": 1, "no_right_turn @ (06:00-08:30; 16:00-19:00)": 1, "no_right_turn @ (06:00-08:30,16:30-18:00)": 1, "no_right_turn @ (06:00-08:30, 16:30-20:00)": 1, "no_right_turn @ (06:00-08:00; 16:00-18:00)": 1, "no_right_turn @ (06:00-08:00,16:30-18:30)": 1, "no_right_turn @ (06:00-08:00,10:00-14:00,16:00-18:00)": 1, "no_right_turn @ (06:00-07:30,11:00-12:30,16:30-18:30)": 1, "no_right_turn @ (06:00-07:30, 10:00-13:30, 16:00-17:30)": 1, "no_right_turn @ (06:00-07:00, 16:00-17:00)": 1, "no_right_turn @ (06:00-07:00, 10:00-12:30, 16:00-17:30)": 1, "no_right_turn @ (06:00-07:00, 10:00-11:30, 16:00-17:00)": 1, "no_right_turn @ (00:01-05:00,22:00-23:59)": 1, "no_right_turn @ (00:00-06:00,09:00-17:00,19:00-23:59)": 1, "no_left_turn @ 06:00-20:00": 1, "no_left_turn @ (weight &gt; 7.5)": 1, "no_left_turn @ (Mo-Sa 11:00-12:00,16:00-17:30)": 1, "no_left_turn @ (Mo-Fr 06:00-20:00)": 1, "no_left_turn @ (Mo-Fr 06:00-09:00)": 1, "no_left_turn @ (Fr 19:00-23:59; Sa-Su 06:00-23:59)": 1, "no_left_turn @ (Fr 18:00-23:59; Sa 00:00-23:59; Su 00:00-23:59)": 1, "no_left_turn @ (Fr 18:00-23:59, Sa-Su 00:00-23:59)": 1, "no_left_turn @ (6:00-9:00,16:00-19:30)": 1, "no_left_turn @ (6:00-22:00)": 1, "no_left_turn @ (23:00-05:00)": 1, "no_left_turn @ (21:00-06:00)": 1, "no_left_turn @ (20:00-06:00,09:00-16:00)": 1, "no_left_turn @ (19:00-23:59)": 1, "no_left_turn @ (18:00-23:59, 00:00-03:00)": 1, "no_left_turn @ (17:00-20:00)": 1, "no_left_turn @ (17:00-18:00)": 1, "no_left_turn @ (16:30-19:00)": 1, "no_left_turn @ (15:00-20:00)": 1, "no_left_turn @ (11:00-14:00,16:00-18:00)": 1, "no_left_turn @ (11:00-13:00,16:00-18:00)": 1, "no_left_turn @ (11:00-13:00, 16:00-18:00)": 1, "no_left_turn @ (11:00-12:00,17:00-18:00)": 1, "no_left_turn @ (10:00-12:00,16:00-18:00)": 1, "no_left_turn @ (07:00-09:00,16:00-18:00)": 1, "no_left_turn @ (07:00-08:00,16:00-17:00)": 1, "no_left_turn @ (06:30-8:30,16:00-19:00)": 1, "no_left_turn @ (06:30-09:00; 16:00-20:00)": 1, "no_left_turn @ (06:30-09:00,16:30-19:00)": 1, "no_left_turn @ (06:30-09:00,16:00-20:00)": 1, "no_left_turn @ (06:30-09:00, 16:30-20:00)": 1, "no_left_turn @ (06:30-08:30,16:30-19:00)": 1, "no_left_turn @ (06:30-08:30,16:00-19:00)": 1, "no_left_turn @ (06:30-08:00,16:00-19:00)": 1, "no_left_turn @ (06:30-08:00)": 1, "no_left_turn @ (06:30-07:30,10:30-13:30,16:00-17:30)": 1, "no_left_turn @ (06:00:09:00,16:00-19:00)": 1, "no_left_turn @ (06:00:08:00,16:00-19:00)": 1, "no_left_turn @ (06:00-9:00,16:00-19:30)": 1, "no_left_turn @ (06:00-19:00)": 1, "no_left_turn @ (06:00-18:00,16:00-18:00)": 1, "no_left_turn @ (06:00-18:00)": 1, "no_left_turn @ (06:00-15:00)": 1, "no_left_turn @ (06:00-12:00)": 1, "no_left_turn @ (06:00-10:00)": 1, "no_left_turn @ (06:00-09:00; 16:00-19:30)": 1, "no_left_turn @ (06:00-09:00,16:30-19:30)": 1, "no_left_turn @ (06:00-09:00, 16:00-19:30))": 1, "no_left_turn @ (06:00-09:00, 16:00-19:30)": 1, "no_left_turn @ (06:00-08:30, 16:30-20:00)": 1, "no_left_turn @ (06:00-08:00; 16:00-19:00)": 1, "no_left_turn @ (06:00-08:00; 16:00-18:00)": 1, "no_left_turn @ (06:00-08:00,16:30-19:00)": 1, "no_left_turn @ (06:00-08:00,16:00-20:00))": 1, "no_left_turn @ (06:00-08:00,11:00-13:00,16:30-18:30)": 1, "no_left_turn @ (06:00-08:00,10:30-12:00,16:00-18:00)": 1, "no_left_turn @ (06:00-08:00,10:00-14:00,16:00-18:00)": 1, "no_left_turn @ (06:00-08:00, 16:30-18:30)": 1, "no_left_turn @ (06:00-07:30, 10:00-13:30, 16:00-17:30)": 1, "no_left_turn @ (06:00-07:00, 10:00-12:30, 16:00-17:30)": 1, "no_left_turn @ (05:45-22:00)": 1, "no_left_turn @ (05:30-09:00,15:30-18:00)": 1, "no_left_turn @ (05:00-22:00)": 1, "no_left_turn @ (00:01-23:59)": 1, "no_left_turn @ (00:01-05:00,22:00-23:59)": 1, "no_left_turn @ (00:00-06:00,09:00-17:00,19:00-23:59)": 1, "no_left_turn (06:00-08:00,16:00-18:00)": 1} |
| STOP | 11 dòng highway=stop; tag biển riêng có thể trùng |
| Cấm vượt | {"yes": 228, "no": 226} |
| Đèn giao thông | 8251 dòng highway=traffic_signals; không có trạng thái đèn theo thời gian |
| Hạn chế khác | access/vehicle/dimension/barrier/conditional được giữ nguyên trong tags |


Nhận dạng mã biển chỉ áp dụng các giá trị tường minh `VN:102/P.102`, `123a/b`,
`124a–f`, `125/126` và tên tag tiếng Anh đã liệt kê trong script; mã lạ vẫn giữ
trong [traffic_sign_values.csv](experiments/traffic-database-7.0/output/traffic_sign_values.csv).
Ý nghĩa mã đối chiếu [QCVN 41:2024/BGTVT](https://luatvietnam.vn/giao-thong/quy-chuan-qcvn-412024-bgtvt-bao-hieu-duong-bo-376856-d3.html).
Đây chưa phải bộ diễn giải toàn bộ quy chuẩn, ngoại lệ xe và hiệu lực lệnh cấm.

## Độ phủ tốc độ

- Tổng chiều dài way đường ô tô đã chọn: **665,312.26 km**.
- Có ít nhất một tag `maxspeed`, `maxspeed:forward`, `maxspeed:backward`: **24,488.15 km (3.6807%)**.
- Có giá trị số thuần ở ít nhất một hướng: **24,488.15 km (3.6807%)**.
- Chỉ tính các way gán duy nhất vào 34 polygon tỉnh Việt Nam: **655,717.53 km**,
  có tag tốc độ **24,429.40 km (3.7256%)**.
  Phần chưa gán/biên trích được tách riêng trong bảng tỉnh; không khẳng định toàn bộ
  phần chưa gán nằm ngoài Việt Nam.

Mẫu số là tổng hình học OSM của highway ô tô (kể cả service và hai carriageway
nếu được vẽ riêng), không phải tổng mạng đường thực tế hay tỷ lệ biển thực có.
Không tính footway/cycleway/construction. Một way có tag một hướng chưa chứng minh
hướng còn lại có dữ liệu. Tag có điều kiện/loại xe/làn không được tính vào tốc độ
vô điều kiện. Không tự thêm tốc độ pháp luật mặc định và không suy diễn từ loại đường.

Riêng các way được tag `highway=motorway`, độ phủ tag tốc độ là
**96.728%**.
Đây là tín hiệu tốt cho pilot theo hành lang cao tốc, nhưng chưa chứng minh mạng
cao tốc được vẽ đầy đủ hoặc giá trị tốc độ còn đúng theo biển thật.

| Loại đường | Way | Km | Km có tốc độ | % |
| --- | --- | --- | --- | --- |
| living_street | 4453 | 842.07 | 23.83 | 2.830 |
| motorway | 8001 | 6459.66 | 6248.30 | 96.728 |
| motorway_link | 3421 | 979.62 | 489.51 | 49.970 |
| primary | 22675 | 18143.86 | 3908.02 | 21.539 |
| primary_link | 5751 | 234.77 | 17.04 | 7.257 |
| residential | 1681997 | 378152.07 | 2142.69 | 0.567 |
| road | 314 | 125.97 | 0.06 | 0.047 |
| secondary | 33860 | 32442.61 | 3128.61 | 9.644 |
| secondary_link | 4780 | 207.05 | 6.26 | 3.022 |
| service | 868035 | 71955.81 | 336.98 | 0.468 |
| tertiary | 57366 | 58267.79 | 2259.02 | 3.877 |
| tertiary_link | 2868 | 187.81 | 7.29 | 3.880 |
| trunk | 21736 | 22500.71 | 5624.91 | 24.999 |
| trunk_link | 5564 | 317.23 | 49.86 | 15.717 |
| unclassified | 75931 | 74495.22 | 245.78 | 0.330 |


### Theo tỉnh thành và ba vùng ưu tiên

Lắp ghép được 34 ranh giới admin-level-4 có `ISO3166-2=VN-*`
trong snapshot. Không áp danh sách tỉnh cũ/mới từ nguồn khác. Gán way theo trung điểm,
không cắt chiều dài tại ranh giới; vì vậy có sai số với đường qua tỉnh. Đối tượng biên
trích hoặc ranh giới thiếu được giữ trong UNASSIGNED/AMBIGUOUS/UNLOCATED.
Audit tìm thấy 34 relation cấp tỉnh mang mã Việt Nam;
chưa lắp ghép được: không có.
Tên hiển thị dưới đây giữ nguyên tag OSM, chưa chuẩn hóa theo danh mục hành chính chính thức.
PBF ban đầu chỉ lắp ghép được 33 polygon. Đã tải relation/1887959 đầy đủ từ API OSM
(4,649,438 byte, 21,792 đối tượng), xác nhận polygon hợp lệ và
timestamp lớn nhất `2026-11-25T00:53:22Z` không mới hơn cutoff PBF.
Không dùng buffer để sửa hoặc đoán ranh giới. Đã cập nhật tỉnh cho
40,431 way và 6,542 dòng feature;
nguồn/hash được lưu trong metadata DB và boundary-recovery.json.

| Tỉnh / nhóm chưa gán | Km đường | Km có tốc độ | % | Dòng feature |
| --- | --- | --- | --- | --- |
| Thành phố Bắc Ninh | 26911.34 | 473.16 | 1.758 | 8524 |
| Thành phố Cần Thơ | 13580.03 | 438.52 | 3.229 | 4835 |
| Thành phố Huế | 7860.16 | 296.08 | 3.767 | 2683 |
| Thành phố Hà Nội | 29341.03 | 2804.54 | 9.558 | 77400 |
| Thành phố Hải Phòng | 20505.04 | 873.45 | 4.260 | 7476 |
| Thành phố Hồ Chí Minh | 37642.50 | 2309.55 | 6.135 | 63529 |
| Thành phố Quảng Ninh | 11030.39 | 686.07 | 6.220 | 7150 |
| Thành phố Đà Nẵng | 17236.67 | 1539.46 | 8.931 | 17068 |
| Thành phố Đồng Nai | 32298.00 | 1949.59 | 6.036 | 12401 |
| Tỉnh An Giang | 14942.99 | 496.38 | 3.322 | 3687 |
| Tỉnh Cao Bằng | 6996.55 | 53.50 | 0.765 | 620 |
| Tỉnh Cà Mau | 10212.02 | 113.36 | 1.110 | 1359 |
| Tỉnh Gia Lai | 28756.85 | 986.38 | 3.430 | 4765 |
| Tỉnh Hà Tĩnh | 15517.31 | 677.61 | 4.367 | 2095 |
| Tỉnh Hưng Yên | 16517.68 | 410.61 | 2.486 | 4387 |
| Tỉnh Khánh Hòa | 11528.66 | 980.73 | 8.507 | 6542 |
| Tỉnh Lai Châu | 6333.18 | 44.18 | 0.698 | 272 |
| Tỉnh Lào Cai | 19764.86 | 273.45 | 1.384 | 2100 |
| Tỉnh Lâm Đồng | 28726.60 | 805.01 | 2.802 | 5097 |
| Tỉnh Lạng Sơn | 11435.26 | 335.38 | 2.933 | 1622 |
| Tỉnh Nghệ An | 25017.65 | 534.95 | 2.138 | 2685 |
| Tỉnh Ninh Bình | 22333.47 | 784.22 | 3.511 | 4395 |
| Tỉnh Phú Thọ | 31477.03 | 502.44 | 1.596 | 5929 |
| Tỉnh Quảng Ngãi | 17841.86 | 620.09 | 3.475 | 2993 |
| Tỉnh Quảng Trị | 17026.44 | 1593.05 | 9.356 | 4734 |
| Tỉnh Sơn La | 16571.95 | 115.15 | 0.695 | 322 |
| Tỉnh Thanh Hóa | 24859.58 | 676.72 | 2.722 | 3721 |
| Tỉnh Thái Nguyên | 17086.35 | 225.86 | 1.322 | 1569 |
| Tỉnh Tuyên Quang | 22480.00 | 201.58 | 0.897 | 1232 |
| Tỉnh Tây Ninh | 25688.45 | 904.56 | 3.521 | 5177 |
| Tỉnh Vĩnh Long | 17148.20 | 126.88 | 0.740 | 2426 |
| Tỉnh Điện Biên | 8096.47 | 89.99 | 1.111 | 279 |
| Tỉnh Đắk Lắk | 23298.72 | 1113.69 | 4.780 | 3354 |
| Tỉnh Đồng Tháp | 19654.24 | 393.21 | 2.001 | 3605 |
| UNASSIGNED | 9594.72 | 58.75 | 0.612 | 845 |


Chi tiết loại theo tỉnh: [province_features.csv](experiments/traffic-database-7.0/output/province_features.csv).

| Vùng bbox | Way nằm trọn vùng | Km đường | Km có tốc độ | % |
| --- | --- | --- | --- | --- |
| HCMC | 212687 | 31076.15 | 2237.20 | 7.199 |
| Hanoi | 186821 | 29351.78 | 2665.41 | 9.081 |
| Phan_Rang | 9318 | 2334.29 | 135.78 | 5.817 |


Bbox được lưu trong summary.json; đây là các vùng đô thị TP.HCM, Hà Nội, Phan Rang
để kiểm tra, không phải toàn địa giới hành chính. Số feature từng loại của từng vùng
cũng nằm trong summary.json. Không lấy Ninh Thuận cũ làm tỉnh hiện hành cho Phan Rang.

### Quốc lộ, cao tốc

Đã thống kê theo highway và mọi `ref` có trong dữ liệu. Bảng dưới là 20 ref dài nhất;
[routes.csv](experiments/traffic-database-7.0/output/routes.csv) chứa toàn bộ.
Ref ghép nhiều tuyến được giữ nguyên, không tính thành tuyến mới; đường không có ref
vẫn nằm trong thống kê highway. Chưa có đối chiếu danh mục quốc lộ/cao tốc chính thức
để khẳng định mọi tuyến đều hiện diện hoặc tag tốc độ đúng thực địa.

| Ref | Way | Km | Km có tốc độ | % |
| --- | --- | --- | --- | --- |
| QL.1 | 5083 | 4206.67 | 1284.22 | 30.528 |
| CT.01 | 3451 | 2856.21 | 2851.46 | 99.834 |
| QL.14;HCM | 703 | 1070.82 | 129.39 | 12.083 |
| QL.279 | 450 | 847.58 | 12.20 | 1.439 |
| CT.01;CT.02 | 1003 | 830.47 | 830.47 | 100.000 |
| HCM | 374 | 621.97 | 102.54 | 16.487 |
| TSĐ | 335 | 597.47 | 416.74 | 69.751 |
| QL.6 | 264 | 492.54 | 48.04 | 9.753 |
| QL.37 | 405 | 476.95 | 60.28 | 12.638 |
| QL.14C | 112 | 473.96 | 5.50 | 1.161 |
| CT.05 | 525 | 450.68 | 425.70 | 94.455 |
| G219 | 122 | 413.00 | 57.20 | 13.849 |
| QL.18 | 824 | 385.94 | 116.13 | 30.091 |
| QL.2 | 363 | 378.23 | 0.29 | 0.077 |
| CT.06 | 478 | 353.85 | 353.85 | 100.000 |
| QL.32 | 289 | 348.16 | 16.84 | 4.838 |
| QL.4A | 107 | 343.88 | 16.25 | 4.724 |
| QL.4H | 151 | 342.96 | 24.94 | 7.272 |
| QL.28 | 136 | 321.98 | 10.17 | 3.158 |
| QL.10 | 430 | 320.04 | 27.73 | 8.664 |


## Đúng đoạn đường và hướng lưu thông

RTree chọn ứng viên; Python tính khoảng cách tới từng segment, lọc 50 m/course 45°,
tôn trọng oneway tường minh. Liên kết biển node với đường chỉ dựa vào node chung;
nút giao có nhiều đường được giữ nhiều liên kết trong node_road_links.
Quan hệ cấm rẽ/enforcement giữ đủ ID/role `from/via/to/device` trong bảng relations.

- Phát lại 300 vị trí/course lấy từ hình học đường thật, 100 mỗi vùng.
- Đúng way đứng đầu: 300/300.
- Way nguồn có trong ứng viên: 300/300.
- Ca có ứng viên khác trong 5 m: 12.
- Loại way nguồn khi đi ngược oneway tường minh: 17/17 ca.
- Feature có road_id: 222,306; feature chưa có tọa độ: 30.

Bổ sung phát lại có chủ đích trên đường cao tốc và đường mang ref QL:

| Nhóm OSM | Ca | Top-1 đúng way | Way trong ứng viên | Ứng viên khác trong 5 m | Lọc chiều ngược |
| --- | --- | --- | --- | --- | --- |
| motorway | 100 | 100 | 100 | 2 | 96/96 |
| national_route_QL | 100 | 100 | 100 | 7 | 51/51 |


200 ca bổ sung này lấy từ đường thật ở nhiều vị trí trong bản trích; vẫn là
kiểm tra hình học nội bộ OSM, không phải hành trình GNSS thực tế. Chi tiết và ref
cụ thể lưu ở corridor_matching.json; chưa đối chiếu danh mục tuyến chính thức.

Đây là kiểm tra nhất quán OSM, **không phải độ chính xác GPS thực địa**. Chưa có
replay GNSS thu thật, độ cao cầu/hầm, song hành sát nhau, course ở vận tốc thấp,
độ chính xác GPS, lịch sử tuyến, routing restriction, roundabout oneway ngầm định,
conditional/exemption hoặc giải nghĩa hướng mặt biển. Điểm relation có thể là trung
điểm from-way, không được dùng như vị trí camera/biển đã đo. Hướng unknown phải bị
chặn khỏi cảnh báo có hướng cho tới khi được giải quyết. Chi tiết: road_matching.json.

## Benchmark SQLite thực tế

Máy: `Windows-11-10.0.26300-SP0`; Python 3.14.3; SQLite 3.50.4.
RTree được sử dụng qua `VIRTUAL TABLE INDEX` trong query plan lưu ở benchmark.json.

| Truy vấn | Số lượt | p50 ms | p95 ms | p99 ms | max ms |
| --- | --- | --- | --- | --- | --- |
| feature_bbox_200m | 3000 | 0.0909 | 0.2273 | 0.4059 | 2.3180 |
| road_match_50m | 600 | 1.0743 | 2.9937 | 4.5709 | 6.2561 |


Feature query dùng bbox tương đương bán kính 200 m và chỉ lấy candidate ID, chưa phải
toàn bộ xử lý cảnh báo. Road matching gồm đọc geometry, tính khoảng cách và hướng.
300 vị trí thật từ ba vùng được lặp lại; cùng connection và OS cache ấm, bao gồm
lần gọi đầu. Không tuyên bố kết quả cold-cache, Android hay thời lượng pin.

## Bản đồ và kiểm thử

- Bản đồ local: `experiments/traffic-database-7.0/output/traffic-map.html`.
  Có layer ba vùng, tối đa 600 dòng feature/vùng và đường có tốc độ; popup giữ ID OSM,
  loại/value/hướng. HTML chưa phải toàn bộ điểm quốc gia. Nền OSM và thư viện Leaflet
  tải qua mạng; DB và thuật toán lookup chạy offline.
- 5 Python contract test: PASS (tag giả lập chỉ trong unit test, không nhập dataset).
- verify.py kiểm DB thật: integrity `ok`, số RTree khớp dữ liệu có tọa độ,
  liên kết road hợp lệ, candidate recall và lọc ngược hướng qua các ca áp dụng: PASS.
- Android `assembleDebug`: PASS. `testDebugUnitTest`: 54 test,
  0 failure, 0 error,
  1 skipped. Lỗi classpath đường dẫn có dấu ở lần đầu
  đã được xử lý bằng alias ASCII tạm thời R:, sau chạy đã gỡ; không sửa app.
- Cài/launch app hiện có: PASS, emulator-5554, x86_64, API 37. Giữ dữ liệu app bằng
  debug certificate môi trường; foreground MainActivity được xác nhận. Logcat không
  có FATAL EXCEPTION/ANR ở lần kiểm. Ảnh/log local, không dùng thiết bị thật.
- Phase này không thêm model/APK thí nghiệm, không thực hiện hay tuyên bố inference mới.
- Thay đổi sẵn trong submodule YOLOX vẫn giữ nguyên và không đưa vào commit Phase 7.0.

## Thiếu sót và quyết định

**NO-GO tích hợp cảnh báo vào app chính**: tag coverage chưa chứng minh độ phủ hoặc
độ đúng ngoài thực địa; thiếu xác minh camera phạt nguội; hướng/đoạn áp dụng chưa
được giải quyết đầy đủ; dữ liệu gốc SQLite còn lớn và chưa benchmark trên Android.
Timestamp OSM chỉ là ngày chỉnh sửa đối tượng, không chứng minh biển còn hiệu lực.
Chống trùng hiện theo danh tính OSM/tag; chưa gộp vật thể thực qua node/way/relation
hoặc nhiều nguồn. Không có tập GPS/biển thực địa để đo false alert/false suppression.

**GO cho Phase 7.1 giới hạn trong thí nghiệm**: xây DB compact theo vùng/hướng,
replay GPS thật trên TP.HCM, Hà Nội, Phan Rang và quốc lộ/cao tốc; đo false match ở
đường song hành/cầu/hầm; giải quyết hướng và điều kiện loại xe; xác minh nguồn camera
chính thức có quyền sử dụng; đo latency/bộ nhớ/dung lượng trên emulator Android.
Chỉ đề xuất tích hợp sau khi có tiêu chí chấp nhận rõ và bằng chứng thực địa; module
camera/biển cũ vẫn được giữ nguyên trong giai đoạn nghiên cứu này.
