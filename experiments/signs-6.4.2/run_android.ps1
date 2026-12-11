param([string]$Prefix = 'isolated', [string[]]$CaseNames = @())
$ErrorActionPreference = 'Stop'
$env:ANDROID_USER_HOME='C:\AndroidTestHome'
$adb=Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$out=Join-Path $PSScriptRoot 'output/android'
function dev { & $adb -s emulator-5554 @args; if($LASTEXITCODE){throw "ADB failed $args"} }
if((dev get-state).Trim() -ne 'device' -or (dev shell getprop ro.product.cpu.abi).Trim() -ne 'x86_64'){throw 'Unexpected emulator'}
dev shell mkdir -p /sdcard/Android/data/com.aidrive.signs642/files
foreach($name in 'optimized-640','signs-640','signs-512','signs-416') {
 dev push --sync "$PSScriptRoot/models/$name.onnx" /sdcard/Android/data/com.aidrive.signs642/files/ | Out-Null
}
dev push --sync "$PSScriptRoot/models/tflite-float/signs-640_float32.tflite" /sdcard/Android/data/com.aidrive.signs642/files/ | Out-Null
dev push --sync "$PSScriptRoot/models/signs-640-weights-fp16.tflite" /sdcard/Android/data/com.aidrive.signs642/files/signs-640_float16.tflite | Out-Null
$cases = @(
 @{Name='seek-control640-t2'; Size=640; Threads=2; Variant='baseline'; Engine='onnx'; Decoder='seek'},
 @{Name='baseline640-t2'; Size=640; Threads=2; Variant='baseline'; Engine='onnx'},
 @{Name='baseline640-t4'; Size=640; Threads=4; Variant='baseline'; Engine='onnx'},
 @{Name='optimized640-t2'; Size=640; Threads=2; Variant='optimized'; Engine='onnx'},
 @{Name='pt640-t2'; Size=640; Threads=2; Variant='pt640'; Engine='onnx'},
 @{Name='pt512-t2'; Size=512; Threads=2; Variant='baseline'; Engine='onnx'},
 @{Name='pt416-t2'; Size=416; Threads=2; Variant='baseline'; Engine='onnx'},
 @{Name='litert-fp32'; Size=640; Threads=2; Variant='baseline'; Engine='litert-float32'},
 @{Name='litert-fp16'; Size=640; Threads=2; Variant='baseline'; Engine='litert-float16'},
 @{Name='xnnpack640-t2'; Size=640; Threads=2; Variant='baseline'; Engine='onnx'; Xnnpack=$true},
 @{Name='webgpu640-t2'; Size=640; Threads=2; Variant='baseline'; Engine='onnx'; Webgpu=$true}
)
if($CaseNames.Count -gt 0) {
 $cases = @($cases | Where-Object { $CaseNames -contains $_.Name })
}
$failedCases = @()
foreach($case in $cases) {
 $name="$Prefix-$($case.Name)"
 if(Test-Path "$out/$name.json"){ Write-Output "Already completed $name"; continue }
 dev shell am start -S -W -n com.aidrive.signs642/com.aidrive.yolo11sexperiment.OptimizedSignBenchmark --ei size $case.Size --ei threads $case.Threads --es variant $case.Variant --es engine $case.Engine --ez webgpu $(if($case.Webgpu){'true'}else{'false'}) --ez xnnpack $(if($case.Xnnpack){'true'}else{'false'}) --es decoder $(if($case.Decoder){$case.Decoder}else{'stream'}) | Out-Null
 $benchPid=(dev shell pidof com.aidrive.signs642).Trim()
 $deadline=(Get-Date).AddSeconds(180)
 do {
  $log=dev logcat -d --pid=$benchPid -s Signs642 AndroidRuntime:E
  $line=$log | Select-String 'COMPLETE (report-\d+\.json)' | Select-Object -Last 1
  if($line -or ($log -match 'Benchmark failed|FATAL EXCEPTION')){break}
  Start-Sleep -Seconds 3
 } until((Get-Date) -ge $deadline)
 dev logcat -d --pid=$benchPid | Set-Content -Encoding utf8 "$out/$name-log.txt"
 if($line) {
  $reportName=$line.Matches[0].Groups[1].Value
  python -c "import subprocess,pathlib,sys,json;p=subprocess.check_output([sys.argv[1],'-s','emulator-5554','exec-out','run-as','com.aidrive.signs642','cat','files/'+sys.argv[2]]);json.loads(p);pathlib.Path(sys.argv[3]).open('xb').write(p)" $adb $reportName "$out/$name.json"
  if($LASTEXITCODE){throw 'Could not preserve benchmark report'}
  dev shell screencap -p /sdcard/signs642-last.png
  dev pull /sdcard/signs642-last.png "$out/$name.png" | Out-Null
  Add-Content -Encoding utf8 "$PSScriptRoot/PROGRESS.md" "- Emulator completed $name."
  Write-Output "COMPLETE $name"
 } else {
  $log | Set-Content -Encoding utf8 "$out/$name-failed.txt"
  Write-Output "FAILED $name"
  $failedCases += $name
 }
}
if($failedCases.Count){throw "Benchmark failed: $($failedCases -join ', ')"}

