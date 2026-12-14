"""Normalize evidence identities and produce a fair same-region raw-format baseline."""
import json
import sqlite3
from compact import ROOT,SOURCE,source,sha256,SOURCE_SHA


def main():
    path=ROOT/'output/pilot.sqlite';db=sqlite3.connect(path)
    db.execute('CREATE UNIQUE INDEX IF NOT EXISTS feature_identity ON features(osm_type,osm_id,tag_key)')
    count=db.execute('SELECT count(*) FROM expansion').fetchone()[0]
    db.execute('DELETE FROM expansion WHERE EXISTS(SELECT 1 FROM features f WHERE f.osm_type=expansion.osm_type AND f.osm_id=expansion.osm_id AND f.tag_key=expansion.tag_key)')
    db.execute('CREATE UNIQUE INDEX IF NOT EXISTS expansion_identity ON expansion(osm_type,osm_id,tag_key)')
    db.commit()
    remaining=db.execute('SELECT count(*) FROM expansion').fetchone()[0]
    result=json.loads((ROOT/'output/pilot-build.json').read_text(encoding='utf-8'))
    result.update(additional_osm_rule_rows=remaining,duplicate_evidence_removed=count-remaining,bytes=path.stat().st_size,database_sha256=sha256(path))
    (ROOT/'output/pilot-build.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    meta={k:json.loads(v) for k,v in db.execute('SELECT key,value FROM metadata')}
    manifest={k:meta[k] for k in ('schema_version','database_version','source_snapshot_utc','source_sha256','region','license','alerts_enabled')}
    manifest.update(sha256=sha256(path),bytes=path.stat().st_size,min_reader_version=71)
    manifest.update(source_url='https://download.geofabrik.de/asia/vietnam-latest.osm.pbf',source_attribution_url='https://www.openstreetmap.org/copyright')
    (ROOT/'output/package-manifest.json').write_text(json.dumps(manifest,indent=2,ensure_ascii=False),encoding='utf-8')
    baseline=ROOT/'output/baseline-pilot.sqlite'
    if not baseline.exists():
        src=source();raw=sqlite3.connect(baseline,uri=True)
        raw.execute('ATTACH DATABASE ? AS research',(SOURCE.resolve().as_uri()+'?mode=ro',))
        raw.execute('ATTACH DATABASE ? AS mobile',(path.resolve().as_uri()+'?mode=ro',))
        for table in ('metadata','roads','features','relations','provinces','node_road_links','road_index','feature_index'):
            sql=src.execute('SELECT sql FROM sqlite_master WHERE name=?',(table,)).fetchone()[0]
            raw.execute(sql)
        raw.execute('INSERT INTO roads SELECT r.* FROM research.roads r JOIN mobile.roads m ON m.id=r.id')
        raw.execute('INSERT INTO features SELECT r.* FROM research.features r JOIN mobile.features m ON m.id=r.id')
        raw.execute('INSERT INTO relations SELECT r.* FROM research.relations r JOIN mobile.relations m ON m.id=r.id')
        raw.execute('INSERT INTO node_road_links SELECT * FROM mobile.node_road_links')
        for table in ('metadata','provinces'):raw.execute(f'INSERT INTO {table} SELECT * FROM research.{table}')
        for table,ids in [('road_index','roads'),('feature_index','features')]:raw.execute(f'INSERT INTO {table} SELECT r.* FROM research.{table} r JOIN mobile.{ids} m ON m.id=r.id')
        raw.executescript('CREATE INDEX feature_kind ON features(kind); CREATE INDEX feature_road ON features(road_id); CREATE INDEX road_province ON roads(province); ANALYZE main;')
        raw.commit();assert raw.execute('PRAGMA integrity_check').fetchone()[0]=='ok';raw.close()
    check=sqlite3.connect(baseline)
    check.execute('ANALYZE main');check.commit()
    for table in ('roads','features','relations','node_road_links'):
        assert check.execute(f'SELECT count(*) FROM {table}').fetchone()[0]==db.execute(f'SELECT count(*) FROM {table}').fetchone()[0], 'Incomplete same-region baseline'
    assert check.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
    assert sha256(SOURCE)==SOURCE_SHA
    summary={'source_national_bytes':SOURCE.stat().st_size,'same_region_unoptimized_bytes':baseline.stat().st_size,'optimized_bytes':path.stat().st_size,'compression_same_region_percent':100*(1-path.stat().st_size/baseline.stat().st_size),'additional_rule_rows_after_identity_dedup':remaining,'existing_identity_duplicates_removed':count-remaining,'source_unchanged_sha256':sha256(SOURCE)}
    (ROOT/'output/storage.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
