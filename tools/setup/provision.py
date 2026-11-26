#!/usr/bin/env python3
"""Initial ADB provisioning for a debug build; preserve Shield-owned rotated tokens."""

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sqlite3
import subprocess

from tools.setup.trakt import ROOT, load_env, required

PACKAGE = "dev.watchsync.shield"


def legacy_state(path):
    """Explicit one-time migration only; normal installs start with an empty store."""
    with sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True) as database:
        if database.execute("SELECT count(*) FROM outbox WHERE status IN ('pending','sending','uncertain')").fetchone()[0]:
            raise ValueError("Resolve in-flight legacy writes before transferring ownership")
        state = {"kv": {}, "mappings": []}
        for key, value in database.execute("SELECT key,value FROM kv"):
            item = json.loads(value)
            if isinstance(item, dict) and (key == "active" or key.startswith(("resume:", "series:"))):
                state["kv"][key] = item
        state["mappings"] = [json.loads(row[0]) for row in database.execute("SELECT value FROM mappings")]
        return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--enable-writer", action="store_true")
    parser.add_argument("--replace-credentials", action="store_true", help="Explicitly replace revoked/reauthorized Trakt credentials for the same account")
    parser.add_argument("--device", required=True, help="Authorized ADB serial from adb devices -l (IP:port or USB serial)")
    parser.add_argument("--cast-pin-file", type=Path, required=True, help="Verified receiver SHA-256 certificate fingerprint")
    parser.add_argument("--import-legacy-state", type=Path)
    args = parser.parse_args()
    env = load_env(ROOT / ".env")
    if args.enable_writer and env.get("TRAKT_WRITER_OWNER") != "shield":
        parser.error("Set TRAKT_WRITER_OWNER=shield after stopping every other writer")
    pin = args.cast_pin_file.read_text().strip()
    if not re.fullmatch("[0-9a-f]{64}", pin):
        parser.error("Cast fingerprint must be 64 lowercase hexadecimal characters")
    config = {"client_id": required(env, "TRAKT_CLIENT_ID"), "username": required(env, "TRAKT_USERNAME"),
              "access_token": required(env, "TRAKT_ACCESS_TOKEN"), "refresh_token": required(env, "TRAKT_REFRESH_TOKEN"),
              "created_at": float(required(env, "TRAKT_TOKEN_CREATED_AT")),
              "expires_in": float(required(env, "TRAKT_TOKEN_EXPIRES_IN")),
              "redirect_uri": env.get("TRAKT_REDIRECT_URI", "http://localhost:8765/callback"),
              "cast_pin": pin, "execute": args.enable_writer}
    state = legacy_state(args.import_legacy_state) if args.import_legacy_state else {"kv": {}, "mappings": []}
    payload = json.dumps({"config": config, "state": state, "replace_credentials": args.replace_credentials}).encode()
    command = ["adb", "-s", args.device]
    remote = "run-as " + PACKAGE + " sh -c 'umask 077; mkdir -p files; cat > files/bootstrap.json'"
    subprocess.run([*command, "shell", "-T", remote], input=payload, capture_output=True, check=True, timeout=20)
    result = subprocess.run([*command, "shell", "am", "start-foreground-service", "-n", PACKAGE + "/.SyncService",
                             "-a", "dev.watchsync.IMPORT"], capture_output=True, text=True, check=True, timeout=20)
    if "Error" in result.stdout or "Exception" in result.stdout:
        raise SystemExit("Service launch failed; inspect private device diagnostics")
    receipt = {"at": datetime.now(timezone.utc).isoformat(), "package": PACKAGE,
               "execute_requested": args.enable_writer, "credentials_sent_via_private_adb_stdin": True,
               "secrets_in_apk_or_command_arguments": False, "mapping_count": len(state["mappings"])}
    folder = ROOT / "captures"
    folder.mkdir(exist_ok=True)
    (folder / "native_provision.json").write_text(json.dumps(receipt, indent=2) + "\n")
    print("Private configuration delivered. Writer enabled:", args.enable_writer)


if __name__ == "__main__":
    main()
