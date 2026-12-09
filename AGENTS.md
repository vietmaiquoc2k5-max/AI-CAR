# Repository Guidelines

## Project Structure & Modules

This is a single-module Android app. `app/src/main/java/com/aidrive/assist/` contains the Kotlin UI and lifecycle code; `ai/DriveAnalysis.kt` holds contracts for future model, vehicle tracking, and lane analysis implementations. The manifest is in `app/src/main/AndroidManifest.xml`. Gradle configuration and the wrapper live at the repository root. Keep bundled assets under `app/src/main/assets/` and tests under the app's standard `src/test` or `src/androidTest` source sets.

## Build & Development

- `gradlew.bat assembleDebug` builds the debug APK from the repository root.
- `gradlew.bat installDebug` installs it on a connected device or emulator.
- `gradlew.bat clean` clears generated build outputs.

Use JDK 17 or newer, Android SDK Platform 37, and Build-Tools 36.0.0. The application has no network permission and should keep runtime features on-device.

## Android Emulator Validation

- Use the connected Android Emulator `emulator-5554` as the default test device. Confirm it with `adb -s emulator-5554 get-state` and verify ABI/API before installing; do not install on a physical device unless explicitly requested.
- Set `ANDROID_USER_HOME=C:\AndroidTestHome` for ADB commands when the environment requires it. Always scope device actions with `-s emulator-5554`.
- For model experiment phases, install the phase-specific experiment APK, launch its package/activity, and verify the ONNX Runtime native library for the emulator ABI loads successfully.
- Run actual inference on the experiment's bundled or user-selected test inputs. Inspect app status/report and Logcat for completed inference, `FATAL EXCEPTION`, and ANR; preserve the resulting report, logs, and emulator screenshot under the relevant experiment output directory.
- Advance to the next phase only after the current phase's emulator inference succeeds. Keep the main app unchanged during model experiments, do not re-enable `LaneDetector`, and never fabricate detections or results.
- After implementation changes, build, install, launch, and validate on the emulator, then fix and repeat for any failures. Do not use a physical device as a fallback.

## Kotlin Style

Follow Kotlin official style with four-space indentation. Use `UpperCamelCase` for classes, `lowerCamelCase` for functions and properties, and descriptive package names under `com.aidrive.assist`. Keep camera lifecycle work in the activity/UI layer and perception contracts or implementations in `ai/`. Avoid adding UI claims or detections that are not backed by a running model.

## Testing

No automated test framework or tests are configured yet. Add unit tests under `app/src/test` for pure logic and instrumentation tests under `app/src/androidTest` for Android behavior. Run the relevant Gradle test task and `assembleDebug` before submitting changes.

## Commits & Pull Requests

No Git history is available to establish a commit convention. Use short imperative subjects such as `Add offline voice status`. Pull requests should summarize behavior, list validation commands and results, link related work, and include screenshots for UI changes.

## Safety & Configuration

Do not commit signing keys, credentials, or machine-specific `local.properties`. Never emit collision alerts from empty or fabricated analysis. The app must not control vehicle systems; demo playback uses a local file selected by the user.
