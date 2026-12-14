# Phase 7.1 — Vietnam Traffic Data Expansion & Mobile Optimization

Ngày nghiên cứu: 14/12/2026. Baseline Git: `35a39009`.

**GO kỹ thuật cho thử nghiệm GPS/logging có kiểm soát trong ứng dụng thí nghiệm riêng,
với SQLite có RTree và cảnh báo tắt. NO-GO tích hợp cảnh báo giao thông vào app chính.**
Đã tạo và kiểm thử gói vùng 185.59 MB, dưới mục tiêu
200 MB, giữ nguyên hình học và node của các way được chọn. Chưa có GNSS thực địa,
chưa tăng độ phủ tốc độ bằng nguồn bên ngoài, chưa phát cảnh báo.

## 1. Nguồn thực sự truy cập được, giấy phép và blocker

| Nguồn thử trực tiếp | Kết quả phiên này | Byte đọc được | Đối tượng nếu có |
| --- | --- | --- | --- |
| mapillary_docs | HTTP 200 | 130263 | — |
| mapillary_features | HTTP Error 500: Internal Server Error | — | — |
| khanhhoa | HTTP 200 | 82602 | — |
| hcm | HTTP 200 | 48908 | — |
| danang | HTTP 200 | 200361 | — |
| hanoi | HTTP 200 | 21830 | — |
| vnopenmap | HTTP Error 530: &lt;none&gt; | — | — |
| official_speed_law | HTTP 200 | 653358 | — |
| overpass | HTTP Error 502: Bad Gateway | — | — |
| mapillary_terms | HTTP 200 | 106510 | — |


- OSM/Geofabrik tiếp tục là nguồn dữ liệu đường và điểm giao thông của gói. Kiểm tra
  MD5 hiện tại khớp bản Phase7.0; không coi tải lại cùng snapshot là tăng độ phủ.
  [ODbL và attribution](https://www.openstreetmap.org/copyright) áp dụng khi phân phối DB dẫn xuất.
- [Mapillary Map Features API](https://www.mapillary.com/developer/api-documentation):
  tải được trang tài liệu công khai bằng HTTP thường, có endpoint map_features và
  yêu cầu access token. Request không có token trong phiên này nhận HTTP500;
  không diễn giải lỗi đó thành không có biển tại Việt Nam. Chưa có token/tài khoản,
  chưa xác minh đầy đủ điều khoản lưu offline/phân phối thương mại; không nhập dữ liệu.
  [Hướng dẫn export](https://help.mapillary.com/hc/en-us/articles/4407521157138-Downloading-map-data-via-the-Mapillary-web-app)
  dẫn đến Terms of Use; không dùng giấy phép ảnh để suy ra quyền với map features.
  Đã đọc được [Terms](https://www.mapillary.com/terms) công khai: có điều khoản hạn chế
  sử dụng với navigation/route guidance thời gian thực đồng bộ vị trí. Vì vậy token
  chưa đủ để coi nguồn này phù hợp gói GPS offline; cần quyền áp dụng rõ ràng cho use case.
  Xem license-review.json; không nhập dữ liệu Mapillary vào gói.
- [Khánh Hòa](https://opendata.khanhhoa.gov.vn/datasets): đọc được 5 trang danh mục,
  ghi nhận 43 URL dataset duy nhất. Các mục giao thông tìm được
  liên quan bến/cảng, luồng tuyến vận tải, đào tạo lái xe và giá cước, chưa phải kho
  biển/camera GPS. [Dataset cảng/bến](https://opendata.khanhhoa.gov.vn/datasets/du-lieu-cac-cang-ben-thuy-noi-dia-khu-neo-dau)
  hiển thị giấy phép không được chỉ định; không nhập vào gói cảnh báo.
- [TP.HCM](https://opendata.hochiminhcity.gov.vn/): HTTP đọc được trang catalog và
  đường dẫn search công khai trong phiên này; không xác minh được bộ điểm cảnh báo
  có tọa độ, loại enforcement, ngày hiệu lực và giấy phép offline đủ rõ.
- [Hà Nội](https://data.hanoi.gov.vn/): vào được landing page; chưa xác định dataset
  phù hợp với quyền tái sử dụng. [Đà Nẵng](https://congdulieu.vn/): HTML có marker
  CAPTCHA; không vượt cơ chế kiểm soát. Dữ liệu tra cứu vi phạm không được coi là
  danh sách vị trí camera có thể tái sử dụng.
- [VNOpenmap](https://vnopenmap.pro.vn/) trả HTTP530 trong lần thử này;
  Overpass công khai trả HTTP502. Không dò API riêng hay lấy dữ liệu từ APK.

**Số quan sát GPS mới từ nguồn bên ngoài đã nhập: 0.** Đây là blocker độ phủ,
không được bù bằng tọa độ đoán, số quảng cáo hay camera giả. Các phản hồi thô giữ
local trong data/; sources.json và catalogues.json chứa bằng chứng nhỏ có thể kiểm tra.
Không dùng API trả phí, không liên hệ bên thứ ba hoặc gửi token ra ngoài.

## 2. Dữ liệu được lập chỉ mục bổ sung

| Tag OSM hiện hữu được bổ sung vào chỉ mục | Số dòng |
| --- | --- |
| maxaxleload | 26 |
| maxweightrating | 4 |
| minspeed | 6928 |
| toll | 6186 |


Tổng: **13,144** dòng từ tag gốc đã có trong Phase7.0,
không phải từng đó biển/thiết bị mới hay quan sát mới. Có cả giá trị cho phép/phủ định
như toll=no. Giữ nguyên value, source edit timestamp và review_status=unverified.
Trùng `(osm_type,osm_id,tag_key)` với evidence cũ bị loại khỏi expansion.

| Loại evidence kế thừa trong toàn gói (core + halo) | Dòng |
| --- | --- |
| access_or_dimension | 30357 |
| barrier | 10469 |
| give_way | 4 |
| oneway | 35382 |
| overtaking | 235 |
| speed_camera | 28 |
| speed_enforcement | 24 |
| speed_limit | 20022 |
| speed_limit_qualified | 3545 |
| stop | 9 |
| surveillance_unknown | 53 |
| traffic_sign | 669 |
| traffic_signals | 4101 |
| turn_restriction | 1649 |


Camera giám sát không được nâng thành camera phạt nguội. Có 28
node speed_camera và 22 relation tham chiếu trực tiếp
node camera qua role=device. Không cộng hai nhóm thành số thiết bị vật lý độc lập.
Không gộp biển/camera bằng bán kính vì có thể khác hướng/khác carriageway.

## 3. Quy tắc tốc độ và mức bằng chứng

Nguồn chính thức: [Công báo — VBHN74/2026](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-74-2026-vbhn-tt-bxd-470578/68818.htm),
hợp nhất TT38/2024 và sửa đổi09/2025. [Bộ Xây dựng](https://moc.gov.vn/vn/Pages/chitiettin.aspx?ChuyenmucID=1196&IDNews=96890&tieude=hop-nhat-thong-tu-quy-dinh-ve-toc-do-va-khoang-cach-an-toan-cua-xe-co-gioi-xe-may-chuyen-dung-tham-gia-giao-thong-tren-duong-bo.aspx)
xác nhận bản hợp nhất. [Dự thảo tháng12/2026](https://moc.gov.vn/vn/pages/chitietduthao.aspx?iDuThao=1177)
đang lấy ý kiến đến 02/01/2027, không kích hoạt như văn bản đã ban hành.
PDF được tải, lưu hash; bộ quy tắc máy đọc ở speed_rules.json.

Các bảng số tại Điều6–9, nhóm xe, tải trọng/chỗ ngồi, layout và ngoại lệ được mã hóa
trong ruleset. Đây là catalog nghiên cứu có ngày kiểm tra, chưa là bộ diễn giải
toàn bộ pháp luật giao thông hay xử lý ngoại lệ xe ưu tiên/thời tiết/biển tạm.

- direct_mapped: tag tốc độ OSM tường minh, chưa chứng minh đúng biển thực địa.
- inferred: chỉ khi có ngữ cảnh xe, đường, biển khu dân cư và vắng biển áp dụng
  đã xác minh; không được dùng để cảnh báo quá tốc độ.
- unknown: thiếu/không giải được hướng, loại xe, điều kiện, làn hoặc trạng thái biển.

Không lấy highway class, polygon hành chính hoặc thiếu tag làm bằng chứng của
khu dân cư/vắng biển. Không gán mặc định trần cao tốc thành giới hạn của đoạn đường.
Giới hạn có điều kiện/loại xe/làn chưa giải được phải fail closed.

Chạy trên 259,921 way core theo chiều forward và ngữ cảnh chưa xác minh:
{"direct_mapped": 15764, "unknown": 244157}.
**inferred=0; warning_eligible=0** cho dữ liệu thực của phase này. Mọi package có
alerts_enabled=false và legal_inference_enabled=false.

## 4. Thiết kế, dung lượng và chia gói

| Database / phạm vi | Byte | MiB |
| --- | --- | --- |
| Phase7.0 toàn bản trích, giữ nguyên | 2199117824 | 2097.24 |
| Cùng phạm vi pilot, format/thuộc tính gốc | 293834752 | 280.22 |
| Pilot tối ưu | 185589760 | 176.99 |
| hcm pack tối ưu | 100282368 | 95.64 |
| khanhhoa pack tối ưu | 20541440 | 19.59 |


Giảm **36.84%** so với DB gốc **cùng tập way/feature**.
Không tuyên bố nén toàn quốc 2,05GiB xuống gói vùng này: đó là hai phạm vi khác nhau.
Chưa đo gói tối ưu toàn quốc. Gói tỉnh và pilot có halo/closure nên có dữ liệu trùng
ngữ cảnh giữa các gói; client ghép nhiều gói phải dedup theo ID và không cộng độ phủ.

Pilot core: 259,921 way thuộc toàn bộ polygon OSM Khánh Hòa/TP.HCM
và mọi motorway/motorway_link trong bản trích Việt Nam; cả ngữ cảnh: 355,739 way,
106,547 dòng feature, 2,052 relation.
Halo100m theo bbox quanh tập core cố định, cộng member-way closure của relation;
không mở rộng đệ quy halo vô hạn. Core và context tách bằng cột core. Bản trích có
thể giữ đối tượng biên ngoài Việt Nam; chưa đối chiếu danh mục cao tốc chính thức.
Quy tắc suy luận pháp luật còn yêu cầu xác minh jurisdiction Việt Nam.

Hình học: zlib + float64 lon/lat little-endian, giữ tất cả đỉnh; node ID giữ nguyên
thứ tự; không làm tròn hoặc đơn giản hóa. Đã kiểm 355,739
roundtrip hình học và 355,739 roundtrip node sequence.
Tags chuẩn hóa theo đối tượng, chỉ bỏ sáu khóa editor/import, giữ mọi khóa ngữ nghĩa
chưa biết, layer, bridge/tunnel, điều kiện và quy định xe. tag-retention.json ghi
roundtrip đầy đủ. RTree giữ bbox float32 như Phase7.0; khoảng cách dùng hình học float64.

Giữ đủ nguồn, snapshot, source hash, version/schema, giấy phép trong metadata/manifest.
SHA-256 DB Phase7.0 sau công việc: `892f3329137791c325f4cf3578f848f73dd22453611d828c91ebe4dad16b2bae`.
SHA-256 pilot được kiểm lại trên emulator: `084216991f9637028b5394451f8db8c0f23db10e10028dd49389c89d2d70bb4a`.

## 5. Độ phủ trước và sau

Tổng core: 55,839.23 km, 9,300.58 km có ít nhất một tag maxspeed cơ bản,
16.6560%. Mẫu số giữ nguyên các way đã chọn, không phải lane-km
hay toàn bộ mạng đường thực tế. Tag một hướng không chứng minh hướng kia có dữ liệu.
**Không tăng độ phủ tag maxspeed bằng suy luận.** Toàn quốc Phase7.0 vẫn 3,6807%
trên bản trích; không coi lựa chọn hành lang có dữ liệu tốt là tăng độ phủ toàn quốc.

| Vùng cùng phạm vi trước/sau | Way | Km | Km có tag tốc độ | % trước | % sau |
| --- | --- | --- | --- | --- | --- |
| Khanh_Hoa | 40431 | 11528.66 | 980.73 | 8.5069 | 8.5069 |
| HCMC | 209046 | 37642.50 | 2309.55 | 6.1355 | 6.1355 |
| Phan_Rang | 9318 | 2334.29 | 135.78 | 5.8167 | 5.8167 |


Khánh Hòa/TP.HCM là toàn polygon OSM theo trung điểm way. Phan Rang dùng chính bbox
wholly-contained của Phase7.0. TP.HCM ở đây không phải bbox đô thị trong báo cáo cũ.

| Highway class trong core | Way | Km | Km có tag tốc độ | % trước | % sau |
| --- | --- | --- | --- | --- | --- |
| living_street | 494 | 76.25 | 2.73 | 3.5805 | 3.5805 |
| motorway | 8001 | 6459.66 | 6248.30 | 96.7280 | 96.7280 |
| motorway_link | 3421 | 979.62 | 489.51 | 49.9695 | 49.9695 |
| primary | 4710 | 1726.02 | 658.89 | 38.1738 | 38.1738 |
| primary_link | 1544 | 42.92 | 5.72 | 13.3185 | 13.3185 |
| residential | 131691 | 25470.59 | 397.25 | 1.5597 | 1.5597 |
| road | 43 | 18.62 | 0.06 | 0.3183 | 0.3183 |
| secondary | 5528 | 3203.28 | 511.07 | 15.9546 | 15.9546 |
| secondary_link | 1035 | 34.37 | 2.09 | 6.0922 | 6.0922 |
| service | 87377 | 9330.91 | 16.81 | 0.1801 | 0.1801 |
| tertiary | 6548 | 3718.02 | 242.81 | 6.5307 | 6.5307 |
| tertiary_link | 538 | 17.15 | 1.02 | 5.9613 | 5.9613 |
| trunk | 3049 | 1395.57 | 689.86 | 49.4318 | 49.4318 |
| trunk_link | 1011 | 52.20 | 13.57 | 25.9922 | 25.9922 |
| unclassified | 4931 | 3314.05 | 20.88 | 0.6301 | 0.6301 |


## 6. Kiểm chứng đường, hướng, dữ liệu thiếu và tuổi dữ liệu

| Nhóm geometry replay | Ca | Way nguồn top1 | Tập ứng viên bằng DB gốc | Mơ hồ | Lọc ngược oneway |
| --- | --- | --- | --- | --- | --- |
| HCMC | 72 | 72 | 72 | 6 | 7/7 |
| Phan_Rang | 100 | 100 | 100 | 9 | 3/3 |
| motorway | 100 | 100 | 100 | 10 | 96/96 |
| national_route_QL | 12 | 12 | 12 | 3 | 11/11 |
| Khanh_Hoa | 25 | 25 | 25 | 1 | 1/1 |
| bridge | 25 | 25 | 25 | 5 | 14/14 |
| tunnel | 25 | 25 | 25 | 5 | 16/16 |
| reverse_oneway | 23 | 23 | 23 | 5 | 23/23 |
| service | 25 | 25 | 25 | 0 | 0/0 |
| junction_geometry | 25 | 25 | 25 | 25 | 8/8 |


Tổng 432 ca từ tọa độ/hướng của hình học OSM thật. Core/halo giữ nguyên tập
ứng viên và top1 so với cùng matcher chạy DB gốc ở toàn bộ ca đã thử.
Chiều ngược oneway: 179/179; chiều ngược đường hai chiều:
25/25.
69 ca mơ hồ bị đánh dấu, không biến top1 thành cảnh báo.

Đây là consistency replay, **không phải hành trình GPS/GNSS thực địa**. Chưa đo drift,
độ trễ vị trí, course ở vận tốc thấp, route history hay đúng level cầu/hầm ngoài đường.
Đã giữ level và bối cảnh song song/đường gom, nhưng chưa thể xác định level từ lat/lon.
Cần gate vị trí gần mép gói hoặc ngoài core, và không diễn giải relation chưa đủ thành
lệnh cấm rẽ đã giải quyết. Có 17 relation chưa complete và
0 feature chưa có tọa độ; không tự điền tọa độ.

Có 162,215 way core có lần edit OSM
trước 14/12/2024; 299 có tag ngày check/survey.
Ngày edit không chứng minh ngày khảo sát biển hoặc biển đã lỗi thời. Không tự xóa
dữ liệu chỉ vì lâu không edit; độ tươi thực địa vẫn chưa được xác minh.

## 7. Benchmark trước/sau và Android thực

| Runtime/database | Truy vấn | Lượt | p50 ms | p95 ms | p99 ms |
| --- | --- | --- | --- | --- | --- |
| phase70_national | bbox_200m | 1500 | 0.0675 | 0.1682 | 0.3472 |
| phase70_national | map_match_50m | 600 | 0.6771 | 1.9268 | 3.4145 |
| same_region_raw | bbox_200m | 1500 | 0.0509 | 0.1131 | 0.2708 |
| same_region_raw | map_match_50m | 600 | 0.4791 | 1.4811 | 2.3569 |
| phase71 | bbox_200m | 1500 | 0.0500 | 0.1114 | 0.3390 |
| phase71 | map_match_50m | 600 | 0.7486 | 1.8959 | 2.7355 |
| Android bundled SQLite | bbox_200m | 1296 | 0.1775 | 0.5237 | 0.8072 |
| Android bundled SQLite | map_match_50m | 1296 | 1.7427 | 6.1968 | 9.4656 |


PC dùng cùng thuật toán Phase7.1, cùng 300 vị trí, so DB toàn quốc, raw cùng vùng và
DB tối ưu. Đây không phải so hai thuật toán khác nhau. Cùng connection/cache ấm,
bbox200m lấy candidate ID; map matching50m gồm đọc, giải nén, khoảng cách và hướng.
Nén có chi phí CPU: PC cùng vùng không nhanh hơn đồng đều sau tối ưu, dù giảm dung lượng.
Không tuyên bố cold-cache, điện năng hay hiệu năng thiết bị thật.

Android: emulator-5554 x86_64/API37; SQLite **3.55.0**, ENABLE_RTREE=1.
SQLite hệ thống đã thất bại thật với `no such module: rtree` (android-framework-report.json).
Harness riêng dùng [AAR SQLite chính thức](https://www.sqlite.org/download.html),
[public domain](https://www.sqlite.org/copyright.html), đã khớp SHA3-256 công bố:
`1ce7afbda398698da55c2582a93cfc48b497375312249983adf442559768f41c`. Không thêm thư viện này vào app chính.

Cài/launch/checksum/read/integrity và truy vấn thực trên emulator đều đạt.
Java và Python cùng tập ứng viên/top1: 432/432
và 432/432; không FATAL EXCEPTION/ANR của harness.
Hình chụp/log giữ local. APK không chứa DB, DB được chép vào thư mục riêng của harness.
Không truy cập GPS thật, không dùng thiết bị vật lý và không chạy model.

## 8. Tải/cập nhật và rollback

update.py hỗ trợ kiểm MD5 nguồn theo lịch gọi bên ngoài, tải full PBF vào staging
riêng, kiểm checksum, kích hoạt gói local theo manifest/schema/version/source date,
giữ current/previous và rollback. Không sửa in-place Phase7.0. Kiểm checksum nguồn
trong phiên này xác nhận snapshot chưa thay đổi; chưa tải lại335MB không cần thiết.

Gói thực đã được activate và activate lặp lại idempotent: passed /
passed. 23 test đạt, gồm checksum/schema lỗi,
stale update, metadata mismatch, concurrent lock, pending state không active,
rollback và phục hồi current hỏng; fixtures vận hành không dùng làm dữ liệu giao thông.
Một version gắn nội dung bất biến; checksum khác với version đã dùng bị từ chối.

Chưa có server phát hành gói production, chữ ký publisher hoặc pipeline incremental
OSC/rebuild quốc gia hoàn toàn tự động. Checksum không thay chữ ký. Script download
có thể được scheduler hiện hữu gọi định kỳ, nhưng phase này không tạo scheduled task.
Mất điện phần cứng chưa được kiểm chứng; stale lock cần được kiểm tra thủ công.

## 9. Kiểm tra repo và kết luận

- 23 test Python: PASS; integrity/RTree/geometry/node/tag checks: PASS.
- App chính: testDebugUnitTest + assembleDebug exit=0;
  54 test, 0 failure,
  0 error, 1 skipped.
- Harness Android riêng: build/install/launch/query/replay/checksum: PASS.
- Source Android chính, AI/model/camera/tracking và Phase7.0 giữ nguyên; không bật lane,
  đo khoảng cách hoặc cảnh báo. Dirty submodule YOLOX có sẵn không đưa vào commit.
- Trong lúc kiểm thử ổ C không đủ chỗ: chuyển temp/AVD thử nghiệm sang F, dùng alias
  ASCII tạm thời. Không xóa dữ liệu khác hoặc sửa AVD gốc để lấy chỗ.
- SQLite/OSM/AAR/APK/model/cache/emulator disk không đưa lên GitHub; chỉ code, tài liệu
  và bằng chứng JSON/CSV nhỏ. Push cần xác nhận của người dùng cho commit cụ thể.

**GO** cho logger/GPS thử nghiệm riêng có kiểm soát với engine RTree đã kiểm chứng,
chọn đúng gói/core và cảnh báo tắt. Mục tiêu kế tiếp là thu GNSS thật, đánh giá song
song/cầu hầm/nút giao và false match dưới sai số vị trí.
**NO-GO** cho cảnh báo tốc độ/camera/biển dựa trên suy luận hoặc tích hợp vào app chính:
chưa tăng nguồn quan sát hợp pháp, độ phủ thấp, hướng/điều kiện/hiệu lực chưa đủ,
thiếu ground truth và hạ tầng cập nhật production. Không tuyên bố tương đương AI Maps.
