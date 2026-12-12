param([ValidatePattern("^[a-zA-Z0-9-]+$")][string]$Run="default-off-final")
$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot "output/$Run"
if(Test-Path $out){throw 'Existing default output is preserved'}
New-Item -ItemType Directory $out | Out-Null
function dev { & python "$PSScriptRoot/adb_timeout.py" $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device'){throw 'Emulator unavailable'}
dev shell am start -S -W -n com.aidrive.roadlab/.MainActivity
Start-Sleep -Seconds 5
$appPid=(dev shell pidof com.aidrive.roadlab).Trim()
$log=dev logcat -d --pid=$appPid
$log | Set-Content -Encoding utf8 "$out/logcat.txt"
dev shell dumpsys meminfo com.aidrive.roadlab | Set-Content -Encoding utf8 "$out/memory.txt"
dev shell screencap -p /sdcard/road67-off.png
dev pull /sdcard/road67-off.png "$out/screenshot.png"
if($log -match 'Road67.*FRAME|Road67.*COMPLETE|FATAL EXCEPTION'){throw 'Unexpected inference or fatal in default OFF'}
'{"default_off":true,"inference_log_lines":0,"fatal_exception_lines":0}' | Set-Content -Encoding utf8 "$out/summary.json"
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" '- Final default-OFF emulator launch passed: no segmentation/frame inference log lines; screenshot and memory preserved.'
