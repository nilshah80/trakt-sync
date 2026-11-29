#!/usr/bin/env python3
"""Check publication paths, obvious private data and local Markdown links; no network."""

from pathlib import Path
import re
import subprocess
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[2]
PRIVATE_PARTS = {".state", "captures", ".venv", ".android-sdk", "private", "build",
                 "build-tests", "tmp", "temp", "__pycache__"}
GENERATED_SUFFIXES = {".apk", ".aab", ".dex", ".class", ".jar", ".pyc", ".p12",
                      ".jks", ".keystore", ".key", ".pem", ".db", ".sqlite",
                      ".sqlite3", ".log", ".tmp", ".bundle", ".zip", ".gz"}
PRIVATE_IP = re.compile(r"\b(?:192\.168\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|"
                        r"172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b")
PERSONAL_PATH = re.compile(r"/(?:Users|home)/[^/\s]+/")
PRIVATE_KEY = re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----")
VIEWING_RECEIPT = re.compile(
    r"\b(?:history(?:[_ ]id)?|receipt)\s*[:#=]?\s*\*{0,2}\d{6,}\b|"
    r"\bnative\s+(?:start|pause|stop)\s*\*{0,2}\d+\b", re.I)
LINK = re.compile(r"!?\[[^\]]*\]\(([^)\n]+)\)")


def content_issues(name, data):
    path = Path(name)
    issues = []
    if (PRIVATE_PARTS.intersection(path.parts) or path.suffix.lower() in GENERATED_SUFFIXES
            or path.name.startswith(".env") and path.name != ".env.example"):
        issues.append("private/generated path")
    if path.suffix.lower() == ".png":
        return issues
    if b"\0" in data:
        return issues + ["unexpected binary content"]
    text = data.decode("utf-8", errors="replace")
    if PRIVATE_KEY.search(text):
        issues.append("private key")
    if path.suffix == ".md" and VIEWING_RECEIPT.search(text):
        issues.append("personal viewing receipt")
    # Synthetic test networks are allowed in fixtures, not setup/runtime defaults.
    test_input = "/androidTest/" in name or name.startswith("tools/tests/")
    if not test_input and (PRIVATE_IP.search(text) or PERSONAL_PATH.search(text)):
        issues.append("personal network/path example")
    if path.name == ".env.example":
        for line in text.splitlines():
            if not line.strip() or line.lstrip().startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            if re.search(r"(?:CLIENT_ID|USERNAME|TOKEN|SECRET|PASSWORD)$", key) and value.strip():
                issues.append("populated account example")
    return issues


def link_issues(name, text, root):
    issues = []
    for raw in LINK.findall(text):
        target = raw.strip().strip("<>").split("#", 1)[0]
        if not target or re.match(r"[a-zA-Z][a-zA-Z0-9+.-]*:", target):
            continue
        destination = (root / name).parent / unquote(target)
        resolved = destination.resolve()
        if not resolved.is_relative_to(root.resolve()) or not resolved.exists():
            issues.append("missing/outside local link: " + target)
    return issues


def main():
    output = subprocess.check_output(
        ["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z"], cwd=ROOT)
    names = sorted(set(output.decode().rstrip("\0").split("\0")))
    failures = []
    for name in names:
        path = ROOT / name
        if not path.is_file():  # A pending deletion is not publication content.
            continue
        data = path.read_bytes()
        issues = content_issues(name, data)
        if path.suffix == ".md":
            issues += link_issues(name, data.decode("utf-8"), ROOT)
        failures.extend(name + ": " + issue for issue in issues)
    if failures:
        raise SystemExit("\n".join(failures))
    print("Repository paths, account examples and local documentation links passed.")


if __name__ == "__main__":
    main()
