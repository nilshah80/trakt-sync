"""Provisioning preserves native credentials unless reauthorization is explicit."""

from contextlib import redirect_stdout
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from tools.setup import provision


class ProvisionTests(unittest.TestCase):
    def test_reauthorization_is_explicit_and_credentials_stay_out_of_arguments(self):
        env = {"TRAKT_WRITER_OWNER": "shield", "TRAKT_CLIENT_ID": "fixture-client", "TRAKT_USERNAME": "fixture-owner",
               "TRAKT_ACCESS_TOKEN": "fixture-private-access", "TRAKT_REFRESH_TOKEN": "fixture-private-refresh",
               "TRAKT_TOKEN_CREATED_AT": "100", "TRAKT_TOKEN_EXPIRES_IN": "3600"}
        for replace in (False, True):
            with tempfile.TemporaryDirectory() as folder:
                root = Path(folder)
                pin = root / "pin.txt"
                pin.write_text("a" * 64)
                argv = ["provision", "--device", "test-tv:5555", "--enable-writer", "--cast-pin-file", str(pin)]
                if replace:
                    argv.append("--replace-credentials")
                with patch.object(provision, "ROOT", root), patch.object(provision, "load_env", return_value=env), \
                     patch("sys.argv", argv), patch.object(provision.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "ok", "")) as run, \
                     redirect_stdout(io.StringIO()) as output:
                    provision.main()
                payload = json.loads(run.call_args_list[0].kwargs["input"])
                self.assertEqual(payload["replace_credentials"], replace)
                self.assertEqual(payload["config"]["refresh_token"], env["TRAKT_REFRESH_TOKEN"])
                self.assertNotIn("fixture-private", output.getvalue())
                for call in run.call_args_list:
                    self.assertEqual(call.args[0][:3], ["adb", "-s", "test-tv:5555"])
                    self.assertNotIn("fixture-private", str(call.args))


if __name__ == "__main__":
    unittest.main()
