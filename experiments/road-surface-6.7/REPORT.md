# Phase 6.7 — Phân vùng mặt đường

> Historical Phase 6.7 snapshot (commit 57fb9011). The standalone implementation has since been upgraded for [Phase 6.7.1](../road-surface-6.7.1/REPORT.md); the results below describe the earlier APK, not the current code.

Ngày: 12/12/2026. Bắt đầu sau khi Phase 6.6 hoàn tất và push **`bd939d0a`**. Không train model, paid API, fake GT hoặc cài điện thoại thật.

**Kết quả: hoàn thành module thử nghiệm, chấm GT và kiểm tra emulator; chưa tích hợp app chính.** YOLOPv2 giữ tỷ lệ đạt road IoU **84,84%** trên 289 ảnh KITTI. CameraX gần 1 FPS nhưng MP4 còn stale cao. Thiếu GT Việt Nam/đêm/mưa/video và quyền triển khai checkpoint chưa được làm rõ. Mask không chứng nhận đường an toàn hoặc ego lane.

## 1. Phạm vi, model và nguồn

- Giữ nguyên toàn bộ source/config app chính: YOLO26n, ObjectTracker, GPS offline, 82 class biển báo, UI và các chức năng hiện tại. Không gọi LaneDetector, không cảnh báo/chỉ dẫn lái xe hoặc điều khiển xe. Traffic light tiếp tục tạm hoãn.
- Tái sử dụng YOLOPv2 **segmentation-only** ONNX 90.981.578 bytes, SHA `dfbe8246...`; graph chỉ có drivable-area output, không có lane/detection outputs. Thêm SegFormer B0 ONNX FP32 **15.200.774 bytes**, publisher revision/LFS SHA được pin và xác minh.
- [MODEL_NOTICE.md](MODEL_NOTICE.md) ghi license/tensor/preprocessing đầy đủ. YOLOPv2 code MIT không tự xác lập quyền checkpoint; [issue #71](https://github.com/CAIC-AD/YOLOPv2/issues/71) còn mở tại lúc kiểm tra. SegFormer theo [NVIDIA research/evaluation license](https://github.com/NVlabs/SegFormer/blob/master/LICENSE). Không redistribute weights/APK.
- Binary **drivable area** của YOLOPv2 và semantic class **road** của Cityscapes SegFormer khác định nghĩa. Chấm với KITTI road GT đo mức phù hợp cross-dataset/task; không gọi đây là safe corridor.
- Chỉ load/run một model mỗi ca. PC evaluation kết thúc trước native suite; không chạy cùng depth, sign hoặc vehicle model.

## 2. Dữ liệu và protocol

- [KITTI road benchmark](https://www.cvlibs.net/datasets/kitti/eval_road.php): **289 ảnh training có manual road mask**, UM 95 / UMM 96 / UU 98. ZIP HTTPS chính thức 470.992.343 bytes, CRC đầy đủ; SHA-256 **289/289 RGB duy nhất**. [Provenance](output/provenance.json), [audit](output/dataset-audit.json).
- GT RGB red>0 là vùng chấm, blue>0 là road; black void bị loại. OpenCV BGR dùng kênh 2 cho validity, kênh 0 cho road. Đã kiểm palette và unit test void/FP/FN/support rỗng. Chỉ đọc `_road_`, không dùng lane-only labels.
- Đây là **image-plane diagnostic trên training partition công khai**, không train mới; không phải KITTI BEV/AP leaderboard hoặc split đã audit độc lập với mọi dữ liệu pretrained. Không suy chất lượng Việt Nam/đêm/mưa/che khuất từ tập này.
- Cố định argmax, không tune threshold theo GT. Resize **logits trước argmax**, bỏ đúng padding, restore về kích thước GT; không bilinear-resize class IDs. Không dùng prediction làm GT.
- Dữ liệu theo [KITTI CC-BY-NC-SA-3.0](https://www.cvlibs.net/datasets/kitti/), chỉ nghiên cứu nội bộ. Ảnh/nhãn không commit. Per-frame metrics giữ local trong `output/kitti-v1/metrics.json`, `kitti-aspect-v1/metrics.json`; public aggregate ở [kitti-summary.json](output/kitti-summary.json).

## 3. GT và performance PC

| Configuration | Road IoU | Dice/F1 | Precision | Recall | Pixel FPR | Binary mIoU |
|---|---:|---:|---:|---:|---:|---:|
| yolopv2-legacy | 82.50% | 90.41% | 89.31% | 91.54% | 2.40% | 89.16% |
| yolopv2-letterbox | 84.84% | 91.80% | 93.00% | 90.62% | 1.49% | 90.68% |
| segformer-b0 | 68.21% | 81.10% | 68.76% | 98.84% | 9.82% | 79.08% |
| segformer-aspect | 74.78% | 85.57% | 75.38% | 98.94% | 7.07% | 83.75% |

| Configuration | UM | UMM | UU |
|---|---:|---:|---:|
| yolopv2-legacy | 80.99% | 82.17% | 84.87% |
| yolopv2-letterbox | 85.51% | 83.71% | 85.91% |
| segformer-b0 | 64.28% | 77.09% | 60.59% |
| segformer-aspect | 71.41% | 78.10% | 73.50% |

| Configuration | Infer p50/p95 ms | Pipeline p50/p95 ms | Service FPS | Sampled process RSS MiB |
|---|---:|---:|---:|---:|
| yolopv2-legacy | 185.8/214.3 | 193.4/224.1 | 5.10 | 295.8 |
| yolopv2-letterbox | 181.4/203.7 | 187.1/209.9 | 5.30 | 300.2 |
| segformer-b0 | 127.3/144.8 | 153.5/175.1 | 6.47 | 466.2 |
| segformer-aspect | 44.5/51.5 | 67.1/76.5 | 14.64 | 268.7 |

YOLOPv2 legacy stretch thành 1280×720 rồi content 640×360 trong tensor 640×384. Variant letterbox giữ tỷ lệ gốc, pad114, restore đúng content crop: IoU tăng khoảng **2,34 điểm phần trăm**, cùng weights.

SegFormer card mặc định 512×512 làm méo ảnh KITTI rất rộng. Ablation mới dùng input động gần tỷ lệ gốc, round stride32 (KITTI 640×192): IoU tăng **68,21 → 74,78%**, vẫn thấp hơn YOLO letterbox. Giữ variant này **PC-only**, không thêm Android feature không được chọn. Đây là nghiên cứu preprocessing sau baseline, không phải held-out acceptance để tự phê duyệt tích hợp.

**IoU cao nhất:** YOLOPv2 letterbox. **Nhanh nhất trong cấu hình PC đã đo:** SegFormer near-aspect. Không xếp hạng toàn bộ pretrained model.

ORT CPU 4 intra-op / 1 inter-op thread; warmup thật một lần mỗi variant, 289 frame đo. Pipeline gồm preprocessing + infer + restore/argmax, không gồm ZIP/GT I/O. RSS là sampled process; allocator có thể giữ memory từ session trước, không phải RAM riêng model. Không suy hiệu năng Samsung S24 FE từ PC/emulator.

## 4. Module Android và freshness

- APK riêng **`com.aidrive.roadlab`**, x86_64/API 37, **default OFF**. Chỉ bật mode bằng intent kiểm thử explicit. Không đưa model/công tắc vào app chính.
- ORT Android **1.32.0 CPU**, 2 threads, graph cục bộ. Shape `[1,2,384,640]` hoặc `[1,19,128,128]`; reject sai shape/nonfinite thay vì tạo mask giả. GPU/NNAPI offload chưa đo, không được tuyên bố.
- Một worker; CameraX `KEEP_ONLY_LATEST`, busy/rate gate 1Hz, ImageProxy luôn đóng trong finally. Rotate camera và fit giữ tỷ lệ trong 640×384, restore mask đúng bitmap đó. Reuse model input/tensor/bitmap; UI nhận overlay độc lập.
- MP4 lấy frame theo vị trí realtime. API27+ thử `getScaledFrameAtTime` theo aspect metadata; API26/metadata thiếu fallback decode rồi fit. File ràng buộc SHA, camera dùng ID Camera2 thật; source/session/order reset khi seek/loop. Đây là retriever sampling viewer, chưa tích hợp MediaPlayer app chính.
- TTL **1.500ms từ acquisition** sau mọi công việc trong frame. UI kiểm lại tuổi/session ngay trước `setImageBitmap`; expiry tại **acquisition+TTL**, không cộng thêm 1.500ms từ lúc render. Source cũ/quá hạn không được render. Age chưa gồm sensor exposure→acquisition; timestamp `setImageBitmap` không phải SurfaceFlinger presentation acknowledgement.
- Pilot ghi PNG mỗi frame và kiểm tuổi trước I/O nên timing bị nhiễu; giữ pilot output/summary. Bản cuối chỉ giữ **một** prediction trong RAM, xuất PNG khi stop. Binary export bằng adb exec-out/run-as cat, tránh scoped-storage/PowerShell text corruption.
- Model fail trả unavailable và xóa overlay. Mask hết TTL bị xóa khi đang chạy; sau lượt đo, ảnh còn lại được ghi rõ static prediction. Không TTC, khoảng cách, lane departure, safe-road claim hoặc lời hướng dẫn lái xe.

## 5. Emulator thật — bản tối ưu

[Chi tiết](output/android-summary-optimized.json). Loại row đầu khỏi steady timing; completion FPS dùng timestamp hoàn tất thật. Pipeline gồm preprocessing/infer/decode/overlay/PSS sample; tuổi frame còn gồm lấy/giải mã nguồn.

| Run | Frames | Steady p50/p95 ms | Completion FPS | Peak frame PSS KiB | Producer stale | UI calls |
|---|---:|---:|---:|---:|---:|---:|
| optimized-segformer-fixtures | 17 | 749/1024 | 0.998 | 524668 | 5.88% | 15 |
| optimized-yolo-camera | 26 | 849/1191 | 0.932 | 336487 | 7.69% | 23 |
| optimized-yolo-fixtures | 19 | 767/1084 | 0.972 | 320423 | 5.26% | 17 |
| optimized-yolo-video | 13 | 773/989 | 0.441 | 327816 | 84.62% | 2 |

**MP4 còn blocker:** 13 frame, **11/13 quá TTL (84,62%)**, chỉ 2 mask đến UI. Scaled extraction chưa giải quyết latency lấy frame/seek trên emulator. Không nới TTL để hiển thị số liệu đẹp hơn. Cần streaming decoder/capture synchronization trước khi xét tích hợp.

CameraX: **26 frame**, khoảng **0,932 completion FPS**, **23 lần setImageBitmap**; UI-call p95 age khoảng **1.152ms**. Không có road GT ở camera emulator hoặc MP4, nên accuracy và độ ổn định mask đúng qua chuyển động **N/A**.

Bốn ca cuối có **0 stale UI-call** được ghi nhận tại mốc kiểm tra (age≤1.500ms). Producer reject và UI-call là hai phép đo khác nhau; accepted_for_publication không đồng nghĩa đã hiển thị. Không tăng 2–5Hz khi MP4 chưa đáp ứng TTL.

Đối chiếu **last exported fixture cùng input** PC/Android, không phải GT accuracy: YOLO letterbox agreement IoU **1,0000**; SegFormer **0,9942**, pixel disagreement khoảng **0,204%**. Native `/lib/x86_64/libonnxruntime.so` có trong maps; tất cả ca hoàn tất inference thật.

Ba ca fixture pilot, hai ca stream pilot, bốn ca tối ưu và default OFF giữ riêng output, APK hash riêng. **0 FATAL EXCEPTION** trong log các ca thành công; **0 am_anr event liên quan** trong event buffer lúc kiểm tra. Log/PNG/PSS/raw report giữ local. Chỉ quan sát memory trong các ca road 20–30 giây; chưa có road soak 15 phút và không tuyên bố leak-free. Lượt 15 phút của Phase 6.6 thuộc distance, không gán sang road.

## 6. Tests, build và quyết định tích hợp

- **9/9 Kotlin**, **3/3 Python metric**, **28/28 main JVM tests PASS**, 0 failed/error/skipped: tổng **40 tests**. Synthetic test kiểm logic, không chứng minh model accuracy.
- Standalone `testDebugUnitTest assembleDebug` và main `testDebugUnitTest assembleDebug` **BUILD SUCCESSFUL**. Build offline; lỗi graph Lifecycle/Guava ban đầu và log retry được giữ riêng. APK cuối đã install/launch/infer thật sau sửa timing/expiry.
- APK badging chỉ x86_64, không INTERNET. Default OFF cuối không có inference log. Không cài điện thoại thật. [Final hash](output/optimized-apk-sha.json), [unit tests](output/unit-tests-lab-final.json), [ANR event check](output/anr-event-summary.json).
- **Chưa tích hợp main app**: target-domain GT chưa đủ, deployment rights chưa rõ cho YOLOPv2 weights, video stale cao và thiếu kiểm tra road lâu dài trên thiết bị mục tiêu. Giữ app chính/82 signs/GPS/YOLO26n/ObjectTracker/UI; LaneDetector không gọi.
- Đề xuất tiếp: labeled road-mask/video Việt Nam (ngày/đêm/mưa/che khuất), chốt quyền weights, streaming MP4 thay retriever seek, resource scheduling với module hiện có sau khi từng module đạt gate. Không ép tích hợp từ chỉ số KITTI.

## 7. Chạy lại và checkpoint

PROGRESS/CHECKPOINT ghi bước đã xong; không chạy đè output có sẵn. Python candidates venv đã có OpenCV/NumPy/ORT/psutil. Weights/data/assets/APK/venv/cache bị ignore và không publish. Fixture hiện tại là ba KITTI demo RGB có sẵn từ phase 6.6; clean checkout fallback một ảnh thật UM/UMM/UU từ road ZIP, cần run/output mới khi đổi fixture.

```powershell
python experiments/road-surface-6.7/fetch_inputs.py
python experiments/road-surface-6.7/evaluate.py --out experiments/road-surface-6.7/output/fresh-kitti
python experiments/road-surface-6.7/evaluate.py --out experiments/road-surface-6.7/output/fresh-aspect --modes segformer-aspect
python experiments/road-surface-6.7/test_metrics.py
python experiments/road-surface-6.7/prepare_assets.py
.\gradlew.bat --offline -p experiments/road-surface-6.7/android testDebugUnitTest assembleDebug
.\experiments/road-surface-6.7/run_emulator.ps1 -Install -Source fixtures -Model yolopv2-letterbox -Run fresh-fixtures
.\experiments/road-surface-6.7/run_emulator.ps1 -Source video -Model yolopv2-letterbox -Seconds 30 -SeekEvery 10 -Run fresh-video
python experiments/road-surface-6.7/summarize_android.py --prefix fresh- --out experiments/road-surface-6.7/output/fresh-summary.json
```

Windows dùng ASCII subst drive cho wrapper, writable Android home cho Gradle; ADB dùng `ANDROID_USER_HOME=C:\AndroidTestHome`, luôn `-s emulator-5554`. Không reset Git hay stage dirty YOLOX. Commit chỉ gồm mã nghiên cứu, tài liệu, aggregate và hashes; SHA handoff cuối xác nhận sau push, xem `git log -1 -- experiments/road-surface-6.7`.
