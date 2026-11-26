#!/usr/bin/env python3
"""Install the pinned official Android SDK packages into .android-sdk (macOS)."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
from pathlib import Path
import tempfile
from urllib.request import urlopen
import zipfile

ROOT = Path(__file__).resolve().parents[2]
PACKAGES = [
    ("build-tools_r35_macosx.zip", "93ab8ce91230e067b5add4bfa79919c52b27f072", "build-tools/35.0.0"),
    ("platform-30_r03.zip", "e7c6280901dcfa511af098d67dd88c4dfcbc6ea2", "platforms/android-30"),
]


def install(item):
    name, digest, dest = item
    with tempfile.TemporaryDirectory(prefix="watchsync-sdk-") as temporary:
        archive = Path(temporary) / name
        with urlopen("https://dl.google.com/android/repository/" + name, timeout=60) as stream, archive.open("wb") as out:
            while data := stream.read(1048576):
                out.write(data)
        if hashlib.sha1(archive.read_bytes()).hexdigest() != digest:
            raise RuntimeError("Official SDK archive checksum mismatch")
        folder = ROOT / ".android-sdk" / dest
        folder.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(archive) as source:
            for info in source.infolist():
                path = Path(info.filename)
                if path.is_absolute() or ".." in path.parts:
                    raise ValueError("Unsafe SDK archive path")
                parts = path.parts[1:]
                if not parts:
                    continue
                target = folder.joinpath(*parts)
                if info.is_dir():
                    target.mkdir(parents=True, exist_ok=True)
                else:
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(source.read(info))
                    mode = (info.external_attr >> 16) & 0o777
                    if mode:
                        target.chmod(mode)
    print("Installed official SDK package:", dest)


def main():
    argparse.ArgumentParser(description=__doc__).parse_args()
    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(install, PACKAGES))


if __name__ == "__main__":
    main()
