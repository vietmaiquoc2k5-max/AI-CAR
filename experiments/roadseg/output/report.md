# Stage 3 — drivable-area segmentation experiment

Status: TwinLiteNet loaded and completed real inference on five nearby frames from the user-provided MP4 in the separate roadseg experiment APK. The main application was left unchanged.

## Model and verification

- TwinLiteNet exported as LiteRT/TFLite from the MIT-licensed upstream model and MIT-licensed export card.
- Artifact: 3,084,552 bytes; SHA-256 `D4D2397E8FCD70007151231E6106CAF62EC2AE902B78C3E7095EBD1105289917`.
- Input contract: float32 `[1,3,360,640]`, RGB NCHW, values divided by 255.
- Outputs: two float32 `[1,2,360,640]` logits (drivable area and lane line). The APK verified one input buffer (691,200 floats), two output buffers (460,800 floats each), and finite results. Only the drivable-area output is displayed.
- LiteRT x86_64 native library loaded successfully. GPU compilation was unsupported on this emulator, so the model ran on CPU.

## Run

- Device: `emulator-5554`, x86_64, API 37.
- Source frame: `1920x1080`; five samples spaced 300 ms around 39.76 s.
- CPU inference times: `292.5, 243.3, 245.8, 235.2, 267.8 ms`; mean `257.0 ms/frame` for this emulator run.
- Temporal smoothing: EMA on class-logit margin, 0.65 current / 0.35 prior, over five nearby samples.
- Smoothed class-1 mask: `18,307 / 230,400` pixels. It is rendered as a semi-transparent green overlay on the source frame.
- No FATAL or ANR for the experiment package appeared in the captured filtered log.

The checkpoint was trained on BDD100K. This MP4 has no annotated drivable-area ground truth, so the mask is an experiment preview only; accuracy on Vietnamese roads is unknown. The UI labels that limitation and provides no driving guidance. The second lane-line output is not drawn or integrated, and the legacy LaneDetector remains disabled.

## Artifacts

- `model-report.txt`: report emitted by the installed app.
- `logcat.txt`: successful LiteRT native library load, CPU model load, and completed inference.
- `result.png`: final source frame and green model mask.
- `roadseg-smoothed-margin.f32` is stored in the app sandbox on the emulator; the on-screen image is preserved locally.
