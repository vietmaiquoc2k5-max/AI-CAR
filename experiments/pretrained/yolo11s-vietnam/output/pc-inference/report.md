# YOLO11s Vietnam sign model: PC inference

- Runtime: ONNX Runtime 1.32.0 CPUExecutionProvider
- Input: `images` tensor(float) [1, 3, 640, 640]
- Output: `output0` tensor(float) [1, 86, 8400]
- Classes: 82; confidence threshold 0.25; match IoU 0.50
- Seven held-out dataset test images: target TP 7, FP 1, FN 0
- Batch-1 pipeline wall time: 7911.0 ms for 7 images; mean ONNX inference (Ultralytics reported): 453.1 ms/image

| Image | Ground truth target | Target detections | TP / FP / FN | Inference ms |
|---|---|---|---|---:|
| P-102_1010.jpg | No Entry | No Entry (0.83) | 1 / 0 / 0 | 469.6 |
| speed_40_0468.jpg | Speed limit 40km/h | Speed limit 40km/h (0.91) | 1 / 0 / 0 | 495.2 |
| speed_50_2914.jpg | Speed limit 50km/h, Speed limit 50km/h | Speed limit 50km/h (0.88), Speed limit 50km/h (0.80), Speed limit 60km/h (0.74) | 2 / 1 / 0 | 506.0 |
| speed_60_6418.jpg | Speed limit 60km/h | Speed limit 60km/h (0.90) | 1 / 0 / 0 | 452.1 |
| speed_80_3715.jpg | Speed limit 80km/h | Speed limit 80km/h (0.93) | 1 / 0 / 0 | 408.2 |
| STOP_3478.jpg | Stop | Stop (0.92) | 1 / 0 / 0 | 408.7 |
| NO_SIGN_1705.jpg | none | none | 0 / 0 / 0 | 431.7 |
