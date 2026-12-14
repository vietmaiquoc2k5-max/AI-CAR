"""Pinned engine feasibility input, never enables navigation. Source/graph/binary stay ignored."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import urllib.request
import zipfile

ROOT=Path(__file__).resolve().parent
SOURCE_SHA='6895a2607ca9c477797996f152455c9c9529135cad5748dfebdc1b9d65ade1ec'

def download(url,path):
    if path.exists(): return
    request=urllib.request.Request(url,headers={'User-Agent':'AI-CAR-GPSPilot/7.4 (internal engine feasibility)'})
    with urllib.request.urlopen(request,timeout=120) as response, path.with_suffix('.pending').open('wb') as f:
        shutil.copyfileobj(response,f)
    path.with_suffix('.pending').rename(path)

def main():
    p=argparse.ArgumentParser(); p.add_argument('--jdk',type=Path,required=True); p.add_argument('--ascii-root',type=Path,required=True); a=p.parse_args()
    assert (a.ascii_root/'experiments/hybrid-navigation-7.4/prepare_brouter.py').read_bytes()==Path(__file__).read_bytes()
    data=a.ascii_root/'experiments/hybrid-navigation-7.4/data'; data.mkdir(exist_ok=True)
    archive=data/'brouter-v1.7.10.zip'
    download('https://codeload.github.com/abrensch/brouter/zip/refs/tags/v1.7.10',archive)
    assert hashlib.sha256(archive.read_bytes()).hexdigest()==SOURCE_SHA
    with zipfile.ZipFile(archive) as z: z.extractall(data)
    source=data/'brouter-1.7.10'
    modules=['util','codec','expressions','mapaccess','core']
    java=sorted(p for module in modules for p in (source/('brouter-'+module)/'src/main/java').rglob('*.java'))
    classes=data/'classes'; classes.mkdir(exist_ok=True)
    args=data/'javac.args'; args.write_text('\n'.join('"'+str(p).replace('\\','/')+'"' for p in java),encoding='utf-8')
    with (ROOT/'output/brouter-compile.log').open('w',encoding='utf-8') as f:
        subprocess.run([str(a.jdk/'bin/javac.exe'),'--release','11','-encoding','UTF-8','-d',str(classes),'@'+str(args)],stdout=f,stderr=subprocess.STDOUT,check=True)
    jar=data/'brouter-core-1.7.10.jar'
    subprocess.run([str(a.jdk/'bin/jar.exe'),'--create','--file',str(jar),'-C',str(classes),'.','-C',str(source),'LICENSE'],check=True)
    # Official OSM-derived 5x5-degree segment: covers the HCM test area, not a provincial boundary.
    graph=data/'E105_N10.rd5'; download('https://brouter.de/brouter/segments4/E105_N10.rd5',graph)
    assets=data/'androidTestAssets'; assets.mkdir(exist_ok=True)
    for item in [graph,source/'misc/profiles2/car-vario.brf',source/'misc/profiles2/lookups.dat',source/'LICENSE']:
        shutil.copyfile(item,assets/item.name)
    report=dict(engine='BRouter',version='1.7.10',source_sha256=SOURCE_SHA,license='MIT',java_sources=len(java),
                jar_bytes=jar.stat().st_size,jar_sha256=hashlib.sha256(jar.read_bytes()).hexdigest(),
                graph='E105_N10.rd5',graph_bbox=[105,10,110,15],graph_bytes=graph.stat().st_size,
                graph_sha256=hashlib.sha256(graph.read_bytes()).hexdigest(),graph_source='https://brouter.de/brouter/segments4/',
                graph_license='OSM ODbL 1.0',operational_offline_enabled=False)
    (ROOT/'output/brouter-inputs.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))

if __name__=='__main__': main()
