# VTSR PC experiment (not packaged in the Android app)

## Artifact and provenance

- Model: `models/vtsr_int8.onnx`, from `liamxdev/vtsr` on Hugging Face.
- Model license stated on the model card and ONNX metadata: AGPL-3.0.
- Training dataset stated by the model card: Vietnam Traffic Sign Dataset v3, Roboflow Universe, CC BY 4.0.
- Label source: `label-mapping.json`, kept beside this report.
- Model size: 3,367,466 bytes.
- Model SHA-256: `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`.
- Label mapping SHA-256: `1097cc476bd56c4037ba6e19b7a974872e8733ee0bfaad4f1a0bb381a8315d1e`.

## Contract verified from ONNX graph

- ONNX checker passes.
- Input: `images`, float32 `[1, 3, 640, 640]` (NCHW).
- Output: `output0`, float32 `[1, 60, 8400]`.
- The output is YOLO detection output without embedded NMS. Decoder used in `infer.py`: 4 xywh values plus 56 class scores; per-class NMS IoU 0.45.
- ONNX metadata contains all 56 class codes. `label-mapping.json` contains 56 descriptions, with no missing description keys.
- Preprocessing used: RGB, stretch to 640 x 640, float32 normalized to [0, 1]. The Roboflow dataset page declares the same stretch resize for its dataset version.

## PC inference

Environment is isolated in `.venv/` and uses ONNX Runtime 1.32.0, ONNX 1.23.2, NumPy 2.5.5 and Pillow 13.0.0. CPU provider is used.

The positive sample `images/roboflow_example1_thumb.jpg` is the public example image linked from the Roboflow Universe model page for the CC BY 4.0 Vietnam Traffic Sign Dataset. Attribution: **Vietnam Traffic Sign Dataset**, by giang, Roboflow Universe, https://universe.roboflow.com/giang-yp9g1/vietnam-traffic-sign-altsi (CC BY 4.0). It is a 200 x 200 thumbnail and belongs to the same project distribution, so this is only a smoke test, not independent accuracy evaluation.

At confidence threshold 0.25, the actual CPU run produced:

| Code | Vietnamese label | Confidence | Box (x1, y1, x2, y2) |
| --- | --- | ---: | --- |
| P-106a | Cấm xe ô tô tải | 0.9928 | (15.43, 50.09, 44.06, 103.72) |
| P-131a | Cấm đỗ xe | 0.9963 | (101.33, 55.33, 138.04, 122.32) |

CPU inference was 338.17 ms on this PC for the 200 x 200 sample. It is not a phone benchmark. The repository's existing `video_test_capture.png` was also run as a negative smoke image; it produced no detections at 0.25.

Outputs:

- `results/roboflow_example1_thumb_vtsr.png`: annotated detections.
- `results/roboflow_example1_thumb_detections.csv`: class, confidence and bounding boxes.
- `results/roboflow_example1_thumb_run.json`: exact run metadata and all 56 codes.
- `results/video_test_capture_vtsr.png`, `results/video_test_capture_run.json`: negative smoke run.

Run again with:

```powershell
experiments/vtsr/.venv/Scripts/python.exe experiments/vtsr/infer.py experiments/vtsr/images/roboflow_example1_thumb.jpg
```

## Class coverage vs requested targets

VTSR does cover `P-102` (no entry) and `P-127` (generic maximum speed limit). It does **not** have a STOP/R-122 class, and it does not split P-127 into 40/50/60/80. It therefore fails the requested six-target class contract even though the PC smoke inference worked.

## Android integration research (not implemented)

ONNX Runtime documents the Android Java/Kotlin artifact `com.microsoft.onnxruntime:onnxruntime-android`; CPU is the recommended first provider for quantized models. NNAPI is available but model/device support and performance must be tested. This graph contains `ConvInteger` and `DynamicQuantizeLinear`, so NNAPI compatibility must not be assumed; CPU must be validated first on-device.

No Android files, manifest, loader, allowlist, or APK were modified. VTSR cannot satisfy the existing `TrafficModelLoader` required sign classes, and the current coordinator expects both sign and light modules to be loaded. It must not be worked around with fabricated classes or a fake light detector. A future adapter must use the real ONNX tensor contract and remain a separate experimental module until class and license decisions are approved. The model's AGPL-3.0 terms also need review before redistribution or bundling.

## Other candidate repositories checked

- `Khoi0703/vn-traffic-sign`: README describes a 52-class YOLO11 pipeline and ONNX export, but the repository does not declare a license in its visible root files/readme, and its `models/` directory is described as ignored training output rather than a released checkpoint. Not ready to use as a pretrained artifact without license and weights verification.
- `LinhNhat07/VR-TSD-Vietnamese-Traffic-Sign-Recognition`: README describes a 58-class dataset, a shipped 40-class `best.pt`, and a desktop voice extension; the repository page does not state a model/code license or provide verified ONNX tensor metadata. Its class mapping still needs inspection against the six required targets. It is not a drop-in Android/ONNX alternative yet.
