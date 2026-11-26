#!/usr/bin/env python3
"""Observe Shield playback and verified receipts; Shield remains the only writer."""

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import signal
import time

from tools.diagnostics.status import PACKAGE, ROOT, action_receipts, adb, observation, read_status


def request_trakt_readback(device, status):
    """A diagnostic must never restart a stopped/force-stopped worker."""
    now = time.time()
    age = now - status.get("updated_at_epoch", 0)
    if not (status.get("running") is True and status.get("phase") == "playing"
            and status.get("writer_ready") and (status.get("source") or {}).get("state") == "PLAYING"
            and -5 <= age <= 30):
        return False
    # pidof does not start an app. Match the process that published this status,
    # so a stale playing checkpoint cannot undo force-stop or process death.
    try:
        pids = adb(device, "shell", "pidof", PACKAGE).split()
    except Exception:
        return False
    if str(status.get("pid")) not in pids:
        return False
    adb(device, "shell", "am", "start-foreground-service", "-n", PACKAGE + "/.SyncService",
        "-a", "dev.watchsync.CHECK_TRAKT_NOW_PLAYING")
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, help="Authorized ADB serial from adb devices -l (IP:port or USB serial)")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    folder = args.output or ROOT / "captures" / ("monitor_" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ"))
    folder.mkdir(parents=True, exist_ok=True)
    running = True

    def stop(*_):
        nonlocal running
        running = False

    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)
    summary = {"observer_pid": os.getpid(), "started_at": time.time(), "running": True,
               "read_only": True, "mac_trakt_oauth_used": False, "native_writes_only": True, "new_actions": []}
    baseline, last_check, last_record, previous = None, 0, 0, None
    print("Read-only observations:", folder, flush=True)
    try:
        with (folder / "observations.jsonl").open("a") as stream:
            while running:
                try:
                    status = read_status(args.device)
                    sample = {"observed_at": time.time(), **observation(status)}
                    rows = action_receipts(status)
                    if baseline is None:
                        baseline = max((row.get("id", 0) for row in rows), default=0)
                    actions = {row["id"]: row for row in summary["new_actions"]}
                    for row in rows:
                        if row.get("id", 0) > baseline:
                            actions[row["id"]] = row
                    summary["new_actions"] = list(actions.values())
                    summary["last_status"] = sample
                    summary.pop("observation_error", None)
                    fingerprint = (sample.get("pid"), sample.get("phase"), sample.get("media_type"), sample.get("media_id"),
                                   sample.get("completed"), json.dumps(summary["new_actions"], sort_keys=True))
                    if fingerprint != previous or time.time() - last_record >= 60:
                        stream.write(json.dumps({**sample, "new_actions": summary["new_actions"]}) + "\n")
                        stream.flush()
                        last_record, previous = time.time(), fingerprint
                        print(json.dumps({key: sample.get(key) for key in ("phase", "media_type", "media_id", "show", "title", "progress_percent", "completed")}), flush=True)
                    if time.time() - last_check >= 180:
                        request_trakt_readback(args.device, status)
                        last_check = time.time()
                except Exception as error:
                    summary["observation_error"] = type(error).__name__
                (folder / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
                for _ in range(15):
                    if not running:
                        break
                    time.sleep(1)
    finally:
        summary.update(running=False, stopped_at=time.time())
        (folder / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")


if __name__ == "__main__":
    main()
