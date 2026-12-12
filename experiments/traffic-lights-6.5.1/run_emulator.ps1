$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot 'output'
$package='com.aidrive.hybridlab'
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64' -or (dev shell getprop ro.build.version.sdk).Trim() -ne '37'){throw 'Unexpected emulator'}
dev install -r "$PSScriptRoot/android/app/build/outputs/apk/debug/app-debug.apk"
dev shell am start -S -W -n "$package/.MainActivity"
$appPid=(dev shell pidof $package).Trim()
$watch=[System.Diagnostics.Stopwatch]::StartNew()
$ready=$false
$memory=@()
do {
 $log=dev logcat -d --pid=$appPid
 if($log -match 'Hybrid651.*FAILED|FATAL EXCEPTION|Fatal signal'){break}
 if($log -match 'Hybrid651.*COMPLETE report.json'){$ready=$true;break}
 $memory+=dev shell dumpsys meminfo $package
 Start-Sleep -Seconds 2
} until($watch.Elapsed.TotalSeconds -ge 240)
$log | Set-Content -Encoding utf8 "$out/emulator-logcat.txt"
$memory | Set-Content -Encoding utf8 "$out/emulator-memory.txt"
dev shell dumpsys meminfo $package | Set-Content -Encoding utf8 "$out/emulator-final-memory.txt"
dev shell screencap -p /sdcard/hybrid651.png
dev pull /sdcard/hybrid651.png "$out/emulator.png"
if(!$ready){throw 'Experiment inference failed or timed out'}
dev exec-out run-as $package cat files/report.json | Set-Content -Encoding utf8 "$out/emulator-report.json"
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" '- Step 5: Experiment APK built and completed real ONNX Runtime + LiteRT inference on emulator-5554 x86_64/API 37. Native library maps, per-frame report, logcat, PSS samples and screenshot preserved in output/.'
