"""Detect level-4 relations that libosmium could not assemble in the extract."""
import json
import sqlite3
import osmium
from research import ROOT


class Inventory(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.rows=[]

    def relation(self,r):
        t=dict(r.tags)
        if t.get('boundary')=='administrative' and t.get('admin_level')=='4':
            self.rows.append({'id':r.id,'tags':t})


if __name__=='__main__':
    h=Inventory();h.apply_file('data/vietnam-latest.osm.pbf')
    db=sqlite3.connect(ROOT/'output/traffic.sqlite')
    loaded={r[0] for r in db.execute('SELECT id FROM provinces')}
    result={'vietnam_level4_relations':sum(r['tags'].get('ISO3166-2','').startswith('VN-') for r in h.rows),
            'assembled':len(loaded),
            'not_assembled':[r for r in h.rows if r['tags'].get('ISO3166-2','').startswith('VN-') and r['id'] not in loaded]}
    (ROOT/'output/boundary_inventory.json').write_text(json.dumps(h.rows,indent=2,ensure_ascii=False),encoding='utf-8')
    (ROOT/'output/boundary_audit.json').write_text(json.dumps(result,indent=2,ensure_ascii=False),encoding='utf-8')
    print(json.dumps(result,ensure_ascii=False))
