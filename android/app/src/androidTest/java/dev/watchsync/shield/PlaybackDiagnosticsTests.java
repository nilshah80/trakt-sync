package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONObject;

final class PlaybackDiagnosticsTests {
    static void run(SelfTestRunner r) {
        r.test(
                "Completion diagnostic is typed, bounded and excludes private payloads",
                () -> {
                    r.fresh();
                    double now = Store.now();
                    r.engine.observe(r.point(now - 10, 90, "PLAYING", "a"), r.mapping("a"));
                    r.engine.observe(r.point(now - 5, 95, "PLAYING", "a"), r.mapping("a"));
                    r.engine.active.put("private_payload", "synthetic-private-marker");
                    r.db.put("active", r.engine.active);
                    r.db.put(
                            "private-account",
                            new JSONObject().put("value", "synthetic-private-marker"));
                    ContentValues other = new ContentValues();
                    other.put("viewing", "unrelated-viewing");
                    other.put("action", "start");
                    other.put("media_type", "movie");
                    other.put("media_id", 1);
                    other.put("created", now);
                    other.put("response", "synthetic-private-marker");
                    r.db.db.insertOrThrow("outbox", null, other);
                    for (int i = 0; i < 160; i++)
                        r.db.event(
                                "source_hold",
                                new JSONObject()
                                        .put("reason", "fixture")
                                        .put("raw_payload", "synthetic-private-marker"));
                    String before = r.db.rows("SELECT count(*) AS n FROM outbox").toString();
                    JSONObject out = PlaybackDiagnostics.completion(r.db, "episode", 1);
                    SelfTestRunner.check(
                            out.optBoolean("read_only")
                                    && out.getJSONArray("actions").length() == 1
                                    && out.getJSONObject("viewing").optDouble("position") == 95
                                    && out.getJSONArray("events").length() == 128
                                    && out.optBoolean("may_be_truncated")
                                    && !out.toString().contains("synthetic-private-marker")
                                    && !out.toString().contains("unrelated-viewing")
                                    && before.equals(
                                            r.db.rows("SELECT count(*) AS n FROM outbox")
                                                    .toString()),
                            "Diagnostic leaked data, crossed type/target or changed playback"
                                + " actions");
                    SelfTestRunner.check(
                            PlaybackDiagnostics.completion(r.db, "episode", 999)
                                            .getJSONArray("actions")
                                            .length()
                                    == 0,
                            "Absent target disclosed another viewing");
                });
    }
}
