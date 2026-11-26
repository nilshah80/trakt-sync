package dev.watchsync.shield;

import org.json.JSONObject;

final class PersistenceTests {
    static void reject(SelfTestRunner r, String table, String condition) {
        r.db.db.execSQL(
                "CREATE TEMP TRIGGER fixture_reject BEFORE INSERT ON "
                        + table
                        + " "
                        + condition
                        + " BEGIN SELECT RAISE(FAIL,'fixture persistence failure'); END");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Failed state persistence must be reported to the caller",
                () -> {
                    r.fresh();
                    reject(r, "kv", "");
                    boolean failed = false;
                    try {
                        r.db.put("fixture", new JSONObject().put("value", 1));
                    } catch (android.database.SQLException expected) {
                        failed = true;
                    } finally {
                        r.db.db.execSQL("DROP TRIGGER fixture_reject");
                    }
                    SelfTestRunner.check(
                            failed && r.db.get("fixture") == null,
                            "State persistence failed silently");
                });
        r.test(
                "Failed frame commit rolls back outbox and in-memory playback state",
                () -> {
                    r.fresh();
                    JSONObject mapping = r.mapping("a");
                    r.engine.observe(r.point(0, 10, "PLAYING", "a"), mapping);
                    r.engine.observe(r.point(5, 15, "PLAYING", "a"), mapping);
                    long actions = r.db.rows("SELECT id FROM outbox").length();
                    String before = r.engine.active.toString();
                    reject(r, "kv", "WHEN NEW.key='active'");
                    boolean failed = false;
                    try {
                        r.engine.observe(r.point(10, 20, "PAUSED", "a"), mapping);
                    } catch (android.database.SQLException expected) {
                        failed = true;
                    } finally {
                        r.db.db.execSQL("DROP TRIGGER fixture_reject");
                    }
                    SelfTestRunner.check(
                            failed && r.db.rows("SELECT id FROM outbox").length() == actions,
                            "Failed frame committed a partial control action");
                    SelfTestRunner.check(
                            r.engine.active.toString().equals(before)
                                    && r.db.get("active").toString().equals(before),
                            "Uncommitted frame remained active in memory");
                    r.engine.observe(r.point(15, 20, "PAUSED", "a"), mapping);
                    SelfTestRunner.check(
                            r.actions("pause") == 1,
                            "Recovery did not queue the real pause exactly once");
                });
        r.test(
                "Failed catalog cache persistence preserves the unresolved review",
                () -> {
                    r.fresh();
                    JSONObject point = r.point(0, 10, "PLAYING", "a");
                    r.db.review(point, "fixture unresolved");
                    reject(r, "mappings", "");
                    boolean failed = false;
                    try {
                        r.db.mapping(r.mapping("a"));
                    } catch (android.database.SQLException expected) {
                        failed = true;
                    } finally {
                        r.db.db.execSQL("DROP TRIGGER fixture_reject");
                    }
                    SelfTestRunner.check(
                            failed
                                    && r.db.mapping("a") == null
                                    && r.db.rows("SELECT provider_id FROM reviews").length() == 1,
                            "Unpersisted mapping cleared the outstanding review");
                });
        for (String operation : new String[] {"standby", "force", "manual"}) {
            r.test(
                    "Failed " + operation + " commit restores the persisted checkpoint",
                    () -> {
                        r.fresh();
                        JSONObject mapping = r.mapping("a");
                        r.engine.observe(r.point(0, 90, "PLAYING", "a"), mapping);
                        r.engine.observe(r.point(5, 95, "PLAYING", "a"), mapping);
                        String before = r.engine.active.toString();
                        long actions = r.db.rows("SELECT id FROM outbox").length();
                        reject(r, "kv", "WHEN NEW.key='active'");
                        boolean failed = false;
                        try {
                            if (operation.equals("standby")) r.engine.standby();
                            else if (operation.equals("force")) r.engine.forceControl();
                            else r.engine.manualWatched(1);
                        } catch (android.database.SQLException expected) {
                            failed = true;
                        } finally {
                            r.db.db.execSQL("DROP TRIGGER fixture_reject");
                        }
                        SelfTestRunner.check(
                                failed
                                        && r.engine.active.toString().equals(before)
                                        && r.db.get("active").toString().equals(before)
                                        && r.db.rows("SELECT id FROM outbox").length() == actions,
                                "Failed checkpoint changed memory or committed partial controls");
                    });
        }
        r.test(
                "Plex stop boundary rejects future or stale callback times",
                () -> {
                    JSONObject last =
                            new JSONObject()
                                    .put("plex_guid", "plex://episode/111111111111111111111111")
                                    .put("duration", 100)
                                    .put("position", 95)
                                    .put("state", "PLAYING");
                    JSONObject event =
                            new JSONObject()
                                    .put("guid", last.getString("plex_guid"))
                                    .put("event", "media.stop")
                                    .put("received", 100);
                    SelfTestRunner.check(
                            PlexWebhookJournal.boundary(event, last, 99) == null
                                    && PlexWebhookJournal.boundary(event, last, 221) == null
                                    && PlexWebhookJournal.boundary(event, last, 101) != null,
                            "Invalid callback time authorized a terminal boundary");
                });
    }
}
