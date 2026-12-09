# Drivable-area segmentation evaluation — 2026-12-10

## Decision

Keep segmentation isolated in `experiments`; do not integrate into the main app. Both model runs are genuine inference, but the available Vietnamese road clip has no frame-wise ground-truth masks. Visual output cannot establish accuracy or safe-road coverage. Only one local MP4 was available, so multi-video accuracy evaluation and a 15-minute main-app soak were not claimed or run. `LaneDetector` remains disabled.

## YOLOPv2

Existing PC and Android reports show finite output and TorchScript/ONNX parity on the official example, but no paired ground truth. On emulator CPU, mean model inference was 237.2 ms; full preprocessing/inference/decode averaged 316.9 ms (3.2 FPS), and sampled peak PSS was 323,915 KiB. The checkpoint is 156 MB and derived ONNX is 90.98 MB. These numbers are from the existing single-image experiment, not a camera stream.

The source code is MIT, but no separate checkpoint license was identified. The open [upstream pretrained-weight licensing issue](https://github.com/CAIC-AD/YOLOPv2/issues/71) asks whether commercial deployment is permitted, and [BDD100K terms](https://github.com/bdd100k/bdd100k/blob/master/doc/source/license.rst) are separate. Rights remain unresolved, so the checkpoint stays isolated.

## Lighter alternative: TwinLiteNet LiteRT

The available 3.08 MB TFLite artifact/model card declares MIT licensing ([model card](https://huggingface.co/litert-community/TwinLiteNet-LiteRT)); its stated training source is BDD100K. It was tested in the separate experiment APK against the one locally available Vietnamese traffic MP4 (1920×1080, 121,067 ms): five windows across the clip, five real frame inferences per window, 300 ms spacing. The app checked output shape and finite logits, then temporally smoothed each window independently. No fabricated masks or labels were used.

- All 25 frame outputs were finite. Mean CPU inference was 416.7 ms/frame (min 338.9, max 497.5; inference-only, about 2.4 FPS). GPU backend was unavailable on the emulator and CPU fallback succeeded.
- Emulator PSS after the run was 255,707 KiB; RSS was 375,276 KiB.
- Drivable mask fractions by window were 0.0882, 0.0863, 0.1534, 0.0802, and 0.1013. Visual inspection found broad mask spill through a large intersection and some edge spill. This is qualitative only, not an accuracy score.
- No ground-truth annotation was available; Vietnamese-road accuracy is unverified. The declared MIT license is recorded, but the BDD100K training-data terms are distinct and should be reviewed for a production use case.

At 1 inference/second, measured model time is below the one-second cadence, but these were offline MP4 samples, not a live camera pipeline. They do not measure app-level FPS/latency under concurrent YOLO26n, ObjectTracker, or VTSR load, repeated toggle/camera transitions, or 15-minute stability. Given unverified accuracy and no multi-video GT, the stage does not meet the integration gate. No main-app `DrivableAreaDetector`, overlay, or toggle was added.

## Artifacts

`model-report.txt` contains per-window timings, fractions, tensor contracts, and backend. `roadseg-window-overview.png` and `roadseg-complete.png` are real emulator artifacts. `logcat-full.txt` and `logcat-roadseg.txt` contain the captured device logs; no `FATAL EXCEPTION`, `ANR in`, or `Fatal signal` marker was found. GPU initialization logged a fallback warning; LiteRT then loaded the model on CPU and completed all 25 inferences. Screenshots and logs remain local and are ignored by Git.
