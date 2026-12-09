Debug-only YOLO validation image

- `ultralytics_bus.jpg` is the official Ultralytics sample image from https://github.com/ultralytics/assets/blob/main/im/bus.jpg.
- It visibly contains a bus and multiple people, allowing the debug inference path to check classes 5 and 0. It is only packaged in the debug APK and is not camera output or a fabricated detection.
- This test image validates preprocessing, tensor execution and decode on a known static input. It does not substitute for testing the car class with a car image or validating live-camera overlay mapping.
