"""Ensure build variants cannot mix the live app with instrumentation components."""

from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from tools.android.build import NS, manifest


class BuildLayoutTests(unittest.TestCase):
    def test_live_debug_app_has_no_instrumentation(self):
        with tempfile.TemporaryDirectory() as folder:
            root = ET.parse(manifest(Path(folder), False, None, True)).getroot()
        self.assertEqual(root.get("package"), "dev.watchsync.shield")
        self.assertEqual(root.find("application").get(NS + "debuggable"), "true")
        self.assertIsNone(root.find("instrumentation"))
        self.assertTrue(root.find("application").findall("service"))

    def test_instrumentation_uses_own_uid_and_no_runtime_components(self):
        for reader in (None, "apple", "netflix"):
            with tempfile.TemporaryDirectory() as folder:
                root = ET.parse(manifest(Path(folder), True, reader, True)).getroot()
            package = "dev.watchsync.shield.tests" + ("." + reader if reader else "")
            self.assertEqual(root.get("package"), package)
            self.assertEqual(root.find("instrumentation").get(NS + "targetPackage"), package)
            services = root.find("application").findall("service")
            self.assertEqual(len(list(root.find("application"))), 1)
            self.assertEqual(services[0].get(NS + "name"), "dev.watchsync.shield.LifecycleTestService")
            self.assertEqual(services[0].get(NS + "exported"), "false")


if __name__ == "__main__":
    unittest.main()
