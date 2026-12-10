# Phase 6.4 validation report

## Outcome

The crop-only HSV heuristic and independent temporal tracker passed their JVM tests, and the S2TLD evaluation reproduced successfully. The heuristic is **not ready for app integration**: its overall accuracy was 42.73%, with only 21.21% recall for red and 49.02% for green. It classified many active red and green lamps as UNKNOWN. The main app and UI remain unchanged; the implementation remains under `app/src/test/`.

## Dataset and evaluation scope

- Dataset: SÂ²TLD 1080×1920 archive; SHA-256 `c81b968f8c365415c5f76f2fbfa5503b0bccdcb7926e75abf472cbc52b07a5de`.
- Evaluated 2,436 labeled object crops from the archive's annotated frames.
- Each crop came from the ground-truth box. This measures color classification only; it excludes YOLO26n detection misses, tracking, camera or MP4 integration, and device performance.
- The imagery is Chinese road footage. It does not satisfy the separate Vietnamese camera and video validation gate.
- No dataset archive or extracted frames are included in the repository.

## Results

Overall accuracy was 1,041/2,436 (42.73%). Confusion matrix rows are ground truth; columns are predictions.

| Ground truth | RED | YELLOW | GREEN | UNKNOWN | Support |
|---|---:|---:|---:|---:|---:|
| RED | 262 | 67 | 1 | 905 | 1,235 |
| YELLOW | 0 | 73 | 0 | 2 | 75 |
| GREEN | 1 | 0 | 400 | 415 | 816 |
| UNKNOWN | 3 | 1 | 0 | 306 | 310 |

| State | Precision | Recall |
|---|---:|---:|
| RED | 98.50% | 21.21% |
| YELLOW | 51.77% | 97.33% |
| GREEN | 99.75% | 49.02% |
| UNKNOWN | 18.80% | 98.71% |

The strong red and green precision is paired with poor recall because the classifier abstains on many active-lamp crops. YELLOW has only 75 examples, so its score is based on a small sample. Do not interpret these numbers as whole-frame detector accuracy or driving guidance.

## Validation

- `testDebugUnitTest --rerun-tasks -PtrafficLightEvalZip=<local S2TLD ZIP>`: **PASS**, 21 tests, 0 failures, 0 errors, 0 skipped. This includes four classifier/tracker tests and the archive evaluation test.
- `assembleDebug`: **PASS**. APK size 193,271,277 bytes; SHA-256 `61305b635c80838bf28c2bb375ef34ca8038332b6ab22c292d22d0aa124d9cf8`.
- Emulator smoke test: **PASS** on `emulator-5554` (x86_64, API 37). The main activity remained resumed; app logcat contained no `FATAL EXCEPTION` or ANR. The screenshot and app logcat are saved under `output/`. This only validates app startup, not on-device traffic-light inference.
- On this Windows host the Gradle test worker could not load test classes when launched from the workspace path containing Vietnamese characters. The same current source was copied to a temporary ASCII path for the successful Gradle test and APK build; no source files were changed in that copy.
- No traffic-light inference or device performance benchmark was run. The heuristic is test-only and is not connected to the app's camera or video pipeline.

Generated artifacts: [`s2tld-hsv-report.txt`](output/s2tld-hsv-report.txt) and [`s2tld-hsv-predictions.csv`](output/s2tld-hsv-predictions.csv).

## Decision and remaining gate

Keep this implementation as an offline experiment. Do not integrate it into the main app or present its labels to drivers. Revisit integration only after evaluating a separately labeled Vietnamese camera and MP4 set, improving red/green recall while retaining conservative UNKNOWN behavior, and validating the complete detector-to-state pipeline on the emulator.
