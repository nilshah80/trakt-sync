#!/usr/bin/env python3
"""Provision the authorized Shield over ADB stdin; never put secrets in argv/APK/logs."""
import argparse
from datetime import datetime,timezone
import json
from pathlib import Path
import sqlite3
import subprocess
import sys

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'diagnostics'))
from trakt_poc import load_env

PACKAGE='dev.watchsync.shield'
def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--enable-writer',action='store_true')
    parser.add_argument('--device',default='192.0.2.10:5555')
    args=parser.parse_args();env=load_env(ROOT/'.env')
    if args.enable_writer and env.get('TRAKT_WRITER_OWNER')!='shield':
        raise SystemExit('First put the running Mac worker into Shield-owned observation mode')
    for k in ['TRAKT_CLIENT_ID','TRAKT_ACCESS_TOKEN','TRAKT_REFRESH_TOKEN']:
        if not env.get(k):raise SystemExit(k+' is missing; no data sent')
    pin=Path('/private/tmp/trakt-sync-cast-cert-pin.txt').read_text().strip()
    config={'client_id':env['TRAKT_CLIENT_ID'],'access_token':env['TRAKT_ACCESS_TOKEN'],'refresh_token':env['TRAKT_REFRESH_TOKEN'],
            'created_at':float(env['TRAKT_TOKEN_CREATED_AT']),'expires_in':float(env['TRAKT_TOKEN_EXPIRES_IN']),
            'redirect_uri':env.get('TRAKT_REDIRECT_URI','http://localhost:8765/callback'),
            'cast_pin':pin,'username':'example-user','execute':args.enable_writer}
    c=sqlite3.connect('file:'+str(ROOT/'.state/watchsync.sqlite3')+'?mode=ro',uri=True)
    if c.execute("SELECT count(*) FROM outbox WHERE status IN ('pending','sending','uncertain')").fetchone()[0]:
        raise SystemExit('Resolve in-flight Mac requests before transferring writer ownership')
    state={'kv':{},'mappings':[]}
    for key,value in c.execute('SELECT key,value FROM kv'):
        item=json.loads(value)
        if isinstance(item,dict) and (key=='active' or key.startswith(('resume:','series:'))):state['kv'][key]=item
    for value, in c.execute('SELECT value FROM mappings'):state['mappings'].append(json.loads(value))
    payload=json.dumps({'config':config,'state':state}).encode()
    adb=['adb','-s',args.device]
    remote="run-as "+PACKAGE+" sh -c 'umask 077; cat > files/bootstrap.json'"
    subprocess.run([*adb,'shell','-T',remote],input=payload,capture_output=True,check=True,timeout=20)
    result=subprocess.run([*adb,'shell','am','start-foreground-service','-n',PACKAGE+'/.SyncService','-a','dev.watchsync.IMPORT'],capture_output=True,text=True,check=True,timeout=20)
    if 'Error' in result.stdout or 'Exception' in result.stdout:raise SystemExit('Service launch failed; check private device diagnostics')
    receipt={'at':datetime.now(timezone.utc).isoformat(),'package':PACKAGE,'execute_requested':args.enable_writer,
             'credentials_sent_via_private_adb_stdin':True,'secrets_in_apk_or_command_arguments':False,
             'mapping_count':len(state['mappings']),'state_keys':list(state['kv'])}
    folder=ROOT/'captures';folder.mkdir(exist_ok=True)
    (folder/('native_provision_enabled.json' if args.enable_writer else 'native_provision_observer.json')).write_text(json.dumps(receipt,indent=2)+'\n')
    print('Private configuration delivered; service requested. Writer enabled:',args.enable_writer)
if __name__=='__main__':main()
