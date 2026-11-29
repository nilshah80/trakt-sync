package dev.watchsync.shield;

import org.json.JSONObject;

/** Unknown next title, verified local playback, synthetic clocks/fake Trakt only. */
final class PlaybackApplicationBoundaryTests {
    static final String[] NEXT = {"JioHotstar", "Prime Video", "Sony LIV", "Plex", "Apple TV"};

    static void check(boolean b, String why) {
        SelfTestRunner.check(b, why);
    }

    static JSONObject point(String app, double at, double pos) throws Exception {
        return new JSONObject()
                .put("app", app)
                .put("time", at)
                .put("state", "IDENTITY_HOLD")
                .put("hold_reason", "identity_unavailable")
                .put("provider_id", "")
                .put("title", "")
                .put("position", pos)
                .put("duration", 100)
                .put("speed", 1)
                .put("seek_available", true)
                .put("ad_break", false);
    }

    static JSONObject local(String app, double at, double pos) throws Exception {
        return new JSONObject()
                .put("package", PlaybackApplicationBoundary.packageFor(app))
                .put("time", at)
                .put("state", "PLAYING")
                .put("position", pos)
                .put("projected_position", pos)
                .put("duration", 100)
                .put("speed", 1)
                .put("advertisement", false)
                .put("session_id", "local-player");
    }

    static JSONObject proof(String app, double at, double pos) throws Exception {
        return PlaybackApplicationBoundary.attest(point(app, at, pos), local(app, at, pos), false);
    }

    static double prepare(SelfTestRunner r, String old, double progress) throws Exception {
        return CatalogOutageTests.prepare(r, old, progress);
    }

    static void transition(SelfTestRunner r, String app, double at) throws Exception {
        r.engine.observe(proof(app, at - 10, 10), null);
        r.engine.observe(proof(app, at - 5, 15), null);
    }

    static void run(SelfTestRunner r) {
        for (String next : NEXT) {
            final String old = next.equals("Apple TV") ? "JioHotstar" : "Apple TV";
            r.test(
                    "Unknown " + next + " playback finalizes only the verified old episode",
                    () -> {
                        double at = prepare(r, old, 96.25), coverage = r.engine.coverage();
                        r.engine.observe(proof(next, at - 10, 10), null);
                        check(
                                r.actions("stop") == 0,
                                "Single local observation completed old item");
                        r.engine.observe(proof(next, at - 5, 15), null);
                        check(
                                r.actions("stop") == 1
                                        && r.actions("start") == 1
                                        && r.engine.active.optBoolean("completed")
                                        && r.engine.progress() == 96.25
                                        && r.engine.coverage() == coverage,
                                "Completion waited for new title, started unknown item, or changed evidence");
                    });
            r.test(
                    "Partial old viewing survives handoff to unknown " + next,
                    () -> {
                        double at = prepare(r, old, 84.99);
                        transition(r, next, at);
                        check(
                                r.actions("stop") == 0
                                        && r.engine.active.optBoolean("ended")
                                        && !r.engine.active.optBoolean("completed")
                                        && r.db.get(
                                                        "resume:"
                                                                + r.engine
                                                                        .active
                                                                        .getJSONObject("mapping")
                                                                        .getString("provider_id"))
                                                != null,
                                "Partial viewing marked watched or resume lost");
                    });
        }
        r.test(
                "Unknown same-app playback and seeks do not form an application boundary",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    transition(r, "JioHotstar", at);
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("ended"),
                            "Same-service unknown identity became completion");
                });
        r.test(
                "Local player proof excludes menus pauses ads and competing players",
                () -> {
                    double at = Store.now();
                    for (JSONObject m :
                            new JSONObject[] {
                                local("JioHotstar", at, 10).put("state", "PAUSED"),
                                local("JioHotstar", at, 10).put("state", "BUFFERING"),
                                local("JioHotstar", at, 10).put("advertisement", true),
                                local("JioHotstar", at, 10).put("package", "other.player"),
                                local("JioHotstar", at, 10).put("session_id", ""),
                                local("JioHotstar", at, 10).put("speed", 0)
                            })
                        check(
                                !PlaybackApplicationBoundary.attest(
                                                point("JioHotstar", at, 10), m, false)
                                        .optBoolean("application_playback_verified"),
                                "Unverified local player accepted");
                    check(
                            !PlaybackApplicationBoundary.attest(
                                            point("JioHotstar", at, 10),
                                            local("JioHotstar", at, 10),
                                            true)
                                    .optBoolean("application_playback_verified"),
                            "Two playing packages accepted");
                });
        r.test(
                "Application proof requires agreeing Cast and local clocks durations and seekability",
                () -> {
                    double at = Store.now();
                    for (JSONObject p :
                            new JSONObject[] {
                                point("JioHotstar", at, 50),
                                point("JioHotstar", at, 10).put("duration", 200),
                                point("JioHotstar", at, 10).put("seek_available", false),
                                point("JioHotstar", at, 10).put("ad_break", true),
                                point("JioHotstar", at, 10).put("speed", 0)
                            })
                        check(
                                !PlaybackApplicationBoundary.attest(
                                                p, local("JioHotstar", at, 10), false)
                                        .optBoolean("application_playback_verified"),
                                "Conflicting or ad clock accepted");
                });
        r.test(
                "Application proof accepts raw and projected advancing local clocks",
                () -> {
                    double at = Store.now();
                    check(
                            PlaybackApplicationBoundary.attest(
                                                    point("JioHotstar", at, 20),
                                                    local("JioHotstar", at, 10)
                                                            .put("projected_position", 20),
                                                    false)
                                            .optBoolean("application_playback_verified")
                                    && PlaybackApplicationBoundary.attest(
                                                    point("JioHotstar", at, 10),
                                                    local("JioHotstar", at, 10)
                                                            .put("projected_position", 20),
                                                    false)
                                            .optBoolean("application_playback_verified"),
                            "Existing raw/projected clock support regressed");
                });
        r.test(
                "Apple identity hold can use a verified local clock without Cast fields",
                () -> {
                    double at = prepare(r, "JioHotstar", 95);
                    for (int i = 0; i < 2; i++) {
                        JSONObject p = point("Apple TV", at - 10 + i * 5, 10 + i * 5);
                        for (String k :
                                new String[] {"position", "duration", "speed", "seek_available"})
                            p.remove(k);
                        r.engine.observe(
                                PlaybackApplicationBoundary.attest(
                                        p, local("Apple TV", at - 10 + i * 5, 10 + i * 5), false),
                                null);
                    }
                    check(
                            r.actions("stop") == 1 && r.actions("start") == 1,
                            "Apple app boundary required a new episode title or Cast clock");
                });
        r.test(
                "Application proof rejects stale future and invalid local frames",
                () -> {
                    double at = Store.now();
                    for (JSONObject m :
                            new JSONObject[] {
                                local("JioHotstar", at - 60, 10),
                                local("JioHotstar", at + 60, 10),
                                local("JioHotstar", at, 10).put("duration", 0),
                                local("JioHotstar", at, 10).put("position", -1),
                                local("JioHotstar", at, 10).put("speed", -1)
                            })
                        check(
                                !PlaybackApplicationBoundary.attest(
                                                point("JioHotstar", at, 10), m, false)
                                        .optBoolean("application_playback_verified"),
                                "Invalid local clock accepted");
                    check(
                            !PlaybackApplicationBoundary.attest(
                                            point("JioHotstar", at - 60, 10),
                                            local("JioHotstar", at, 10),
                                            false)
                                    .optBoolean("application_playback_verified"),
                            "Old source frame accepted");
                });
        r.test(
                "Application boundary cannot replay one local observation with newer source timestamps",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    JSONObject p = proof("JioHotstar", at - 10, 10);
                    r.engine.observe(p, null);
                    r.engine.observe(new JSONObject(p.toString()).put("time", at - 5), null);
                    check(r.actions("stop") == 0, "One attestation counted twice");
                });
        r.test(
                "Application proof must follow the last verified old-player observation",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    for (int i = 0; i < 2; i++) {
                        JSONObject p =
                                PlaybackApplicationBoundary.attest(
                                        point("JioHotstar", at - 10 + i * 5, 10),
                                        local("JioHotstar", at - 25 + i * 5, 10),
                                        false);
                        check(
                                p.optBoolean("application_playback_verified"),
                                "Fixture did not establish an independently fresh local frame");
                        r.engine.observe(p, null);
                    }
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("ended"),
                            "Earlier local playback borrowed later source timestamps");
                });
        r.test(
                "Application boundary resets across pause ad and session changes",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    r.engine.observe(proof("JioHotstar", at - 10, 10), null);
                    r.engine.observe(point("JioHotstar", at - 9, 11).put("ad_break", true), null);
                    r.engine.observe(proof("JioHotstar", at - 5, 15), null);
                    check(r.actions("stop") == 0, "Ad interruption retained proof");
                    r.engine.observe(
                            proof("JioHotstar", at - 4, 16)
                                    .put("application_session_id", "other-player"),
                            null);
                    check(r.actions("stop") == 0, "Different local session borrowed proof");
                });
        r.test(
                "Application boundary respects uncertain old seek identity",
                () -> {
                    for (String flag :
                            new String[] {
                                "apple_seek_identity_pending", "netflix_seek_identity_pending"
                            }) {
                        double at = prepare(r, "Apple TV", 95);
                        r.engine.active.put(flag, true);
                        transition(r, "JioHotstar", at);
                        check(
                                r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                                "Uncertain old progress created history");
                    }
                });
        r.test(
                "Application boundary preserves typed movie completion",
                () -> {
                    double at = prepare(r, "Prime Video", 95);
                    JSONObject m = r.engine.active.getJSONObject("mapping");
                    m.remove("trakt_episode_id");
                    m.put("media_type", "movie")
                            .put("trakt_movie_id", 2)
                            .put("title", "Fixture Movie")
                            .put("year", 2022);
                    transition(r, "JioHotstar", at);
                    JSONObject row =
                            r.db.rows(
                                            "SELECT media_type,media_id,episode_id FROM outbox WHERE action='stop'")
                                    .getJSONObject(0);
                    check(
                            row.getString("media_type").equals("movie")
                                    && row.getLong("media_id") == 2
                                    && row.isNull("episode_id"),
                            "Application boundary changed the old target type");
                });
        r.test(
                "Application confirmation is not borrowed across process restart",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    r.engine.observe(proof("JioHotstar", at - 10, 10), null);
                    r.engine = new Engine(r.db);
                    r.engine.observe(proof("JioHotstar", at - 5, 15), null);
                    check(r.actions("stop") == 0, "Restart reused a single observation");
                    r.engine.observe(proof("JioHotstar", at - 4, 16), null);
                    r.engine = new Engine(r.db);
                    r.engine.observe(proof("JioHotstar", at - 3, 17), null);
                    check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Durable completion lost or duplicated");
                });
        r.test(
                "Application handoff replays Nocturne and unrecognized Hotstar metadata without any new catalog",
                () -> {
                    double at = prepare(r, "Apple TV", 95);
                    r.engine
                            .active
                            .put("duration", 3224)
                            .put("position", 3103)
                            .put("seek_pending", true);
                    double progress = r.engine.progress();
                    for (int i = 0; i < 2; i++) {
                        JSONObject
                                p =
                                        point("JioHotstar", at - 10 + i * 5, 354 + i * 5)
                                                .put("duration", 2387.76),
                                m =
                                        local("JioHotstar", at - 10 + i * 5, 354 + i * 5)
                                                .put("duration", 2387.76);
                        r.engine.observe(PlaybackApplicationBoundary.attest(p, m, false), null);
                    }
                    check(
                            r.actions("stop") == 1
                                    && r.engine.progress() == progress
                                    && r.engine.active.optBoolean("completed")
                                    && r.actions("start") == 1,
                            "Known Nocturne completion depended on parsing Hotstar's new path");
                });
    }
}
