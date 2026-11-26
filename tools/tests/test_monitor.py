"""Read-only diagnostics must not start a stopped or force-stopped native worker."""

import subprocess
import time
import unittest
from unittest.mock import patch

from tools.diagnostics.monitor import request_trakt_readback


class MonitorTests(unittest.TestCase):
    def status(self):
        return {"running": True, "phase": "playing", "writer_ready": True, "pid": 123,
                "updated_at_epoch": time.time(), "source": {"state": "PLAYING"}}

    def test_stopped_paused_stale_or_unready_never_requests_service(self):
        for change in ({"running": False}, {"phase": "stopped"}, {"phase": "paused"},
                       {"writer_ready": False}, {"updated_at_epoch": 0}):
            with patch("tools.diagnostics.monitor.adb") as adb:
                self.assertFalse(request_trakt_readback("fixture", {**self.status(), **change}))
                adb.assert_not_called()

    def test_missing_or_replaced_process_never_starts_service(self):
        for answer in ("", "456"):
            with patch("tools.diagnostics.monitor.adb", return_value=answer) as adb:
                self.assertFalse(request_trakt_readback("fixture", self.status()))
                self.assertEqual(adb.call_count, 1)
                self.assertEqual(adb.call_args.args[1:3], ("shell", "pidof"))
        with patch("tools.diagnostics.monitor.adb", side_effect=subprocess.CalledProcessError(1, "pidof")) as adb:
            self.assertFalse(request_trakt_readback("fixture", self.status()))
            self.assertEqual(adb.call_count, 1)

    def test_live_publishing_process_requests_native_get_only(self):
        with patch("tools.diagnostics.monitor.adb", side_effect=["123\n", "Starting service"]) as adb:
            self.assertTrue(request_trakt_readback("fixture", self.status()))
            self.assertEqual(adb.call_count, 2)
            self.assertEqual(adb.call_args.args[-1], "dev.watchsync.CHECK_TRAKT_NOW_PLAYING")


if __name__ == "__main__":
    unittest.main()
