#!/usr/bin/env python3
"""Build the shell diagnostic with an existing Google R8/D8 JAR and local JDK."""

import argparse
from pathlib import Path
import subprocess
import shutil

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--r8-jar", type=Path, default=ROOT / ".android-sdk/build-tools/35.0.0/lib/d8.jar")
    args = parser.parse_args()
    if not args.r8_jar.is_file():
        parser.error("R8/D8 JAR does not exist")
    folder = Path(__file__).resolve().parent
    build = ROOT / "build/diagnostics"
    if build.exists():
        shutil.rmtree(build)
    build.mkdir(parents=True)
    sources = [folder / "android/ReadMediaMetadata.java"]
    subprocess.run(["javac", "--release", "8", "-d", str(build),
                    *[str(source) for source in sources]], check=True)
    subprocess.run(["java", "-cp", str(args.r8_jar.resolve()), "com.android.tools.r8.D8",
                    "--min-api", "30", "--output", str(build),
                    *[str(file) for file in sorted(build.glob("*.class"))]], check=True)
    print(build / "classes.dex")


if __name__ == "__main__":
    main()
