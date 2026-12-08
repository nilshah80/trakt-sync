"""Ensure build variants cannot mix the live app with instrumentation components."""

from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

from tools.android import build
from tools.android.build import NS, manifest


class BuildLayoutTests(unittest.TestCase):
    def test_custom_signing_uses_existing_key_and_password_file_without_secret_arguments(self):
        with tempfile.TemporaryDirectory() as folder:
            key, password = Path(folder) / "distribution.p12", Path(folder) / "password"
            key.write_bytes(b"existing-key")
            password.write_text("synthetic-private-password")
            with patch.object(build, "run") as run:
                options = build.signing(key, "distribution", password)
            self.assertEqual(options, (key.resolve(), "distribution", "file:" + str(password.resolve())))
            self.assertNotIn("synthetic-private-password", str(options))
            self.assertEqual(key.read_bytes(), b"existing-key")
            run.assert_not_called()

    def test_incomplete_or_missing_custom_signing_never_creates_a_key(self):
        with tempfile.TemporaryDirectory() as folder:
            key, password = Path(folder) / "absent.p12", Path(folder) / "absent-password"
            for values in ((key, None, None), (None, "distribution", password), (key, "distribution", password)):
                with self.subTest(values=values), patch.object(build, "run") as run:
                    with self.assertRaises(ValueError):
                        build.signing(*values)
                    run.assert_not_called()
                    self.assertFalse(key.exists())

    def test_default_signing_preserves_the_existing_local_key(self):
        with tempfile.TemporaryDirectory() as folder:
            android = Path(folder)
            key = android / "private/debug.p12"
            key.parent.mkdir()
            key.write_bytes(b"existing-local-key")
            with patch.object(build, "ANDROID", android), patch.object(build, "run") as run:
                self.assertEqual(build.signing(), (key, "androiddebugkey", "pass:android"))
            self.assertEqual(key.read_bytes(), b"existing-local-key")
            run.assert_not_called()

    def test_live_debug_app_has_no_instrumentation(self):
        with tempfile.TemporaryDirectory() as folder:
            root = ET.parse(manifest(Path(folder), False, None, True)).getroot()
        self.assertEqual(root.get("package"), "dev.watchsync.shield")
        self.assertEqual(root.find("application").get(NS + "debuggable"), "true")
        self.assertIsNone(root.find("instrumentation"))
        self.assertTrue(root.find("application").findall("service"))

    def test_setup_ui_cannot_reuse_live_package_authorities_or_instrumentation(self):
        with tempfile.TemporaryDirectory() as folder:
            root = ET.parse(manifest(Path(folder), False, None, True, setup_ui=True)).getroot()
        package = "dev.watchsync.shield.tests.setup"
        self.assertEqual(root.get("package"), package)
        self.assertIsNone(root.find("instrumentation"))
        app = root.find("application")
        self.assertEqual(app.get(NS + "label"), "Watch Sync setup verification")
        self.assertEqual(app.get(NS + "debuggable"), "true")
        self.assertTrue(app.findall("activity"))
        providers = app.findall("provider")
        self.assertTrue(providers)
        self.assertTrue(all(p.get(NS + "authorities").startswith(package + ".accounts.") for p in providers))
        self.assertTrue(any(s.get(NS + "name") == ".PlaybackAccess" for s in app.findall("service")))

    def test_instrumentation_uses_own_uid_and_no_runtime_components(self):
        for reader in (None, "apple", "netflix", "hotstar"):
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
