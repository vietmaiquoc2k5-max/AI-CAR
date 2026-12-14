"""S24 FE product UI test. Explicit PUBLIC start/end only, never current GPS or guidance start."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parent
PACKAGE='com.aidrive.gpspilot72'

def main():
    p=argparse.ArgumentParser(); p.add_argument('--adb',required=True); p.add_argument('--serial',required=True); a=p.parse_args()
    env=os.environ.copy(); env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
    private=ROOT/'output/private/phone'; private.mkdir(parents=True,exist_ok=True)
    directory='/sdcard/Android/data/'+PACKAGE+'/files/'
    def adb(*args): return subprocess.check_output([a.adb,'-s',a.serial,*map(str,args)],env=env,timeout=90)
    assert adb('shell','getprop','ro.product.model').decode().strip()=='SM-S721B'
    assert adb('shell','getprop','ro.product.cpu.abi').decode().strip()=='arm64-v8a'
    def status(): return json.loads(adb('shell','cat',directory+'technical_status.json'))
    def wait(predicate,seconds=75):
        end=time.monotonic()+seconds
        while time.monotonic()<end:
            s=status()
            if predicate(s): return s
            time.sleep(1)
        raise RuntimeError('Status condition timed out')
    def tree():
        top=adb('shell','dumpsys','activity','activities').decode('utf-8',errors='replace')
        assert any(PACKAGE in line for line in top.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line),'Pilot must be foreground'
        for attempt in range(3):
            adb('shell','uiautomator','dump',directory+'navigation-ui.xml')
            raw=adb('shell','cat',directory+'navigation-ui.xml'); (private/'latest-ui.xml').write_bytes(raw)
            parsed=ET.fromstring(raw)
            # ActivityManager can still report the pilot behind a SystemUI notification reply.
            focused=[n for n in parsed.iter('node') if n.get('focused')=='true']
            if any(n.get('package')=='com.android.systemui' for n in focused):
                adb('shell','input','keyevent','KEYCODE_BACK'); time.sleep(.7); continue
            assert any(n.get('package')==PACKAGE for n in parsed.iter('node')),'Pilot accessibility tree is obscured'
            return parsed
        raise RuntimeError('System overlay prevents safe pilot input')
    def labels(): return [n.get('text','') for n in tree().iter('node')]
    def tap(label):
        for n in tree().iter('node'):
            if n.get('package')==PACKAGE and n.get('text','').casefold()==label.casefold():
                x0,y0,x1,y1=map(int,re.findall(r'\d+',n.get('bounds')))
                if x1>x0 and y1>y0: adb('shell','input','tap',(x0+x1)//2,(y0+y1)//2); return
        raise RuntimeError('Visible control missing: '+label)
    def capture(name): (private/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    def enter(value):
        for n in tree().iter('node'):
            if n.get('package')==PACKAGE and n.get('class')=='android.widget.EditText':
                x0,y0,x1,y1=map(int,re.findall(r'\d+',n.get('bounds')))
                adb('shell','input','tap',(x0+x1)//2,(y0+y1)//2); time.sleep(.5); break
        else: raise RuntimeError('Search input not found')
        assert any(n.get('package')==PACKAGE and n.get('class')=='android.widget.EditText' and n.get('focused')=='true' for n in tree().iter('node')),'Only type into a focused pilot field'
        adb('shell','input','text',value.replace(' ','%s'))
        assert any(n.get('package')==PACKAGE and n.get('class')=='android.widget.EditText' and n.get('text')==value for n in tree().iter('node')),'Do not submit incomplete or misplaced input'
    def coordinate(p):
        tap('Tìm điểm'); tap('Tìm offline / tọa độ'); enter(f'{p[0]:.7f},{p[1]:.7f}'); tap('Tìm')
    def menu(): tap('Tuyến / cài đặt')
    report=dict(evidence='Real S24 FE product controls; public selected start/end, no GPS injected/sent to routing and no driving claim')
    try:
        adb('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
        wait(lambda s:s.get('app_version')=='7.4-navigation' and s.get('database_state')=='ready')
        fixture=json.loads((ROOT/'route-fixtures.json').read_text('utf-8'))[0]
        coordinate(fixture['start']); tap('Xuất phát từ đây')
        coordinate(fixture['end']); tap('Đến đây')
        assert any('Xuất phát: điểm đã chọn' in label for label in labels()),'Never consent unless public selected origin is confirmed'
        tap('Tính tuyến'); time.sleep(0.5)
        if any(label.casefold()=='đồng ý gửi hai điểm' for label in labels()): tap('Đồng ý gửi hai điểm')
        s=wait(lambda s:s['hybrid_map']['navigation']['route_present'] and s['hybrid_map']['navigation']['completed_routes']>0)
        report.update(route_via_product_ui=True,route_ms=s['hybrid_map']['navigation']['last_route_ms'],guidance_started=False)
        capture('product-route-preview')
        original_dark=s['hybrid_map']['dark']; original_mode=s['hybrid_map']['mode']
        tap('Bản đồ / nguồn'); tap('Sáng / Tối')
        wait(lambda s:s['hybrid_map']['style_loaded'] and s['hybrid_map']['dark']!=original_dark and s['hybrid_map']['navigation']['route_present'])
        capture('product-dark-route'); tap('Sáng / Tối')
        wait(lambda s:s['hybrid_map']['style_loaded'] and s['hybrid_map']['dark']==original_dark)
        def map_mode(value):
            current=status()['hybrid_map']['mode']
            if current!=value: tap(current); tap(value)
            return wait(lambda s:s['hybrid_map']['mode']==value and s['hybrid_map']['style_loaded'] and s['hybrid_map']['navigation']['route_present'])
        map_mode('OFFLINE'); before=status()['hybrid_map']['external_http_requests']; time.sleep(8)
        assert status()['hybrid_map']['external_http_requests']==before
        capture('product-offline-route'); map_mode('ONLINE'); capture('product-online-route'); map_mode(original_mode)
        tap('Bản đồ / nguồn')
        report.update(route_retained_across_theme_and_map_source=True,map_offline_http_delta=0)
        menu(); tap('Các bước và tuyến khác')
        first=next(label for label in labels() if label.startswith('Tuyến 1'))
        tap(first); capture('product-maneuvers'); tap('Đóng')
        report['maneuver_list_displayed']=True
        # Verify actual online search UI without changing the selected route.
        tap('Tìm điểm'); tap('Tìm online toàn Việt Nam'); enter('Ben Thanh Market Ho Chi Minh City'); tap('Tìm online')
        if any(label.casefold()=='đồng ý tìm online' for label in labels()): tap('Đồng ý tìm online')
        end=time.monotonic()+40
        while time.monotonic()<end:
            current=labels()
            if 'Nominatim / OSM • điểm đại diện' in current: break
            time.sleep(1)
        else: raise RuntimeError('Online result dialog not displayed')
        capture('product-online-search'); tap('Đóng'); report['online_search_results_displayed']=True
        menu(); tap('Thu hồi đồng ý online'); report['online_consent_revoked_after_public_test']=True
        report['route_retained_after_revocation']=status()['hybrid_map']['navigation']['route_present']
        # Reopen the route from private local session as a preview; never auto-guidance.
        adb('shell','am','force-stop',PACKAGE)
        adb('shell','am','start','-W','-n',PACKAGE+'/.MainActivity')
        wait(lambda s:s['hybrid_map']['navigation']['route_present'])
        assert not status()['hybrid_map']['navigation']['active']
        report['process_restore_preview_only']=True
        capture('product-restored-preview')
        report.update(status='PASS',automatic_recording_started=status().get('logging_active'))
    except Exception as error:
        report.update(status='FAIL',error=str(error)); capture('product-ui-failure')
    finally:
        (ROOT/'output/phone-ui.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        print(json.dumps(report,indent=2))
    assert report['status']=='PASS'

if __name__=='__main__': main()
