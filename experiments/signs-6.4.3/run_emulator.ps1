param([ValidateSet('default','fixtures','video-both','video-sign-only','camera-both','camera-sign-only')][string]$Case,
      [ValidatePattern('^[a-zA-Z0-9-]+$')][string]$Run='initial')
$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot 'output'
if($Run -ne 'initial'){$out=Join-Path $out $Run; New-Item -ItemType Directory -Force $out | Out-Null}
$package='com.aidrive.assist.internal'
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64'){throw 'Unexpected device'}
if(Test-Path "$out/$Case-log.txt"){throw 'Existing case log preserved; choose a fresh output directory for reruns'}
dev shell pm grant $package android.permission.CAMERA
dev shell pm grant $package android.permission.ACCESS_COARSE_LOCATION
dev shell pm grant $package android.permission.ACCESS_FINE_LOCATION
if($Case -eq 'fixtures') {
 dev shell am start -S -W -n "$package/com.aidrive.assist.SignIntegrationCheckActivity" | Out-Null
} elseif($Case -eq 'default') {
 dev shell am start -S -W -n "$package/com.aidrive.assist.MainActivity" | Out-Null
} else {
 dev shell mkdir -p "/sdcard/Android/data/$package/files"
 if($Case.StartsWith('video')) {
  dev push --sync "$PSScriptRoot/../../videotest/.mp4" "/sdcard/Android/data/$package/files/phase643.mp4" | Out-Null
  dev shell am start -S -W -n "$package/com.aidrive.assist.MainActivity" --ez debug_vietnam_signs true --es debug_signs_video phase643.mp4 --ez debug_signs_with_vehicles $(if($Case.EndsWith('sign-only')){'false'}else{'true'}) | Out-Null
 } else {
  dev shell am start -S -W -n "$package/com.aidrive.assist.MainActivity" --ez debug_vietnam_signs true --ez debug_signs_camera true --ez debug_signs_with_vehicles $(if($Case.EndsWith('sign-only')){'false'}else{'true'}) | Out-Null
 }
}
$appPid=(dev shell pidof $package).Trim()
$startupWatch=[System.Diagnostics.Stopwatch]::StartNew()
$ready=$false
do {
 $log=dev logcat -d --pid=$appPid
 if($log -match 'FATAL EXCEPTION|Fatal signal|Signs643Check.*FAILED|Model initialization failed'){break}
 if($Case -eq 'fixtures'){$ready=[bool]($log -match 'Signs643Check.*COMPLETE sign-check-')}
 elseif($Case -eq 'default'){$ready=[bool]($log -match 'MODEL_LOADED asset=')}
 else {$ready=[bool]($log -match 'VietnamSigns.*FRAME ')}
 if($ready){break}
 Start-Sleep -Seconds 2
} until($startupWatch.Elapsed.TotalSeconds -ge 180)
$memory=@()
if($ready -and $Case -notin @('default','fixtures')) {
 $sampleWatch=[System.Diagnostics.Stopwatch]::StartNew()
 do {
  $memory+=dev shell dumpsys meminfo $package
  Start-Sleep -Seconds 2
 } until($sampleWatch.Elapsed.TotalSeconds -ge 25)
}
dev logcat -d --pid=$appPid | Set-Content -Encoding utf8 "$out/$Case-log.txt"
$memory | Set-Content -Encoding utf8 "$out/$Case-memory.txt"
dev shell screencap -p /sdcard/signs643-last.png
dev pull /sdcard/signs643-last.png "$out/$Case.png" | Out-Null
if(!$ready){throw "Case failed or timed out: $Case"}
if($Case -eq 'default') {
 if($log -match 'VietnamSigns.*MODEL_LOADED'){throw 'Sign detector loaded while default OFF'}
} elseif($Case -eq 'fixtures') {
 $line=$log | Select-String 'COMPLETE (sign-check-\d+\.json)' | Select-Object -Last 1
 $reportName=$line.Matches[0].Groups[1].Value
 python -c "import json,pathlib,subprocess,sys;b=subprocess.check_output([sys.argv[1],'-s','emulator-5554','exec-out','run-as',sys.argv[2],'cat','files/'+sys.argv[3]]);json.loads(b);pathlib.Path(sys.argv[4]).open('xb').write(b)" $adb $package $reportName "$out/fixtures.json"
 if($LASTEXITCODE){throw 'Report copy failed'}
}
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" "- Emulator completed $Run/$Case (emulator-5554 x86_64/API 37)."
Write-Output "COMPLETE $Case"
