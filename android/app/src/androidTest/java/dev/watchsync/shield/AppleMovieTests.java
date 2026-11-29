package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic movie clocks, typed catalog and completion; never accesses live accounts. */
final class AppleMovieTests {
    static final String ID = "umc.cmc.aaaaaaaaaaaa";

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject row() throws Exception {
        return new JSONObject()
                .put("media_type", "movie")
                .put("movie_id", ID)
                .put("title", "Test Movie")
                .put("year", 2026)
                .put("duration", 7533)
                .put("asset_duration", 7694)
                .put("bookmark", 0)
                .put("engaged_at", 1000)
                .put("account_read_at", 1500)
                .put("account_event_bound", true)
                .put("reader_package", "dev.watchsync.shield")
                .put("content_cursor_pending", true);
    }

    static JSONObject local(double at) throws Exception {
        return AppleTVTests.local(at, at - 1038, "PLAYING")
                .put("app", "Apple TV")
                .put("duration", 7660)
                .put("elapsed_realtime_ms", at * 1000);
    }

    static JSONObject anchor(double at) throws Exception {
        return new JSONObject()
                .put("package", AppleTVSource.PACKAGE)
                .put("state", "PLAYING")
                .put("position", 270)
                .put("speed", 1)
                .put("updated_elapsed_ms", 1308000)
                .put("anchor_at", 1308)
                .put("read_at", at);
    }

    static JSONObject proven() throws Exception {
        return AppleResumeAnchor.zeroStart(
                new JSONArray().put(row()), local(1500), anchor(1500), 0);
    }

    static JSONObject point(SelfTestRunner r, double at) throws Exception {
        return new AppleTVSource(r.getTargetContext(), r.db, () -> {}).point(local(at), proven());
    }

    static JSONObject movie() throws Exception {
        return new JSONObject()
                .put("title", "Test Movie")
                .put("year", 2026)
                .put("runtime", 120)
                .put("ids", new JSONObject().put("trakt", 1).put("slug", "test-movie-2026"));
    }

    static JSONObject mapping(SelfTestRunner r) throws Exception {
        return new AppleMovieCatalog(
                        r.db,
                        (String path) ->
                                new Http.Reply(
                                        200,
                                        path.startsWith("/search/")
                                                ? new JSONArray()
                                                        .put(new JSONObject().put("movie", movie()))
                                                        .toString()
                                                : movie().toString(),
                                        60))
                .resolve(point(r, 1500));
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple movie binds signed initial event to the original trimmed player clock",
                () -> {
                    JSONObject m = proven();
                    check(
                            m != null
                                    && m.optBoolean("movie_clock_verified")
                                    && m.getDouble("initial_player_trim") == 34
                                    && m.getDouble("content_offset_upper_bound") == 168
                                    && !m.has("episode_id"),
                            "Movie failed original clock proof");
                });
        r.test(
                "Apple movie initial event cannot borrow a different origin runtime or title",
                () -> {
                    for (JSONObject m :
                            new JSONObject[] {
                                row().put("engaged_at", 900),
                                row().put("asset_duration", 7800),
                                row().put("movie_id", "bad"),
                                row().put("year", 0),
                                row().put("episode", 1),
                                row().put("account_read_at", 1300)
                            })
                        check(
                                AppleResumeAnchor.zeroStart(
                                                new JSONArray().put(m),
                                                local(1500),
                                                anchor(1500),
                                                0)
                                        == null,
                                "Unbound movie acquired");
                });
        r.test(
                "Apple movie signed initial event still needs two fresh local frames",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    check(
                            s.observeLocal(
                                            local(1500),
                                            new JSONArray().put(row()),
                                            null,
                                            anchor(1500))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "One frame acquired");
                    JSONObject p =
                            s.observeLocal(
                                    local(1505), new JSONArray().put(row()), null, anchor(1505));
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getString("provider_id").equals("apple_tv:movie:" + ID)
                                    && p.getString("media_type").equals("movie")
                                    && p.getDouble("duration") == 7533
                                    && p.getDouble("position") == 299,
                            "Wrong type or content progress");
                });
        r.test(
                "Apple movie conservative progress never counts padding as watched content",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    for (int pos = 0; pos <= 7660; pos += 37) {
                        JSONObject p = s.point(local(1500).put("position", pos), proven());
                        check(
                                p.getDouble("position") <= Math.max(0, pos - 127)
                                        && p.optBoolean("progress_is_lower_bound"),
                                "Padding inflated progress");
                    }
                });
        r.test(
                "Apple movie continuity uses player runtime while reporting content runtime",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.observeLocal(local(1500), new JSONArray().put(row()), null, anchor(1500));
                    s.observeLocal(local(1505), new JSONArray().put(row()), null, anchor(1505));
                    check(
                            s.observeLocal(
                                                    local(1510),
                                                    new JSONArray().put(row()),
                                                    null,
                                                    anchor(1510))
                                            .getString("state")
                                            .equals("PLAYING")
                                    && AppleTVSource.seekRetained(s.programme, local(1510), 1505),
                            "Different runtime broke continuation");
                });
        r.test(
                "Apple movie precise event uses its signed cursor without guessing a trim offset",
                () -> {
                    JSONObject accepted = proven(),
                            exact =
                                    row().put("bookmark", 566)
                                            .put("content_bookmark", 515)
                                            .put("clock_offset", 51)
                                            .put("engaged_at", 1604)
                                            .put("account_read_at", 1604);
                    exact.remove("content_cursor_pending");
                    JSONObject translated =
                            AppleTVSource.inheritMovieClock(exact, accepted, local(1604));
                    check(
                            AppleAccountBridge.clockAgrees(translated, local(1604))
                                    && !AppleAccountBridge.clockAgrees(exact, local(1604)),
                            "Signed movie cursor was shifted or proven player runtime lost");
                });
        r.test(
                "Apple movie precise event replaces initial bound after a delayed publication",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.observeLocal(local(1500), new JSONArray().put(row()), null, anchor(1500));
                    s.observeLocal(local(1505), new JSONArray().put(row()), null, anchor(1505));
                    s.observeLocal(local(1510), new JSONArray().put(row()), null, anchor(1510));
                    JSONObject exact =
                            row().put("bookmark", 472)
                                    .put("content_bookmark", 421)
                                    .put("clock_offset", 51)
                                    .put("engaged_at", 1510)
                                    .put("account_read_at", 1515);
                    exact.remove("content_cursor_pending");
                    JSONObject p =
                            s.observeLocal(
                                    local(1515), new JSONArray().put(exact), null, anchor(1515));
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getDouble("position") == 426
                                    && !p.optBoolean("progress_is_lower_bound"),
                            "First precise bookmark dropped Now Playing or retained guessed"
                                + " progress");
                });
        r.test(
                "Apple movie mismatched precise clock cannot replace verified lower bound",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.observeLocal(local(1500), new JSONArray().put(row()), null, anchor(1500));
                    s.observeLocal(local(1505), new JSONArray().put(row()), null, anchor(1505));
                    JSONObject wrong =
                            row().put("bookmark", 700)
                                    .put("content_bookmark", 649)
                                    .put("clock_offset", 51)
                                    .put("engaged_at", 1505)
                                    .put("account_read_at", 1510);
                    wrong.remove("content_cursor_pending");
                    JSONObject p =
                            s.observeLocal(
                                    local(1510), new JSONArray().put(wrong), null, anchor(1510));
                    check(
                            p.optBoolean("progress_is_lower_bound")
                                    && p.getDouble("position") == 304,
                            "Wrong precise clock inflated progress");
                });
        r.test(
                "Apple movie warm recovery requires verified durable identity and fresh precise"
                    + " clock",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r),
                            v =
                                    new JSONObject()
                                            .put("mapping", m)
                                            .put("duration", 7533)
                                            .put("completed", false);
                    r.db.put("active", v);
                    JSONObject exact =
                            row().put("bookmark", 472)
                                    .put("content_bookmark", 421)
                                    .put("clock_offset", 51)
                                    .put("engaged_at", 1510)
                                    .put("account_read_at", 1515);
                    exact.remove("content_cursor_pending");
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    check(
                            source.observeLocal(
                                            local(1515),
                                            new JSONArray().put(exact),
                                            null,
                                            anchor(1515))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Warm movie accepted one frame");
                    JSONObject p =
                            source.observeLocal(
                                    local(1520), new JSONArray().put(exact), null, anchor(1520));
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getDouble("position") == 431,
                            "Warm movie lost signed precise identity");
                    source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    r.db.put("active", new JSONObject(v.toString()).put("completed", true));
                    source.observeLocal(
                            local(1515), new JSONArray().put(exact), null, anchor(1515));
                    check(
                            source.observeLocal(
                                            local(1520),
                                            new JSONArray().put(exact),
                                            null,
                                            anchor(1520))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Completed mapping borrowed old trim proof");
                });
        r.test(
                "Apple movie cannot inherit another movie clock or changed player runtime",
                () -> {
                    JSONObject m = row().put("movie_id", "umc.cmc.bbbbbbbbbbbb");
                    check(
                            !AppleTVSource.inheritMovieClock(m, proven(), local(1500))
                                            .has("player_duration")
                                    && !AppleTVSource.inheritMovieClock(
                                                    row(),
                                                    proven(),
                                                    local(1500).put("duration", 7500))
                                            .has("player_duration"),
                            "Another player borrowed trim proof");
                });
        r.test(
                "Apple movie exact catalog is typed and runtime remains informational",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    check(
                            MediaTarget.mapping(m).type.equals("movie")
                                    && m.getLong("trakt_movie_id") == 1
                                    && !m.has("trakt_episode_id")
                                    && AppleTVCatalog.verify(m).getString("movie_id").equals(ID)
                                    && m.getDouble("duration") == 7533
                                    && r.db.get("trakt_runtime:movie:1").getDouble("seconds")
                                            == 7200,
                            "Wrong movie target or runtime veto");
                });
        r.test(
                "Apple movie cache avoids repeated catalog requests",
                () -> {
                    r.fresh();
                    mapping(r);
                    check(
                            new AppleMovieCatalog(
                                                    r.db,
                                                    (String path) -> {
                                                        throw new AssertionError(
                                                                "Repeated catalog read");
                                                    })
                                            .resolve(point(r, 1505))
                                            .getLong("trakt_movie_id")
                                    == 1,
                            "Movie cache missed");
                });
        r.test(
                "Apple movie mapping rejects type ID name year and duration corruption",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(m.toString()).put("media_type", "episode"),
                                new JSONObject(m.toString()).put("provider_id", "apple_tv:" + ID),
                                new JSONObject(m.toString()).put("trakt_movie_id", 2),
                                new JSONObject(m.toString()).put("year", 2025),
                                new JSONObject(m.toString()).put("cast_title", "Other"),
                                new JSONObject(m.toString()).put("duration", 7600)
                            }) {
                        boolean failed = false;
                        try {
                            AppleTVCatalog.verify(bad);
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(failed, "Bad movie mapping accepted");
                    }
                });
        r.test(
                "Apple movie ambiguous remake and failed detail never acquire a target",
                () -> {
                    for (int mode = 0; mode < 3; mode++) {
                        r.fresh();
                        final int which = mode;
                        AppleMovieCatalog c =
                                new AppleMovieCatalog(
                                        r.db,
                                        (String path) -> {
                                            if (!path.startsWith("/search/"))
                                                return new Http.Reply(
                                                        200,
                                                        movie().put("year", 2025).toString(),
                                                        60);
                                            JSONArray a =
                                                    new JSONArray()
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("movie", movie()));
                                            if (which == 0) {
                                                JSONObject b = movie();
                                                b.getJSONObject("ids").put("trakt", 2);
                                                a.put(new JSONObject().put("movie", b));
                                            }
                                            return new Http.Reply(
                                                    which == 1 ? 503 : 200, a.toString(), 60);
                                        });
                        boolean failed = false;
                        try {
                            failed = c.resolve(point(r, 1500)) == null;
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(
                                failed && r.db.rows("SELECT * FROM mappings").length() == 0,
                                "Ambiguous movie mapped");
                    }
                });
        r.test(
                "Apple movie partial stop clears without watched history",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(r, 1500), m);
                    r.engine.observe(point(r, 1505), m);
                    r.engine.finish("stopped");
                    check(
                            r.actions("start") == 1
                                    && r.actions("pause") == 1
                                    && r.actions("stop") == 0
                                    && !r.engine.active.optBoolean("completed"),
                            "Partial movie marked watched");
                });
        r.test(
                "Apple movie completion waits for eighty-five percent minimum and an end",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(r, 8200), m);
                    r.engine.observe(point(r, 8205), m);
                    check(r.actions("stop") == 0, "Playing movie completed early");
                    r.engine.finish("finished");
                    check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.db.rows("SELECT * FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("media_type")
                                            .equals("movie"),
                            "Qualified movie did not complete once");
                });
        r.test(
                "Apple movie unresolved catalog still ends a known qualified viewing",
                () -> {
                    double at = CatalogOutageTests.prepare(r, "JioHotstar", 95);
                    JSONObject a = point(r, 1500).put("time", at - 10);
                    r.engine.observe(SyncService.guardCatalog(a, null), null);
                    r.engine.observe(
                            SyncService.guardCatalog(
                                    new JSONObject(a.toString()).put("time", at - 5), null),
                            null);
                    check(
                            r.actions("stop") == 1 && r.actions("start") == 1,
                            "Unknown Apple movie blocked prior completion or started itself");
                });
    }
}
