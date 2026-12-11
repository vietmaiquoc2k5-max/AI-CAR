$ErrorActionPreference = 'Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot 'output/android'
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64'){throw 'Unexpected emulator'}
foreach($size in 512,416){ dev push "$PSScriptRoot/models/signs-$size.onnx" /sdcard/Android/data/com.aidrive.signs642/files/ }
foreach($case in @(@('final640-t2',640,2,$false),@('final640-t4',640,4,$false),@('final512-t2',512,2,$false),@('final416-t2',416,2,$false),@('nnapi640-t2',640,2,$true))){
 $name=$case[0]
 if(Test-Path "$out/$name.json"){ Write-Output "Already completed $name"; continue }
 dev shell am start -S -W -n com.aidrive.signs642/com.aidrive.yolo11sexperiment.OptimizedSignBenchmark --ei size $case[1] --ei threads $case[2] --ez nnapi $case[3].ToString().ToLowerInvariant() | Out-Null
 $benchPid=(dev shell pidof com.aidrive.signs642).Trim()
 $deadline=(Get-Date).AddSeconds(180)
 do {
  $log=dev logcat -d --pid=$benchPid -s Signs642 AndroidRuntime:E
  $line=$log | Select-String 'COMPLETE (report-\d+\.json)' | Select-Object -Last 1
  if($line -or ($log -match 'Benchmark failed|FATAL EXCEPTION')){break}
  Start-Sleep -Seconds 3
 } until((Get-Date) -ge $deadline)
 dev logcat -d --pid=$benchPid | Set-Content -Encoding utf8 "$out/$name-log.txt"
 if($line){
  $reportName=$line.Matches[0].Groups[1].Value
  $data=dev shell run-as com.aidrive.signs642 cat "files/$reportName"
  $parsed=($data -join [Environment]::NewLine)|ConvertFrom-Json
  [IO.File]::WriteAllText("$out/$name.json",($data -join [Environment]::NewLine),(New-Object Text.UTF8Encoding($false)))
  dev shell screencap -p /sdcard/signs642-last.png
  dev pull /sdcard/signs642-last.png "$out/$name.png" | Out-Null
  Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" "- Emulator ho?n t?t $name."
  Write-Output "COMPLETE $name"
 } else {
  $log | Set-Content -Encoding utf8 "$out/$name-failed.txt"
  Write-Output "FAILED $name"
 }
}
