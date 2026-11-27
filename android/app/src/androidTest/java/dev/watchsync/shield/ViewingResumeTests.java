package dev.watchsync.shield;

import org.json.JSONObject;

/** Shared engine scenarios across the supported TV and movie adapters. */
final class ViewingResumeTests {
    static void run(SelfTestRunner r) {
        r.test(
                "unfinished resume cannot restore an obsolete canonical target or timeline",
                () -> {
                    for (boolean targetChanged : new boolean[] {true, false}) {
                        r.fresh();
                        r.send(0, 40, "PLAYING", "a");
                        r.send(5, 45, "PLAYING", "a");
                        r.send(10, 45, "IDLE", "a");
                        r.send(15, 45, "IDLE", "a");
                        String viewing = r.engine.active.getString("viewing");
                        JSONObject mapping = r.mapping("a");
                        if (targetChanged) mapping.put("trakt_episode_id", 99);
                        else mapping.put("duration", 200);
                        for (int i = 0; i < 2; i++)
                            r.engine.observe(
                                    r.point(20 + i * 5, 40 + i * 5, "PLAYING", "a")
                                            .put("duration", targetChanged ? 100 : 200),
                                    mapping);
                        SelfTestRunner.check(
                                !viewing.equals(r.engine.active.getString("viewing"))
                                        && r.engine
                                                        .active
                                                        .getJSONObject("mapping")
                                                        .optLong("trakt_episode_id")
                                                == (targetChanged ? 99 : 1)
                                        && r.engine.active.optDouble("duration")
                                                == (targetChanged ? 100 : 200)
                                        && r.actions("stop") == 0,
                                "Old target or coverage survived a corrected identity/timeline");
                    }
                });
        for (String app :
                new String[] {
                    "JioHotstar", "Netflix", "Prime Video", "Plex", "Sony LIV", "Apple TV"
                }) {
            for (boolean movie : new boolean[] {false, true}) {
                if (movie && (app.equals("Netflix") || app.equals("Sony LIV"))) continue;
                r.test(
                        app
                                + (movie ? " movie" : " episode")
                                + " completed rewatch and stale-end guard",
                        () -> {
                            r.fresh();
                            JSONObject m = r.mapping("a").put("duration", 3000);
                            if (movie) {
                                m.remove("trakt_episode_id");
                                m.put("media_type", "movie")
                                        .put("trakt_movie_id", 1)
                                        .put("title", "Synthetic Film")
                                        .put("year", 2020);
                            }
                            for (int i = 0; i < 2; i++)
                                r.engine.observe(p(r, app, i * 5, 2900 + i * 5, "PLAYING"), m);
                            for (int i = 0; i < 2; i++)
                                r.engine.observe(p(r, app, 10 + i * 5, 2910, "IDLE"), m);
                            String first = r.engine.active.getString("viewing");
                            r.engine = new Engine(r.db);
                            for (int i = 0; i < 4; i++)
                                r.engine.observe(p(r, app, 20 + i * 5, 2900 + i * 5, "PLAYING"), m);
                            SelfTestRunner.check(
                                    r.engine.active.optBoolean("ended") && r.actions("stop") == 1,
                                    "Lingering completed clocks started another viewing");
                            r.engine.observe(p(r, app, 60, 600, "PLAYING"), m);
                            r.engine.observe(p(r, app, 65, 605, "PLAYING"), m);
                            SelfTestRunner.check(
                                    !r.engine.active.optBoolean("ended")
                                            && !first.equals(r.engine.active.getString("viewing"))
                                            && r.engine.coverage() == 0,
                                    "Resumed rewatch above 30 seconds was blocked or inherited old"
                                            + " coverage");
                            r.engine.observe(p(r, app, 70, 610, "IDLE"), m);
                            r.engine.observe(p(r, app, 75, 610, "IDLE"), m);
                            String second = r.engine.active.getString("viewing");
                            r.engine = new Engine(r.db);
                            r.engine.observe(p(r, app, 200000, 800, "PLAYING"), m);
                            r.engine.observe(p(r, app, 200005, 805, "PLAYING"), m);
                            SelfTestRunner.check(
                                    second.equals(r.engine.active.getString("viewing"))
                                            && r.actions("stop") == 1,
                                    "Unfinished resume duplicated completion or viewing");
                        });
            }
        }
        r.test(
                "rewatch requires advancing coherent identity after a substantial rewind",
                () -> {
                    JSONObject prior = new JSONObject().put("position", 2910),
                            a = p(r, "JioHotstar", 100, 600, "PLAYING"),
                            b = p(r, "JioHotstar", 105, 605, "PLAYING");
                    SelfTestRunner.check(
                            Engine.rewatchRestart(prior, b, a), "Valid restart rejected");
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(b.toString()).put("time", 100),
                                new JSONObject(b.toString()).put("position", 600),
                                new JSONObject(b.toString()).put("position", 2800),
                                new JSONObject(b.toString()).put("session_id", "other"),
                                new JSONObject(b.toString()).put("provider_id", "other")
                            }) {
                        SelfTestRunner.check(
                                !Engine.rewatchRestart(prior, bad, a),
                                "Stale/conflicting restart accepted");
                    }
                });
    }

    static JSONObject p(SelfTestRunner r, String app, double time, double pos, String state)
            throws Exception {
        return r.point(time, pos, state, "a").put("app", app).put("duration", 3000);
    }
}
