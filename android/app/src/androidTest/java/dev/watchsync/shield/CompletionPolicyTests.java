package dev.watchsync.shield;

import org.json.JSONObject;

/** Shared policy boundaries; synthetic viewings and the isolated database only. */
final class CompletionPolicyTests {
    static void run(SelfTestRunner r) {
        r.test(
                "Natural paused runtime endpoint completes without a successor",
                () -> {
                    for (String app :
                            new String[] {
                                "JioHotstar", "Netflix", "Prime Video", "Plex", "Sony LIV"
                            }) {
                        for (String variant :
                                new String[] {
                                    "valid",
                                    "ordinary_pause",
                                    "seek",
                                    "session",
                                    "ad",
                                    "lower_bound"
                                }) {
                            r.fresh();
                            JSONObject map = r.mapping("a");
                            r.engine.observe(
                                    r.point(100, 90, "PLAYING", "a")
                                            .put("app", app)
                                            .put("source", "verified_fixture"),
                                    map);
                            r.engine.observe(
                                    r.point(105, 95, "PLAYING", "a")
                                            .put("app", app)
                                            .put("source", "verified_fixture"),
                                    map);
                            JSONObject end =
                                    r.point(110, 100, "PAUSED", "a")
                                            .put("app", app)
                                            .put("source", "verified_fixture");
                            if (variant.equals("ordinary_pause")) end.put("position", 99);
                            if (variant.equals("seek")) end.put("time", 106);
                            if (variant.equals("session")) end.put("session_id", "changed");
                            if (variant.equals("ad")) end.put("ad_break", true);
                            if (variant.equals("lower_bound"))
                                end.put("progress_is_lower_bound", true);
                            r.engine.observe(end, map);
                            SelfTestRunner.check(
                                    (r.actions("stop") == 1) == variant.equals("valid"),
                                    "Natural endpoint boundary: " + app + "/" + variant);
                            r.engine.observe(new JSONObject(end.toString()).put("time", 115), map);
                            SelfTestRunner.check(
                                    r.actions("stop") <= 1,
                                    "Lingering end card repeated watched history");
                        }
                    }
                });
        r.test(
                "All supported media use eighty-five percent plus an end boundary",
                () -> {
                    for (String app :
                            new String[] {
                                "JioHotstar",
                                "Netflix",
                                "Prime Video",
                                "Plex",
                                "Sony LIV",
                                "Apple TV"
                            }) {
                        for (String type : new String[] {"episode", "movie"}) {
                            if (app.equals("Sony LIV") && type.equals("movie")) continue;
                            for (double progress : new double[] {84.99, 85, 89.04}) {
                                r.fresh();
                                JSONObject map = r.mapping("a");
                                if (type.equals("movie")) {
                                    map.remove("trakt_episode_id");
                                    map.put("media_type", "movie")
                                            .put("trakt_movie_id", 1)
                                            .put("title", "Synthetic Movie")
                                            .put("year", 2020);
                                }
                                r.engine.observe(
                                        r.point(0, progress, "PLAYING", "a").put("app", app), map);
                                r.engine.observe(
                                        r.point(5, progress, "PLAYING", "a").put("app", app), map);
                                r.engine.observe(
                                        r.point(10, progress, "PAUSED", "a").put("app", app), map);
                                r.engine.observe(
                                        r.point(15, progress, "PAUSED", "a").put("app", app), map);
                                SelfTestRunner.check(
                                        r.actions("stop") == 0,
                                        "Pause qualified as completion: " + app);
                                r.engine.finish("item_changed");
                                SelfTestRunner.check(
                                        (r.actions("stop") == 1) == (progress >= 85),
                                        "Shared watched boundary differs: "
                                                + app
                                                + "/"
                                                + type
                                                + "/"
                                                + progress);
                            }
                        }
                    }
                });
        r.test(
                "Requested recent completion preserves next playback and queues once",
                () -> {
                    r.fresh();
                    r.send(0, 88, "PLAYING", "a");
                    r.send(5, 89.04, "PLAYING", "a");
                    // A checkpoint ended under the earlier policy; no stop was queued.
                    r.engine
                            .active
                            .put("ended", true)
                            .put("completed", false)
                            .put("ended_at", Store.now())
                            .put("last_action", "pause");
                    r.db.put("resume:a", r.engine.active);
                    r.engine.active = null;
                    r.send(10, 20, "PLAYING", "b");
                    r.send(15, 25, "PLAYING", "b");
                    int starts = r.actions("start");
                    String current = r.engine.active.toString();
                    r.engine.manualWatched(1);
                    r.engine.manualWatched(1);
                    JSONObject stop =
                            r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
                    SelfTestRunner.check(
                            r.actions("stop") == 1
                                    && r.actions("start") == starts
                                    && r.engine.active.toString().equals(current)
                                    && stop.getDouble("progress") == 89.04
                                    && r.db.get("resume:a").optBoolean("completed")
                                    && r.db.rows(
                                                            "SELECT * FROM outbox WHERE"
                                                                + " episode_id=2 AND action='start'"
                                                                + " AND status='pending'")
                                                    .length()
                                            == 1,
                            "Recent recovery changed current playback, progress or duplicate"
                                    + " delivery");
                });
        r.test(
                "Requested archived completion rejects low stale future and ambiguous checkpoints",
                () -> {
                    for (String invalid :
                            new String[] {
                                "low", "stale", "future", "missing-time", "not-ended", "ambiguous"
                            }) {
                        r.fresh();
                        r.send(0, 88, "PLAYING", "a");
                        r.send(5, 89, "PLAYING", "a");
                        JSONObject prior =
                                new JSONObject(r.engine.active.toString())
                                        .put("ended", true)
                                        .put("completed", false)
                                        .put("ended_at", Store.now());
                        if (invalid.equals("low")) prior.put("position", 84.99);
                        if (invalid.equals("stale")) prior.put("ended_at", Store.now() - 3601);
                        if (invalid.equals("future")) prior.put("ended_at", Store.now() + 60);
                        if (invalid.equals("missing-time")) prior.remove("ended_at");
                        if (invalid.equals("not-ended")) prior.put("ended", false);
                        r.db.put("resume:a", prior);
                        if (invalid.equals("ambiguous"))
                            r.db.put(
                                    "resume:c",
                                    new JSONObject(prior.toString())
                                            .put(
                                                    "mapping",
                                                    new JSONObject(
                                                                    prior.getJSONObject("mapping")
                                                                            .toString())
                                                            .put("provider_id", "c")));
                        r.engine.active = null;
                        r.send(10, 20, "PLAYING", "b");
                        r.send(15, 25, "PLAYING", "b");
                        boolean rejected = false;
                        try {
                            r.engine.manualWatched(1);
                        } catch (IllegalArgumentException expected) {
                            rejected = true;
                        }
                        SelfTestRunner.check(
                                rejected && r.actions("stop") == 0,
                                "Invalid archived completion accepted: " + invalid);
                    }
                });
    }
}
