"""Render conclusions from saved measurements; never supply fallback counts."""
import csv
import json
from research import ROOT

out=ROOT/'output'
def read(name): return json.loads((out/name).read_text(encoding='utf-8'))
s=read('summary.json'); b=read('benchmark.json'); x=read('extraction.json'); d=read('download.json'); v=read('verification.json'); baseline=read('repository-baseline.json')
audit=read('boundary_audit.json')
recovery=read('boundary-recovery.json')
corridors=read('corridor_matching.json')
def table(headers,rows):
    def cell(value):
        return str(value).replace('|',r'\|').replace('\n',' ').replace('<','&lt;').replace('>','&gt;')
    return '| '+' | '.join(headers)+' |\n| '+' | '.join(['---']*len(headers))+' |\n'+''.join('| '+' | '.join(cell(c) for c in row)+' |\n' for row in rows)
def csv_rows(name):
    with (out/name).open(encoding='utf-8-sig',newline='') as f:return list(csv.DictReader(f))
length=s['length'];replay=s['replay'];quality=s['quality'];kinds=s['features_by_kind']
provinces=csv_rows('provinces.csv');classes=csv_rows('road_classes.csv');routes=csv_rows('routes.csv')
assigned=[r for r in provinces if r['province'] not in ('UNASSIGNED','AMBIGUOUS','')]
assigned_km=sum(float(r['road_km']) for r in assigned)
assigned_speed_km=sum(float(r['speed_tagged_km']) for r in assigned)
text=f'''# Phase 7.0 — Vietnam Traffic Database Research

Ngày nghiên cứu: 14/12/2026. Baseline: `9d5b04ce`, nhánh `main`.

**GO cho thử nghiệm GPS offline tiếp theo; NO-GO tích hợp cảnh báo giao thông vào app chính ở thời điểm này.**
Đã tải và xử lý toàn bộ bản trích Việt Nam của Geofabrik, tạo SQLite/RTree,
thống kê, bản đồ HTML và benchmark thực tế. Không sửa source Android, không xóa
module biển báo, không thay đổi camera/YOLO/tracking và không bật LaneDetector.

## Nguồn, giấy phép và quyền truy cập

| Nguồn | Kết quả thực tế | Giấy phép / quyết định |
| --- | --- | --- |
| [OSM qua Geofabrik Việt Nam](https://download.geofabrik.de/asia/vietnam.html) | Tải thành công {d['bytes']:,} byte; MD5 khớp công bố | [ODbL 1.0](https://www.openstreetmap.org/copyright), © OpenStreetMap contributors; nguồn đường và điểm cảnh báo của DB |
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

- URL tải: `{d['url']}`.
- Snapshot OSM: `{x['header']['osmosis_replication_timestamp']}`; HTTP Last-Modified: `{d['headers']['Last-Modified']}`.
- SHA-256: `{d['sha256']}`.
- MD5: `{d['md5']}` (bằng file `.md5` của Geofabrik).
- Thời gian trích xuất, tạo ranh giới và gán tỉnh: {x['seconds']:.2f} giây cho lần chạy hoàn tất.
- Khôi phục và gán lại ranh giới Khánh Hòa: {recovery['seconds']:.2f} giây (không gồm thời gian tải API).
- SQLite: {s['database_bytes']:,} byte = {s['database_bytes']/1024**2:.2f} MiB.
- Đối tượng bỏ qua do hình học: `{json.dumps(x['invalid_geometry'],ensure_ascii=False)}`;
  lỗi tạo polygon được callback báo: `{json.dumps(x['boundary_errors'],ensure_ascii=False)}`.

Lệnh và schema: [README thí nghiệm](experiments/traffic-database-7.0/README.md).
PBF/SQLite/HTML/log/ảnh giữ local trong thư mục thí nghiệm và bị Git ignore.
Chỉ code, tài liệu, JSON/CSV nhỏ được push. Không có token/API key trong kết quả.

## Số lượng thực tế toàn bản trích

{table(['Đối tượng','Số lượng'],s['counts'].items())}

{table(['Loại bằng chứng / tag','Số dòng'],sorted(kinds.items()))}

Đây là **dòng bằng chứng tag**, không phải số biển vật lý. Có {quality['unique_objects']:,}
đối tượng OSM khác nhau trong features; một đối tượng có nhiều tag có thể tạo nhiều dòng.
`access_or_dimension` bao gồm cả giá trị cho phép, không chỉ lệnh cấm.
Đường một chiều cần xem giá trị `yes/1/true/-1`; `oneway=no` được giữ như dữ liệu gốc.
`surveillance_unknown` không được gọi là camera phạt nguội hay camera tốc độ.
Camera tốc độ dạng node và relation enforcement có thể mô tả cùng thiết bị; không cộng
hai nhóm để tuyên bố số camera vật lý duy nhất. Không suy đoán chức năng từ sự tồn tại camera.

### Các nhóm yêu cầu

{table(['Nhóm','Bằng chứng có trong snapshot'],[
('Giới hạn tốc độ',str(kinds.get('speed_limit',0))+' dòng maxspeed cơ bản; xem độ phủ chiều dài bên dưới'),
('Camera tốc độ',str(kinds.get('speed_camera',0))+' dòng highway=speed_camera; '+str(kinds.get('speed_enforcement',0))+' dòng enforcement tốc độ'),
('Camera vượt đèn đỏ',str(kinds.get('red_light_enforcement',0))+' dòng enforcement=traffic_signals; không đại diện toàn bộ phạt nguội'),
('Enforcement chưa rõ loại',kinds.get('enforcement_unknown',0)),
('Cấm đi vào / cấm rẽ / quay đầu',json.dumps(s['recognized_sign_evidence'],ensure_ascii=False)),
('Hạn chế rẽ dạng relation/tag',json.dumps(s['values_by_kind'].get('turn_restriction',{}),ensure_ascii=False)),
('STOP',str(kinds.get('stop',0))+' dòng highway=stop; tag biển riêng có thể trùng'),
('Cấm vượt',json.dumps(s['values_by_kind'].get('overtaking',{}),ensure_ascii=False)),
('Đèn giao thông',str(kinds.get('traffic_signals',0))+' dòng highway=traffic_signals; không có trạng thái đèn theo thời gian'),
('Hạn chế khác','access/vehicle/dimension/barrier/conditional được giữ nguyên trong tags')])}

Nhận dạng mã biển chỉ áp dụng các giá trị tường minh `VN:102/P.102`, `123a/b`,
`124a–f`, `125/126` và tên tag tiếng Anh đã liệt kê trong script; mã lạ vẫn giữ
trong [traffic_sign_values.csv](experiments/traffic-database-7.0/output/traffic_sign_values.csv).
Ý nghĩa mã đối chiếu [QCVN 41:2024/BGTVT](https://luatvietnam.vn/giao-thong/quy-chuan-qcvn-412024-bgtvt-bao-hieu-duong-bo-376856-d3.html).
Đây chưa phải bộ diễn giải toàn bộ quy chuẩn, ngoại lệ xe và hiệu lực lệnh cấm.

## Độ phủ tốc độ

- Tổng chiều dài way đường ô tô đã chọn: **{length['road_km']:,.2f} km**.
- Có ít nhất một tag `maxspeed`, `maxspeed:forward`, `maxspeed:backward`: **{length['speed_tagged_km']:,.2f} km ({length['speed_tagged_percent']:.4f}%)**.
- Có giá trị số thuần ở ít nhất một hướng: **{length['numeric_speed_km']:,.2f} km ({length['numeric_speed_percent']:.4f}%)**.
- Chỉ tính các way gán duy nhất vào 34 polygon tỉnh Việt Nam: **{assigned_km:,.2f} km**,
  có tag tốc độ **{assigned_speed_km:,.2f} km ({100*assigned_speed_km/assigned_km:.4f}%)**.
  Phần chưa gán/biên trích được tách riêng trong bảng tỉnh; không khẳng định toàn bộ
  phần chưa gán nằm ngoài Việt Nam.

Mẫu số là tổng hình học OSM của highway ô tô (kể cả service và hai carriageway
nếu được vẽ riêng), không phải tổng mạng đường thực tế hay tỷ lệ biển thực có.
Không tính footway/cycleway/construction. Một way có tag một hướng chưa chứng minh
hướng còn lại có dữ liệu. Tag có điều kiện/loại xe/làn không được tính vào tốc độ
vô điều kiện. Không tự thêm tốc độ pháp luật mặc định và không suy diễn từ loại đường.

Riêng các way được tag `highway=motorway`, độ phủ tag tốc độ là
**{next(float(r['coverage_percent']) for r in classes if r['highway']=='motorway'):.3f}%**.
Đây là tín hiệu tốt cho pilot theo hành lang cao tốc, nhưng chưa chứng minh mạng
cao tốc được vẽ đầy đủ hoặc giá trị tốc độ còn đúng theo biển thật.

{table(['Loại đường','Way','Km','Km có tốc độ','%'],[(r['highway'],r['ways'],f"{float(r['length_km']):.2f}",f"{float(r['speed_km']):.2f}",f"{float(r['coverage_percent']):.3f}") for r in classes])}

### Theo tỉnh thành và ba vùng ưu tiên

Lắp ghép được {s['counts']['provinces']} ranh giới admin-level-4 có `ISO3166-2=VN-*`
trong snapshot. Không áp danh sách tỉnh cũ/mới từ nguồn khác. Gán way theo trung điểm,
không cắt chiều dài tại ranh giới; vì vậy có sai số với đường qua tỉnh. Đối tượng biên
trích hoặc ranh giới thiếu được giữ trong UNASSIGNED/AMBIGUOUS/UNLOCATED.
Audit tìm thấy {audit['vietnam_level4_relations']} relation cấp tỉnh mang mã Việt Nam;
chưa lắp ghép được: {', '.join(r['tags'].get('name',str(r['id']))+' (relation/'+str(r['id'])+')' for r in audit['not_assembled']) or 'không có'}.
Tên hiển thị dưới đây giữ nguyên tag OSM, chưa chuẩn hóa theo danh mục hành chính chính thức.
PBF ban đầu chỉ lắp ghép được 33 polygon. Đã tải relation/1887959 đầy đủ từ API OSM
({recovery['bytes']:,} byte, {recovery['objects']:,} đối tượng), xác nhận polygon hợp lệ và
timestamp lớn nhất `{recovery['maximum_object_timestamp']}` không mới hơn cutoff PBF.
Không dùng buffer để sửa hoặc đoán ranh giới. Đã cập nhật tỉnh cho
{recovery['updated_roads']:,} way và {recovery['updated_features']:,} dòng feature;
nguồn/hash được lưu trong metadata DB và boundary-recovery.json.

{table(['Tỉnh / nhóm chưa gán','Km đường','Km có tốc độ','%','Dòng feature'],[(r['province'],f"{float(r['road_km']):.2f}",f"{float(r['speed_tagged_km']):.2f}",f"{float(r['coverage_percent']):.3f}",r['features']) for r in provinces])}

Chi tiết loại theo tỉnh: [province_features.csv](experiments/traffic-database-7.0/output/province_features.csv).

{table(['Vùng bbox','Way nằm trọn vùng','Km đường','Km có tốc độ','%'],[(name,a['contained_road_ways'],f"{a['road_km']:.2f}",f"{a['speed_km']:.2f}",f"{a['coverage_percent']:.3f}") for name,a in s['areas'].items()])}

Bbox được lưu trong summary.json; đây là các vùng đô thị TP.HCM, Hà Nội, Phan Rang
để kiểm tra, không phải toàn địa giới hành chính. Số feature từng loại của từng vùng
cũng nằm trong summary.json. Không lấy Ninh Thuận cũ làm tỉnh hiện hành cho Phan Rang.

### Quốc lộ, cao tốc

Đã thống kê theo highway và mọi `ref` có trong dữ liệu. Bảng dưới là 20 ref dài nhất;
[routes.csv](experiments/traffic-database-7.0/output/routes.csv) chứa toàn bộ.
Ref ghép nhiều tuyến được giữ nguyên, không tính thành tuyến mới; đường không có ref
vẫn nằm trong thống kê highway. Chưa có đối chiếu danh mục quốc lộ/cao tốc chính thức
để khẳng định mọi tuyến đều hiện diện hoặc tag tốc độ đúng thực địa.

{table(['Ref','Way','Km','Km có tốc độ','%'],[(r['ref'],r['ways'],f"{float(r['length_km']):.2f}",f"{float(r['speed_km']):.2f}",f"{float(r['coverage_percent']):.3f}") for r in routes[:20]])}

## Đúng đoạn đường và hướng lưu thông

RTree chọn ứng viên; Python tính khoảng cách tới từng segment, lọc 50 m/course 45°,
tôn trọng oneway tường minh. Liên kết biển node với đường chỉ dựa vào node chung;
nút giao có nhiều đường được giữ nhiều liên kết trong node_road_links.
Quan hệ cấm rẽ/enforcement giữ đủ ID/role `from/via/to/device` trong bảng relations.

- Phát lại {replay['cases']} vị trí/course lấy từ hình học đường thật, 100 mỗi vùng.
- Đúng way đứng đầu: {replay['top1_same_way']}/{replay['cases']}.
- Way nguồn có trong ứng viên: {replay['expected_in_candidates']}/{replay['cases']}.
- Ca có ứng viên khác trong 5 m: {replay['ambiguous']}.
- Loại way nguồn khi đi ngược oneway tường minh: {replay['oneway_reverse_pass']}/{replay['oneway_reverse_cases']} ca.
- Feature có road_id: {quality['features_with_road']:,}; feature chưa có tọa độ: {quality['unlocated_features']:,}.

Bổ sung phát lại có chủ đích trên đường cao tốc và đường mang ref QL:

{table(['Nhóm OSM','Ca','Top-1 đúng way','Way trong ứng viên','Ứng viên khác trong 5 m','Lọc chiều ngược'],[(name,row['cases'],row['top1_same_way'],row['expected_in_candidates'],row['ambiguous_within_5m'],str(row['oneway_reverse_pass'])+'/'+str(row['oneway_reverse_cases'])) for name,row in corridors['summary'].items()])}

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

Máy: `{b['host']}`; Python {b['python']}; SQLite {b['sqlite']}.
RTree được sử dụng qua `VIRTUAL TABLE INDEX` trong query plan lưu ở benchmark.json.

{table(['Truy vấn','Số lượt','p50 ms','p95 ms','p99 ms','max ms'],[(name,row['queries'],f"{row['p50_ms']:.4f}",f"{row['p95_ms']:.4f}",f"{row['p99_ms']:.4f}",f"{row['max_ms']:.4f}") for name,row in b.items() if isinstance(row,dict) and 'queries' in row])}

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
- verify.py kiểm DB thật: integrity `{v['integrity']}`, số RTree khớp dữ liệu có tọa độ,
  liên kết road hợp lệ, candidate recall và lọc ngược hướng qua các ca áp dụng: PASS.
- Android `assembleDebug`: PASS. `testDebugUnitTest`: {baseline['android_unit_test_totals']['tests']} test,
  {baseline['android_unit_test_totals']['failures']} failure, {baseline['android_unit_test_totals']['errors']} error,
  {baseline['android_unit_test_totals']['skipped']} skipped. Lỗi classpath đường dẫn có dấu ở lần đầu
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
'''
(ROOT.parent.parent/'TRAFFIC_DATABASE_RESEARCH.md').write_text(text,encoding='utf-8')
print('Wrote TRAFFIC_DATABASE_RESEARCH.md')
