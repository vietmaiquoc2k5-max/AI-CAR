# Nguồn dữ liệu và giấy phép

| Thành phần | Nguồn / giấy phép |
| --- | --- |
| Basemap online | [OpenFreeMap](https://openfreemap.org/), dữ liệu OpenMapTiles/OSM; [điều khoản](https://openfreemap.org/tos/) |
| OSM PBF offline | [Geofabrik Vietnam](https://download.geofabrik.de/asia/vietnam.html), snapshot/hash trong gói; [OSM ODbL](https://www.openstreetmap.org/copyright) |
| MapLibre 12.3.1 | [BSD-2-Clause](https://github.com/maplibre/maplibre-native/blob/android-v12.3.1/LICENSE.md), bản license đầy đủ trong APK |
| SQLite 3.55.0 | [Public domain](https://www.sqlite.org/copyright.html); FTS5 và RTree chạy trên thiết bị |
| OkHttp 4.12.0 | [Apache-2.0](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt), license trong APK |
| Noto Sans glyphs | OFL 1.1; `LICENSE-Noto.txt` trong ZIP map, glyph từ OpenFreeMap |
| Danh mục 34 tỉnh/thành | [QĐ 19/2025/QĐ-TTg / Báo Chính phủ](https://baochinhphu.vn/chi-dao-dieu-hanh-cua-chinh-phu-thu-tuong-chinh-phu-ngay-4-7-2025-1-102250704190956567.htm), tên/mã, không suy ra polygon |

Gói map/search được tạo từ PBF có sẵn, không bulk-download map tile từ máy chủ công
cộng. Font tải với User-Agent riêng và tối đa bốn request song song. Credits OSM,
OpenMapTiles, OpenFreeMap và link ODbL hiển thị trên bản đồ. Không dùng tile OSM
public cho tải offline; không gọi public Nominatim autocomplete hoặc route demo.
Không có API key trả phí, analytics, upload hành trình hoặc truy vấn tìm kiếm online.

Chi tiết caching/rate limit, lựa chọn self-host và so sánh engine ở
[kiến trúc](../../HYBRID_NAVIGATION_ARCHITECTURE.md). Các gói lớn chỉ lưu cục bộ;
phân phối dataset ra ngoài cần kèm attribution, license và nghĩa vụ nguồn ODbL.
