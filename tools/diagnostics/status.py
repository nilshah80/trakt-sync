#!/usr/bin/env python3
"""Read playback diagnostics over ADB; never read or refresh account credentials."""

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "dev.watchsync.shield"


def adb(device, *command):
    return subprocess.run(["adb", "-s", device, *command], capture_output=True,
                          text=True, check=True, timeout=20).stdout


def read_status(device):
    return json.loads(adb(device, "shell", "run-as", PACKAGE, "cat", "files/status.json"))


def observation(status):
    """Keep verification evidence, excluding raw account/catalog/provider payloads."""
    keys = ("updated_at_epoch", "pid", "running", "phase", "interactive", "writer_enabled",
            "writer_ready", "configured", "media_type", "media_id", "title", "show", "episode",
            "movie", "year", "position_seconds", "progress_percent", "coverage_percent",
            "ended", "completed", "awaiting_catalog", "completion_qualified", "process_cpu_ms", "process_uptime_ms")
    result = {key: status[key] for key in keys if key in status and
              isinstance(status[key], (str, bool, int, float, type(None)))}
    result["error_present"] = bool(status.get("error"))
    sections = {
        "source": ("app", "state", "source", "provider_id", "title", "duration", "position", "ad_break", "hold_reason",
                   "hotstar_asset_binding_verified", "hotstar_asset_hash"),
        "now_playing_verification": ("start_id", "reads", "matches", "misses", "repairs", "phase", "http_status", "complete"),
        "trakt_readback": ("at", "http_status", "phase", "read_only", "media_type", "media_id", "title", "show", "season", "episode"),
        "hotstar_identity": ("at", "phase", "stage", "error_type", "retry_at"),
        "hotstar_account": ("at", "phase", "proof_samples", "last_refresh", "retry_at", "refresh_seconds", "requests", "response_bytes"),
        "internet_http": ("requests_since_process_start", "response_body_bytes", "request_payload_bytes"),
        "pending_catalog": ("pending", "queued", "needs_review", "shadow", "next_retry_at"),
        "cast_observer": ("app", "connected", "retry_at", "error"),
    }
    for name, fields in sections.items():
        source = status.get(name) or {}
        result[name] = {key: source[key] for key in fields if key in source and
                        isinstance(source[key], (str, bool, int, float, type(None)))}
    return result


def action_receipts(status):
    result = []
    for raw in status.get("recent_actions", []):
        row = {key: raw[key] for key in ("id", "action", "media_type", "media_id", "episode_id", "progress", "status", "created")
               if key in raw and isinstance(raw[key], (str, int, float, bool, type(None)))}
        try:
            receipt = json.loads(raw.get("response") or "{}")
            row["receipt"] = {key: receipt[key] for key in ("history_id", "history_verified", "accepted_at", "http_status", "reconciled")
                              if key in receipt and isinstance(receipt[key], (int, float, bool))}
        except (ValueError, TypeError):
            row["receipt"] = {}
        result.append(row)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, help="Authorized ADB serial from adb devices -l (IP:port or USB serial)")
    parser.add_argument("--record", action="store_true")
    args = parser.parse_args()
    raw = read_status(args.device)
    proof = {"observed_at": datetime.now(timezone.utc).isoformat(), "native": observation(raw),
             "recent_actions": action_receipts(raw)}
    if args.record:
        target = ROOT / "captures" / ("native_status_" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + ".json")
        target.parent.mkdir(exist_ok=True)
        target.write_text(json.dumps(proof, indent=2) + "\n")
        print("Recorded:", target)
    print(json.dumps(proof, indent=2))


if __name__ == "__main__":
    main()
