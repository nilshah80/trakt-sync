#!/usr/bin/env python3
"""Build the Java Android app or isolated instrumentation tests with the pinned SDK."""

import argparse
import json
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "android"
APP = ANDROID / "app"
MAIN = APP / "src/main"
TEST = APP / "src/androidTest"
SDK = ROOT / ".android-sdk"
TOOLS = SDK / "build-tools/35.0.0"
PLATFORM = SDK / "platforms/android-30/android.jar"
NS = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "dev.watchsync.shield"
SETUP_PACKAGE = PACKAGE + ".tests.setup"


def run(*args):
    subprocess.run([str(arg) for arg in args], cwd=ROOT, check=True)


def manifest(build, tests, reader, debug, setup_ui=False):
    ET.register_namespace("android", NS[1:-1])
    tree = ET.parse(MAIN / "AndroidManifest.xml")
    root = tree.getroot()
    app = root.find("application")
    app.set(NS + "debuggable", "true" if tests or setup_ui or debug else "false")
    if setup_ui:
        # Relocate the complete app, including provider authorities, to a fresh UID.
        # Production components, storage and grants must never be reused by this check.
        for element in root.iter():
            for key, value in list(element.attrib.items()):
                element.set(key, value.replace(PACKAGE, SETUP_PACKAGE))
        app.set(NS + "label", "Watch Sync setup verification")
    elif tests:
        package = "dev.watchsync.shield.tests" + ("." + reader if reader else "")
        runner = (f"dev.watchsync.{reader}.AccountClientTests" if reader
                  else "dev.watchsync.shield.SelfTestRunner")
        root.set("package", package)
        for child in list(app):
            app.remove(child)
        app.set(NS + "label", "Watch Sync isolated tests")
        ET.SubElement(app, "service", {NS + "name": "dev.watchsync.shield.LifecycleTestService", NS + "exported": "false"})
        instrument = ET.SubElement(root, "instrumentation")
        instrument.set(NS + "name", runner)
        instrument.set(NS + "targetPackage", package)
    else:
        for instrument in root.findall("instrumentation"):
            root.remove(instrument)
    target = build / "AndroidManifest.xml"
    tree.write(target, encoding="utf-8", xml_declaration=True)
    return target


def signing(keystore=None, alias=None, password_file=None):
    """Explicit distribution signing never creates or replaces a supplied key."""
    if any((keystore, alias, password_file)):
        if not all((keystore, alias, password_file)):
            raise ValueError("Custom signing requires a keystore, alias and password file")
        if not keystore.is_file() or not password_file.is_file():
            raise ValueError("Custom signing key/password file must already exist")
        return keystore.resolve(), alias, "file:" + str(password_file.resolve())
    keystore = ANDROID / "private/debug.p12"
    if not keystore.exists():
        keystore.parent.mkdir(parents=True, exist_ok=True)
        run("keytool", "-genkeypair", "-keystore", keystore, "-storepass", "android", "-keypass", "android",
            "-alias", "androiddebugkey", "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=Shield Watch Sync")
        keystore.chmod(0o600)
    return keystore, "androiddebugkey", "pass:android"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--tests-only", action="store_true")
    mode.add_argument("--reader-tests", choices=("netflix", "apple", "hotstar"))
    mode.add_argument("--setup-ui", action="store_true", help="Fresh standalone setup UI in an isolated package; never distribute")
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument("--debug", action="store_true", help="Allow ADB provisioning/run-as during development")
    variant.add_argument("--release", action="store_true", help="Build a non-debuggable APK (explicit only)")
    parser.add_argument("--keystore", type=Path, help="Existing distribution signing key; default keeps the local debug key")
    parser.add_argument("--key-alias", help="Alias in the explicitly selected signing key")
    parser.add_argument("--keystore-password-file", type=Path, help="Private password file; its contents never enter process arguments")
    args = parser.parse_args()
    tests = args.tests_only or bool(args.reader_tests)
    debug = not args.release
    if (tests or args.setup_ui) and (args.debug or args.release):
        parser.error("Test packages have their own isolated build mode")
    if (tests or args.setup_ui) and any((args.keystore, args.key_alias, args.keystore_password_file)):
        parser.error("Distribution signing is only for the application APK")
    if args.setup_ui:
        name = "setup-ui"
    elif tests:
        name = "tests-" + args.reader_tests if args.reader_tests else "tests"
    else:
        name = "debug" if debug else "release"
    build = APP / "build" / name
    if not PLATFORM.is_file() or not (TOOLS / "aapt2").is_file():
        parser.error("SDK missing; run tools/android/setup_sdk.py first")
    try:
        keystore, alias, password = signing(args.keystore, args.key_alias, args.keystore_password_file)
    except ValueError as error:
        parser.error(str(error))
    if build.exists():
        shutil.rmtree(build)
    for directory in (build / "classes", build / "generated", build / "dex", ANDROID / "private"):
        directory.mkdir(parents=True, exist_ok=True)
    run(TOOLS / "aapt2", "compile", "--dir", MAIN / "res", "-o", build / "resources.zip")
    resource_package = SETUP_PACKAGE if args.setup_ui else PACKAGE
    run(TOOLS / "aapt2", "link", "-o", build / "resources.apk", "--manifest",
        manifest(build, tests, args.reader_tests, debug, args.setup_ui), "-I", PLATFORM,
        "--java", build / "generated", "--custom-package", resource_package, build / "resources.zip")
    version = ET.parse(MAIN / "AndroidManifest.xml").getroot().get(NS + "versionName")
    generated = build / "generated" / resource_package.replace(".", "/") / "BuildConfig.java"
    generated.parent.mkdir(parents=True, exist_ok=True)
    generated.write_text("package " + resource_package + ";\npublic final class BuildConfig {\n"
                         + "    public static final String VERSION_NAME = " + json.dumps(version) + ";\n}\n")
    sources = sorted((MAIN / "java").rglob("*.java"))
    if args.setup_ui:
        relocated = []
        for source in sources:
            target = build / "sources" / source.relative_to(MAIN / "java")
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(source.read_text().replace(PACKAGE, SETUP_PACKAGE))
            relocated.append(target)
        sources = relocated
    if tests:
        sources += sorted((TEST / "java").rglob("*.java"))
    sources += sorted((build / "generated").rglob("*.java"))
    run("javac", "--release", "8", "-classpath", PLATFORM, "-d", build / "classes", *sources)
    run("java", "-cp", TOOLS / "lib/d8.jar", "com.android.tools.r8.D8", "--lib", PLATFORM,
        "--min-api", "26", "--output", build / "dex", *sorted((build / "classes").rglob("*.class")))
    unsigned = build / "unsigned.apk"
    unsigned.write_bytes((build / "resources.apk").read_bytes())
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as archive:
        archive.write(build / "dex/classes.dex", "classes.dex")
        if not tests:
            for notice in ("LICENSE", "THIRD_PARTY_NOTICES.md"):
                archive.write(ROOT / notice, "META-INF/" + notice)
        if tests:
            for item in sorted((TEST / "assets").rglob("*")):
                if item.is_file():
                    archive.write(item, "assets/" + str(item.relative_to(TEST / "assets")))
    aligned = build / "aligned.apk"
    run(TOOLS / "zipalign", "-p", "-f", "4", unsigned, aligned)
    if args.setup_ui:
        apk_name = "watchsync-setup-verification.apk"
    elif tests:
        apk_name = "watchsync-isolated-tests.apk"
    else:
        apk_name = "watchsync-shield-debug.apk" if debug else "watchsync-shield.apk"
    apk = build / apk_name
    run(TOOLS / "apksigner", "sign", "--ks", keystore, "--ks-pass", password,
        "--ks-key-alias", alias, "--out", apk, aligned)
    run(TOOLS / "apksigner", "verify", "--verbose", apk)
    print("APK:", apk)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as failure:
        raise SystemExit(failure.returncode) from None
