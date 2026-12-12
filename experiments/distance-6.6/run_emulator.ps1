param([ValidateSet('fixtures','video','camera')][string]$Source='fixtures',
      [ValidateSet('depth','vehicles','signs')][string]$Mode='depth',
      [ValidateRange(5,1800)][int]$Seconds=20,
      [ValidatePattern('^[a-zA-Z0-9-]+$')][string]$Run='fixture-depth',
      [int]$ToggleEvery=0,[int]$SeekEvery=0,[switch]$Install)
$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot "output/$Run"
if(Test-Path $out){throw 'Choose a fresh Run; old results must not be overwritten'}
New-Item -ItemType Directory $out | Out-Null
$package='com.aidrive.distancelab'
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64' -or (dev shell getprop ro.build.version.sdk).Trim() -ne '37'){throw 'Unexpected emulator'}
if($Install){dev install -r "$PSScriptRoot/android/app/build/outputs/apk/debug/app-debug.apk"}
dev shell pm grant $package android.permission.CAMERA
if($Source -eq 'video') {
 dev shell mkdir -p "/sdcard/Android/data/$package/files"
 dev push --sync "$PSScriptRoot/../../videotest/.mp4" "/sdcard/Android/data/$package/files/test.mp4"
}
dev shell am start -S -W -n "$package/.MainActivity" --es source $Source --es mode $Mode --ei seconds $Seconds --ei toggle_every_seconds $ToggleEvery --ei seek_every_seconds $SeekEvery
$appPid=''
for($attempt=0;$attempt -lt 5;$attempt++) {
 $probe=& $adb -s emulator-5554 shell pidof $package
 if($LASTEXITCODE -eq 0 -and $probe){$appPid=($probe -join '').Trim();break}
 Start-Sleep -Seconds 2
 dev shell am start -S -W -n "$package/.MainActivity" --es source $Source --es mode $Mode --ei seconds $Seconds --ei toggle_every_seconds $ToggleEvery --ei seek_every_seconds $SeekEvery
}
if(!$appPid){throw 'Package did not start after bounded update-screen retry'}
$watch=[Diagnostics.Stopwatch]::StartNew()
$ready=$false
$memory=@()
do {
 $log=dev logcat -d --pid=$appPid
 if($log -match 'Distance66.*FAILED|FATAL EXCEPTION|Fatal signal'){break}
 if($log -match 'Distance66.*COMPLETE report.json'){$ready=$true;break}
 $memory+=dev shell dumpsys meminfo $package
 Start-Sleep -Seconds 5
} until($watch.Elapsed.TotalSeconds -ge $Seconds+180)
$log | Set-Content -Encoding utf8 "$out/logcat.txt"
$memory | Set-Content -Encoding utf8 "$out/memory.txt"
dev shell screencap -p /sdcard/distance66.png
dev pull /sdcard/distance66.png "$out/screenshot.png"
if(!$ready){throw "Inference failed/timed out: $Run"}
dev exec-out run-as $package cat files/report.json | Set-Content -Encoding utf8 "$out/raw-report.json"
$report=Get-Content "$out/raw-report.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if($report.error -or $report.rows.Count -lt 1 -or $report.ort_native_maps.Count -lt 1){throw 'Real inference/native checks did not pass'}
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" "- Emulator completed $Run ($Source/$Mode, requested $Seconds seconds), real ORT precheck + selected depth workload, report/log/PSS/screenshot saved; emulator-5554 only."
Write-Output "COMPLETE $Run frames=$($report.rows.Count)"
