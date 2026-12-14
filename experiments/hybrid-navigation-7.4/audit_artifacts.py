"""Check final artifacts contain unchanged data/native ABI, no experimental routing engine or graph."""
import hashlib
import json
from pathlib import Path
import zipfile

ROOT=Path(__file__).resolve().parent
REPO=ROOT.parent.parent

def main():
    dex={}; reports={}
    for abi in ['x86_64','arm64-v8a']:
        audit=json.loads((ROOT/'output'/f'build-{abi}.json').read_text('utf-8'))
        apk=ROOT/'output'/audit['apk']; assert hashlib.file_digest(apk.open('rb'),'sha256').hexdigest()==audit['sha256']
        with zipfile.ZipFile(apk) as z:
            dex[abi]={name:hashlib.sha256(z.read(name)).hexdigest() for name in z.namelist() if name.endswith('.dex')}
            assert not any(name.endswith(('.rd5','.brf')) for name in z.namelist())
            assert not any(b'Lbtools/router/' in z.read(name) for name in dex[abi])
            assert hashlib.sha256(z.read('assets/traffic.sqlite')).hexdigest()=='dbc1fa5ce892de651262765407d150faf4c80aedee9a0b1094b9bad61807b17f'
            assert hashlib.sha256(z.read('assets/map-pilot.zip')).hexdigest()=='64eb22182774f03c2ce2ee285dba0677aa94641cd2ca0cfbed41cb19d409f1c9'
        reports[abi]=dict(apk=audit['apk'],sha256=audit['sha256'],bytes=apk.stat().st_size,graph_in_product=False,brouter_in_product=False)
    assert dex['x86_64']==dex['arm64-v8a'], 'Both ABIs must contain identical Java/Kotlin code'
    folder=REPO/'experiments/traffic-database-7.2/android'
    source={str(p.relative_to(folder)).replace('\\','/'):hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted((folder/'app/src/main/java').rglob('*.kt'))}
    result=dict(artifacts=reports,identical_dex_across_abis=True,data_hashes_unchanged=True,source_sha256=source)
    (ROOT/'output/artifact-audit.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
    print(json.dumps({k:v for k,v in result.items() if k!='source_sha256'},indent=2))

if __name__=='__main__': main()
