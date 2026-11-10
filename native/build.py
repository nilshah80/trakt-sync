#!/usr/bin/env python3
"""Build a small Java-only Shield APK with the official Android CLI tools."""
from pathlib import Path
import os,subprocess,zipfile,argparse,xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[1]
NATIVE=ROOT/'native';BUILD=NATIVE/'build';SDK=ROOT/'.android-sdk';TOOLS=SDK/'build-tools/35.0.0';ANDROID=SDK/'platforms/android-30/android.jar'
def run(*args):subprocess.run([str(a) for a in args],check=True,cwd=ROOT)
def main():
    global BUILD
    parser=argparse.ArgumentParser();parser.add_argument("--tests-only",action="store_true");args=parser.parse_args()
    if args.tests_only:BUILD=NATIVE/"build-tests"
    for p in [BUILD/'classes',BUILD/'generated',BUILD/'dex',NATIVE/'private']:p.mkdir(parents=True,exist_ok=True)
    run(TOOLS/'aapt2','compile','--dir',NATIVE/'res','-o',BUILD/'resources.zip')
    manifest=NATIVE/'AndroidManifest.xml'
    if args.tests_only:
        ns='{http://schemas.android.com/apk/res/android}';ET.register_namespace('android',ns[1:-1]);root=ET.parse(manifest).getroot();root.set('package','dev.watchsync.shield.tests');app=root.find('application')
        for child in list(app):app.remove(child)
        app.set(ns+'label','Watch Sync isolated tests');instrument=root.find('instrumentation');instrument.set(ns+'name','dev.watchsync.shield.SelfTestRunner');instrument.set(ns+'targetPackage','dev.watchsync.shield.tests');manifest=BUILD/'AndroidManifest.xml';ET.ElementTree(root).write(manifest,encoding='utf-8',xml_declaration=True)
    run(TOOLS/'aapt2','link','-o',BUILD/'resources.apk','--manifest',manifest,'-I',ANDROID,'--java',BUILD/'generated','--custom-package','dev.watchsync.shield',BUILD/'resources.zip')
    sources=list((NATIVE/'src').rglob('*.java'))+list((BUILD/'generated').rglob('*.java'))
    run('javac','--release','8','-classpath',ANDROID,'-d',BUILD/'classes',*sources)
    run('java','-cp',TOOLS/'lib/d8.jar','com.android.tools.r8.D8','--lib',ANDROID,'--min-api','26','--output',BUILD/'dex',*list((BUILD/'classes').rglob('*.class')))
    unsigned=BUILD/'unsigned.apk';unsigned.write_bytes((BUILD/'resources.apk').read_bytes())
    with zipfile.ZipFile(unsigned,'a',zipfile.ZIP_DEFLATED) as z:
        z.write(BUILD/'dex/classes.dex','classes.dex')
        if (NATIVE/'assets').exists():
            for p in (NATIVE/'assets').rglob('*'):
                if p.is_file():z.write(p,'assets/'+str(p.relative_to(NATIVE/'assets')))
    aligned=BUILD/'aligned.apk';aligned.unlink(missing_ok=True);run(TOOLS/'zipalign','-p','-f','4',unsigned,aligned)
    keystore=NATIVE/'private/debug.p12'
    if not keystore.exists():
        run('keytool','-genkeypair','-keystore',keystore,'-storepass','android','-keypass','android','-alias','androiddebugkey','-keyalg','RSA','-keysize','2048','-validity','3650','-dname','CN=Shield Watch Sync PoC')
        keystore.chmod(0o600)
    apk=BUILD/('watchsync-isolated-tests.apk' if args.tests_only else 'watchsync-shield-debug.apk');run(TOOLS/'apksigner','sign','--ks',keystore,'--ks-pass','pass:android','--ks-key-alias','androiddebugkey','--out',apk,aligned)
    run(TOOLS/'apksigner','verify','--verbose',apk)
    print('APK:',apk)
if __name__=='__main__':main()
