param([ValidateSet('fixtures','video','camera')][string]$Source='fixtures',
 [ValidateSet('segformer-b0','yolopv2-legacy','yolopv2-letterbox')][string]$Model='yolopv2-letterbox',
 [ValidateRange(5,1200)][int]$Seconds=20,[ValidatePattern('^[a-zA-Z0-9-]+$')][string]$Run='road-671',
 [int]$SeekEvery=0,[switch]$Install,[switch]$CoRun,[ValidateSet("cpu","nnapi")][string]$Ep="cpu",[int]$Fixture=-1,[string]$VideoPath="")
$ErrorActionPreference='Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot "output/$Run"
if(Test-Path $out){throw 'Choose a fresh Run; preserve earlier results'}
New-Item -ItemType Directory $out | Out-Null
$package='com.aidrive.roadlab'
$coValue=$CoRun.IsPresent.ToString().ToLowerInvariant()
function dev { & python "$PSScriptRoot/adb_timeout.py" $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed: $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64' -or (dev shell getprop ro.build.version.sdk).Trim() -ne '37'){throw 'Unexpected emulator'}
if($Install){dev install -r "$PSScriptRoot/../road-surface-6.7/android/app/build/outputs/apk/debug/app-debug.apk";Start-Sleep -Seconds 2}
dev shell pm grant $package android.permission.CAMERA
if($Source -eq 'video') {
 dev shell mkdir -p "/sdcard/Android/data/$package/files"
 if(!$VideoPath){$VideoPath=Join-Path $PSScriptRoot '../../videotest/.mp4'}
 $videoFile=Get-Item -LiteralPath $VideoPath
 @{bytes=$videoFile.Length;sha256=(Get-FileHash -LiteralPath $videoFile.FullName -Algorithm SHA256).Hash;manual_road_ground_truth=$false} | ConvertTo-Json | Set-Content -Encoding utf8 "$out/input-video.json"
 dev push --sync $videoFile.FullName "/sdcard/Android/data/$package/files/test.mp4"
}
dev shell am start -S -W -n "$package/.MainActivity" --es source $Source --es mode $Model --ei seconds $Seconds --ei seek_every_seconds $SeekEvery --es ep $Ep --ez co_run $coValue --ei fixture $Fixture
$appPid=''
for($i=0;$i -lt 5;$i++) {
 $probe=& python "$PSScriptRoot/adb_timeout.py" $adb -s emulator-5554 shell pidof $package
 if($LASTEXITCODE -eq 0 -and $probe){$appPid=($probe -join '').Trim();break}
 Start-Sleep -Seconds 2
 dev shell am start -S -W -n "$package/.MainActivity" --es source $Source --es mode $Model --ei seconds $Seconds --ei seek_every_seconds $SeekEvery --es ep $Ep --ez co_run $coValue --ei fixture $Fixture
}
if(!$appPid){throw 'Package failed to start'}
$watch=[Diagnostics.Stopwatch]::StartNew();$ready=$false;$memory=@()
do {
 $log=dev logcat -d --pid=$appPid
 if($log -match 'Road67.*FAILED|FATAL EXCEPTION|Fatal signal'){break}
 if($log -match 'Road67.*COMPLETE report.json'){$ready=$true;break}
 $memory+=dev shell dumpsys meminfo $package
 Start-Sleep -Seconds 5
} until($watch.Elapsed.TotalSeconds -ge $Seconds+120)
$log | Set-Content -Encoding utf8 "$out/logcat.txt"
$memory | Set-Content -Encoding utf8 "$out/memory.txt"
dev shell screencap -p /sdcard/road67.png
dev pull /sdcard/road67.png "$out/screenshot.png"
if(!$ready){throw "Road inference failed/timed out: $Run"}
dev exec-out run-as $package cat files/report.json | Set-Content -Encoding utf8 "$out/raw-report.json"
python "$PSScriptRoot/collect_private.py" $adb $package $out
if($LASTEXITCODE){throw 'Binary PNG artifact collection failed'}
$report=Get-Content "$out/raw-report.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if($report.error -or $report.rows.Count -lt 1 -or $report.native_library_maps.Count -lt 1){throw 'No successful real ONNX inference'}
Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" "- Emulator completed $Run ($Source/$Model), $($report.rows.Count) real masks; ORT native maps/report/log/PSS/screenshot/last-mask preserved under output/$Run."
Write-Output "COMPLETE $Run frames=$($report.rows.Count)"
