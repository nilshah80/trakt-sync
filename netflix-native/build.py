#!/usr/bin/env python3
"""Build the independent, read-only Netflix account connector using local Android tools."""
from pathlib import Path
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
BUILD = HERE / 'build'
SDK = ROOT / '.android-sdk'
TOOLS = SDK / 'build-tools/35.0.0'
ANDROID = SDK / 'platforms/android-30/android.jar'
def run(*args):
    subprocess.run([str(x) for x in args], check=True)
def main():
    for name in ['classes', 'dex', 'generated']:
        (BUILD / name).mkdir(parents=True, exist_ok=True)
    run(TOOLS/'aapt2', 'compile', '--dir', ROOT/'native/res', '-o', BUILD/'resources.zip')
    run(TOOLS/'aapt2', 'link', '-o', BUILD/'resources.apk', '--manifest', HERE/'AndroidManifest.xml', '-I', ANDROID, '--java', BUILD/'generated', BUILD/'resources.zip')
    run('javac', '--release', '8', '-classpath', ANDROID, '-d', BUILD/'classes', *HERE.joinpath('src').rglob('*.java'), *BUILD.joinpath('generated').rglob('*.java'))
    run('java', '-cp', TOOLS/'lib/d8.jar', 'com.android.tools.r8.D8', '--lib', ANDROID, '--min-api', '26', '--output', BUILD/'dex', *BUILD.joinpath('classes').rglob('*.class'))
    unsigned = BUILD/'unsigned.apk'
    unsigned.write_bytes((BUILD/'resources.apk').read_bytes())
    with zipfile.ZipFile(unsigned, 'a', zipfile.ZIP_DEFLATED) as archive:
        archive.write(BUILD/'dex/classes.dex', 'classes.dex')
    run(TOOLS/'zipalign', '-p', '-f', '4', unsigned, BUILD/'aligned.apk')
    run(TOOLS/'apksigner', 'sign', '--ks', ROOT/'native/private/debug.p12', '--ks-pass', 'pass:android', '--ks-key-alias', 'androiddebugkey', '--out', BUILD/'netflix-account-probe.apk', BUILD/'aligned.apk')
    run(TOOLS/'apksigner', 'verify', BUILD/'netflix-account-probe.apk')
    print(BUILD/'netflix-account-probe.apk')
if __name__ == '__main__':
    main()
