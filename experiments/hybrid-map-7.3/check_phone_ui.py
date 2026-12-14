"""Explicit S24 FE app UI validation. No GPS injection, recording or system changes."""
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
    p=argparse.ArgumentParser()
    p.add_argument('--adb',required=True);p.add_argument('--serial',required=True)
    a=p.parse_args();env=os.environ.copy();env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
    private=ROOT/'output/private/phone';private.mkdir(parents=True,exist_ok=True)
    directory='/sdcard/Android/data/'+PACKAGE+'/files/'
    def adb(*args):
        return subprocess.check_output([a.adb,'-s',a.serial,*args],env=env,timeout=60)
    assert adb('shell','getprop','ro.product.model').decode().strip()=='SM-S721B'
    def status():
        try:return json.loads(adb('shell','cat',directory+'technical_status.json'))
        except (ValueError,subprocess.CalledProcessError):return {}
    def wait(predicate,seconds=60):
        end=time.monotonic()+seconds
        while time.monotonic()<end:
            value=status()
            if predicate(value):return value
            time.sleep(1)
        raise RuntimeError('App status timeout')
    wait(lambda s:s.get('app_version')=='7.3-hybrid' and s.get('database_state')=='ready' and s.get('hybrid_map',{}).get('search_rows',0)>0,120)
    def tree():
        for _ in range(20):
            top=adb('shell','dumpsys','activity','activities').decode('utf-8',errors='replace')
            resumed=[line for line in top.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line]
            if any(PACKAGE in line for line in resumed):break
            time.sleep(0.5)
        else:raise RuntimeError('Pilot must be foreground before UI input')
        adb('shell','uiautomator','dump',directory+'hybrid-ui.xml')
        content=adb('shell','cat',directory+'hybrid-ui.xml')
        (private/'latest-ui.xml').write_bytes(content)
        return ET.fromstring(content)
    def tap(label):
        for n in tree().iter('node'):
            if n.attrib.get('text','').casefold()==label.casefold():
                values=list(map(int,re.findall(r'\d+',n.attrib['bounds'])))
                x0,y0,x1,y1=values
                if x1>x0 and y1>y0:
                    adb('shell','input','tap',str((x0+x1)//2),str((y0+y1)//2));return
        raise RuntimeError('Visible app control not found: '+label)
    def capture(name):
        (private/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    def mode(value):
        current=status()['hybrid_map']['mode']
        if current!=value:
            tap(current);tap(value)
        return wait(lambda s:s.get('hybrid_map',{}).get('mode')==value and s['hybrid_map'].get('style_loaded'))
    def coordinate(value):
        tap('Tìm điểm')
        for n in tree().iter('node'):
            if n.attrib.get('class')=='android.widget.EditText':
                x0,y0,x1,y1=map(int,re.findall(r'\d+',n.attrib['bounds']))
                adb('shell','input','tap',str((x0+x1)//2),str((y0+y1)//2));break
        adb('shell','input','text',value)
        nodes=list(tree().iter('node'))
        assert any(n.attrib.get('class')=='android.widget.EditText' and n.attrib.get('text')==value for n in nodes),'Coordinate input was incomplete; do not accept the wrong viewport'
        tap('Tìm');time.sleep(4)
    report={'evidence':'S24 FE app controls and real map display; public test viewports are not GPS field evidence'}
    try:
        if any(n.attrib.get('text')=='Đã hiểu' for n in tree().iter('node')):tap('Đã hiểu')
        mode('ONLINE');capture('online-initial')
        report['online_style_loaded']=True
        mode('OFFLINE');coordinate('10.775,106.7')
        before=status()['hybrid_map']['external_http_requests'];time.sleep(8)
        after=status()['hybrid_map']['external_http_requests']
        report['offline_external_request_delta']=after-before
        assert before==after
        capture('offline-hcm')
        report['offline_style_loaded']=status()['hybrid_map']['style_loaded']
        tap('+ Zoom');tap('+ Zoom');time.sleep(2)
        capture('offline-hcm-detail');report['zoom_controls_used']=True
        tap('Tìm điểm')
        for n in tree().iter('node'):
            if n.attrib.get('class')=='android.widget.EditText':
                x0,y0,x1,y1=map(int,re.findall(r'\d+',n.attrib['bounds']))
                adb('shell','input','tap',str((x0+x1)//2),str((y0+y1)//2));break
        adb('shell','input','text','nguyen%shue');tap('Tìm')
        found=None
        for _ in range(20):
            for n in tree().iter('node'):
                label=n.attrib.get('text','')
                if 'nguyễn huệ' in label.casefold():found=label;break
            if found:break
            time.sleep(1)
        assert found,'No real offline name-search result was shown'
        capture('offline-name-search-results');tap(found);time.sleep(2)
        report['offline_name_search']=True
        report['local_search_ms']=status()['hybrid_map'].get('last_local_search_ms')
        report['search_rows']=status()['hybrid_map'].get('search_rows')
        capture('offline-name-search-selected')
        coordinate('21.028,105.834')
        report['outside_offline_extent_reported']=any('ngoài vùng' in n.attrib.get('text','').casefold() for n in tree().iter('node'))
        capture('offline-outside')
        coordinate('10.775,106.7');mode('ONLINE')
        original_dark=status()['hybrid_map']['dark']
        tap('Sáng / Tối')
        wait(lambda s:s['hybrid_map']['style_loaded'] and s['hybrid_map']['dark']!=original_dark)
        capture('theme-switched');report['theme_toggle']=True
        tap('Sáng / Tối');wait(lambda s:s['hybrid_map']['style_loaded'] and s['hybrid_map']['dark']==original_dark)
        report['coordinate_history_used']=True
        report['status']='completed'
    except Exception as error:
        report.update(status='failed',error=str(error));capture('ui-failure')
    finally:
        # Restore the app's normal mode; leave system connectivity/GPS untouched.
        try:
            mode('AUTO')
            s=status()
            if not s['hybrid_map']['follow']:tap('Theo xe: TẮT')
            report['automatic_recording_started']=status().get('logging_active')
        except Exception as error:report['restore_error']=str(error)
        (ROOT/'output/phone-ui.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        print(json.dumps(report,indent=2))


if __name__=='__main__':main()
