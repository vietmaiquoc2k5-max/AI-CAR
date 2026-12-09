# Test quality-set review

- `darkest_01.jpg` includes a visibly night road scene (`4095.jpg`) with a speed_50 annotation; it was visually confirmed as night. Dark close-up sign crops are also present and should be treated as low-light/low-resolution hard cases, not necessarily road scenes at night.
- `blurriest_01.jpg` selects very small and visibly soft sign crops, including STOP examples. The blur score is a heuristic and is affected by image size and black letterbox regions.
- `smallest_target_01.jpg` contains the smallest target boxes from the official test split for small-sign evaluation.
- `negative_01.jpg` shows target-negative frames. Some have other traffic-sign classes; target detections on them count as false positives.

These views verify that the test split includes a night scene, blurry/small signs, and target-negative or non-target-sign scenes. They do not make the overall dataset a representative night-driving benchmark.
