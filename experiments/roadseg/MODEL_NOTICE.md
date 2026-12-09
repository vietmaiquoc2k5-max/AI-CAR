# TwinLiteNet drivable-area experiment

- Source model card: https://huggingface.co/litert-community/TwinLiteNet-LiteRT
- Upstream model/code: https://github.com/chequanghuy/TwinLiteNet
- Upstream and exported model license: MIT.
- Artifact: `twinlite.tflite`, 3,084,552 bytes, SHA-256 `D4D2397E8FCD70007151231E6106CAF62EC2AE902B78C3E7095EBD1105289917`.
- Contract: RGB NCHW float input `[1,3,360,640]`, divided by 255; two float logits `[1,2,360,640]` for drivable-area and lane-line. Class index 1 is the positive mask per upstream visualization code.
- The APK is a separate experiment. The overlay visualizes only the model's class-1 drivable-area mask and applies temporal EMA smoothing to five nearby sampled frames. It does not render lane output, re-enable legacy `LaneDetector`, or give driving commands.
- The model is trained on BDD100K, so Vietnamese road-domain accuracy has not been established. No ground-truth segmentation labels are available for the provided MP4.
