$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot 'output/default-off-final'
if(Test-Path $out){throw 'Existing default output is preserved'}
New-Item -ItemType Directory $out | Out-Null
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device'){throw 'Emulator unavailable'}
dev shell am start -S -W -n com.aidrive.distancelab/.MainActivity
Start-Sleep -Seconds 5
$appPid=(dev shell pidof com.aidrive.distancelab).Trim()
$log=dev logcat -d --pid=$appPid
$log | Set-Content -Encoding utf8 "$out/logcat.txt"
dev shell dumpsys meminfo com.aidrive.distancelab | Set-Content -Encoding utf8 "$out/memory.txt"
dev shell screencap -p /sdcard/distance66-off.png
dev pull /sdcard/distance66-off.png "$out/screenshot.png"
if($log -match 'Distance66.*FRAME|Distance66.*METRIC3D|DepthExperiment.*model_loaded|FATAL EXCEPTION'){throw 'Unexpected inference or fatal in default OFF'}
'{"default_off":true,"inference_log_lines":0,"fatal_exception_lines":0}' | Set-Content -Encoding utf8 "$out/summary.json"
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" '- Final default-OFF emulator launch passed: no depth/ONNX/frame inference log lines; screenshot and memory preserved.'
