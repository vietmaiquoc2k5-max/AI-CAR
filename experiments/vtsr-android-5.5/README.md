# Giai đoạn 5.5 — xây dựng ứng viên model riêng

## Trạng thái

5.4 đã xác nhận ONNX Runtime 1.32.0 và inference VTSR thực trên Android Emulator API 37 / x86_64. Kết quả 5.4 và ảnh emulator ở `../vtsr-android-5.4/output/`.

5.5A đã tải archive chính thức 904,774,951 byte, kiểm tra ZIP CRC, ảnh và annotation. Bản chuẩn bị giữ bản gốc 82 class và split nguyên trạng; view YOLOX ánh xạ đúng sáu class mục tiêu sang ID 0–5. App chính chưa thay đổi. APK VTSR 5.4 vẫn chỉ là app benchmark riêng.

5.5B smoke training PASS trên RTX 3050 bằng random initialization: batch 2, input `[2,3,640,640]`, AMP, optimizer step thật; peak allocated VRAM 275 MB. Full run đang chạy với tối đa 100 epoch, đánh giá mỗi 5 epoch và early stopping. Trạng thái/metrics/checkpoint/log/VRAM telemetry ở `output/training/yolox_nano_vtsr_5_5/`.

## Dữ liệu

Nguồn là `star092304/Traffic-sign-detection-VietNam`, dataset card khai báo CC BY 4.0. Archive được lưu `traffic-sign-detection-vietnam.zip`; ảnh và nhãn gốc nằm dưới `dataset/source/dataset/{train,val,test}`. Chạy `prepare_dataset.py` để tái tạo audit, sáu class COCO view ở `dataset/yolox6-full/` và ảnh overlay kiểm tra tại `output/dataset-audit/`.

Mapping theo class map nguồn: 2→`speed_40`, 39→`speed_50`, 12→`speed_60`, 41→`speed_80`, 64→`stop`, 0→`no_entry`. Tất cả annotation gốc được giữ. Vì nguồn gán nhãn đủ 82 class, nhãn ngoài sáu mục tiêu được bỏ khỏi task sáu class và là hard negative. Ảnh negative vẫn có annotation rỗng; validation/test vẫn chứa ảnh có biển ngoài mục tiêu để đo false positive.

Kết quả audit hiện tại: train 5,586 ảnh/1,626 target boxes; validation 814 ảnh/271 boxes; test 1,015 ảnh/257 boxes. Class STOP có 102 box train, 10 validation, 12 test. Một annotation sai định dạng được giữ nguyên trong source và ảnh tương ứng bị loại khỏi mọi prepared split; script không đoán cách sửa. Có 89 nhóm SHA-256 trùng; thêm 4,604 cặp dHash gần trùng qua split được rà, loại 2,700 ảnh gần trùng khỏi train/validation (ưu tiên giữ test). So sánh thủ công cho thấy các cặp mẫu là liền kề cùng cảnh/video. Archive không có sequence/video IDs nên không thể chứng minh tách clip hoàn toàn; điều này được ghi rõ trong `dataset-audit.json`.

Giữ nguyên train/val/test của nguồn; không chuyển ảnh giữa các split. Trước khi dùng kết quả, cần audit ảnh trùng và nguồn gốc split vì tài liệu nguồn mô tả số ảnh background rất thấp. Báo cáo test 5.5 phải tính precision/recall/AP theo từng class đích và false positive trên ảnh không có biển.

## License framework, checkpoint và dataset

YOLOX code: Apache-2.0 theo repo chính thức. Official YOLOX-Nano pretrained `.pth`/ONNX có trong model zoo nhưng repo/release không nêu rõ license riêng cho weights; **không tải hoặc sử dụng checkpoint**. Huấn luyện dự kiến từ random initialization. [YOLOX repository](https://github.com/Megvii-BaseDetection/YOLOX), [YOLOX checkpoint listing](https://github.com/Megvii-BaseDetection/YOLOX/blob/main/yolox/models/build.py).

Dataset: CC BY 4.0 theo card; cần giữ attribution khi phân phối dữ liệu/model-derived materials. [Dataset card](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam).

Venv riêng `.venv` dùng Python 3.14.3, PyTorch 2.13.0+cu130, torchvision 0.28.0+cu130 và ONNX Runtime 1.32.0. CUDA tensor operation đã chạy trên NVIDIA GeForce RTX 3050 Laptop GPU (4,294,443,008 byte VRAM). [PyTorch install selector](https://pytorch.org/get-started/locally/).

Test quality audit tại `output/quality-audit/` chọn ảnh tối, mờ, biển nhỏ và target-negative/non-target. `4095.jpg` được xem thủ công và xác nhận là cảnh ban đêm có target speed_50; nguồn không có metadata lighting, nên các metric riêng cho đêm phải ghi rõ là đánh giá trên mẫu nhỏ.

## Điều kiện trước khi đóng gói Android

- Đã chọn YOLOX-Nano; train từ random initialization vì license của pretrained weights chưa xác minh được.
- Huấn luyện, đánh giá test set một lần ở cuối; lưu config, seed, checkpoint hash, class map và attribution.
- Xuất ONNX và so sánh output với framework gốc trên cùng input. Không tích hợp nếu có class mismatch hoặc sai lệch chưa giải thích.
- Giữ model trong experiment APK tách biệt. Chỉ xem xét tích hợp app chính sau đánh giá target-class, license, runtime Android, kích thước, tốc độ và bộ video/negative có license.

Không bật `LaneDetector`, không tạo nhãn tốc độ từ class tổng quát, và không phát cảnh báo từ kết quả benchmark.

## Theo dõi training và đánh giá

Full training dùng batch 6, input 640, AMP, tối đa 100 epoch; đánh giá validation mỗi 5 epoch và early stopping sau epoch tối thiểu 20. Batch 2/4/6 đã qua một optimizer-step smoke trên RTX 3050; peak VRAM lần lượt khoảng 273/548/819 MB. Theo dõi `output/training/yolox_nano_vtsr_5_5/train_log.txt`, `gpu_telemetry.csv`, `run_metadata.json` và checkpoint. Validation dùng reference `pycocotools` thay evaluator C++ tùy chọn để tránh yêu cầu Ninja/compiler ngoài project. Khi hoàn tất, chạy `evaluate_test.py --ckpt output/training/yolox_nano_vtsr_5_5/best_ckpt.pth` từ venv để đánh giá test một lần, lưu COCO mAP, precision/recall tại conf 0.25 + IoU 0.5, confusion matrix và predictions vào `output/evaluation/test-evaluation.json`. Không chạy đánh giá test trong lúc training đang dùng GPU.

## Recovery note · 2026-12-09

Resumed training reached epoch 10 and wrote `start_epoch: 10`. Validation then failed because the optional C++ COCO evaluator attempted to build into a protected user-profile directory. The checkpoint, log, metadata, and telemetry were archived under `output/training/recovery-20261209-validation-error-epoch10/`. The experiment-local evaluator now uses standard `pycocotools`; the wrapper records a failure if a traceback appears even when YOLOX exits with code zero. Batch size 6 passed the same real optimizer-step smoke as batch 2 and 4 and is used for the resumed run.
