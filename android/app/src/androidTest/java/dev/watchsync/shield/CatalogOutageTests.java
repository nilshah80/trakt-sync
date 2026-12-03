package dev.watchsync.shield;

import org.json.JSONObject;

/** Real adapter identity formats, synthetic clocks and fake Trakt only; isolated test UID. */
final class CatalogOutageTests {
    static final String[] APPS = {
        "JioHotstar", "Prime Video", "Sony LIV", "Netflix", "Plex", "Apple TV"
    };

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static JSONObject point(String app, int item, double at, double position) throws Exception {
        JSONObject p =
                new JSONObject()
                        .put("app", app)
                        .put("time", at)
                        .put("position", position)
                        .put("duration", 100)
                        .put("state", "PLAYING")
                        .put("title", "S1 E" + (item + 1) + " Test " + item)
                        .put("session_id", "session-" + item)
                        .put("speed", 1)
                        .put("seek_available", true)
                        .put("ad_break", false);
        if ("JioHotstar".equals(app))
            return p.put("provider_id", item == 0 ? "12345678" : "87654321")
                    .put("source", "native_hotstar_pinned_cast");
        if ("Prime Video".equals(app)) {
            String gti =
                    "amzn1.dv.gti."
                            + (item == 0
                                    ? "11111111-1111-1111-1111-111111111111"
                                    : "22222222-2222-2222-2222-222222222222");
            return p.put("provider_id", "prime:" + gti)
                    .put("prime_gti", gti)
                    .put("source", "native_prime_matching_mediasession_and_pinned_cast");
        }
        if ("Sony LIV".equals(app)) {
            String stem = "Show_Test_Ep000" + (item + 1);
            return p.put("provider_id", "sony:" + stem)
                    .put("asset_stem", stem)
                    .put("source", "native_media_session_and_cast");
        }
        if ("Netflix".equals(app))
            return p.put("provider_id", "netflix:" + (item + 11))
                    .put(
                            "netflix_metadata",
                            new JSONObject()
                                    .put("netflix_id", item + 11)
                                    .put("metadata_exact_episode_id", true))
                    .put("source", "native_netflix_mediasession_and_signed_account_metadata");
        if ("Plex".equals(app)) {
            String id = item == 0 ? "111111111111111111111111" : "222222222222222222222222";
            return p.put("provider_id", "plex:" + id)
                    .put("plex_guid", "plex://episode/" + id)
                    .put("source", "native_plex_bound_server_session");
        }
        JSONObject m =
                new JSONObject()
                        .put(
                                "episode_id",
                                "umc.cmc." + (item == 0 ? "aaaaaaaaaaaa" : "bbbbbbbbbbbb"))
                        .put("series_id", "umc.cmc.cccccccccccc")
                        .put("series_name", "Test Show")
                        .put("episode_name", "Test " + item)
                        .put("season", 1)
                        .put("episode", item + 1)
                        .put("duration", 100);
        return p.put("provider_id", "apple_tv:" + m.getString("episode_id"))
                .put("apple_tv_metadata", m)
                .put("source", "native_apple_tv_watch_next_and_mediasession");
    }

    static JSONObject mapping(JSONObject p, int id) throws Exception {
        JSONObject m =
                new JSONObject()
                        .put("provider_id", p.getString("provider_id"))
                        .put("cast_title", p.getString("title"))
                        .put("duration", 100)
                        .put("trakt_episode_id", id);
        if (p.has("apple_tv_metadata"))
            m.put("apple_tv_metadata", p.getJSONObject("apple_tv_metadata"));
        return m;
    }

    static double prepare(SelfTestRunner r, String app, double progress) throws Exception {
        r.fresh();
        double now = Store.now();
        JSONObject p = point(app, 0, now - 20, progress - 5), m = mapping(p, 1);
        r.engine.observe(p, m);
        r.engine.observe(point(app, 0, now - 15, progress), m);
        return now;
    }

    static JSONObject held(JSONObject p) throws Exception {
        return SyncService.guardCatalog(p, null);
    }

    static void transition(SelfTestRunner r, String app, double at) throws Exception {
        r.engine.observe(held(point(app, 1, at - 10, 0)), null);
        r.engine.observe(held(point(app, 1, at - 5, 5)), null);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Local Prime and Hotstar retain catalog-outage completion with identity and ad"
                    + " guards",
                () -> {
                    java.util.ArrayList<String> failures = new java.util.ArrayList<>();
                    for (String app : new String[] {"Prime Video", "JioHotstar"}) {
                        String source =
                                "Prime Video".equals(app)
                                        ? "native_prime_exact_local_mediasession"
                                        : "native_hotstar_verified_local_mediasession";
                        for (String variant :
                                new String[] {
                                    "qualified",
                                    "partial",
                                    "ad",
                                    "nonseekable",
                                    "same_item",
                                    "untrusted"
                                }) {
                            double at = prepare(r, app, "partial".equals(variant) ? 84.99 : 95);
                            double coverage = r.engine.coverage();
                            JSONObject next =
                                    point(app, "same_item".equals(variant) ? 0 : 1, at - 10, 0)
                                            .put(
                                                    "source",
                                                    "untrusted".equals(variant)
                                                            ? "unknown_local_source"
                                                            : source);
                            if ("Prime Video".equals(app)) next.put("duration", 0).remove("title");
                            if ("ad".equals(variant)) next.put("ad_break", true);
                            if ("nonseekable".equals(variant)) next.put("seek_available", false);
                            r.engine.observe(held(next), null);
                            check(
                                    r.actions("stop") == 0,
                                    "One local frame finalized the prior episode");
                            r.engine.observe(
                                    held(
                                            new JSONObject(next.toString())
                                                    .put("time", at - 5)
                                                    .put("position", 5)),
                                    null);
                            boolean qualified = "qualified".equals(variant);
                            if (r.actions("stop") != (qualified ? 1 : 0)
                                    || qualified
                                            && (!r.engine.active.optBoolean("completed")
                                                    || r.engine.progress() != 95
                                                    || r.engine.coverage() != coverage)
                                    || r.actions("start") != 1) failures.add(app + ":" + variant);
                        }
                    }
                    check(failures.isEmpty(), "Local outage boundary failed: " + failures);
                });
        for (String app : APPS) {
            r.test(
                    app + " completes known episode without the next catalog match",
                    () -> {
                        double at = prepare(r, app, 95), coverage = r.engine.coverage();
                        JSONObject first = held(point(app, 1, at - 10, 0));
                        check(
                                first.optBoolean("catalog_pending"),
                                "Unresolved catalog was not isolated");
                        r.engine.observe(first, null);
                        check(r.actions("stop") == 0, "Single frame completed prior item");
                        r.engine.observe(held(point(app, 1, at - 5, 5)), null);
                        check(
                                r.actions("stop") == 1
                                        && r.engine.active.optBoolean("completed")
                                        && r.engine.progress() == 95
                                        && r.engine.coverage() == coverage
                                        && r.actions("start") == 1,
                                "Known completion waited for catalog, changed evidence, or started"
                                    + " unknown item");
                    });
            r.test(
                    app + " partial catalog-outage boundary remains unfinished",
                    () -> {
                        double at = prepare(r, app, 84.99);
                        transition(r, app, at);
                        check(
                                r.actions("stop") == 0
                                        && r.engine.active.optBoolean("ended")
                                        && !r.engine.active.optBoolean("completed")
                                        && r.db.get(
                                                        "resume:"
                                                                + point(app, 0, at, 0)
                                                                        .getString("provider_id"))
                                                != null,
                                "Partial boundary created history or lost resume");
                    });
            r.test(
                    app + " rewind and session change alone never complete",
                    () -> {
                        double at = prepare(r, app, 95);
                        JSONObject p = point(app, 0, at - 10, 0).put("session_id", "replacement");
                        r.engine.observe(held(p), null);
                        r.engine.observe(
                                held(
                                        new JSONObject(p.toString())
                                                .put("time", at - 5)
                                                .put("position", 5)),
                                null);
                        check(
                                r.actions("stop") == 0 && !r.engine.active.optBoolean("ended"),
                                "Same item seek/session reset became completion");
                    });
            r.test(
                    app + " ad and buffering cannot authorize an outage boundary",
                    () -> {
                        double at = prepare(r, app, 95);
                        for (String state : new String[] {"AD_HOLD", "BUFFERING"}) {
                            JSONObject p =
                                    point(app, 1, at - 10, 0)
                                            .put("state", state)
                                            .put("catalog_pending", true)
                                            .put("reported_state", "PLAYING");
                            r.engine.observe(p, null);
                            r.engine.observe(
                                    new JSONObject(p.toString()).put("time", at - 5), null);
                        }
                        r.engine.observe(
                                held(point(app, 1, at - 4, 0).put("ad_break", true)), null);
                        r.engine.observe(
                                held(point(app, 1, at - 3, 1).put("ad_break", true)), null);
                        check(
                                r.actions("stop") == 0,
                                "Ad/buffering content ID completed programme");
                    });
            r.test(
                    app + " recovered catalog starts only the new matched episode",
                    () -> {
                        double at = prepare(r, app, 95);
                        transition(r, app, at);
                        JSONObject p = point(app, 1, at - 4, 6), m = mapping(p, 2);
                        r.engine.observe(p, m);
                        r.engine.observe(point(app, 1, at - 3, 7), m);
                        check(
                                r.actions("stop") == 1
                                        && r.actions("start") == 2
                                        && MediaTarget.mapping(
                                                                r.engine.active.getJSONObject(
                                                                        "mapping"))
                                                        .id
                                                == 2,
                                "Recovery lost stop or duplicated/wrote unknown target");
                    });
            r.test(
                    app + " bound stop remains independent of catalog availability",
                    () -> {
                        double at = prepare(r, app, 95);
                        r.engine.observe(
                                held(point(app, 0, at - 10, 96).put("state", "IDLE")), null);
                        r.engine.observe(
                                held(point(app, 0, at - 5, 97).put("state", "IDLE")), null);
                        check(
                                r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                                "Known terminal required another catalog match");
                    });
            r.test(
                    app + " conflicting provider identity cannot confirm outage boundary",
                    () -> {
                        double at = prepare(r, app, 95);
                        JSONObject p = point(app, 1, at - 10, 0);
                        if (app.equals("JioHotstar")) p.put("provider_id", "invalid");
                        else if (app.equals("Prime Video")) p.put("prime_gti", "invalid");
                        else if (app.equals("Sony LIV")) p.put("asset_stem", "invalid");
                        else if (app.equals("Netflix"))
                            p.getJSONObject("netflix_metadata").put("netflix_id", 999);
                        else if (app.equals("Plex")) p.put("plex_guid", "invalid");
                        else p.getJSONObject("apple_tv_metadata").put("episode_id", "invalid");
                        r.engine.observe(held(p), null);
                        r.engine.observe(
                                held(new JSONObject(p.toString()).put("time", at - 5)), null);
                        check(
                                r.actions("stop") == 0,
                                "Contradictory metadata completed prior item");
                    });
        }
        for (int i = 0; i < APPS.length; i++) {
            final String old = APPS[i], next = APPS[(i + 1) % APPS.length];
            r.test(
                    old + " handoff to unresolved " + next + " completes prior only",
                    () -> {
                        double at = prepare(r, old, 95);
                        transition(r, next, at);
                        check(
                                r.actions("stop") == 1 && r.actions("start") == 1,
                                "Cross-provider handoff waited for new mapping");
                    });
        }
        r.test(
                "Outage boundary rejects duplicate frames and stale/future clocks",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    JSONObject p = held(point("JioHotstar", 1, at - 10, 0));
                    r.engine.observe(p, null);
                    r.engine.observe(p, null);
                    check(r.actions("stop") == 0, "Duplicate timestamp counted twice");
                    r.engine.observe(held(point("JioHotstar", 1, at - 60, 0)), null);
                    r.engine.observe(held(point("JioHotstar", 1, at + 60, 0)), null);
                    check(r.actions("stop") == 0, "Invalid time authorized boundary");
                });
        r.test(
                "Outage boundary cannot combine samples separated by over thirty seconds",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    r.engine.active.put("last_seen", at - 40);
                    r.engine.observe(held(point("JioHotstar", 1, at - 29, 0)), null);
                    r.engine.observe(held(point("JioHotstar", 1, at + 2, 31)), null);
                    check(r.actions("stop") == 0, "Expired confirmation was reused");
                });
        r.test(
                "Sony case variations retain the adapter's verified asset identity",
                () -> {
                    double at = prepare(r, "Sony LIV", 95);
                    JSONObject p = point("Sony LIV", 1, at - 10, 0);
                    String stem = p.getString("asset_stem").toLowerCase(java.util.Locale.US);
                    p.put("asset_stem", stem).put("provider_id", "sony:" + stem);
                    r.engine.observe(held(p), null);
                    r.engine.observe(
                            held(
                                    new JSONObject(p.toString())
                                            .put("time", at - 5)
                                            .put("position", 5)),
                            null);
                    check(r.actions("stop") == 1, "Sony case-insensitive asset became unavailable");
                });
        r.test(
                "Outage boundary resets across an ad and changed sessions",
                () -> {
                    double at = prepare(r, "Sony LIV", 95);
                    r.engine.observe(held(point("Sony LIV", 1, at - 10, 0)), null);
                    r.engine.observe(point("Sony LIV", 1, at - 9, 0).put("state", "AD_HOLD"), null);
                    r.engine.observe(held(point("Sony LIV", 1, at - 5, 5)), null);
                    check(r.actions("stop") == 0, "Ad interruption retained confirmation");
                    r.engine.observe(
                            held(point("Sony LIV", 1, at - 4, 6).put("session_id", "changed")),
                            null);
                    check(r.actions("stop") == 0, "Different player session confirmed boundary");
                });
        r.test(
                "Unverified source or absent identity never closes prior viewing",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    for (JSONObject p :
                            new JSONObject[] {
                                point("JioHotstar", 1, at - 10, 0).put("source", "unknown"),
                                point("JioHotstar", 1, at - 9, 0).put("provider_id", ""),
                                point("JioHotstar", 1, at - 8, 0).put("seek_available", false),
                                point("JioHotstar", 1, at - 7, 0).put("session_id", "")
                            }) {
                        r.engine.observe(held(p), null);
                        r.engine.observe(
                                held(new JSONObject(p.toString()).put("time", at - 5)), null);
                    }
                    check(
                            r.actions("stop") == 0,
                            "Missing device-bound identity authorized completion");
                });
        r.test(
                "Prime unknown next runtime cannot block known completion",
                () -> {
                    double at = prepare(r, "Prime Video", 95);
                    r.engine.observe(
                            held(
                                    point("Prime Video", 1, at - 10, 0)
                                            .put("duration", 0)
                                            .put("title", "")),
                            null);
                    r.engine.observe(
                            held(
                                    point("Prime Video", 1, at - 5, 5)
                                            .put("duration", 0)
                                            .put("title", "")),
                            null);
                    check(
                            r.actions("stop") == 1 && r.engine.progress() == 95,
                            "New Prime runtime/title required to end old target");
                });
        r.test(
                "Apple label enrichment of the same episode is not a boundary",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    JSONObject meta =
                            r.engine
                                    .active
                                    .getJSONObject("mapping")
                                    .getJSONObject("apple_tv_metadata");
                    meta.put("player_heading", "S1, E1 · Test 0, Test Show")
                            .put("player_label_verified", true)
                            .put("origin_package", AppleTVSource.PACKAGE)
                            .put("label_observations", 2);
                    r.engine
                            .active
                            .getJSONObject("mapping")
                            .put("provider_id", ApplePlayerLabel.key(meta));
                    r.engine.observe(held(point("Apple TV", 0, at - 10, 96)), null);
                    r.engine.observe(held(point("Apple TV", 0, at - 5, 97)), null);
                    check(r.actions("stop") == 0, "Label/canonical alias became a new episode");
                });
        r.test(
                "Outage confirmation does not survive restart but queued completion does",
                () -> {
                    double at = prepare(r, "Plex", 95);
                    r.engine.observe(held(point("Plex", 1, at - 10, 0)), null);
                    r.engine = new Engine(r.db);
                    r.engine.observe(held(point("Plex", 1, at - 5, 5)), null);
                    check(r.actions("stop") == 0, "Restart reused a single confirmation");
                    r.engine.observe(held(point("Plex", 1, at - 4, 6)), null);
                    r.engine = new Engine(r.db);
                    r.engine.observe(held(point("Plex", 1, at - 3, 7)), null);
                    check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Restart lost or duplicated completion");
                });
        r.test(
                "Unconfirmed seek progress cannot create outage watched history",
                () -> {
                    double at = prepare(r, "Netflix", 95);
                    r.engine.active.put("netflix_seek_identity_pending", true);
                    transition(r, "Netflix", at);
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                            "Uncertain old seek position created history");
                });
        r.test(
                "Outage completion survives failed history reads then sends exactly once",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    transition(r, "JioHotstar", at);
                    MovieTests.Fake api = new MovieTests.Fake(new MediaTarget("episode", 1));
                    final boolean[] down = {true};
                    Vault vault =
                            new Vault(
                                    r.getTargetContext(),
                                    "outage-test-vault.bin",
                                    "outage-test-key");
                    vault.save(new JSONObject().put("execute", true));
                    Writer writer =
                            new Writer(
                                    r.db,
                                    vault,
                                    (path, payload, auth) ->
                                            down[0]
                                                    ? new Http.Reply(500, "{}", 60)
                                                    : api.trakt(path, payload, auth));
                    writer.tick();
                    check(
                            api.posts == 0
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("pending"),
                            "Failed baseline lost completion or sent a blind write");
                    r.engine = new Engine(r.db);
                    r.db.db.execSQL("UPDATE outbox SET next_try=0 WHERE action='stop'");
                    down[0] = false;
                    writer.tick();
                    writer.tick();
                    check(
                            api.stops == 1
                                    && api.history.length() == 1
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("sent"),
                            "Recovered history duplicated or failed");
                });
        r.test(
                "Uncertain outage completion reconciles after accepted response loss",
                () -> {
                    double at = prepare(r, "Plex", 95);
                    transition(r, "Plex", at);
                    MovieTests.Fake api = new MovieTests.Fake(new MediaTarget("episode", 1));
                    api.disconnectStop = true;
                    Writer writer = MovieTests.writer(r, api);
                    writer.tick();
                    r.db.db.execSQL("UPDATE outbox SET next_try=0 WHERE action='stop'");
                    writer.tick();
                    check(
                            api.stops == 1
                                    && api.history.length() == 1
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("sent"),
                            "Uncertain completion was blindly retried");
                });
        r.test(
                "HTTP 500 after an accepted completion is reconciled without retrying stop",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    transition(r, "JioHotstar", at);
                    MovieTests.Fake api = new MovieTests.Fake(new MediaTarget("episode", 1));
                    Vault vault =
                            new Vault(
                                    r.getTargetContext(),
                                    "outage-test-vault.bin",
                                    "outage-test-key");
                    vault.save(new JSONObject().put("execute", true));
                    Writer writer =
                            new Writer(
                                    r.db,
                                    vault,
                                    (path, payload, auth) -> {
                                        Http.Reply reply = api.trakt(path, payload, auth);
                                        return path.equals("/scrobble/stop")
                                                ? new Http.Reply(500, "{}", 60)
                                                : reply;
                                    });
                    writer.tick();
                    r.db.db.execSQL("UPDATE outbox SET next_try=0 WHERE action='stop'");
                    writer.tick();
                    check(
                            api.stops == 1
                                    && api.history.length() == 1
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("sent"),
                            "Ambiguous server error duplicated watched history");
                });
        r.test(
                "Recovered completion preserves another episode already Now Playing",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    transition(r, "JioHotstar", at);
                    MovieTests.Fake api = new MovieTests.Fake(new MediaTarget("episode", 1));
                    api.watching =
                            new JSONObject()
                                    .put("episode", new MediaTarget("episode", 2).reference());
                    Writer writer = MovieTests.writer(r, api);
                    writer.tick();
                    check(
                            api.lastPost.equals("/sync/history")
                                    && api.watching
                                                    .getJSONObject("episode")
                                                    .getJSONObject("ids")
                                                    .getLong("trakt")
                                            == 2
                                    && api.history.length() == 1,
                            "Delayed completion cleared next or external episode");
                });
        for (String app : new String[] {"Prime Video", "JioHotstar"})
            r.test(
                    app + " movie outage boundary retains typed old target",
                    () -> {
                        double at = prepare(r, app, 95);
                        JSONObject m = r.engine.active.getJSONObject("mapping");
                        m.remove("trakt_episode_id");
                        m.put("media_type", "movie")
                                .put("trakt_movie_id", 1)
                                .put("title", "Test Movie")
                                .put("year", 2022);
                        transition(r, app, at);
                        JSONObject row =
                                r.db.rows("SELECT * FROM outbox WHERE action='stop'")
                                        .getJSONObject(0);
                        check(
                                row.getString("media_type").equals("movie")
                                        && row.getLong("media_id") == 1
                                        && row.isNull("episode_id")
                                        && row.getDouble("progress") == 95,
                                "Movie completion borrowed episode target or new runtime");
                    });
        r.test(
                "Startup verification failure preserves observation while blocking writes",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    JSONObject status =
                            SyncService.preflightFailure(
                                    500,
                                    new IllegalStateException("private-response-never-log"),
                                    at + 60);
                    transition(r, "JioHotstar", at);
                    r.engine = new Engine(r.db);
                    check(
                            !status.getBoolean("ready")
                                    && status.getBoolean("observations_continue")
                                    && status.getBoolean("writes_blocked")
                                    && !status.toString().contains("private-response")
                                    && r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed"),
                            "Verification failure exposed private data or lost durable completion");
                });
    }
}
