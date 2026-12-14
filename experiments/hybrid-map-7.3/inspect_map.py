"""Independent decoder check with upstream mapbox-vector-tile (optional PC audit)."""
import json
from pathlib import Path
import sys
import zipfile
from importlib.metadata import version

ROOT=Path(__file__).resolve().parent
dependencies=ROOT/'data/python-deps'
sys.path.insert(0,str(dependencies))
# Install mapbox-vector-tile==2.3.0 in the audit environment first; this audit
# does not fetch or execute any dependency automatically.
import mapbox_vector_tile
import math
z=13; x=int((106.7+180)/360*2**z); y=int((1-math.asinh(math.tan(math.radians(10.775)))/math.pi)/2*2**z)
with zipfile.ZipFile(ROOT/'output/hcm-map.zip') as archive:
    tile=mapbox_vector_tile.decode(archive.read(f'tiles/{z}/{x}/{y}.pbf'))
    counts={k:len(v['features']) for k,v in tile.items()}
    assert counts['road'] > 0 and counts['water'] > 0 and counts['building'] > 0
    report=dict(decoder='mapbox-vector-tile',decoder_version=version('mapbox-vector-tile'),tile=f'{z}/{x}/{y}',feature_counts=counts,evidence='Independent protobuf/geometry decoding of a real offline OSM tile; not Android rendering or GPS validation')
    (ROOT/'output/mvt-audit.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))
