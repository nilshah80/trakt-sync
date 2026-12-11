package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** Exact owned-history repair, fake APIs only; never changes Now Playing. */
final class HistoryCatalogRepairTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject entry(long history, long episode, String at) throws Exception {
        return new JSONObject()
                .put("id", history)
                .put("watched_at", at)
                .put(
                        "episode",
                        new JSONObject().put("ids", new JSONObject().put("trakt", episode)));
    }

    static final class Fake implements Writer.Gateway {
        JSONArray wrong = new JSONArray(), correct = new JSONArray();
        String at;
        int addCalls, removeCalls;
        boolean loseAdd, loseRemove, failAdd, failReads;
        ArrayList<String> paths = new ArrayList<>();

        Fake(String at) throws Exception {
            this.at = at;
            wrong.put(entry(899, 104, "2020-01-01T00:00:00.000Z")).put(entry(900, 104, at));
        }

        public Http.Reply trakt(String path, JSONObject payload, boolean auth) throws Exception {
            check(auth, "History call lost authentication");
            paths.add(path);
            if (failReads && payload == null) throw new java.io.IOException();
            if (path.equals("/users/me/history/episodes/104?limit=100"))
                return new Http.Reply(200, wrong.toString(), 60);
            if (path.equals("/users/me/history/episodes/103?limit=100"))
                return new Http.Reply(200, correct.toString(), 60);
            if (path.equals("/sync/history")) {
                addCalls++;
                check(
                        payload.length() == 1
                                && payload.getJSONArray("episodes").length() == 1
                                && payload.getJSONArray("episodes")
                                                .getJSONObject(0)
                                                .getJSONObject("ids")
                                                .getLong("trakt")
                                        == 103,
                        "Repair wrote another target");
                if (failAdd) throw new java.io.IOException();
                correct.put(
                        entry(
                                901,
                                103,
                                payload.getJSONArray("episodes")
                                        .getJSONObject(0)
                                        .getString("watched_at")));
                if (loseAdd) throw new java.io.IOException();
                return new Http.Reply(201, "{}", 60);
            }
            if (path.equals("/sync/history/remove")) {
                removeCalls++;
                check(
                        payload.length() == 1
                                && payload.getJSONArray("ids").length() == 1
                                && payload.getJSONArray("ids").getLong(0) == 900,
                        "Repair used a broad removal");
                JSONArray keep = new JSONArray();
                for (int i = 0; i < wrong.length(); i++)
                    if (wrong.getJSONObject(i).getLong("id") != 900) keep.put(wrong.get(i));
                wrong = keep;
                if (loseRemove) throw new java.io.IOException();
                return new Http.Reply(200, "{}", 60);
            }
            throw new AssertionError("Unexpected history/Now Playing endpoint");
        }
    }

    static final class Rig {
        final SelfTestRunner r;
        final Fake api;
        final HistoryCatalogRepair repair;
        final long stopId;
        final JSONObject corrected;
        final String originalViewing;

        Rig(SelfTestRunner r) throws Exception {
            this.r = r;
            r.fresh();
            JSONObject old =
                    HotstarOrderTests.mapping(104, "exact_numbering_unique_show")
                            .put("show_trakt_id", 1)
                            .put("public_catalog_metadata", HotstarOrderTests.provider());
            double now = Store.now();
            r.engine.observe(HotstarOrderTests.point(now - 10, 2300), old);
            r.engine.observe(HotstarOrderTests.point(now - 5, 2305), old);
            r.engine.finish("item_changed");
            originalViewing = r.engine.active.getString("viewing");
            JSONObject stop =
                    r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
            stopId = stop.getLong("id");
            r.db.update(
                    stopId,
                    "sent",
                    0,
                    0,
                    new JSONObject()
                            .put("history_id", 900)
                            .put("history_verified", true)
                            .toString(),
                    "[]");
            String at =
                    java.time.Instant.ofEpochSecond((long) (stop.getDouble("created") / 60) * 60)
                            .toString();
            api = new Fake(at);
            corrected =
                    new JSONObject(old.toString())
                            .put("trakt_episode_id", 103)
                            .put("trakt_season", 1)
                            .put("trakt_episode", 3)
                            .put("episode_match_method", "exact_numbering_verified_season_order")
                            .put("episode_order_policy", 2);
            repair =
                    new HistoryCatalogRepair(
                            r.db,
                            p -> {
                                check(
                                        p.getString("provider_id").equals("87654321"),
                                        "Repair resolved another provider");
                                return corrected;
                            },
                            api);
            r.engine.active =
                    new JSONObject().put("viewing", "current-live-viewing").put("ended", false);
            r.db.put("active", r.engine.active);
            repair.request(stopId);
        }

        void run() throws Exception {
            for (int i = 0; i < 7; i++) repair.tick(r.engine);
        }

        JSONObject job() throws Exception {
            return r.db.get(HistoryCatalogRepair.KEY);
        }

        void retry() throws Exception {
            JSONObject j = job();
            j.put("next_try", 0);
            r.db.put(HistoryCatalogRepair.KEY, j);
        }
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Owned delayed history repair uses its original watch time, not submission time",
                () -> {
                    Rig x = new Rig(r);
                    double watchedAt = Store.now() - 3600;
                    x.api.at =
                            java.time.Instant.ofEpochSecond((long) (watchedAt / 60) * 60)
                                    .toString();
                    x.api.wrong.getJSONObject(1).put("watched_at", x.api.at);
                    r.db.db.execSQL(
                            "UPDATE outbox SET history_only=1,watched_at=? WHERE id=?",
                            new Object[] {watchedAt, x.stopId});
                    x.run();
                    check(
                            "done".equals(x.job().optString("phase"))
                                    && x.api.addCalls == 1
                                    && x.api.removeCalls == 1,
                            "Submitted timestamp invalidated an owned deferred-history receipt");
                });
        r.test(
                "History repair resumes the durable stage after a one-shot final checkpoint"
                    + " failure",
                () -> {
                    Rig x = new Rig(r);
                    for (int i = 0; i < 4; i++) x.repair.tick(r.engine);
                    check(
                            x.job().getString("phase").equals("verify_removed"),
                            "Fixture did not reach the local checkpoint stage");
                    JSONObject sourceView = r.db.get("resume:87654321");
                    r.db.put("active", sourceView);
                    r.db.db.close();
                    r.db =
                            new Store(r.getTargetContext(), r.dbName) {
                                boolean fail = true;

                                void put(String key, JSONObject value) {
                                    if (fail
                                            && key.equals(HistoryCatalogRepair.KEY)
                                            && value != null
                                            && value.optString("phase").equals("done")) {
                                        fail = false;
                                        throw new android.database.sqlite.SQLiteException(
                                                "Fixture one-shot checkpoint failure");
                                    }
                                    super.put(key, value);
                                }
                            };
                    r.engine = new Engine(r.db);
                    HistoryCatalogRepair repair =
                            new HistoryCatalogRepair(r.db, p -> x.corrected, x.api);
                    repair.tick(r.engine);
                    check(
                            r.db.get(HistoryCatalogRepair.KEY)
                                    .getString("phase")
                                    .equals("verify_removed"),
                            "Failed final checkpoint was persisted as done");
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                    == 104,
                            "Uncommitted corrected mapping leaked into the live engine");
                    x.retry();
                    repair.tick(r.engine);
                    check(
                            x.job().getString("phase").equals("done")
                                    && x.api.addCalls == 1
                                    && x.api.removeCalls == 1,
                            "Local checkpoint recovery repeated remote history writes");
                });

        r.test(
                "Owned history correction adds verified right play before deleting only wrong ID",
                () -> {
                    Rig x = new Rig(r);
                    x.run();
                    check(
                            x.job().getString("phase").equals("done")
                                    && x.api.addCalls == 1
                                    && x.api.removeCalls == 1
                                    && x.api.wrong.length() == 1
                                    && x.api.wrong.getJSONObject(0).getLong("id") == 899
                                    && x.api.correct.getJSONObject(0).getLong("id") == 901
                                    && r.engine
                                            .active
                                            .getString("viewing")
                                            .equals("current-live-viewing"),
                            "Repair lost unrelated history or live viewing");
                    check(
                            r.db.get("resume:87654321")
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 103
                                    && r.db.rows(
                                                    "SELECT status FROM outbox WHERE id=?",
                                                    "" + x.stopId)
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("history_corrected"),
                            "Local history audit/resume not corrected");
                });
        r.test(
                "Repeated repair request cannot create another play",
                () -> {
                    Rig x = new Rig(r);
                    x.run();
                    x.repair.request(x.stopId);
                    x.run();
                    check(
                            x.api.addCalls == 1 && x.api.removeCalls == 1,
                            "Completed repair repeated a write");
                });
        r.test(
                "Existing corrected play at the same watch minute is reused",
                () -> {
                    Rig x = new Rig(r);
                    x.api.correct.put(entry(888, 103, x.api.at));
                    x.run();
                    check(
                            x.job().getString("phase").equals("done")
                                    && x.api.addCalls == 0
                                    && x.api.removeCalls == 1
                                    && x.job().getLong("correct_history_id") == 888,
                            "Existing watch duplicated");
                });
        r.test(
                "Lost add response is verified by reads without a second POST",
                () -> {
                    Rig x = new Rig(r);
                    x.api.loseAdd = true;
                    x.run();
                    check(
                            x.job().getString("phase").equals("verify_correct")
                                    && x.api.removeCalls == 0,
                            "Uncertain add removed old history");
                    x.retry();
                    x.run();
                    check(
                            x.job().getString("phase").equals("done")
                                    && x.api.addCalls == 1
                                    && x.api.removeCalls == 1,
                            "Uncertain add duplicated or never verified");
                });
        r.test(
                "Unapplied uncertain add never deletes old or blindly retries",
                () -> {
                    Rig x = new Rig(r);
                    x.api.failAdd = true;
                    x.run();
                    x.retry();
                    x.run();
                    check(
                            x.api.addCalls == 1
                                    && x.api.removeCalls == 0
                                    && x.api.wrong.length() == 2,
                            "Uncertain history write repeated or old receipt lost");
                });
        r.test(
                "Lost remove response is verified without repeating removal",
                () -> {
                    Rig x = new Rig(r);
                    x.api.loseRemove = true;
                    x.run();
                    x.retry();
                    x.run();
                    check(
                            x.job().getString("phase").equals("done")
                                    && x.api.addCalls == 1
                                    && x.api.removeCalls == 1,
                            "Removal outcome duplicated or unverified");
                });
        r.test(
                "Unowned or pre-existing watch receipts cannot be repaired",
                () -> {
                    for (int mode = 0; mode < 3; mode++) {
                        Rig x = new Rig(r);
                        if (mode == 0)
                            r.db.update(
                                    x.stopId,
                                    "sent",
                                    0,
                                    0,
                                    "{\"history_id\":900,\"history_verified\":false}",
                                    "[]");
                        if (mode == 1) r.db.update(x.stopId, "sent", 0, 0, null, "[\"900\"]");
                        if (mode == 2)
                            r.db.db.execSQL(
                                    "UPDATE outbox SET progress=80 WHERE id=?",
                                    new Object[] {x.stopId});
                        x.run();
                        check(
                                x.job().getString("phase").equals("needs_review")
                                        && x.api.addCalls == 0
                                        && x.api.removeCalls == 0,
                                "Unproven owned history changed");
                    }
                });
        r.test(
                "HotstarCatalog correction must change only the proven source target",
                () -> {
                    for (String field :
                            new String[] {
                                "provider_id", "cast_title", "show_trakt_id", "episode_match_method"
                            }) {
                        Rig x = new Rig(r);
                        x.corrected.put(
                                field,
                                field.equals("show_trakt_id")
                                        ? 2
                                        : field.equals("episode_match_method")
                                                ? "exact_numbering_unique_show"
                                                : "other");
                        x.run();
                        check(
                                x.job().getString("phase").equals("needs_review")
                                        && x.api.addCalls == 0
                                        && x.api.removeCalls == 0,
                                "Conflicting catalog repair changed history");
                    }
                });
        r.test(
                "Foreign watched time or duplicate corrected minute stays untouched",
                () -> {
                    Rig x = new Rig(r);
                    x.api.wrong.getJSONObject(1).put("watched_at", "2020-01-01T00:00:00Z");
                    x.run();
                    check(
                            x.job().getString("phase").equals("needs_review")
                                    && x.api.addCalls == 0,
                            "Foreign watch time accepted");
                    x = new Rig(r);
                    x.api.correct.put(entry(901, 103, x.api.at)).put(entry(902, 103, x.api.at));
                    x.run();
                    check(
                            x.job().getString("phase").equals("needs_review")
                                    && x.api.removeCalls == 0,
                            "Ambiguous corrected entries removed history");
                });
        r.test(
                "History read outage preserves both history and current playback",
                () -> {
                    Rig x = new Rig(r);
                    x.api.failReads = true;
                    x.run();
                    check(
                            x.api.addCalls == 0
                                    && x.api.removeCalls == 0
                                    && x.job().getString("phase").equals("prepare"),
                            "Read outage wrote history");
                    x.api.failReads = false;
                    x.retry();
                    x.run();
                    check(x.job().getString("phase").equals("done"), "Read outage did not recover");
                });
        r.test(
                "A later manual correct watch is held instead of creating a duplicate",
                () -> {
                    Rig x = new Rig(r);
                    String later =
                            java.time.Instant.ofEpochSecond((long) (Store.now() / 60) * 60 + 60)
                                    .toString();
                    x.api.correct.put(entry(888, 103, later));
                    x.run();
                    check(
                            x.job().getString("phase").equals("needs_review")
                                    && x.api.addCalls == 0
                                    && x.api.removeCalls == 0,
                            "Recent manual correction duplicated or removed history");
                });
        r.test(
                "History matching follows Trakt's minute precision",
                () -> {
                    check(
                            HistoryCatalogRepair.sameTime(
                                            "2026-11-24T13:55:01.500Z", "2026-11-24T13:55:59.000Z")
                                    && !HistoryCatalogRepair.sameTime(
                                            "2026-11-24T13:55:59Z", "2026-11-24T13:56:00Z")
                                    && !HistoryCatalogRepair.sameTime("bad", "bad"),
                            "Watch minute normalization incorrect");
                });
    }
}
