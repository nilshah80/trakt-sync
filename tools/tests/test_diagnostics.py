"""Credential redaction and read-only observer regression tests; no device needed."""

import json
import unittest

from tools.diagnostics.read_metadata import redact_uri_queries
from tools.diagnostics.status import action_receipts, observation


class DiagnosticTests(unittest.TestCase):
    def test_signed_urls_and_credential_fields(self):
        raw = {"url": "https://name:password@example.com/episode?signature=PRIVATE#PRIVATE",
               "nested": [{"access_token": "PRIVATE", "cookie": "PRIVATE", "title": "Episode"}]}
        clean = redact_uri_queries(raw)
        self.assertEqual(clean["url"], "https://example.com/episode")
        self.assertEqual(clean["nested"][0]["title"], "Episode")
        self.assertNotIn("PRIVATE", json.dumps(clean))
        self.assertIn("PRIVATE", json.dumps(raw))  # Caller-owned data is unchanged.

    def test_ipv6_and_malformed_url(self):
        clean = redact_uri_queries(["http://name:pass@[::1]:8766/a?k=secret", "https://a:bad/x"])
        self.assertEqual(clean, ["http://[::1]:8766/a", "[invalid URL omitted]"])

    def test_observation_keeps_typed_identity_without_private_payload(self):
        raw = {"phase": "playing", "media_type": "movie", "media_id": 42, "vault": {"token": "PRIVATE"},
               "source": {"title": "Film", "uri": "PRIVATE", "netflix_metadata": {"cookie": "PRIVATE"},
                          "hotstar_asset_binding_verified": True, "hotstar_asset_hash": "a" * 64}}
        clean = observation(raw)
        self.assertEqual((clean["media_type"], clean["media_id"]), ("movie", 42))
        self.assertTrue(clean["source"]["hotstar_asset_binding_verified"])
        self.assertEqual(clean["source"]["hotstar_asset_hash"], "a" * 64)
        self.assertNotIn("PRIVATE", json.dumps(clean))

    def test_receipts_preserve_verified_history_only(self):
        raw = {"recent_actions": [{"id": 8, "media_type": "episode", "media_id": 42,
                 "response": json.dumps({"history_id": 99, "history_verified": True, "body": "PRIVATE"})},
                {"id": 9, "response": "invalid"}]}
        clean = action_receipts(raw)
        self.assertEqual(clean[0]["receipt"], {"history_id": 99, "history_verified": True})
        self.assertEqual(clean[1]["receipt"], {})
        self.assertNotIn("PRIVATE", json.dumps(clean))


if __name__ == "__main__":
    unittest.main()
