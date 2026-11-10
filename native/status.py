#!/usr/bin/env python3
"""Read redacted native app status over ADB for development verification only."""
import argparse
from datetime import datetime,timezone
import json
from pathlib import Path
import re
import subprocess

ROOT=Path(__file__).resolve().parents[1]
def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--device',default='192.0.2.10:5555');parser.add_argument('--record',action='store_true');args=parser.parse_args()
    def adb(*command):return subprocess.run(['adb','-s',args.device,*command],capture_output=True,text=True,check=True,timeout=20).stdout
    status=json.loads(adb('shell','run-as','dev.watchsync.shield','cat','files/status.json'))
    power=adb('shell','dumpsys','power');services=adb('shell','dumpsys','activity','services','dev.watchsync.shield')
    wake=re.search(r'mWakefulness=(\w+)',power);display=re.search(r'Display Power: state=(\w+)',power)
    proof={'observed_at':datetime.now(timezone.utc).isoformat(),'native':status,'android_service_foreground':'isForeground=true' in services,
           'android_wakefulness':wake[1] if wake else None,'android_display_state':display[1] if display else None}
    local=ROOT/'.state/status.json'
    if local.exists():proof['mac_comparison_observer']=json.loads(local.read_text())
    if args.record:
        target=ROOT/'captures'/('native_status_'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')+'.json');target.write_text(json.dumps(proof,indent=2)+'\n');print('Recorded:',target)
    print(json.dumps(proof,indent=2))
if __name__=='__main__':main()
