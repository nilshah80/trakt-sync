#!/usr/bin/env python3
"""Observe an existing native Cast session; never launch media or send controls."""

import argparse
import copy
from datetime import datetime, timezone
import importlib.metadata
import json
import math
import os
from pathlib import Path
import threading
import time
from uuid import UUID

import pychromecast

from tools.diagnostics.read_metadata import redact_uri_queries


ROOT = Path(__file__).resolve().parents[2]
MEDIA_FIELDS = (
    "current_time", "duration", "content_id", "content_type", "stream_type",
    "idle_reason", "media_session_id", "playback_rate", "player_state",
    "media_custom_data", "media_metadata", "last_updated", "supported_media_commands", "supports_seek",
)


def now():
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", required=True, help="TV address on your local network")
    parser.add_argument("--samples", type=int, default=12)
    parser.add_argument("--interval", type=float, default=5)
    parser.add_argument("--reference", default="")
    args = parser.parse_args()
    if args.samples < 1 or not math.isfinite(args.interval) or args.interval < 0:
        parser.error("samples must be positive; interval must be finite and nonnegative")
    folder = ROOT / "captures" / ("cast_" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S_%fZ"))
    folder.mkdir(parents=True, exist_ok=False)
    condition = threading.Condition()
    state = {"version": 0, "media": None, "received_at": None, "received_monotonic": None,
             "receiver": None, "receiver_received_at": None}
    manifest = {"started_at": now(), "host": args.host, "reference_from_user": args.reference,
                "process_id": os.getpid(), "status": "running",
                "source": "Local Cast receiver and media GET_STATUS; no launch/control commands",
                "pychromecast_version": importlib.metadata.version("pychromecast"),
                "samples_requested": args.samples, "samples_saved": 0, "gaps": 0,
                "interrupted": False}
    manifest_path = folder / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    cast = None
    events = (folder / "events.jsonl").open("w")

    class Listener:
        def new_media_status(self, status):
            fields = copy.deepcopy({key: getattr(status, key, None) for key in MEDIA_FIELDS})
            fields = json.loads(json.dumps(redact_uri_queries(fields), default=str))
            with condition:
                state.update(media=fields, received_at=now(), received_monotonic=time.monotonic(),
                             version=state["version"] + 1)
                events.write(json.dumps({"event": "media_status", "received_at": state["received_at"],
                                         "version": state["version"], "data": fields}) + "\n")
                events.flush()
                condition.notify_all()

        def new_cast_status(self, status):
            fields = copy.deepcopy(vars(status))
            fields = json.loads(json.dumps(redact_uri_queries(fields), default=str))
            with condition:
                state.update(receiver=fields, receiver_received_at=now())
                events.write(json.dumps({"event": "receiver_status", "received_at": state["receiver_received_at"],
                                         "data": fields}) + "\n")
                events.flush()

    print(f"Saving Cast observations to {folder}", flush=True)
    try:
        cast = pychromecast.get_chromecast_from_host(
            (args.host, 8009, UUID(int=0), "Android TV", "Watch Sync diagnostics"),
            tries=2, retry_wait=1, timeout=4)
        # BaseController.send_message otherwise launches Default Media Receiver
        # when no current app exposes the media namespace. Observation must never launch.
        cast.media_controller.supporting_app_id = None
        listener = Listener()
        cast.register_status_listener(listener)
        cast.media_controller.register_status_listener(listener)
        cast.wait(timeout=12)
        previous_signature = None
        with (folder / "observations.jsonl").open("w") as stream:
            for index in range(args.samples):
                started = time.monotonic()
                record = {"sample": index + 1, "requested_at": now()}
                with condition:
                    before_version = state["version"]
                try:
                    cast.media_controller.update_status()
                    with condition:
                        condition.wait_for(lambda: state["version"] > before_version, timeout=3)
                        fresh = state["version"] > before_version
                        age = (time.monotonic() - state["received_monotonic"]
                               if state["received_monotonic"] is not None else None)
                        record.update(status="ok" if fresh else "gap", fresh_response=fresh,
                                      received_at=state["received_at"], age_seconds=age,
                                      media=copy.deepcopy(state["media"]), receiver=copy.deepcopy(state["receiver"]),
                                      receiver_received_at=state["receiver_received_at"])
                except Exception as error:
                    record.update(status="gap", fresh_response=False, error=str(error))
                record["finished_at"] = now()
                stream.write(json.dumps(record, default=str) + "\n")
                stream.flush()
                manifest["samples_saved"] += 1
                manifest["gaps"] += record["status"] != "ok"
                if index % 12 == 0:
                    manifest["last_sample_at"] = record["finished_at"]
                    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
                media = record.get("media") or {}
                metadata = media.get("media_metadata") or {}
                custom = media.get("media_custom_data") or {}
                signature = (record["status"], (record.get("receiver") or {}).get("display_name"),
                             media.get("player_state"), metadata.get("title"),
                             custom.get("content_id") or custom.get("contentId") or media.get("content_id"),
                             media.get("media_session_id"))
                if signature != previous_signature or index % 12 == 0:
                    print(f"{now()} sample={index + 1} status={record['status']} "
                          f"app={signature[1]} state={signature[2]} title={signature[3]!r} "
                          f"content_id={signature[4]} position_s={media.get('current_time')} "
                          f"duration_s={media.get('duration')}", flush=True)
                previous_signature = signature
                if index + 1 < args.samples:
                    time.sleep(max(0, args.interval - (time.monotonic() - started)))
    except KeyboardInterrupt:
        manifest["interrupted"] = True
    except Exception as error:
        manifest["error"] = str(error)
        print(f"Cast observer error: {error}", flush=True)
    finally:
        if cast is not None:
            try:
                cast.disconnect(timeout=3)
            except Exception:
                pass
        with condition:
            events.close()
        manifest["finished_at"] = now()
        manifest["status"] = "interrupted" if manifest["interrupted"] else ("error" if manifest.get("error") else "complete")
        manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    return 130 if manifest["interrupted"] else (1 if manifest.get("error") else 0)


if __name__ == "__main__":
    raise SystemExit(main())
