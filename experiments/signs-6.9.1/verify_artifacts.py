"""Read-only preservation/packaging guard for the final private APKs."""
import hashlib,json,subprocess,zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent
OUT=ROOT/'output'
REPO=ROOT.parents[1]
critical=[
    'app/src/main/java/com/aidrive/assist/location/GpsSpeedValidation.kt',
    'app/src/main/java/com/aidrive/assist/location/GpsSpeedMonitor.kt',
    'app/src/main/java/com/aidrive/assist/ai/Yolo26nDetector.kt',
    'app/src/main/java/com/aidrive/assist/ai/ObjectTracker.kt',
    'app/src/main/java/com/aidrive/assist/ai/LaneDetector.kt',
]
diff=subprocess.run(['git','diff','--name-only','617832c','--',*critical],cwd=REPO,capture_output=True,text=True,check=True).stdout.strip()
assert not diff, diff
expected={
    'vietnam_signs_fp32.tflite':'27f008b93b5a4048cc4a6b541423753ad0039048e3407c57783c1998c4fb6734',
    'vietnam_signs_fp16.tflite':'9a55d960c4f3334448cebd35cee00d6ac1e0fa7596bdad7c71d1bc3bfba16e00',
    'vietnam_sign_reference.onnx':'9c171487bc80e00ba6a8dadaaec0914b0760b92511bc58f13328ef7f7f7a8063',
    'vietnam_sign_classes.json':'f3c073d88d6c8845a8c797cedb1197f129cf1bb114e8d710f6f9d39d74a219ae',
}
control=ROOT.parent/'signs-6.9/output/signs69-arm64-v8a.apk'
with zipfile.ZipFile(control) as old:vehicle=hashlib.sha256(old.read('assets/yolo26n_w8a32.tflite')).hexdigest()
report={'critical_sources_unchanged_vs_617832c':critical,'apks':{}}
for file,abi in [('signs691-arm64.apk','arm64-v8a'),('signs691-x86_64.apk','x86_64')]:
    path=OUT/file
    with zipfile.ZipFile(path) as z:
        actual_abis=sorted({n.split('/')[1] for n in z.namelist() if n.startswith('lib/')})
        assert actual_abis==[abi]
        assets={name:hashlib.sha256(z.read('assets/'+name)).hexdigest() for name in expected}
        assert assets==expected
        labels=json.loads(z.read('assets/vietnam_sign_classes.json'))
        assert [x['id'] for x in labels]==list(range(82))
        assert hashlib.sha256(z.read('assets/yolo26n_w8a32.tflite')).hexdigest()==vehicle
        assert any('libonnxruntime' in name for name in z.namelist())
        dex=[z.read(name) for name in z.namelist() if name.endswith('.dex')]
        assert not any(b'CACHE_HIT' in content for content in dex), 'Failed audio cache leaked into final APK'
    report['apks'][file]={'sha256':hashlib.sha256(path.read_bytes()).hexdigest(),'abi':abi,'labels':82,'assets':assets,'yolo26n_sha256':vehicle,'audio_cache_experiment_absent':True}
(OUT/'preservation-guard.json').write_text(json.dumps(report,indent=2))
print('PASS ABI,82 classes,unchanged models/GPS/YOLO/ObjectTracker/Lane source and no failed cache branch')
