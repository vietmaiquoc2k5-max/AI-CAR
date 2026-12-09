# Bundled object detection model

- Model: Ultralytics YOLO26n detection, LiteRT/TFLite `w8a32` (int8 weights, float32 activations), export version 8.4.188.
- Official artifact: [YOLO Flutter release v0.7.0](https://github.com/ultralytics/yolo-flutter-app/releases/download/v0.7.0/yolo26n_w8a32.tflite).
- Export metadata: task `detect`, input size 640 x 640, 3 channel RGB, `end2end=false` (raw output, app-side NMS), COCO class map.
- Input contract verified with LiteRT on SM-S721B: float32 NCHW `[1,3,640,640]`, RGB, values `[0,1]`, aspect-preserving letterbox with black (0.0) padding.
- Output contract verified with LiteRT on SM-S721B: float32 `[1,84,8400]`; channels 0..3 are normalized center-x/center-y/width/height (0..1), channels 4..83 are the 80 COCO class scores. The decoder verifies tensor types/shapes at startup and scales normalized coordinates to the 640-pixel input before removing letterbox padding. NMS is class-aware and runs on-device.
- Classes displayed: person (0), bicycle (1), car (2), motorcycle (3), bus (5), truck (7), using the model's embedded COCO map.
- SHA-256: `15C3726C854DE95B3B676AA677F7F57727CB61221012AA741A9CC383C1665E50`.
- License declared in the model metadata: AGPL-3.0. See [Ultralytics licensing](https://www.ultralytics.com/license). This is a bundled model, not a paid inference API. Confirm AGPL obligations or obtain an appropriate license before distributing a proprietary app.

This build is experimental and intended for safe testing only. It does not estimate physical distance, issue collision or lane alerts, or control a vehicle. Lane detection is paused and no lane processing runs. The COCO head contains generic `traffic light` (9) and `stop sign` (11) categories, but the app decoder currently maps only the six classes listed above; these generic classes do not provide signal state or the required speed values/no-entry class. Traffic recognition remains unavailable without a validated model bundle. Bounding boxes are visual detections only. Do not use this prototype to make driving decisions.

## Re-exporting

The bundled artifact is used directly; no conversion script is required. If replacing it, pin the Ultralytics version and export configuration, then re-check tensor names/shapes, data types, channel order, normalization, letterbox behavior, metadata labels, and NMS semantics against that exact artifact before changing the decoder. The official exporter example is:

```python
from ultralytics import YOLO

YOLO("yolo26n.pt").export(format="litert", nms=None, imgsz=640, quantize="w8a32")
```
