"""Build independent offline vector tiles from the existing OSM PBF, never traffic DB.

Uses osmium + shapely from Phase 7.0. Outputs uncompressed MVT files (no tile server).
Simple ways/nodes only: multipolygon relation assembly is intentionally not claimed.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import math
import re
from pathlib import Path
import sqlite3
import time
import unicodedata
import zipfile
from concurrent.futures import ThreadPoolExecutor

import osmium
import requests
from shapely.geometry import LineString, Point, Polygon, box
from shapely import from_wkb

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent.parent


def varint(n):
    out = bytearray()
    while n > 127:
        out.append((n & 127) | 128); n >>= 7
    out.append(n)
    return bytes(out)


def field(k, value):
    if isinstance(value, int):
        return varint(k << 3) + varint(value)
    if isinstance(value, str):
        value = value.encode('utf-8')
    return varint((k << 3) | 2) + varint(len(value)) + value


def mvt_geometry(geom, bounds):
    west, south, east, north = bounds
    paths = []
    kind = 1 if geom.geom_type in ('Point', 'MultiPoint') else 2 if 'LineString' in geom.geom_type else 3
    if geom.geom_type.startswith('Multi') or geom.geom_type == 'GeometryCollection':
        parts = list(geom.geoms)
    else:
        parts = [geom]
    for part in parts:
        if part.geom_type == 'Polygon':
            # Positive screen-space area for exterior, negative for holes (MVT winding).
            from shapely.geometry.polygon import orient
            part = orient(part, sign=-1.0)
            paths.extend([list(part.exterior.coords)[:-1]] + [list(r.coords)[:-1] for r in part.interiors])
        elif part.geom_type in ('Point', 'LineString'):
            paths.append(list(part.coords))
    commands = []; cx = cy = 0
    for path in paths:
        points = []
        for x, y in path:
            p = (round((x-west)/(east-west)*4096), round((north-y)/(north-south)*4096))
            if not points or p != points[-1]: points.append(p)
        if len(points) < (3 if kind == 3 else 2 if kind == 2 else 1): continue
        for i, (x, y) in enumerate(points):
            if i == 0: commands.append(9)
            elif i == 1: commands.append(((len(points)-1) << 3) | 2)
            dx, dy = x-cx, y-cy
            commands.extend([(dx << 1) ^ (dx >> 63), (dy << 1) ^ (dy >> 63)])
            cx, cy = x, y
        if kind == 3: commands.append(15)
    return kind, b''.join(varint(n) for n in commands)


def encode_tile(rows, bounds):
    layers = defaultdict(list)
    clip = box(*bounds)
    for fid, layer, props, wkb in rows:
        geom = from_wkb(wkb)
        if not geom.intersects(clip): continue
        geom = geom.intersection(clip)
        if geom.is_empty: continue
        kind, commands = mvt_geometry(geom, bounds)
        if commands: layers[layer].append((fid, json.loads(props), kind, commands))
    output = b''
    for name, features in layers.items():
        keys = []; values = []; encoded = []; key_indices = {}; value_indices = {}
        for fid, props, kind, commands in features:
            tags = []
            for k, v in props.items():
                if k not in key_indices: key_indices[k] = len(keys); keys.append(k)
                v = str(v)
                if v not in value_indices: value_indices[v] = len(values); values.append(v)
                tags.extend([key_indices[k], value_indices[v]])
            encoded.append(field(1, fid) + field(2, b''.join(varint(n) for n in tags)) + field(3, kind) + field(4, commands))
        layer = field(15, 2) + field(1, name)
        layer += b''.join(field(2, f) for f in encoded)
        layer += b''.join(field(3, k) for k in keys) + b''.join(field(4, field(1, v)) for v in values)
        output += field(3, layer + field(5, 4096))
    return output


def mercator(lon, lat):
    return lon / 180 * math.pi, math.asinh(math.tan(math.radians(max(-85, min(85, lat)))))


def glyph_resources(source):
    """All Unicode ranges actually used by this package, including decomposed accents."""
    with sqlite3.connect(source) as db:
        blocks = {ord(c)//256*256 for (props,) in db.execute('SELECT props FROM features') for c in json.loads(props)['name'] if ord(c)<65536}
    cache = ROOT/'data/glyphs'; cache.mkdir(exist_ok=True)
    def get(block):
        name=f'{block}-{block+255}.pbf'; path=cache/name
        if not path.exists():
            r=requests.get(f'https://tiles.openfreemap.org/fonts/Noto Sans Regular/{name}',headers={'User-Agent':'AI-CAR-GPSPilot/7.3 local OSM package font preparation'},timeout=30)
            r.raise_for_status(); path.write_bytes(r.content)
        return f'glyphs/Noto Sans Regular/{name}',path.read_bytes()
    print('Required font ranges:',len(blocks),flush=True)
    with ThreadPoolExecutor(max_workers=4) as pool:
        return list(pool.map(get,sorted(blocks)))


def search_index(source, target):
    pending = target.with_suffix('.pending')
    if pending.exists(): pending.unlink()
    db = sqlite3.connect(pending)
    db.executescript("""PRAGMA journal_mode=OFF; PRAGMA user_version=1;
        CREATE VIRTUAL TABLE places USING fts5(folded,name UNINDEXED,kind UNINDEXED,
        lon UNINDEXED,lat UNINDEXED,osm_id UNINDEXED,tokenize='unicode61 remove_diacritics 2');""")
    count = 0; seen = set()
    with sqlite3.connect(source) as features:
        for layer, props, wkb in features.execute('SELECT layer,props,wkb FROM features'):
            props = json.loads(props); name = unicodedata.normalize('NFC',props['name']).strip()
            if not name: continue
            point = from_wkb(wkb).representative_point()
            lon, lat = math.degrees(point.x), math.degrees(math.atan(math.sinh(point.y)))
            key = (name,layer,round(lon,3),round(lat,3))
            if key in seen: continue
            seen.add(key)
            folded = ''.join(c for c in unicodedata.normalize('NFD',name.casefold()) if unicodedata.category(c) != 'Mn').replace('đ','d')
            db.execute('INSERT INTO places VALUES(?,?,?,?,?,?)',(folded,name,layer,lon,lat,props['osm_id'])); count += 1
    db.execute("INSERT INTO places(places) VALUES('optimize')"); db.commit()
    assert count > 0, 'No named OSM evidence in this extent'
    assert db.execute('PRAGMA quick_check').fetchone()[0] == 'ok'
    probe = db.execute('SELECT name FROM places WHERE places MATCH ? LIMIT 5',('"nguyen"* "hue"*',)).fetchall()
    db.close(); pending.replace(target)
    print('Search index rows:',count,'probe matches:',len(probe),flush=True)
    return count


class Extract(osmium.SimpleHandler):
    def __init__(self, db, bounds):
        super().__init__(); self.db = db; self.region = box(*bounds); self.count = Counter(); self.index = 0

    def add(self, osm_id, layer, tags, geom):
        if geom.is_empty or not geom.is_valid or not geom.intersects(self.region): return
        geom = geom.intersection(self.region)
        from shapely.ops import transform
        geom = transform(mercator, geom)
        self.index += 1
        props = dict(name=tags.get('name:vi', tags.get('name', tags.get('ref', ''))), kind=tags.get('highway', tags.get('waterway', layer)), osm_id=str(osm_id))
        self.db.execute('INSERT INTO features VALUES(?,?,?,?,?)', (self.index, layer, json.dumps(props, ensure_ascii=False), geom.wkb, osm_id))
        a,b,c,d = geom.bounds
        self.db.execute('INSERT INTO bounds VALUES(?,?,?,?,?)', (self.index,a,c,b,d)); self.count[layer] += 1

    def node(self, n):
        if n.tags.get('place') or (n.tags.get('name') and (n.tags.get('amenity') or n.tags.get('tourism'))):
            self.add(n.id, 'place', n.tags, Point(n.location.lon, n.location.lat))

    def way(self, w):
        layer = 'road' if w.tags.get('highway') else 'water' if w.tags.get('waterway') or w.tags.get('natural') == 'water' else 'building' if w.tags.get('building') else 'park' if w.tags.get('leisure') in ('park','garden','nature_reserve') or w.tags.get('landuse') in ('forest','grass','recreation_ground') else None
        if layer is None: return
        try:
            coords = [(n.lon, n.lat) for n in w.nodes]
            if len(coords) < 2: return
            geom = Polygon(coords) if layer != 'road' and len(coords) >= 4 and coords[0] == coords[-1] else LineString(coords)
            self.add(w.id, layer, w.tags, geom)
        except (osmium.InvalidLocationError, ValueError): pass


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--pbf', type=Path, default=REPO/'experiments/traffic-database-7.0/data/vietnam-latest.osm.pbf')
    p.add_argument('--region', default='hcm-map'); p.add_argument('--name', default='TP.HCM • vùng thử nghiệm đô thị')
    p.add_argument('--admin-code', default='79', help='Verified official two-digit province code; not a boundary')
    p.add_argument('--version', default='7.3-20261214')
    p.add_argument('--snapshot-utc', default='2026-12-13T21:20:59Z')
    p.add_argument('--updated-utc', default='2026-12-14T00:00:00Z')
    p.add_argument('--bbox', nargs=4, type=float, default=[106.55,10.65,106.85,10.9])
    p.add_argument('--maxzoom', type=int, default=14); p.add_argument('--minzoom', type=int, default=7)
    p.add_argument('--repack', action='store_true', help='Update metadata/licenses in an already generated local archive')
    a = p.parse_args(); start = time.monotonic()
    assert re.fullmatch(r'[a-z0-9_-]{1,40}',a.region)
    assert re.fullmatch(r'[a-zA-Z0-9_.-]{1,60}',a.version)
    from datetime import datetime
    datetime.fromisoformat(a.snapshot_utc.replace('Z','+00:00'))
    datetime.fromisoformat(a.updated_utc.replace('Z','+00:00'))
    archive_id = a.region if a.version == '7.3-20261214' else a.region+'-'+a.version
    package_version = a.version+'-fts1' if a.version == '7.3-20261214' else a.version
    assert 0 <= a.minzoom <= a.maxzoom <= 16 and len(a.bbox) == 4
    assert a.bbox[0] < a.bbox[2] and a.bbox[1] < a.bbox[3]
    data = ROOT/'data'; data.mkdir(exist_ok=True); out = ROOT/'output'; out.mkdir(exist_ok=True)
    if a.repack:
        target = out/(archive_id+'.zip'); pending = target.with_suffix('.zip.pending')
        index = data/(archive_id+'-search.sqlite')
        rows = search_index(data/(archive_id+'-features.sqlite'),index)
        with zipfile.ZipFile(target) as original, zipfile.ZipFile(pending,'w',zipfile.ZIP_DEFLATED) as updated:
            manifest = json.loads(original.read('manifest.json'))
            manifest['admin_code'] = a.admin_code
            manifest['version'] = package_version
            for name in original.namelist():
                if name not in ('manifest.json','LICENSE-Noto.txt','search.sqlite'): updated.writestr(name,original.read(name))
            for name,content in glyph_resources(data/(archive_id+'-features.sqlite')):
                if name not in manifest['files']:
                    updated.writestr(name,content)
                    manifest['files'][name] = dict(bytes=len(content),sha256=hashlib.sha256(content).hexdigest())
            license_text = requests.get('https://raw.githubusercontent.com/google/fonts/main/ofl/notosans/OFL.txt',timeout=30)
            license_text.raise_for_status(); content = license_text.content
            updated.writestr('LICENSE-Noto.txt',content)
            manifest['files']['LICENSE-Noto.txt'] = dict(bytes=len(content),sha256=hashlib.sha256(content).hexdigest())
            content = index.read_bytes(); updated.writestr('search.sqlite',content)
            manifest['files']['search.sqlite'] = dict(bytes=len(content),sha256=hashlib.sha256(content).hexdigest())
            manifest.update(search_schema_version=1,search_rows=rows,search_point_note='OSM node or representative geometry point; not a verified address')
            manifest['bytes'] = sum(f['bytes'] for f in manifest['files'].values())
            updated.writestr('manifest.json',json.dumps(manifest,ensure_ascii=False))
        pending.replace(target)
        report_path = out/(archive_id+'-build.json'); report = json.loads(report_path.read_text())
        report.update(bytes=target.stat().st_size,uncompressed_bytes=manifest['bytes'],sha256=hashlib.file_digest(target.open('rb'),'sha256').hexdigest(),search_rows=rows,search_bytes=index.stat().st_size)
        report_path.write_text(json.dumps(report,indent=2),encoding='utf-8'); print(json.dumps(report,indent=2)); return
    source = data/(archive_id+'-features.sqlite')
    fingerprint = dict(bbox=a.bbox,pbf_sha256=hashlib.file_digest(a.pbf.open('rb'),'sha256').hexdigest())
    marker = source.with_suffix('.complete')
    if marker.exists():
        if marker.read_text() == 'complete':
            previous = json.loads((out/(archive_id+'-build.json')).read_text())
            assert all(previous[k] == v for k,v in fingerprint.items()), 'Existing extraction has a different bbox/PBF; use a new region ID'
            marker.write_text(json.dumps(fingerprint))
        else:
            assert json.loads(marker.read_text()) == fingerprint, 'Existing extraction has a different bbox/PBF; use a new region ID'
    if not source.with_suffix('.complete').exists():
        db = sqlite3.connect(source)
        db.executescript('DROP TABLE IF EXISTS features; DROP TABLE IF EXISTS bounds; CREATE TABLE features(id INTEGER PRIMARY KEY,layer TEXT,props TEXT,wkb BLOB,osm_id INTEGER); CREATE VIRTUAL TABLE bounds USING rtree(id,minx,maxx,miny,maxy);')
        handler = Extract(db,a.bbox)
        handler.apply_file(str(a.pbf), locations=True, idx='flex_mem')
        db.commit(); db.close(); marker.write_text(json.dumps(fingerprint)); print(dict(handler.count), flush=True)
    db = sqlite3.connect(source); files = {}; total = 0; tiles = 0
    archive = out/(archive_id+'.zip.pending')
    def put(z, name, content):
        nonlocal total
        z.writestr(name,content); total += len(content)
        files[name] = dict(bytes=len(content),sha256=hashlib.sha256(content).hexdigest())
    with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED) as z:
        west,south,east,north = a.bbox
        def tile(lon,lat,zoom):
            x,y = mercator(lon,lat); n=2**zoom
            return int((x+math.pi)/(2*math.pi)*n),int((math.pi-y)/(2*math.pi)*n)
        for zoom in range(a.minzoom,a.maxzoom+1):
            x0,y0 = tile(west,north,zoom); x1,y1 = tile(east,south,zoom); n=2**zoom
            for x in range(x0,x1+1):
                for y in range(y0,y1+1):
                    bounds = (x/n*2*math.pi-math.pi, math.pi-(y+1)/n*2*math.pi,(x+1)/n*2*math.pi-math.pi, math.pi-y/n*2*math.pi)
                    rows = db.execute('SELECT f.id,layer,props,wkb FROM features f JOIN bounds b ON b.id=f.id WHERE b.maxx>=? AND b.minx<=? AND b.maxy>=? AND b.miny<=?',(bounds[0],bounds[2],bounds[1],bounds[3])).fetchall()
                    # Low zoom keeps major roads and water, avoids huge tiles.
                    if zoom < 12:
                        rows = [r for r in rows if r[1] == 'water' or r[1] == 'place' or (r[1]=='road' and json.loads(r[2])['kind'] in ('motorway','trunk','primary','secondary'))]
                    put(z,f'tiles/{zoom}/{x}/{y}.pbf',encode_tile(rows,bounds)); tiles += 1
            print('zoom',zoom,'tiles',tiles,flush=True)
        # Only font resources, no public map tile bulk downloading.
        for name,content in glyph_resources(source): put(z,name,content)
        license_text = requests.get('https://raw.githubusercontent.com/google/fonts/main/ofl/notosans/OFL.txt',timeout=30)
        license_text.raise_for_status(); put(z,'LICENSE-Noto.txt',license_text.content)
        index = data/(archive_id+'-search.sqlite'); search_rows = search_index(source,index)
        put(z,'search.sqlite',index.read_bytes())
        manifest=dict(schema_version=73,type='map',region=a.region,admin_code=a.admin_code,display_name=a.name,version=package_version,updated_utc=a.updated_utc,source_snapshot_utc=a.snapshot_utc,source='OSM/Geofabrik vietnam-latest.osm.pbf',license='ODbL-1.0; © OpenStreetMap contributors; Noto fonts OFL-1.1',bbox=a.bbox,minzoom=a.minzoom,maxzoom=a.maxzoom,bytes=total,files=files,scope='rectangular pilot extent; simple ways/nodes, no multipolygon relation assembly')
        manifest.update(search_schema_version=1,search_rows=search_rows,search_point_note='OSM node or representative geometry point; not a verified address')
        z.writestr('manifest.json',json.dumps(manifest,ensure_ascii=False))
    target = out/(archive_id+'.zip'); archive.replace(target)
    report=dict(package=target.name,bytes=target.stat().st_size,uncompressed_bytes=total,sha256=hashlib.file_digest(target.open('rb'),'sha256').hexdigest(),tiles=tiles,features=dict(db.execute('SELECT layer,count(*) FROM features GROUP BY layer')),bbox=a.bbox,seconds=time.monotonic()-start,pbf_sha256=hashlib.file_digest(a.pbf.open('rb'),'sha256').hexdigest(),scope=manifest['scope'],search_rows=search_rows,search_bytes=index.stat().st_size)
    (out/(archive_id+'-build.json')).write_text(json.dumps(report,indent=2),encoding='utf-8'); print(json.dumps(report,indent=2))


if __name__ == '__main__': main()
