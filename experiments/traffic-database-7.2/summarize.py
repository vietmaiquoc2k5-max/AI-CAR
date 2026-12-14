"""Produce small, reproducible metrics from measured, redacted device reports."""
import json
from pathlib import Path
import re
import sqlite3
import statistics

ROOT = Path(__file__).resolve().parent


def main():
    out = ROOT / 'output'
    result = {}
    for kind in ('phone', 'emulator'):
        report = json.loads((out / (kind + '-validation.json')).read_text('utf-8'))
        samples = report['technical_samples']
        def summary(key):
            values = [s[key] for s in samples if s[key] is not None]
            return dict(min=min(values), mean=statistics.mean(values), max=max(values)) if values else None
        gfx = (out / 'private' / kind / 'gfxinfo.txt').read_text('utf-8')
        def match(pattern):
            m = re.search(pattern, gfx)
            return m.group(1) if m else None
        result[kind] = dict(model=report['model'], abi=report['abi'], api=report['api'], page_size=report['page_size'],
                            device_clock_offset_seconds=report['device_clock_offset_seconds'],
                            benchmark=report['benchmark'], sample_count=len(samples),
                            ui_choreographer_hz=summary('ui_choreographer_hz'), ui_draw_fps=summary('ui_draw_fps'),
                            ram_pss_kb=summary('ram_pss_kb'), reported_gps_accuracy_m=summary('accuracy_m'),
                            gps_callbacks_first=samples[0]['gps_callback_count'], gps_callbacks_last=samples[-1]['gps_callback_count'],
                            fresh_nonmock_samples=sum(s['fresh_nonmock_gps_fix'] for s in samples),
                            bearing_available_samples=sum(s['has_bearing'] for s in samples),
                            live_query_ms_samples=[s['live_query_ms'] for s in samples if s['live_query_ms'] is not None],
                            gfx_total_frames=match(r'Total frames rendered: (\d+)'),
                            gfx_janky=match(r'Janky frames: ([^\r\n]+)'),
                            gfx_p95_ms=match(r'95th percentile: (\d+)ms'),
                            fatal_exception=report['logcat_fatal_exception'], package_anr=report['logcat_package_anr'],
                            field_drive_validated=False)
    db = ROOT.parent / 'traffic-database-7.1/output/hcm.sqlite'
    with sqlite3.connect(db.resolve().as_uri() + '?mode=ro', uri=True) as c:
        categories = {'all_core': '1',
                      'urban': "highway IN ('residential','tertiary','secondary','primary') AND coalesce(ref,'') NOT LIKE '%QL%'",
                      'national_road': "ref LIKE '%QL%'", 'expressway': "highway='motorway'"}
        coverage = {}
        for key, where in categories.items():
            n, length, tagged = c.execute('SELECT count(*),sum(length_m),sum(CASE WHEN speed_tagged=1 THEN length_m ELSE 0 END) FROM roads WHERE core=1 AND ' + where).fetchone()
            coverage[key] = dict(roads=n, length_m=length, speed_tagged_length_m=tagged,
                                 speed_tagged_percent=100*tagged/length,
                                 interpretation='Any retained maxspeed tag; not necessarily usable, applicable or field verified')
    result['hcm_tag_coverage'] = coverage
    result['emulator_controls'] = json.loads((out/'emulator-controls.json').read_text('utf-8'))
    result['package_tests'] = json.loads((out/'package-tests.json').read_text('utf-8'))
    result['arm64_build'] = json.loads((out/'build-arm64-v8a.json').read_text('utf-8'))
    (out/'measured-summary.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    print(json.dumps(result, indent=2))


if __name__ == '__main__': main()
