"""Initial receiver trust must use the selected ADB transport and release its tunnel."""

import subprocess
import unittest
from unittest.mock import MagicMock, patch

from tools.setup.cast_pin import receiver_certificate


class CastPinTests(unittest.TestCase):
    def test_selected_device_and_tunnel_cleanup_on_success(self):
        context = MagicMock()
        context.wrap_socket.return_value.__enter__.return_value.getpeercert.return_value = b"synthetic certificate"
        with patch("tools.setup.cast_pin.subprocess.run", return_value=subprocess.CompletedProcess([], 0, "43210\n")) as run, \
             patch("tools.setup.cast_pin.ssl.SSLContext", return_value=context), \
             patch("tools.setup.cast_pin.socket.create_connection") as connect:
            self.assertEqual(receiver_certificate("test-tv:12345"), b"synthetic certificate")
            self.assertEqual(run.call_args_list[0].args[0], ["adb", "-s", "test-tv:12345", "forward", "tcp:0", "tcp:8009"])
            self.assertEqual(connect.call_args.args[0], ("127.0.0.1", 43210))
            self.assertEqual(run.call_args_list[-1].args[0], ["adb", "-s", "test-tv:12345", "forward", "--remove", "tcp:43210"])

    def test_connection_failure_still_removes_only_its_forward(self):
        with patch("tools.setup.cast_pin.subprocess.run", return_value=subprocess.CompletedProcess([], 0, "43210\n")) as run, \
             patch("tools.setup.cast_pin.socket.create_connection", side_effect=OSError):
            with self.assertRaises(OSError):
                receiver_certificate("test-tv:12345")
            self.assertEqual(run.call_args_list[-1].args[0][-3:], ["forward", "--remove", "tcp:43210"])


if __name__ == "__main__":
    unittest.main()
