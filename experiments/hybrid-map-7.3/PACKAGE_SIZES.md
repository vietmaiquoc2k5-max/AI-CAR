# Dung lượng gói Phase 7.3

| Thành phần | Byte | MiB |
| --- | ---: | ---: |
| APK ARM64 | 103,357,194 | 98.57 |
| APK x86_64 | 103,681,148 | 98.88 |
| ZIP map + glyph + chỉ mục tên | 30,915,301 | 29.48 |
| Gói map giải nén | 63,260,059 | 60.33 |
| MVT XYZ (265 tile) | 44,266,027 | 42.22 |
| Glyph (63 dải Unicode) | 11,153,988 | 10.64 |
| search.sqlite (60,542 mục tên) | 7,835,648 | 7.47 |
| Traffic DB TP.HCM cũ, tách riêng | 100,282,368 | 95.64 |
| Traffic DB Khánh Hòa Phase 7.1, tách riêng | 20,541,440 | 19.59 |

Map `7.3-20261214-fts1`, bbox `[106.55,10.65,106.85,10.90]`, zoom 7–14.
Đây là vùng đô thị thử nghiệm, **không phải toàn địa giới TP.HCM hoặc 34 tỉnh**.
Không có routing graph. Gói giữ nguyên các phiên bản cũ trên thiết bị để rollback;
dung lượng app thực tế có thể lớn hơn bảng khi đã cài nhiều phiên bản.

SHA-256 ZIP: `64eb22182774f03c2ce2ee285dba0677aa94641cd2ca0cfbed41cb19d409f1c9`.
PBF nguồn: `fc36f230256fd4976afb099940aef5ae3c1879baf64dc5993f89847ecfa64c07`, snapshot `2026-12-13T21:20:59Z`.
Map/SQLite/ZIP/APK lớn chỉ lưu cục bộ và bị Git bỏ qua.
