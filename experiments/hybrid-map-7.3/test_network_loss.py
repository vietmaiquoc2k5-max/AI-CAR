"""Opt-in emulator-only complete network-loss test; restore both original states."""
import argparse
import json
import os
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parent


def main():
    p=argparse.ArgumentParser()
    p.add_argument('--adb',required=True)
    p.add_argument('--allow-emulator-network-toggle',action='store_true',required=True)
    a=p.parse_args();env=os.environ.copy();env['ANDROID_USER_HOME']=r'C:\AndroidTestHome'
    def adb(*args,timeout=60):
        return subprocess.check_output([a.adb,'-s','emulator-5554',*args],env=env,timeout=timeout).decode('utf-8',errors='replace').strip()
    assert adb('get-state')=='device' and adb('shell','getprop','ro.product.cpu.abi')=='x86_64'
    wifi=adb('shell','settings','get','global','wifi_on')
    data=adb('shell','settings','get','global','mobile_data')
    assert wifi in ('0','1') and data in ('0','1'),'Cannot restore unknown original connectivity states'
    private=ROOT/'output/private/emulator';private.mkdir(parents=True,exist_ok=True)
    report={'evidence':'Emulator actual connectivity loss with explicit user consent; not physical-device network testing'}
    try:
        adb('shell','svc','wifi','enable')
        adb('shell','svc','data','disable')
        output=adb('shell','am','instrument','-w','-e','allow_emulator_wifi_toggle','true',
                   'com.aidrive.gpspilot72.test/com.aidrive.gpspilot72.HybridMapInstrumentation',timeout=360)
        (private/'network-instrumentation.txt').write_text(output,encoding='utf-8')
        result=json.loads(adb('shell','cat','/sdcard/Android/data/com.aidrive.gpspilot72/files/hybrid-validation.json'))
        report['instrumentation']=result
        report['status']='completed' if result.get('status')=='completed' and result.get('auto_fallback_on_real_network_loss') is True else 'failed'
    except Exception as error:report.update(status='failed',error=str(error))
    finally:
        # Only emulator-5554 is ever targeted. Never change phone settings.
        adb('shell','svc','wifi','enable' if wifi=='1' else 'disable')
        adb('shell','svc','data','enable' if data=='1' else 'disable')
        report['original_wifi_restored']=adb('shell','settings','get','global','wifi_on')==wifi
        report['original_mobile_data_restored']=adb('shell','settings','get','global','mobile_data')==data
        (ROOT/'output/android-network-loss.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        print(json.dumps(report,indent=2))


if __name__=='__main__':main()
