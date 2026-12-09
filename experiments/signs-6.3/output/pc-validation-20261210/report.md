# YOLO11s Vietnam: full labeled test split

- Dataset: 1015 official test images; 257 target boxes.
- Target counts at conf 0.25, IoU 0.50: TP 243, FP 21, FN 14.
- Target precision: 0.9205; recall: 0.9455.
- Full pipeline latency on this PC: median 119.0 ms, p95 207.1 ms.
- Batch-1 wall time: 156.5 seconds. This is not emulator or phone performance.

| Class | TP | FP | FN | Precision | Recall |
|---|---:|---:|---:|---:|---:|
| no_entry | 65 | 6 | 4 | 0.9155 | 0.9420 |
| speed_40 | 36 | 2 | 3 | 0.9474 | 0.9231 |
| speed_50 | 22 | 2 | 5 | 0.9167 | 0.8148 |
| speed_60 | 69 | 9 | 2 | 0.8846 | 0.9718 |
| speed_80 | 39 | 2 | 0 | 0.9512 | 1.0000 |
| stop | 12 | 0 | 0 | 1.0000 | 1.0000 |

The test split contains still images and annotations, not an annotated video sequence.
