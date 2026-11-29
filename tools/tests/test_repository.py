import tempfile
from pathlib import Path
import unittest

from tools.quality.check_repository import content_issues, link_issues


class PublicationChecks(unittest.TestCase):
    def test_private_paths_and_account_examples(self):
        for name in (".env", "android/private/debug.p12", "captures/result.json",
                     "android/app/build/classes.dex", "backup.bundle"):
            with self.subTest(name=name):
                self.assertTrue(content_issues(name, b"fixture"))
        self.assertTrue(content_issues(".env.example", b"TRAKT_CLIENT_ID=fixture-id"))
        self.assertFalse(content_issues(".env.example", b"TRAKT_CLIENT_ID=\nTRAKT_WRITER_OWNER=setup\n"))
        self.assertFalse(content_issues("android/app/src/main/res/mipmap-xhdpi/banner.png", b"\x89PNG\0"))
        for receipt in (b"Verified history **12345678**", b"history_id=12345678",
                        b"Native stop **123**"):
            self.assertTrue(content_issues("STATUS.md", receipt))
        self.assertFalse(content_issues("docs/matching.md", b"Trakt episode ID 12345678"))

    def test_links_and_synthetic_networks(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "docs").mkdir()
            (root / "README.md").write_text("fixture")
            self.assertFalse(link_issues("docs/use.md", "[setup](../README.md#setup)", root))
            self.assertFalse(link_issues("docs/use.md", "[web](https://example.com) [local](#use)", root))
            for target in ("missing.md", "../../../outside.md"):
                self.assertTrue(link_issues("docs/use.md", "[bad](" + target + ")", root))
        network = b"192.168.1.10"
        self.assertTrue(content_issues("docs/setup.md", network))
        self.assertFalse(content_issues("android/app/src/androidTest/assets/fixture.json", network))


if __name__ == "__main__":
    unittest.main()
