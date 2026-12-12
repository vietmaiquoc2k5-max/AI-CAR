# Kiểm thử Samsung Galaxy S24 FE — Phase 6.9

**Chưa có S24 FE trong ADB ở lượt triển khai này. APK ARM64 đã chuẩn bị; chưa có số đo FPS/latency/RAM/nhiệt hay kiểm chứng giọng nói trên điện thoại thật. Không lấy kết quả emulator thay cho điện thoại.**

APK chỉ lưu cục bộ: `output/signs69-arm64-v8a.apk`, package `com.aidrive.assist.internal`. Không đưa weights/APK lên GitHub, cloud hoặc chia sẻ công khai. So khớp hash APK trong build-validation cuối trước khi cài.

## Kết nối và xác định đúng máy

Bật USB debugging trong Developer options, cắm cáp dữ liệu và chấp nhận RSA trên chính điện thoại. Trên Windows có thể cần driver OEM; xem [hướng dẫn Android](https://developer.android.com/studio/run/device). Thực hiện tại bàn thử hoặc khi xe đã đỗ, không thao tác lúc lái xe.

```powershell
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l
$phoneSerial='THAY_BANG_SERIAL_CUA_S24_FE'
& $adb -s $phoneSerial get-state
& $adb -s $phoneSerial shell getprop ro.product.manufacturer
& $adb -s $phoneSerial shell getprop ro.product.model
& $adb -s $phoneSerial shell getprop ro.product.cpu.abi
& $adb -s $phoneSerial shell getprop ro.build.version.sdk
```

Phải đối chiếu `samsung`, ABI `arm64-v8a`, model trong Cài đặt → Thông tin điện thoại và nguồn Samsung đúng biến thể. Ví dụ [Samsung xác nhận SM-S721B/DS là Galaxy S24 FE](https://www.samsung.com/uk/support/model/SM-S721BZKDEUB/). Không chọn máy chỉ theo thứ tự ADB hoặc dùng serial emulator. Nếu `unauthorized`, chưa thấy máy, model không khớp hoặc chưa được phép cài: dừng phần cài, giữ APK/hướng dẫn để kiểm thử sau.

Sau khi đã xác nhận đúng máy và được phép cài bản nội bộ:

```powershell
& $adb -s $phoneSerial install -r experiments/signs-6.9/output/signs69-arm64-v8a.apk
& $adb -s $phoneSerial shell am start -W -n com.aidrive.assist.internal/com.aidrive.assist.MainActivity
```

`-r` cập nhật tại chỗ. Nếu báo chữ ký không khớp, giữ nguyên app/dữ liệu và tìm đúng khóa ký; **không uninstall, clear data hoặc dùng tùy chọn bỏ qua lỗi chữ ký**. Bản debug có property `internalDebugStoreFile` để dùng khóa debug cục bộ sẵn có, không commit khóa.

## Biển báo và giọng offline

1. Mở Cài đặt trong app, bật nhận diện biển báo riêng. Giữ các tính năng road/distance/light/collision/lane OFF. Mặc định giọng đọc OFF mỗi lần mở app; âm lượng/tốc độ đọc được nhớ riêng.
2. Kiểm tra trạng thái giọng vi-VN. App chỉ chọn voice không yêu cầu mạng, không mang cờ dữ liệu chưa cài, không chọn network voice; tổng hợp thử ra WAV trước khi cho phép đọc. Xem [Voice API](https://developer.android.com/reference/android/speech/tts/Voice) và [TTS engine features](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine).
3. Nếu báo thiếu dữ liệu, dùng nút Cài đặt giọng nói Android, tìm giọng tiếng Việt và cài dữ liệu offline bằng giao diện Android. Việc cài gói có thể cần mạng và phải do người dùng chủ động; app không tự tải hoặc chuyển sang giọng mạng. Quay lại app để kiểm tra lại giọng.
4. Sau khi có dữ liệu, tắt Wi-Fi và dữ liệu di động trên điện thoại, rồi thử CameraX và MP4 cục bộ. Bật giọng đọc và quan sát `SignVoice SELECTED/START` trong Logcat, nghe trực tiếp tiếng Việt, kiểm âm lượng/tốc độ, tên biển và phát âm. Không xem flag network=false hoặc callback onStart là bằng chứng đã nghe đúng trên loa.
5. Chỉ đọc tên biển sau ba quan sát đủ tin cậy. Giữ nguyên 82 class detector; hai ID54/55 là trạng thái đèn nên bị loại khỏi giọng nói ở phase này. Không suy làn áp dụng hoặc tốc độ được phép của xe.
6. Bật/tắt biển báo và giọng ít nhất10 lần, đổi CameraX/MP4, seek tiến/lùi và replay. Hàng đợi/đang đọc phải hủy theo session; biển mất hoặc hết TTL không được đọc từ hàng đợi cũ. Kiểm nhiều biển khác lớp và hai biển cùng lớp để xác minh ID riêng/cooldown60s chống nhắc lặp.

## Protocol benchmark trên điện thoại — còn pending

Đo riêng ba variant `fp32`, `fp16` (weights FP16, I/O/activations FP32) và `onnx` XNNPACK640. Cùng MP4 cục bộ, kích thước/tỷ lệ nguồn và confidence/NMS; không dùng 416/512 hoặc INT8. Mỗi variant thử target1/2/3/5FPS khi YOLO26n cùng chạy; target không đồng nghĩa FPS thực tế. Mặc định GPU-auto cho LiteRT, fallback CPU; dùng debug backend CPU làm đối chứng. Không kết luận GPU ARM64 từ OpenGL/SwiftShader của emulator.

Ví dụ khởi chạy kiểm thử sau khi đã copy MP4 được phép vào external-files của package bằng ADB có serial:

```powershell
& $adb -s $phoneSerial shell mkdir -p /sdcard/Android/data/com.aidrive.assist.internal/files
& $adb -s $phoneSerial push videotest/.mp4 /sdcard/Android/data/com.aidrive.assist.internal/files/phase643.mp4
& $adb -s $phoneSerial shell am start -S -W -n com.aidrive.assist.internal/com.aidrive.assist.MainActivity --ez debug_vietnam_signs true --es debug_signs_video phase643.mp4 --ez debug_signs_with_vehicles true --es debug_sign_variant fp32 --ei debug_sign_fps 1 --ez debug_sign_loop true --ez debug_sign_voice true
```

Thu Logcat liên tục theo PID để không mất đầu cửa sổ15 phút do ring-buffer. Mỗi5–10 giây lưu `dumpsys meminfo com.aidrive.assist.internal`, `dumpsys battery`; lưu `dumpsys thermalservice` trước/trong/sau. Nhiệt battery thường theo 0,1°C, khác nhiệt CPU/GPU; sensor thiếu phải ghi N/A. Ghi trạng thái sạc, độ sáng, nhiệt môi trường, Android/OneUI, backend thực, loại nguồn, resolution và hash video. Lấy completion FPS từ timestamp thật; báo p50/p95 của pipeline và age, stale>1500ms riêng với reject do seek/off, không nới TTL.

Chạy **ít nhất15 phút trên chính S24 FE** cho cấu hình được chọn; CameraX và MP4 đều phải kiểm. Đối chiếu nhãn theo video nếu có, không coi prediction là GT. Quan sát throttling, RAM tăng, FATAL/ANR, âm thanh, vòng đời app và toggles. Runner `run_emulator.py` cố ý chỉ nhận emulator-5554 và không được dùng để cài điện thoại.

Kết thúc: tắt giọng/AI, dừng app nội bộ và khôi phục thiết lập mạng người dùng đã thay đổi. Không gỡ app hoặc xóa dữ liệu. Nếu thiếu máy, voice pack, cảm biến nhiệt hoặc GT thì báo rõ phần đó chưa kiểm chứng.
