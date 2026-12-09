# Giai đoạn 5: kiểm kê model và dữ liệu

## Trạng thái triển khai

Đã tìm được một số model/dataset có nguồn công khai, nhưng chưa có model nào đáp ứng đầy đủ class mục tiêu, giấy phép, nguồn gốc và triển khai offline trên thiết bị. COCO YOLO26n có class tổng quát `traffic light` (ID 9) và `stop sign` (ID 11), nhưng decoder hiện tại chỉ ánh xạ sáu class person/bicycle/car/motorcycle/bus/truck; COCO cũng không có giá trị tốc độ 40/50/60/80, biển cấm đi vào chuyên biệt hoặc trạng thái RED/YELLOW/GREEN. Vì vậy APK không gắn nhãn biển/đèn, không tạo bounding box giao thông và không chạy traffic inference. Giao diện báo `TRAFFIC MODEL UNAVAILABLE`; nút `TRAFFIC AI: OFF` bị khóa cho đến khi có manifest đã được duyệt và Android adapter phù hợp. YOLO26n hiện tại vẫn giữ GPU/CPU fallback riêng của nó.

## Ứng viên dữ liệu biển báo

[star092304/Traffic-sign-detection-VietNam](https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam) công bố giấy phép dataset CC BY 4.0, 10.157 ảnh chia thành train 8.125, validation 1.016 và test 1.016; annotation ở định dạng YOLO. Metadata công bố các lớp mục tiêu và số lượng đối tượng:

| Dataset ID | Lớp | Số lượng |
| ---: | --- | ---: |
| 0 | Cấm đi ngược chiều | 572 |
| 2 | Tốc độ tối đa 40 km/h | 360 |
| 39 | Tốc độ tối đa 50 km/h | 402 |
| 12 | Tốc độ tối đa 60 km/h | 750 |
| 41 | Tốc độ tối đa 80 km/h | 441 |
| 64 | Dừng lại (STOP) | 127 |

Các ID trên là mapping của dataset được công bố, không được coi là mapping của bất kỳ model nào. Dataset liệt kê 82 lớp và nhiều lớp có chênh lệch lớn về số mẫu. Mô tả công bố chỉ có 36 ảnh nền ở train, 2 ở validation và 2 ở test; số nền ít khiến chưa đủ căn cứ đánh giá false positive. Dataset card không mô tả chi tiết cách thu thập, thiết bị, phân chia theo địa điểm/video, hay chất lượng từng lớp. Cần audit nguồn ảnh, near-duplicate/leakage, annotation, kích thước đối tượng và coverage thời tiết/đêm trước huấn luyện.

Model liên kết trên Hugging Face (`thanhhiepvos/Fine_tuned_Vietnam_Traffic_Sign_Detection`) có README/model card trống và không công bố giấy phép trọng số, tensor contract hay mapping lớp. Không dùng model đó.

## Ứng viên dữ liệu đèn giao thông

Dataset 82 lớp ở trên liệt kê `Green Light` (ID 54, 512) và `Red Light` (ID 55, 413), nhưng không liệt kê lớp đèn vàng. Không đáp ứng yêu cầu RED/YELLOW/GREEN.

[Bosch Small Traffic Lights Dataset](https://zenodo.org/records/12706046) có 13.427 ảnh, khoảng 24.000 đèn có bounding box và trạng thái; test ghi nhận RED/YELLOW/GREEN/OFF, median chiều rộng đèn khoảng 8,5 px, có ảnh bị che khuất, ánh sáng thay đổi và đèn chập chờn. Tuy nhiên giấy phép chỉ cho mục đích phi thương mại, dữ liệu ở Đức, tác giả nói rõ dataset không nhằm bao phủ mọi trường hợp hoặc dùng production. Không đưa dataset/model suy ra từ đó vào bản app này; cần xác nhận quyền sử dụng phù hợp và bổ sung dữ liệu Việt Nam.

## Điều kiện để bật traffic AI

- Chọn/huấn luyện model cho cả sáu lớp biển mục tiêu; công bố nguồn pretrained weights, giấy phép, model card, tensor names/shapes, preprocessing, output format, class map và SHA-256.
- Với đèn, phải có class/object detector riêng cho vị trí đèn và classifier RED/YELLOW/GREEN/OFF/UNKNOWN; test cả đầu đèn nhỏ, phản quang/lóa, che khuất, ban đêm, mũi tên, countdown và nhiều hướng đèn. Không suy ra đèn nào áp dụng cho xe nếu chưa có association đáng tin cậy.
- Bổ sung test video có license rõ, split theo clip/địa điểm thay vì frame ngẫu nhiên; đo per-class precision/recall, false positives trên clip không có mục tiêu, latency/FPS trên SM-S721B cho GPU và CPU.
- Chỉ sau các bước trên mới thêm adapter LiteRT/ONNX Runtime và manifest vào `app/src/main/assets/`. Nút traffic AI và kết quả hiện giữ disabled/empty cho đến khi đó.

## Chưa kiểm thử được

Không có video kiểm thử biển báo/đèn được cung cấp trong repository. Các bài test unit hiện chỉ kiểm tra bộ lọc đầu ra đèn: bằng chứng tổng hợp yếu, lóa, che khuất hoặc không ổn định phải cho `UNKNOWN`; chúng không đại diện cho kiểm thử model, chất lượng nhận diện, false positive/negative, FPS hay độ chính xác thực tế.

## Kiểm tra model bổ sung và quyết định triển khai

### Biển báo Việt Nam: VTSR

[liamxdev/vtsr](https://huggingface.co/liamxdev/vtsr) công bố YOLOv8n, 56 mã biển, input 640 × 640, artifact ONNX INT8 (`vtsr_int8.onnx`, 3.37 MB) và TorchScript FP16. Model card khai báo AGPL-3.0; dữ liệu gốc được nêu là Vietnam Traffic Sign Dataset v3, license CC BY 4.0. [Mapping lớp](https://huggingface.co/liamxdev/vtsr/blob/main/label-mapping.json) có `P-102` (cấm đi ngược chiều) và `P-127` (tốc độ tối đa cho phép) nhưng P-127 là một class chung, không tách 40/50/60/80; mapping công bố cũng không có R-122 (STOP). Do đó model không đủ class mục tiêu và chưa tích hợp.

ONNX Runtime Mobile có đường chạy trên Android; có thể thử CPU hoặc Android NNAPI sau khi xác nhận các operator của model. Đây chỉ xác nhận runtime có lựa chọn Android, không phải benchmark hay bằng chứng model này đã chạy được trên thiết bị của dự án. [ONNX Runtime Mobile](https://onnxruntime.ai/docs/get-started/with-mobile.html), [NNAPI Execution Provider](https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html).

Repo [Secret350/Real-time-Traffic-Signs-Detection](https://github.com/Secret350/Real-time-Traffic-Signs-Detection) công bố dự án MIT, YOLOv11s với 32 lớp và EasyOCR để đọc con số tốc độ; class `Gioi han toc do` vẫn là lớp phát hiện chung. Hướng dẫn tập trung `.pt`/desktop, chưa có artifact ONNX/TFLite và manifest tensor/class map đã kiểm chứng cho app này; mô tả dataset trộn Kaggle với dữ liệu tự gán nhãn nhưng chưa xác lập license riêng cho toàn bộ dữ liệu. Không chọn để tích hợp.

### Đèn giao thông Việt Nam

[Vietnam Traffic Light Model của Dips Workspace](https://universe.roboflow.com/dips-workspace-kcaez/vietnam-traffic-light-m5wyq) nêu 512 ảnh, 2 class Red/Green, checkpoint YOLOv11n và license CC BY 4.0; trang quảng bá mAP@50 92.3%, precision 92.4%, recall 87.4%. Trang cung cấp đường gọi API Roboflow với API key, không công bố artifact ONNX/TFLite để nạp offline, class Yellow hoặc đánh giá Yellow. Không tích hợp model này.

Bosch Small Traffic Lights Dataset có trạng thái RED/YELLOW/GREEN/OFF và ảnh đèn nhỏ/che khuất, nhưng dữ liệu Đức và giấy phép phi thương mại theo đánh giá ở trên. Dataset này không thay cho model nhận diện tín hiệu Việt Nam và không được đưa vào app.

### Cơ chế nạp model trong app

`TrafficModelLoader` chỉ đọc bundle cục bộ `traffic_models.json`; không tải model hoặc gửi frame ra mạng. Manifest schema 1 cần ghi riêng từng model: URL nguồn trọng số, license model, URL/license dataset, tên và SHA-256 asset, định dạng TFLITE/ONNX, input/output tensor contract, preprocessing, decoder và class map. Validator yêu cầu đủ 6 class biển (`SPEED_LIMIT_40/50/60/80`, `STOP`, `NO_ENTRY`) và class đèn (`TRAFFIC_LIGHT`, `RED`, `YELLOW`, `GREEN`). Loader xác minh SHA-256 trước khi gọi `TrafficModelAdapterFactory`; manifest cũng phải có digest được allowlist trong build. Allowlist đang rỗng và adapter chưa được đăng ký, nên trạng thái chính xác là `TRAFFIC MODEL UNAVAILABLE`.

Lỗi manifest, license/source/tensor contract hoặc checksum sẽ trả `TRAFFIC MODEL ERROR`; thiếu model, manifest chưa được duyệt hoặc chưa có adapter sẽ trả `TRAFFIC MODEL UNAVAILABLE`. CameraX/MP4 chỉ gọi traffic coordinator nếu cả hai detector báo `LOADED`; trong build hiện tại không có đường nào tạo kết quả giao thông.
