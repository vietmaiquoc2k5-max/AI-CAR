"""Render measured Phase7.1 results. Required evidence must exist and pass."""
import csv
import json
from compact import ROOT,sha256,SOURCE,SOURCE_SHA

def read(name):return json.loads((ROOT/'output'/name).read_text(encoding='utf-8'))
def table(headers,rows):
    def cell(x):return str(x).replace('|',r'\|').replace('\n',' ').replace('<','&lt;').replace('>','&gt;')
    return '| '+' | '.join(headers)+' |\n| '+' | '.join(['---']*len(headers))+' |\n'+''.join('| '+' | '.join(cell(x) for x in row)+' |\n' for row in rows)

b=read('pilot-build.json');v=read('validation.json');storage=read('storage.json');regions=read('regions.json')
android=read('android-report.json');av=read('android-validation.json');tests=read('tests.json');regression=read('main-regression.json');updates=read('update-validation.json')
sources=read('sources.json');catalogues=read('catalogues.json');engine=read('sqlite-engine.json');manifest=read('package-manifest.json')
assert tests['passed'] and regression['gradle_exit_code']==0 and android['status']=='completed'
assert av['cases']==av['candidate_set_equal_to_python']==av['top1_equal_to_python']==v['cases']
assert manifest['sha256']==av['database_sha256']==sha256(ROOT/'output/pilot.sqlite')
assert sha256(SOURCE)==SOURCE_SHA
province_packs=[read(n+'-build.json') for n in ('hcm','khanhhoa')]
core_km=sum(r['road_km'] for r in v['coverage']);speed_km=sum(r['speed_km'] for r in v['coverage'])
reverse=sum(r['oneway_reverse_cases'] for r in v['by_category'].values());reverse_pass=sum(r['oneway_reverse_pass'] for r in v['by_category'].values())
import sqlite3
db=sqlite3.connect((ROOT/'output/pilot.sqlite').as_uri()+'?mode=ro',uri=True)
additional=dict(db.execute('SELECT tag_key,count(*) FROM expansion GROUP BY tag_key'))
kind_counts=dict(db.execute('SELECT kind,count(*) FROM features GROUP BY kind'))
source_rows=[]
for row in sources:
    outcome='HTTP '+str(row['status']) if 'status' in row else row.get('error','not completed')
    source_rows.append((row['name'],outcome,row.get('bytes','—'),row.get('objects','—')))
benchmark=[]
for name,metrics in v['benchmark'].items():
    for query,values in metrics.items():benchmark.append((name,query,values['queries'],f"{values['p50_ms']:.4f}",f"{values['p95_ms']:.4f}",f"{values['p99_ms']:.4f}"))
for name in ('bbox_200m','map_match_50m'):
    row=android[name];benchmark.append(('Android bundled SQLite',name,row['queries'],f"{row['p50_ms']:.4f}",f"{row['p95_ms']:.4f}",f"{row['p99_ms']:.4f}"))

report=f'''# Phase 7.1 — Vietnam Traffic Data Expansion & Mobile Optimization

Ngày nghiên cứu: 14/12/2026. Baseline Git: `35a39009`.

**GO kỹ thuật cho thử nghiệm GPS/logging có kiểm soát trong ứng dụng thí nghiệm riêng,
với SQLite có RTree và cảnh báo tắt. NO-GO tích hợp cảnh báo giao thông vào app chính.**
Đã tạo và kiểm thử gói vùng {storage['optimized_bytes']/1e6:.2f} MB, dưới mục tiêu
200 MB, giữ nguyên hình học và node của các way được chọn. Chưa có GNSS thực địa,
chưa tăng độ phủ tốc độ bằng nguồn bên ngoài, chưa phát cảnh báo.

## 1. Nguồn thực sự truy cập được, giấy phép và blocker

{table(['Nguồn thử trực tiếp','Kết quả phiên này','Byte đọc được','Đối tượng nếu có'],source_rows)}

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
  ghi nhận {len(catalogues['khanhhoa_dataset_titles'])} URL dataset duy nhất. Các mục giao thông tìm được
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

{table(['Tag OSM hiện hữu được bổ sung vào chỉ mục','Số dòng'],sorted(additional.items()))}

Tổng: **{b['additional_osm_rule_rows']:,}** dòng từ tag gốc đã có trong Phase7.0,
không phải từng đó biển/thiết bị mới hay quan sát mới. Có cả giá trị cho phép/phủ định
như toll=no. Giữ nguyên value, source edit timestamp và review_status=unverified.
Trùng `(osm_type,osm_id,tag_key)` với evidence cũ bị loại khỏi expansion.

{table(['Loại evidence kế thừa trong toàn gói (core + halo)','Dòng'],sorted(kind_counts.items()))}

Camera giám sát không được nâng thành camera phạt nguội. Có {v['speed_camera_nodes']}
node speed_camera và {v['relations_sharing_explicit_camera_device_node']} relation tham chiếu trực tiếp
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

Chạy trên {b['initial_roads']:,} way core theo chiều forward và ngữ cảnh chưa xác minh:
{json.dumps(v['forward_evidence_with_unverified_context'],ensure_ascii=False)}.
**inferred=0; warning_eligible=0** cho dữ liệu thực của phase này. Mọi package có
alerts_enabled=false và legal_inference_enabled=false.

## 4. Thiết kế, dung lượng và chia gói

{table(['Database / phạm vi','Byte','MiB'],[
('Phase7.0 toàn bản trích, giữ nguyên',storage['source_national_bytes'],f"{storage['source_national_bytes']/1024**2:.2f}"),
('Cùng phạm vi pilot, format/thuộc tính gốc',storage['same_region_unoptimized_bytes'],f"{storage['same_region_unoptimized_bytes']/1024**2:.2f}"),
('Pilot tối ưu',storage['optimized_bytes'],f"{storage['optimized_bytes']/1024**2:.2f}")]+[(r['region']+' pack tối ưu',r['bytes'],f"{r['bytes']/1024**2:.2f}") for r in province_packs])}

Giảm **{storage['compression_same_region_percent']:.2f}%** so với DB gốc **cùng tập way/feature**.
Không tuyên bố nén toàn quốc 2,05GiB xuống gói vùng này: đó là hai phạm vi khác nhau.
Chưa đo gói tối ưu toàn quốc. Gói tỉnh và pilot có halo/closure nên có dữ liệu trùng
ngữ cảnh giữa các gói; client ghép nhiều gói phải dedup theo ID và không cộng độ phủ.

Pilot core: {b['initial_roads']:,} way thuộc toàn bộ polygon OSM Khánh Hòa/TP.HCM
và mọi motorway/motorway_link trong bản trích Việt Nam; cả ngữ cảnh: {b['roads']:,} way,
{b['features']:,} dòng feature, {b['relations']:,} relation.
Halo100m theo bbox quanh tập core cố định, cộng member-way closure của relation;
không mở rộng đệ quy halo vô hạn. Core và context tách bằng cột core. Bản trích có
thể giữ đối tượng biên ngoài Việt Nam; chưa đối chiếu danh mục cao tốc chính thức.
Quy tắc suy luận pháp luật còn yêu cầu xác minh jurisdiction Việt Nam.

Hình học: zlib + float64 lon/lat little-endian, giữ tất cả đỉnh; node ID giữ nguyên
thứ tự; không làm tròn hoặc đơn giản hóa. Đã kiểm {b['lossless_geometry_checks']:,}
roundtrip hình học và {b['lossless_node_sequence_checks']:,} roundtrip node sequence.
Tags chuẩn hóa theo đối tượng, chỉ bỏ sáu khóa editor/import, giữ mọi khóa ngữ nghĩa
chưa biết, layer, bridge/tunnel, điều kiện và quy định xe. tag-retention.json ghi
roundtrip đầy đủ. RTree giữ bbox float32 như Phase7.0; khoảng cách dùng hình học float64.

Giữ đủ nguồn, snapshot, source hash, version/schema, giấy phép trong metadata/manifest.
SHA-256 DB Phase7.0 sau công việc: `{sha256(SOURCE)}`.
SHA-256 pilot được kiểm lại trên emulator: `{manifest['sha256']}`.

## 5. Độ phủ trước và sau

Tổng core: {core_km:,.2f} km, {speed_km:,.2f} km có ít nhất một tag maxspeed cơ bản,
{100*speed_km/core_km:.4f}%. Mẫu số giữ nguyên các way đã chọn, không phải lane-km
hay toàn bộ mạng đường thực tế. Tag một hướng không chứng minh hướng kia có dữ liệu.
**Không tăng độ phủ tag maxspeed bằng suy luận.** Toàn quốc Phase7.0 vẫn 3,6807%
trên bản trích; không coi lựa chọn hành lang có dữ liệu tốt là tăng độ phủ toàn quốc.

{table(['Vùng cùng phạm vi trước/sau','Way','Km','Km có tag tốc độ','% trước','% sau'],[(r['region'],r['ways'],f"{r['road_km']:.2f}",f"{r['speed_km']:.2f}",f"{r['percent_before']:.4f}",f"{r['percent_after']:.4f}") for r in regions])}

Khánh Hòa/TP.HCM là toàn polygon OSM theo trung điểm way. Phan Rang dùng chính bbox
wholly-contained của Phase7.0. TP.HCM ở đây không phải bbox đô thị trong báo cáo cũ.

{table(['Highway class trong core','Way','Km','Km có tag tốc độ','% trước','% sau'],[(r['highway'],r['ways'],f"{r['road_km']:.2f}",f"{r['speed_km']:.2f}",f"{r['percent_before']:.4f}",f"{r['percent_after']:.4f}") for r in v['coverage']])}

## 6. Kiểm chứng đường, hướng, dữ liệu thiếu và tuổi dữ liệu

{table(['Nhóm geometry replay','Ca','Way nguồn top1','Tập ứng viên bằng DB gốc','Mơ hồ','Lọc ngược oneway'],[(name,r['cases'],r['top1_source'],r['candidate_set_equal'],r['ambiguous'],str(r['oneway_reverse_pass'])+'/'+str(r['oneway_reverse_cases'])) for name,r in v['by_category'].items()])}

Tổng {v['cases']} ca từ tọa độ/hướng của hình học OSM thật. Core/halo giữ nguyên tập
ứng viên và top1 so với cùng matcher chạy DB gốc ở toàn bộ ca đã thử.
Chiều ngược oneway: {reverse_pass}/{reverse}; chiều ngược đường hai chiều:
{v['two_way_reverse']['pass']}/{v['two_way_reverse']['cases']}.
{v['cases']-av['unambiguous_cases']} ca mơ hồ bị đánh dấu, không biến top1 thành cảnh báo.

Đây là consistency replay, **không phải hành trình GPS/GNSS thực địa**. Chưa đo drift,
độ trễ vị trí, course ở vận tốc thấp, route history hay đúng level cầu/hầm ngoài đường.
Đã giữ level và bối cảnh song song/đường gom, nhưng chưa thể xác định level từ lat/lon.
Cần gate vị trí gần mép gói hoặc ngoài core, và không diễn giải relation chưa đủ thành
lệnh cấm rẽ đã giải quyết. Có {v['incomplete_relations']} relation chưa complete và
{v['unlocated_features']} feature chưa có tọa độ; không tự điền tọa độ.

Có {v['edit_age_not_field_freshness']['last_osm_edit_before_2024_12_14']:,} way core có lần edit OSM
trước 14/12/2024; {v['edit_age_not_field_freshness'].get('has_check_or_survey_date_tag',0)} có tag ngày check/survey.
Ngày edit không chứng minh ngày khảo sát biển hoặc biển đã lỗi thời. Không tự xóa
dữ liệu chỉ vì lâu không edit; độ tươi thực địa vẫn chưa được xác minh.

## 7. Benchmark trước/sau và Android thực

{table(['Runtime/database','Truy vấn','Lượt','p50 ms','p95 ms','p99 ms'],benchmark)}

PC dùng cùng thuật toán Phase7.1, cùng 300 vị trí, so DB toàn quốc, raw cùng vùng và
DB tối ưu. Đây không phải so hai thuật toán khác nhau. Cùng connection/cache ấm,
bbox200m lấy candidate ID; map matching50m gồm đọc, giải nén, khoảng cách và hướng.
Nén có chi phí CPU: PC cùng vùng không nhanh hơn đồng đều sau tối ưu, dù giảm dung lượng.
Không tuyên bố cold-cache, điện năng hay hiệu năng thiết bị thật.

Android: emulator-5554 x86_64/API37; SQLite **{android['sqlite_version']}**, ENABLE_RTREE={android['rtree_compile_option']}.
SQLite hệ thống đã thất bại thật với `no such module: rtree` (android-framework-report.json).
Harness riêng dùng [AAR SQLite chính thức](https://www.sqlite.org/download.html),
[public domain](https://www.sqlite.org/copyright.html), đã khớp SHA3-256 công bố:
`{engine['sha3_256']}`. Không thêm thư viện này vào app chính.

Cài/launch/checksum/read/integrity và truy vấn thực trên emulator đều đạt.
Java và Python cùng tập ứng viên/top1: {av['candidate_set_equal_to_python']}/{av['cases']}
và {av['top1_equal_to_python']}/{av['cases']}; không FATAL EXCEPTION/ANR của harness.
Hình chụp/log giữ local. APK không chứa DB, DB được chép vào thư mục riêng của harness.
Không truy cập GPS thật, không dùng thiết bị vật lý và không chạy model.

## 8. Tải/cập nhật và rollback

update.py hỗ trợ kiểm MD5 nguồn theo lịch gọi bên ngoài, tải full PBF vào staging
riêng, kiểm checksum, kích hoạt gói local theo manifest/schema/version/source date,
giữ current/previous và rollback. Không sửa in-place Phase7.0. Kiểm checksum nguồn
trong phiên này xác nhận snapshot chưa thay đổi; chưa tải lại335MB không cần thiết.

Gói thực đã được activate và activate lặp lại idempotent: {updates['actual_package_activation']} /
{updates['idempotent_reactivation']}. {tests['tests']} test đạt, gồm checksum/schema lỗi,
stale update, metadata mismatch, concurrent lock, pending state không active,
rollback và phục hồi current hỏng; fixtures vận hành không dùng làm dữ liệu giao thông.
Một version gắn nội dung bất biến; checksum khác với version đã dùng bị từ chối.

Chưa có server phát hành gói production, chữ ký publisher hoặc pipeline incremental
OSC/rebuild quốc gia hoàn toàn tự động. Checksum không thay chữ ký. Script download
có thể được scheduler hiện hữu gọi định kỳ, nhưng phase này không tạo scheduled task.
Mất điện phần cứng chưa được kiểm chứng; stale lock cần được kiểm tra thủ công.

## 9. Kiểm tra repo và kết luận

- {tests['tests']} test Python: PASS; integrity/RTree/geometry/node/tag checks: PASS.
- App chính: testDebugUnitTest + assembleDebug exit={regression['gradle_exit_code']};
  {regression['unit_tests']['tests']} test, {regression['unit_tests']['failures']} failure,
  {regression['unit_tests']['errors']} error, {regression['unit_tests']['skipped']} skipped.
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
'''
(ROOT.parent.parent/'TRAFFIC_DATABASE_EXPANSION.md').write_text(report,encoding='utf-8')
with (ROOT/'output/coverage.csv').open('w',newline='',encoding='utf-8-sig') as stream:
    writer=csv.DictWriter(stream,fieldnames=list(v['coverage'][0]));writer.writeheader();writer.writerows(v['coverage'])
print('Wrote TRAFFIC_DATABASE_EXPANSION.md')
