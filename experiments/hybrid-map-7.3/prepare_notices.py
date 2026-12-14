"""Copy pinned upstream license texts into pilot assets (small source-controlled files)."""
from pathlib import Path
import requests

ROOT=Path(__file__).resolve().parent
TARGET=ROOT.parent/'traffic-database-7.2/android/app/src/main/assets/licenses'
TARGET.mkdir(exist_ok=True)
sources={
    'MapLibre-BSD-2-Clause.txt':'https://raw.githubusercontent.com/maplibre/maplibre-native/android-v12.3.1/LICENSE.md',
    'OkHttp-Apache-2.0.txt':'https://raw.githubusercontent.com/square/okhttp/parent-4.12.0/LICENSE.txt',
}
for name,url in sources.items():
    response=requests.get(url,timeout=30);response.raise_for_status()
    (TARGET/name).write_bytes(response.content)
print('Pinned MapLibre/OkHttp license texts prepared')
