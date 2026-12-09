# Third-party notices

## VTSR experimental image model

- Model: [liamxdev/vtsr](https://huggingface.co/liamxdev/vtsr), SHA-256 `08586b55e8761ba257035a4c1fcd12aeec5ae5206eb737f4fe16029e64c01854`.
- The upstream model card declares AGPL-3.0. Review the model card and its license before redistribution.
- Class mapping derived from the upstream model assets; the VTSR adapter and decoder are in `app/src/main/java/com/aidrive/assist/ai/VtsrImageSignRecognizer.kt`.
- Dataset provenance reported by the upstream card: Vietnam Traffic Sign Dataset v3, CC BY 4.0.

## ONNX Runtime Android

- Maven: `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`.
- License: MIT. Upstream source and license: [Microsoft ONNX Runtime](https://github.com/microsoft/onnxruntime).

The VTSR model is experimental and image-only in this app. It has no STOP class and does not distinguish numeric 40/50/60/80 speed-limit values. It must not produce driving instructions or safety alerts.
