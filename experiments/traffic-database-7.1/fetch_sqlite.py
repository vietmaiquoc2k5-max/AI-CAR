"""Fetch official public-domain Android bindings, pinning published SHA3-256."""
import hashlib
import io
import json
import urllib.request
import zipfile
from compact import ROOT

URL='https://www.sqlite.org/2026/sqlite-android-3550000.aar'
EXPECTED='1ce7afbda398698da55c2582a93cfc48b497375312249983adf442559768f41c'
path=ROOT/'data/sqlite-android-3550000.aar'
if not path.exists():
    with urllib.request.urlopen(URL,timeout=30) as response:body=response.read()
else:body=path.read_bytes()
if hashlib.sha3_256(body).hexdigest()!=EXPECTED:raise ValueError('Official SQLite AAR checksum mismatch')
path.parent.mkdir(exist_ok=True);path.write_bytes(body)
with zipfile.ZipFile(io.BytesIO(body)) as archive:native=archive.read('jni/x86_64/libsqliteX.so')
manifest={'url':URL,'version':'3.55.0','bytes':len(body),'sha3_256':EXPECTED,'published_sha3_256':EXPECTED,'sha256':hashlib.sha256(body).hexdigest(),'license':'public domain','license_url':'https://www.sqlite.org/copyright.html','android_x86_64_library_sha256':hashlib.sha256(native).hexdigest(),'static_compile_option_string_ENABLE_RTREE':b'ENABLE_RTREE' in native}
(ROOT/'output/sqlite-engine.json').write_text(json.dumps(manifest,indent=2),encoding='utf-8')
print(json.dumps(manifest,indent=2))
