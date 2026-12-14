"""Control fixtures only: never treat these as traffic observations or field evidence."""
import copy
import json
from pathlib import Path
import sqlite3
import struct
import tempfile
import unittest
import zlib
from compact import ROOT,pack_coords,unpack_coords,pack_json,unpack_json,traffic_tags,sha256
from rules import resolve_speed
from update import install,rollback,current,release_path,validate_package


class CodecRulesTests(unittest.TestCase):
    def test_bit_exact_float64(self):
        coords=[(106.123456789123,10.123456789123),(-0.0,0.0),(109.01111111111,11.58888888888)]
        restored=unpack_coords(pack_coords(coords))
        self.assertEqual(struct.pack('<6d',*[v for p in coords for v in p]),struct.pack('<6d',*[v for p in restored for v in p]))
    def test_node_order_and_large_ids(self):
        nodes=[12999999999,4,12999999998,4]
        self.assertEqual(nodes,unpack_json(pack_json(nodes)))
    def test_corrupt_geometry_fails(self):
        with self.assertRaises((ValueError,zlib.error)):unpack_coords(b'not zlib')
    def test_unknown_restriction_keys_survive(self):
        tags={'agricultural':'no','emergency:conditional':'yes @ (emergency)','goods':'destination','fixme':'check sign','created_by':'editor'}
        kept=traffic_tags(tags)
        self.assertEqual(kept['goods'],'destination');self.assertIn('fixme',kept);self.assertIn('agricultural',kept);self.assertNotIn('created_by',kept)
    def test_highway_class_is_not_speed(self):
        for highway in ('motorway','residential','trunk'):
            r=resolve_speed({'highway':highway},{'direction':'forward'})
            self.assertEqual(r['evidence'],'unknown');self.assertIsNone(r['kmh']);self.assertFalse(r['warning_eligible'])
    def test_directional_direct(self):
        tags={'maxspeed':'80','maxspeed:backward':'60'}
        self.assertEqual(resolve_speed(tags,{'direction':'forward'})['kmh'],80)
        self.assertEqual(resolve_speed(tags,{'direction':'backward'})['kmh'],60)
        self.assertEqual(resolve_speed(tags)['evidence'],'unknown')
        self.assertFalse(resolve_speed(tags,{'direction':'forward'})['warning_eligible'])
    def test_conditional_and_vehicle_specific_fail_closed(self):
        for key in ('maxspeed:conditional','maxspeed:hgv','maxspeed:lanes'):
            r=resolve_speed({'maxspeed':'80',key:'50'},{'direction':'forward'})
            self.assertEqual(r['evidence'],'unknown')
    def test_unsupported_values_fail_closed(self):
        for value in ('none','urban','50 mph','0','140','50;80'):
            self.assertIsNone(resolve_speed({'maxspeed':value},{'direction':'forward'})['kmh'])
    def legal(self):
        return {'direction':'forward','country_code_verified':'VN','vehicle_verified':True,'non_expressway_verified':True,'no_applicable_speed_sign_verified':True,'vehicle_class':'passenger_up_to_28_or_truck_payload_up_to_3_5t','built_up_signed_boundary_verified':True,'built_up':False,'layout_verified':True,'layout':'divided_or_oneway_two_plus_motor_lanes'}
    def test_legal_matrix(self):
        groups=[('passenger_up_to_28_or_truck_payload_up_to_3_5t',[90,80]),('passenger_over_28_or_truck_payload_over_3_5t_except_tanker',[80,70]),('bus_motorcycle_semitrailer_nontanker_special_except_mixer',[70,60]),('trailer_towing_mixer_tanker',[60,50])]
        for kind,expected in groups:
            for layout,speed in zip(('divided_or_oneway_two_plus_motor_lanes','undivided_or_oneway_one_motor_lane'),expected):
                c=self.legal();c.update(vehicle_class=kind,layout=layout)
                r=resolve_speed({},c);self.assertEqual(r['kmh'],speed);self.assertEqual(r['evidence'],'inferred');self.assertFalse(r['warning_eligible'])
                c['built_up']=True;self.assertEqual(resolve_speed({},c)['kmh'],60 if layout.startswith('divided') else 50)
    def test_missing_sign_is_not_verified_absence(self):
        c=self.legal();c.pop('no_applicable_speed_sign_verified')
        self.assertEqual(resolve_speed({},c)['evidence'],'unknown')
    def test_urban_and_layout_need_verified_evidence(self):
        for key in ('country_code_verified','built_up_signed_boundary_verified','layout_verified','vehicle_verified','non_expressway_verified'):
            c=self.legal();c[key]=False;self.assertEqual(resolve_speed({},c)['evidence'],'unknown')
    def test_expressway_envelope_not_assigned(self):
        c=self.legal();c['non_expressway_verified']=False
        self.assertIsNone(resolve_speed({'highway':'motorway'},c)['kmh'])
    def test_special_vehicle_scope(self):
        c=self.legal();c['vehicle_class']='four_wheel_passenger'
        self.assertIsNone(resolve_speed({},c)['kmh'])
        c['permitted_operating_area_and_time_verified']=True
        self.assertEqual(resolve_speed({},c)['kmh'],30)


class UpdateFailureTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory(dir=ROOT/'data')
        self.root=Path(self.temp.name).resolve()
        assert self.root.is_relative_to((ROOT/'data').resolve())
        self.state=self.root/'state'
        self.a,self.ma=self.fixture('a','2026-12-12T00:00:00Z')
        self.b,self.mb=self.fixture('b','2026-12-13T00:00:00Z')
    def tearDown(self):self.temp.cleanup()
    def fixture(self,name,date):
        path=self.root/(name+'.sqlite');db=sqlite3.connect(path)
        db.executescript('PRAGMA user_version=71; CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT); CREATE TABLE roads(id INTEGER PRIMARY KEY); CREATE VIRTUAL TABLE road_index USING rtree(id,min_lon,max_lon,min_lat,max_lat); CREATE VIRTUAL TABLE feature_index USING rtree(id,min_lon,max_lon,min_lat,max_lat); INSERT INTO roads VALUES(1); INSERT INTO road_index VALUES(1,106,107,10,11);')
        meta={'schema_version':71,'database_version':name,'source_snapshot_utc':date,'source_sha256':'0'*64,'region':'operational_test_fixture','license':'test fixture only','alerts_enabled':False}
        db.executemany('INSERT INTO metadata VALUES(?,?)',[(k,json.dumps(v)) for k,v in meta.items()]);db.commit();db.close()
        return path,dict(meta,sha256=sha256(path),bytes=path.stat().st_size,min_reader_version=71)
    def test_activation_and_rollback(self):
        install(self.a,self.ma,self.state);install(self.b,self.mb,self.state)
        self.assertEqual(current(self.state)['current']['manifest']['database_version'],'b')
        self.assertEqual(rollback(self.state)['current']['manifest']['database_version'],'a')
    def test_bad_checksum_cannot_replace_current(self):
        install(self.a,self.ma,self.state);before=(self.state/'state.json').read_bytes()
        bad=dict(self.mb,sha256='f'*64)
        with self.assertRaises(ValueError):install(self.b,bad,self.state)
        self.assertEqual(before,(self.state/'state.json').read_bytes())
    def test_unsupported_schema(self):
        with self.assertRaises(ValueError):install(self.a,dict(self.ma,schema_version=72),self.state)
    def test_stale_update_refused(self):
        install(self.b,self.mb,self.state)
        with self.assertRaises(ValueError):install(self.a,self.ma,self.state)
    def test_metadata_mismatch(self):
        with self.assertRaises(ValueError):install(self.a,dict(self.ma,database_version='incorrect'),self.state)
    def test_pending_file_is_not_current(self):
        install(self.a,self.ma,self.state);(self.state/'state.json.pending').write_text('interrupted')
        self.assertEqual(current(self.state)['current']['manifest']['database_version'],'a')
    def test_concurrent_update_lock(self):
        self.state.mkdir();(self.state/'update.lock').write_text('control fixture')
        with self.assertRaises(FileExistsError):install(self.a,self.ma,self.state)
    def test_path_traversal(self):
        with self.assertRaises(ValueError):release_path(self.state,{'file':'../../outside.sqlite'})
    def test_corrupt_current_can_rollback(self):
        install(self.a,self.ma,self.state);install(self.b,self.mb,self.state)
        state=current(self.state);release_path(self.state,state['current']).write_bytes(b'corrupt operational fixture')
        self.assertEqual(rollback(self.state)['current']['manifest']['database_version'],'a')
    def test_bad_previous_cannot_replace_good_current(self):
        install(self.a,self.ma,self.state);install(self.b,self.mb,self.state)
        state=current(self.state);release_path(self.state,state['previous']).write_bytes(b'bad previous')
        with self.assertRaises(ValueError):rollback(self.state)
        self.assertEqual(current(self.state)['current']['manifest']['database_version'],'b')


if __name__=='__main__':
    suite=unittest.defaultTestLoader.loadTestsFromModule(__import__(__name__))
    result=unittest.TextTestRunner(verbosity=2).run(suite)
    (ROOT/'output/tests.json').write_text(json.dumps({'tests':result.testsRun,'failures':len(result.failures),'errors':len(result.errors),'skipped':len(result.skipped),'passed':result.wasSuccessful(),'fixtures':'unit/operational only, not traffic field observations'},indent=2),encoding='utf-8')
    raise SystemExit(0 if result.wasSuccessful() else 1)
