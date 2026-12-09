# YOLOPv2 checkpoint notice

## Provenance and files

- Official project: [CAIC-AD/YOLOPv2](https://github.com/CAIC-AD/YOLOPv2)
- Official checkpoint release: [V0.0.1](https://github.com/CAIC-AD/YOLOPv2/releases/tag/V0.0.1), release commit `8e69e4c`.
- Official checkpoint URL: `https://github.com/CAIC-AD/YOLOPv2/releases/download/V0.0.1/yolopv2.pt`
- Pretrained source named by the project: BDD100K.
- Downloaded checkpoint: `yolopv2.pt`, 156,380,200 bytes.
- Locally computed checkpoint SHA-256: `f2a8c8374203ae3e67ff9c184e931f763957de92a993b23269e4e721627f1f8c`.
- The release did not provide a SHA-256 digest; this local hash verifies the saved file, not an upstream-published checksum.
- The checkpoint, derived ONNX, and official sample photo are kept in the local workspace and excluded from the public Git upload while redistribution rights remain unclear.
- Derived experiment model: `yolopv2-drivable-area-fp32.onnx`, 90,981,578 bytes, SHA-256 `dfbe824671123783dc7695ec19337f9d491e2eb46464089671e2c8e5e3c1f5ce`.
- Source archive at tag `V0.0.1`: `source/yolopv2-v0.0.1.zip`, SHA-256 `c65cf55208db9a913e6c56040523814d1716f52d0869a6d5d1bf89c46fa7ac7d`.
- Main-source archive used to inspect preprocessing and mask decoding: `source/yolopv2-main.zip`, SHA-256 `1b02ec0eaaab5a0f5dced6adb00fcf22730554283b56a4f1c6b035c5cb999ae4`.

## Licensing review

The project repository states that YOLOPv2 is released under MIT, and its checked-in code license is MIT. The public checkpoint is linked from the project, but the release does not include a separate checkpoint license or checksum. An open project issue asks whether the official pretrained weights are covered for commercial deployment and has no maintainer answer as of 2026-12-09: [issue #71](https://github.com/CAIC-AD/YOLOPv2/issues/71).

The project README says its experiments use BDD100K. BDD100K's data terms grant general use for educational, research, and not-for-profit purposes, with commercial rights limited to BDD/BAIR Commons members and affiliates unless separately licensed. The terms do not themselves resolve the pretrained checkpoint's rights. Therefore this checkpoint and derived ONNX are retained for isolated evaluation only; do not integrate, redistribute, or use commercially until the weight and data rights are clarified.

References: [YOLOPv2 README](https://github.com/CAIC-AD/YOLOPv2), [YOLOPv2 MIT license](https://github.com/CAIC-AD/YOLOPv2/blob/main/LICENSE), [official release](https://github.com/CAIC-AD/YOLOPv2/releases/tag/V0.0.1), [checkpoint licensing issue](https://github.com/CAIC-AD/YOLOPv2/issues/71), [BDD100K license](https://github.com/bdd100k/bdd100k/blob/master/doc/source/license.rst).

## Tensor contract and use

The checkpoint was run on CPU using the official project's image preprocessing and decoder:

- Input: `float32 [1, 3, 384, 640]`, RGB, NCHW, pixel values divided by 255.
- Preprocessing: stretch input to `1280x720`, resize/letterbox to `640x384` with 12 rows of padding at top and bottom.
- Original checkpoint output tuple: `([detection, anchor_grid], drivable_area_logits, lane_logits)`.
- Exported ONNX has one input `images` and one output containing only drivable-area logits: `float32 [1, 2, 384, 640]`.
- Decoder removes rows `12:372`, bilinear-upsamples by 2, then takes argmax over the two drivable-area classes to form `720x1280` mask.
- Detection and lane outputs are not in the exported graph. No object distance, alert, or traffic instruction is produced.

The ONNX graph passes `onnx.checker` and ONNX Runtime CPU inference on the official sample differs from the TorchScript segmentation logits by maximum absolute error `1.36e-5` and mean absolute error `5.40e-8`.

## Validation scope

PC and emulator smoke tests used the official `data/example.jpg`. That image has no paired ground-truth drivable-area mask, so these runs validate loading, tensor shapes, finite output, export parity, and performance only; they do not establish segmentation accuracy.

See [YOLOPv2 experiment validation](../../yolopv2/output/validation-20261209.md) for the PC and emulator results. The main app was not changed.
