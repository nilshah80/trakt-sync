package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Replay the observed signed done/reset event, separate from normal paused playback. */
final class AppleMovieEndTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject local(double at) throws Exception {
        return AppleMovieTests.local(at)
                .put("state", "PAUSED")
                .put("position", 7218)
                .put("cast_session_id", "40");
    }

    static JSONObject anchor(double at) throws Exception {
        return AppleMovieTests.anchor(at)
                .put("state", "PAUSED")
                .put("position", 7218)
                .put("speed", 0)
                .put("anchor_at", 2000)
                .put("updated_elapsed_ms", 2000000);
    }

    static JSONObject accepted() throws Exception {
        JSONObject m =
                AppleMovieTests.row()
                        .put("duration", 7532)
                        .put("bookmark", 6490)
                        .put("content_bookmark", 6440)
                        .put("clock_offset", 50)
                        .put("engaged_at", 1200)
                        .put("account_read_at", 1995)
                        .put("player_duration", 7660)
                        .put("movie_clock_verified", true);
        m.remove("content_cursor_pending");
        return m;
    }

    static JSONObject done() throws Exception {
        return accepted()
                .put("bookmark", 0)
                .put("content_bookmark", 0)
                .put("clock_offset", 0)
                .put("engaged_at", 2000)
                .put("account_read_at", 2100)
                .put("account_completed", true);
    }

    static JSONObject programme(SelfTestRunner r) throws Exception {
        return new AppleTVSource(r.getTargetContext(), r.db, () -> {})
                .point(local(2000), accepted());
    }

    static JSONObject select(SelfTestRunner r, JSONObject event) throws Exception {
        return ApplePlaybackEnd.select(
                programme(r), new JSONArray().put(event), local(2100), anchor(2100), false);
    }

    static AppleTVSource source(SelfTestRunner r) throws Exception {
        AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
        s.programme = programme(r);
        s.previous = local(2095);
        return s;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple signed movie done/reset event matches the original paused end anchor",
                () -> {
                    r.fresh();
                    JSONObject result = select(r, done());
                    check(
                            result != null
                                    && result.optBoolean("account_completed")
                                    && programme(r).getDouble("position") == 7168,
                            "Observed Tenzing end event rejected or progress rewritten");
                });
        r.test(
                "Apple ordinary pause at ninety five percent cannot complete a movie",
                () -> {
                    r.fresh();
                    check(
                            select(r, done().put("account_completed", false)) == null,
                            "Ordinary paused bookmark became end");
                });
        r.test(
                "Apple done event cannot end a playing movie",
                () -> {
                    r.fresh();
                    check(
                            ApplePlaybackEnd.select(
                                            programme(r),
                                            new JSONArray().put(done()),
                                            local(2100).put("state", "PLAYING"),
                                            anchor(2100),
                                            false)
                                    == null,
                            "Playing movie completed early");
                });
        r.test(
                "Apple done event cannot qualify a partial movie",
                () -> {
                    r.fresh();
                    check(
                            ApplePlaybackEnd.select(
                                            programme(r).put("position", 6300),
                                            new JSONArray().put(done()),
                                            local(2100),
                                            anchor(2100),
                                            false)
                                    == null,
                            "Sub-eighty-five movie completed");
                });
        r.test(
                "Apple signed movie end needs exact typed identity",
                () -> {
                    r.fresh();
                    for (JSONObject e :
                            new JSONObject[] {
                                done().put("movie_id", "umc.cmc.bbbbbbbbbbbb"),
                                done().put("title", "Other"),
                                done().put("year", 2025),
                                done().put("duration", 7600),
                                done().put("media_type", "episode")
                            }) check(select(r, e) == null, "Wrong movie borrowed completion");
                });
        r.test(
                "Apple movie end requires trusted fresh reader data",
                () -> {
                    r.fresh();
                    for (JSONObject e :
                            new JSONObject[] {
                                done().put("account_read_at", 1900),
                                done().put("account_read_at", 2110),
                                done().put("account_event_bound", false),
                                done().put("reader_package", "other")
                            }) check(select(r, e) == null, "Stale or unbound done event accepted");
                });
        r.test(
                "Apple movie end event must describe the same paused moment",
                () -> {
                    r.fresh();
                    check(
                            select(r, done().put("engaged_at", 1980)) == null
                                    && select(r, done().put("engaged_at", 2110)) == null
                                    && ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done()),
                                                    local(2100),
                                                    anchor(2100).put("anchor_at", 1990),
                                                    false)
                                            == null,
                            "Unrelated end time accepted");
                });
        r.test(
                "Apple completed reset keeps asset and cursor shape strict",
                () -> {
                    r.fresh();
                    for (JSONObject e :
                            new JSONObject[] {
                                done().put("asset_duration", 7800),
                                done().put("bookmark", 1),
                                done().put("content_bookmark", 1),
                                done().put("clock_offset", 1),
                                done().put("content_cursor_pending", true)
                            })
                        check(select(r, e) == null, "Unobserved/malformed end schema accepted");
                });
        r.test(
                "Apple end proof rejects changed local or Cast sessions and clocks",
                () -> {
                    r.fresh();
                    for (JSONObject l :
                            new JSONObject[] {
                                local(2100).put("session_id", "new-session"),
                                local(2100).put("cast_session_id", "new-cast"),
                                local(2100).put("position", 7228),
                                local(2100).put("duration", 7600),
                                local(2100).put("ad_break", true)
                            })
                        check(
                                ApplePlaybackEnd.select(
                                                programme(r),
                                                new JSONArray().put(done()),
                                                l,
                                                anchor(2100),
                                                false)
                                        == null,
                                "Changed player borrowed end proof");
                });
        r.test(
                "Apple movie done cannot bypass pending seek or missing original anchor",
                () -> {
                    r.fresh();
                    check(
                            ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done()),
                                                    local(2100),
                                                    anchor(2100),
                                                    true)
                                            == null
                                    && ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done()),
                                                    local(2100),
                                                    null,
                                                    false)
                                            == null,
                            "Uncertain source completed");
                });
        r.test(
                "Apple end confirmation requires two distinct source frames",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    check(
                            s.observeLocal(
                                            local(2100),
                                            new JSONArray().put(done()),
                                            null,
                                            anchor(2100))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "One end event frame completed");
                    JSONObject p =
                            s.observeLocal(
                                    local(2105), new JSONArray().put(done()), null, anchor(2105));
                    check(
                            p.getString("state").equals("IDLE")
                                    && p.getString("idle_reason").equals("SIGNED_APPLE_MOVIE_DONE")
                                    && p.getDouble("position") == 7168
                                    && p.getDouble("apple_completion_event_at") == 2000,
                            "Confirmed end did not retain real progress");
                });
        r.test(
                "Apple signed movie end creates one typed watched write",
                () -> {
                    r.fresh();
                    JSONObject map = AppleMovieTests.mapping(r).put("duration", 7532);
                    map.getJSONObject("apple_tv_metadata").put("duration", 7532);
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                new JSONObject(programme(r).toString())
                                        .put("state", "PLAYING")
                                        .put("time", 1985 + i * 5),
                                map);
                    AppleTVSource s = source(r);
                    r.engine.observe(
                            s.observeLocal(
                                    local(2100), new JSONArray().put(done()), null, anchor(2100)),
                            null);
                    r.engine.observe(
                            s.observeLocal(
                                    local(2105), new JSONArray().put(done()), null, anchor(2105)),
                            map);
                    r.engine.observe(s.ended("SIGNED_APPLE_MOVIE_DONE"), map);
                    check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.db.rows("SELECT * FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("media_type")
                                            .equals("movie"),
                            "End duplicated, lost or changed target type");
                });
        r.test(
                "Apple completion recovery checks are bounded and leave ordinary pauses quiet",
                () -> {
                    r.fresh();
                    AppleAccountBridge b = new AppleAccountBridge(r.getTargetContext(), r.db);
                    b.beginRecovery(2100);
                    check(
                            b.interval(local(2100), 2100) == 180
                                    && b.interval(
                                                    local(2100).put("apple_completion_check", true),
                                                    2100)
                                            == 20
                                    && b.interval(
                                                    local(2221).put("apple_completion_check", true),
                                                    2221)
                                            == 180,
                            "Pause cadence broadened or recovery unbounded");
                    b.recoveryRequests = 6;
                    check(
                            b.interval(local(2100).put("apple_completion_check", true), 2100)
                                    == 180,
                            "Completion request budget bypassed");
                });
        r.test(
                "Apple near-end pause preserves end-check budget while remaining unfinished",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    s.previous = local(1995).put("state", "PLAYING").put("position", 7213);
                    JSONObject fresh = accepted().put("account_read_at", 2000);
                    JSONObject p =
                            s.observeLocal(
                                    local(2000), new JSONArray().put(fresh), null, anchor(2000));
                    check(
                            p.getString("state").equals("PAUSED")
                                    && s.account.recovering(2000)
                                    && s.account.interval(
                                                    local(2000).put("apple_completion_check", true),
                                                    2000)
                                            == 20
                                    && s.terminal == null,
                            "Ordinary pause completed or canceled bounded end checks");
                });
    }
}
