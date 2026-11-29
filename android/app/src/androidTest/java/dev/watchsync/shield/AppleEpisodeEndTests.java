package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic paused episode endings; account data alone never bootstraps completion. */
final class AppleEpisodeEndTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject meta(double read) throws Exception {
        return AppleTVTests.meta()
                .put("duration", 2852)
                .put("asset_duration", 3092)
                .put("bookmark", 2319)
                .put("content_bookmark", 2199)
                .put("clock_offset", 120)
                .put("account_read_at", read)
                .put("account_event_bound", true)
                .put("reader_package", "dev.watchsync.shield");
    }

    static JSONObject local(double at) throws Exception {
        return AppleTVTests.local(at, 2913, "PAUSED")
                .put("app", "Apple TV")
                .put("duration", 2852)
                .put("elapsed_realtime_ms", at * 1000);
    }

    static JSONObject playing(double at) throws Exception {
        return local(at).put("state", "PLAYING").put("speed", 1).put("position", 2852);
    }

    static JSONObject anchor(double at) throws Exception {
        return new JSONObject()
                .put("package", AppleTVSource.PACKAGE)
                .put("state", "PAUSED")
                .put("position", 2913)
                .put("speed", 0)
                .put("updated_elapsed_ms", 2010000)
                .put("anchor_at", 2010)
                .put("read_at", at);
    }

    static JSONObject done(double read) throws Exception {
        return meta(read)
                .put("engaged_at", 2010)
                .put("bookmark", 0)
                .put("content_bookmark", 0)
                .put("clock_offset", 0)
                .put("account_completed", true);
    }

    static JSONObject programme(SelfTestRunner r) throws Exception {
        return new AppleTVSource(r.getTargetContext(), r.db, () -> {})
                .point(playing(2000), meta(1995));
    }

    static AppleTVSource source(SelfTestRunner r) throws Exception {
        AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
        s.programme = programme(r);
        s.previous = playing(2000);
        return s;
    }

    static JSONObject select(SelfTestRunner r, JSONObject event) throws Exception {
        return ApplePlaybackEnd.select(
                programme(r), new JSONArray().put(event), local(2100), anchor(2100), false);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple repeated end-screen observation gaps retain qualified identity until signed"
                        + " proof arrives",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    s.observeLocal(local(2010), new JSONArray(), null, anchor(2010));
                    s.observeLocal(local(2050), new JSONArray(), null, anchor(2050));
                    check(
                            s.boundaryProgramme != null,
                            "A second observation boundary discarded qualified completion"
                                    + " identity");
                    s.observeLocal(
                            local(2055), new JSONArray().put(done(2055)), null, anchor(2055));
                    JSONObject result =
                            s.observeLocal(
                                    local(2060),
                                    new JSONArray().put(done(2060)),
                                    null,
                                    anchor(2060));
                    check(
                            "IDLE".equals(result.optString("state"))
                                    && "SIGNED_APPLE_EPISODE_DONE"
                                            .equals(result.optString("idle_reason")),
                            "Delayed signed end proof failed after a repeated boundary");
                });
        r.test(
                "Apple signed TV done event can bind a paused asset endpoint beyond the content"
                        + " cap",
                () -> {
                    r.fresh();
                    check(
                            select(r, done(2100)) != null
                                    && programme(r).getDouble("position") == 2725,
                            "TV end rejected or content progress inflated");
                });
        r.test(
                "Apple ordinary near-end TV pause never becomes completion",
                () -> {
                    r.fresh();
                    check(
                            select(r, done(2100).put("account_completed", false)) == null,
                            "Ordinary TV pause became watched");
                });
        r.test(
                "Apple playing or sub-eighty-five TV programme cannot use a done event",
                () -> {
                    r.fresh();
                    check(
                            ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done(2100)),
                                                    local(2100).put("state", "PLAYING"),
                                                    anchor(2100),
                                                    false)
                                            == null
                                    && ApplePlaybackEnd.select(
                                                    programme(r).put("position", 2300),
                                                    new JSONArray().put(done(2100)),
                                                    local(2100),
                                                    anchor(2100),
                                                    false)
                                            == null,
                            "Playing or partial episode completed");
                });
        r.test(
                "Apple TV completion requires exact canonical episode series and labels",
                () -> {
                    r.fresh();
                    for (JSONObject e :
                            new JSONObject[] {
                                done(2100).put("episode_id", AppleTVTests.OTHER),
                                done(2100).put("series_id", AppleTVTests.OTHER),
                                done(2100).put("episode", 5),
                                done(2100).put("episode_name", "Other"),
                                done(2100).put("media_type", "movie")
                            }) check(select(r, e) == null, "Another title borrowed TV end proof");
                });
        r.test(
                "Apple TV done proof requires fresh trusted reader data and the observed reset"
                        + " shape",
                () -> {
                    r.fresh();
                    for (JSONObject e :
                            new JSONObject[] {
                                done(1900),
                                done(2110),
                                done(2100).put("reader_package", "other"),
                                done(2100).put("account_event_bound", false),
                                done(2100).put("asset_duration", 3100),
                                done(2100).put("bookmark", 1),
                                done(2100).put("content_bookmark", 1),
                                done(2100).put("clock_offset", 1),
                                done(2100).put("content_cursor_pending", true)
                            }) check(select(r, e) == null, "Stale or malformed TV end accepted");
                });
        r.test(
                "Apple TV end timestamp must match the original paused moment",
                () -> {
                    r.fresh();
                    check(
                            select(r, done(2100).put("engaged_at", 1990)) == null
                                    && select(r, done(2100).put("engaged_at", 2110)) == null
                                    && ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done(2100)),
                                                    local(2100),
                                                    anchor(2100).put("anchor_at", 2000),
                                                    false)
                                            == null,
                            "Unrelated completion time accepted");
                });
        r.test(
                "Apple TV completion rejects changed sessions runtime ads or pending seek proof",
                () -> {
                    r.fresh();
                    for (JSONObject l :
                            new JSONObject[] {
                                local(2100).put("session_id", "new"),
                                local(2100).put("duration", 2800),
                                local(2100).put("ad_break", true)
                            })
                        check(
                                ApplePlaybackEnd.select(
                                                programme(r),
                                                new JSONArray().put(done(2100)),
                                                l,
                                                anchor(2100),
                                                false)
                                        == null,
                                "Changed local player completed");
                    check(
                            ApplePlaybackEnd.select(
                                            programme(r),
                                            new JSONArray().put(done(2100)),
                                            local(2100),
                                            anchor(2100),
                                            true)
                                    == null,
                            "Pending seek completed");
                });
        r.test(
                "Apple TV done proof rejects an ordinary backward clock jump",
                () -> {
                    r.fresh();
                    check(
                            ApplePlaybackEnd.select(
                                            programme(r),
                                            new JSONArray().put(done(2100)),
                                            local(2100).put("position", 1000),
                                            anchor(2100).put("position", 1000),
                                            false)
                                    == null,
                            "Rewind borrowed end proof");
                });
        r.test(
                "Apple TV paused clock reset still needs a fresh bound done event",
                () -> {
                    r.fresh();
                    JSONObject l = local(2100).put("position", 0),
                            a = anchor(2100).put("position", 0);
                    check(
                            ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray().put(done(2100)),
                                                    l,
                                                    a,
                                                    false)
                                            != null
                                    && ApplePlaybackEnd.select(
                                                    programme(r),
                                                    new JSONArray()
                                                            .put(
                                                                    done(2100)
                                                                            .put(
                                                                                    "account_completed",
                                                                                    false)),
                                                    l,
                                                    a,
                                                    false)
                                            == null,
                            "Paused reset guessed an end or rejected explicit completion");
                });
        r.test(
                "Apple TV end supports its verified label alias and rejects arbitrary provider IDs",
                () -> {
                    r.fresh();
                    JSONObject p = programme(r);
                    check(
                            ApplePlaybackEnd.select(
                                                    new JSONObject(p.toString())
                                                            .put(
                                                                    "provider_id",
                                                                    AppleTVSource.key(
                                                                            p.getJSONObject(
                                                                                    "apple_tv_metadata"))),
                                                    new JSONArray().put(done(2100)),
                                                    local(2100),
                                                    anchor(2100),
                                                    false)
                                            != null
                                    && ApplePlaybackEnd.select(
                                                    new JSONObject(p.toString())
                                                            .put("provider_id", "apple_tv:wrong"),
                                                    new JSONArray().put(done(2100)),
                                                    local(2100),
                                                    anchor(2100),
                                                    false)
                                            == null,
                            "Unverified alias completed or verified alias lost");
                });
        r.test(
                "Apple paused endpoint boundary retains qualified TV proof until two done frames",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    check(
                            s.observeLocal(
                                                    local(2010),
                                                    new JSONArray().put(done(2010)),
                                                    null,
                                                    anchor(2010))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.boundaryProgramme != null,
                            "One end frame completed or cleared the prior proof");
                    JSONObject p =
                            s.observeLocal(
                                    local(2015),
                                    new JSONArray().put(done(2010)),
                                    null,
                                    anchor(2015));
                    check(
                            p.getString("state").equals("IDLE")
                                    && p.getString("idle_reason")
                                            .equals("SIGNED_APPLE_EPISODE_DONE")
                                    && p.getDouble("position") == 2725,
                            "Qualified boundary failed to complete without progress inflation");
                });
        r.test(
                "Apple duplicate TV done frame cannot bypass distinct-time confirmation",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    for (int i = 0; i < 2; i++)
                        check(
                                s.observeLocal(
                                                local(2010),
                                                new JSONArray().put(done(2010)),
                                                null,
                                                anchor(2010))
                                        .getString("state")
                                        .equals("IDENTITY_HOLD"),
                                "Duplicate frame completed early");
                    check(
                            s.observeLocal(
                                            local(2015),
                                            new JSONArray().put(done(2010)),
                                            null,
                                            anchor(2015))
                                    .getString("state")
                                    .equals("IDLE"),
                            "Distinct second time did not confirm end");
                });
        r.test(
                "Apple pending TV completion survives a later paused observation gap",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    s.observeLocal(
                            local(2010), new JSONArray().put(meta(2010)), null, anchor(2010));
                    check(
                            s.account.interval(
                                                    local(2010).put("apple_completion_check", true),
                                                    2010)
                                            == 20
                                    && s.terminal == null,
                            "Ordinary pause completed or lost bounded recovery");
                    check(
                            s.observeLocal(
                                            local(2050),
                                            new JSONArray().put(done(2050)),
                                            null,
                                            anchor(2050))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Gap completed on one frame");
                    check(
                            s.observeLocal(
                                            local(2055),
                                            new JSONArray().put(done(2050)),
                                            null,
                                            anchor(2055))
                                    .getString("state")
                                    .equals("IDLE"),
                            "Gap discarded the qualified end candidate");
                });
        r.test(
                "Apple calibrated TV done confirmation follows the original signed timestamp",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    JSONObject
                            a =
                                    done(2010)
                                            .put("source_event_at", 2016)
                                            .put("server_clock_offset_seconds", 6)
                                            .put("server_clock_measured_at", 2010)
                                            .put("event_time_basis", "https_response_date"),
                            b =
                                    done(2015)
                                            .put("engaged_at", 2009.5)
                                            .put("source_event_at", 2016)
                                            .put("server_clock_offset_seconds", 6.5)
                                            .put("server_clock_measured_at", 2015)
                                            .put("event_time_basis", "https_response_date");
                    s.observeLocal(local(2010), new JSONArray().put(a), null, anchor(2010));
                    check(
                            s.observeLocal(local(2015), new JSONArray().put(b), null, anchor(2015))
                                    .getString("state")
                                    .equals("IDLE"),
                            "Date-header jitter restarted completion confirmation");
                });
        r.test(
                "Apple cached completed TV event cannot bootstrap a historical completion",
                () -> {
                    r.fresh();
                    JSONObject p = programme(r),
                            map =
                                    r.mapping(p.getString("provider_id"))
                                            .put("cast_title", p.getString("title"))
                                            .put("duration", 2852)
                                            .put("provider", "apple_tv")
                                            .put(
                                                    "apple_tv_metadata",
                                                    p.getJSONObject("apple_tv_metadata"));
                    r.db.put(
                            "active",
                            new JSONObject()
                                    .put("mapping", map)
                                    .put("duration", 2852)
                                    .put("completed", false));
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    check(
                            s.observeLocal(
                                                    local(2010),
                                                    new JSONArray().put(done(2010)),
                                                    null,
                                                    anchor(2010))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.terminal == null,
                            "Cached account history backfilled an unobserved programme");
                });
        r.test(
                "Apple signed TV completion creates one typed episode stop at real prior progress",
                () -> {
                    r.fresh();
                    JSONObject p = programme(r),
                            map =
                                    r.mapping(p.getString("provider_id"))
                                            .put("cast_title", p.getString("title"))
                                            .put("duration", 2852);
                    r.engine.observe(new JSONObject(p.toString()).put("time", 1995), map);
                    r.engine.observe(p, map);
                    AppleTVSource s = source(r);
                    r.engine.observe(
                            s.observeLocal(
                                    local(2010),
                                    new JSONArray().put(done(2010)),
                                    null,
                                    anchor(2010)),
                            null);
                    r.engine.observe(
                            s.observeLocal(
                                    local(2015),
                                    new JSONArray().put(done(2010)),
                                    null,
                                    anchor(2015)),
                            map);
                    r.engine.observe(s.ended("SIGNED_APPLE_EPISODE_DONE"), map);
                    r.engine.observe(s.ended("SIGNED_APPLE_EPISODE_DONE"), map);
                    check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.active.getDouble("position") == 2725
                                    && r.db.rows(
                                                    "SELECT media_type FROM outbox WHERE"
                                                            + " action='stop'")
                                            .getJSONObject(0)
                                            .getString("media_type")
                                            .equals("episode"),
                            "TV end duplicated, lost type or fabricated progress");
                });
    }
}
