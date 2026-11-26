#!/usr/bin/env python3
"""Read full published media metadata using a temporary ADB shell helper.

Build the helper with tools/diagnostics/build_metadata.py.
This diagnostic uses hidden platform APIs and is validated on Shield Android 11.
"""

import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import time
from urllib.parse import urlsplit, urlunsplit
import uuid



ROOT = Path(__file__).resolve().parents[2]


def now():
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds")


def redact_uri_queries(data):
    """Remove URL credentials and credential fields before writing diagnostics."""
    def scrub(value):
        if isinstance(value, dict):
            return {key: ("[redacted]" if any(term in key.lower() for term in
                    ("token", "cookie", "authorization", "password", "secret")) else scrub(item))
                    for key, item in value.items()}
        if isinstance(value, list):
            return [scrub(item) for item in value]
        if isinstance(value, str) and value.lower().startswith(("https://", "http://")):
            try:
                parsed = urlsplit(value)
                host = parsed.hostname or ""
                if ":" in host:
                    host = "[" + host + "]"
                netloc = host + (":" + str(parsed.port) if parsed.port is not None else "")
                return urlunsplit((parsed.scheme, netloc, parsed.path, "", ""))
            except ValueError:
                return "[invalid URL omitted]"
        return value
    return scrub(data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, help="Authorized ADB serial from adb devices -l (IP:port or USB serial)")
    parser.add_argument("--package", default="in.startv.hotstar", help="Package name, or * for all active media sessions")
    parser.add_argument("--reference", default="")
    parser.add_argument("--samples", type=int, default=1)
    parser.add_argument("--interval", type=float, default=5)
    args = parser.parse_args()
    if args.samples < 1 or not math.isfinite(args.interval) or args.interval < 0:
        parser.error("samples must be positive and interval must be finite and nonnegative")
    dex = ROOT / "build/diagnostics/classes.dex"
    if not dex.is_file():
        parser.error("compile ReadMediaMetadata.java with javac and D8 first; see tools/diagnostics/build_metadata.py")
    adb = shutil.which("adb")
    if not adb:
        parser.error("adb is not on PATH")

    folder = ROOT / "captures" / ("full_metadata_" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S_%fZ"))
    folder.mkdir(parents=True, exist_ok=False)
    remote = "/data/local/tmp/trakt-sync-metadata-" + uuid.uuid4().hex + ".dex"
    adb_command = [adb, "-s", args.device]
    manifest = {"started_at": now(), "device": args.device, "package": args.package,
                "process_id": os.getpid(), "status": "running",
                "reference_from_user": args.reference,
                "source": "Full MediaMetadata through temporary ADB shell helper; read-only getters",
                "helper_sha256": hashlib.sha256(dex.read_bytes()).hexdigest(),
                "samples_requested": args.samples, "samples_saved": 0,
                "interval_seconds": args.interval, "errors": False, "interrupted": False}
    manifest_path = folder / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"Saving observations to {folder}", flush=True)
    try:
        subprocess.run([*adb_command, "push", str(dex), remote],
                       capture_output=True, text=True, timeout=20, check=True)
        with (folder / "observations.jsonl").open("w") as stream:
            for index in range(args.samples):
                record = {"sample": index + 1, "started_at": now()}
                try:
                    completed = subprocess.run(
                        [*adb_command, "shell", "CLASSPATH=" + remote, "app_process",
                         "/system/bin", "ReadMediaMetadata", *([] if args.package == "*" else [args.package])],
                        capture_output=True, text=True, timeout=20, check=True)
                    record.update(status="ok", data=redact_uri_queries(json.loads(completed.stdout)),
                                  stderr=completed.stderr)
                except (subprocess.SubprocessError, OSError, ValueError) as error:
                    record.update(status="error", error=str(error))
                    manifest["errors"] = True
                record["finished_at"] = now()
                stream.write(json.dumps(record) + "\n")
                stream.flush()
                manifest["samples_saved"] += 1
                if index % 12 == 0:
                    manifest["last_sample_at"] = record["finished_at"]
                    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
                for session in record.get("data", {}).get("sessions", []):
                    metadata = session.get("metadata") or {}
                    identity = session.get("resolved_identity") or {}
                    print(f"Sample {index + 1}: package={session['package']} "
                          f"state={session.get('state_code')} position_ms={session.get('position_ms')} "
                          f"duration_ms={metadata.get('android.media.metadata.DURATION')} "
                          f"show={identity.get('series_name')} identity={identity.get('status', 'unresolved')}", flush=True)
                if record["status"] == "error":
                    print(f"Sample {index + 1}: error (recorded as an observation gap)", flush=True)
                if index + 1 < args.samples:
                    time.sleep(args.interval)
    except KeyboardInterrupt:
        manifest["interrupted"] = True
    except (subprocess.SubprocessError, OSError) as error:
        manifest.update(errors=True, setup_error=str(error))
    finally:
        try:
            cleanup = subprocess.run([*adb_command, "shell", "rm", "-f", remote],
                                     capture_output=True, text=True, timeout=10)
            manifest["temporary_helper_removed"] = cleanup.returncode == 0
        except (subprocess.SubprocessError, OSError):
            manifest["temporary_helper_removed"] = False
        manifest["finished_at"] = now()
        manifest["status"] = "interrupted" if manifest["interrupted"] else ("error" if manifest["errors"] else "complete")
        manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    return 130 if manifest["interrupted"] else (1 if manifest["errors"] else 0)


if __name__ == "__main__":
    raise SystemExit(main())
