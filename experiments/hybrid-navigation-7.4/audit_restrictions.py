"""Inventory actual PBF restriction tags; does not assert route correctness or publish GPS."""
from collections import Counter
import argparse
import hashlib
import json
from pathlib import Path
import osmium

ROOT=Path(__file__).resolve().parent
PBF=ROOT.parent/'traffic-database-7.0/data/vietnam-latest.osm.pbf'

class Inventory(osmium.SimpleHandler):
    def __init__(self):
        super().__init__(); self.restrictions=Counter(); self.roads=Counter(); self.examples=[]
    def relation(self,r):
        if r.tags.get('type')!='restriction': return
        for k,v in r.tags:
            if k.startswith('restriction'):
                self.restrictions[k]+=1
                if ':conditional' in k and len(self.examples)<5: self.examples.append(dict(osm_relation_id=r.id,key=k,value=v))
    def way(self,w):
        if not w.tags.get('highway'): return
        for k in ['oneway','access','motorcar','motor_vehicle','access:conditional','motorcar:conditional','motor_vehicle:conditional','bridge','tunnel','layer']:
            if w.tags.get(k): self.roads[k]+=1

def main():
    parser=argparse.ArgumentParser(); parser.add_argument('--pbf',type=Path,default=PBF); args=parser.parse_args()
    h=Inventory(); h.apply_file(str(args.pbf))
    report=dict(pbf_sha256=hashlib.file_digest(args.pbf.open('rb'),'sha256').hexdigest(),scope='Vietnam snapshot tag inventory only, not restriction-validation fixtures',
                relation_restriction_keys=dict(h.restrictions),highway_tag_counts=dict(h.roads),public_conditional_examples=h.examples,
                routing_restriction_correctness_validated=False)
    (ROOT/'output/pbf-restriction-inventory.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))

if __name__=='__main__': main()
