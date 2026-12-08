package dev.watchsync.shield;

import org.json.JSONObject;

/** Accepted-but-absent server sessions; isolated UID, fake API, no real playback. */
final class NowPlayingVerifierTests {
    static final class Fake implements NowPlayingVerifier.Gateway {
        int calls;
        Http.Reply reply = new Http.Reply(204, "", 60);
        boolean fail;
        Runnable onRead;

        public Http.Reply watching() throws Exception {
            calls++;
            if (onRead != null) onRead.run();
            if (fail) throw new java.io.IOException("private-response-not-for-status");
            return reply;
        }

        void playing(String type, long id) throws Exception {
            reply =
                    new Http.Reply(
                            200,
                            new JSONObject()
                                    .put(type, new MediaTarget(type, id).reference())
                                    .toString(),
                            60);
        }
    }

    static void check(boolean value, String why) {
        SelfTestRunner.check(value, why);
    }

    static double setup(SelfTestRunner r) throws Exception {
        double now = Store.now();
        NowPlayingLeaseTests.setup(r, 2400, now - 20, .24);
        r.engine.active.put("position", 240).put("last_seen", now);
        r.db.put("active", r.engine.active);
        return now;
    }

    static void fresh(SelfTestRunner r, double at) throws Exception {
        r.engine.active.put("last_seen", at);
    }

    static JSONObject state(SelfTestRunner r) throws Exception {
        return r.db.get("watching_check:" + r.engine.active.getString("viewing"));
    }

    static boolean tick(NowPlayingVerifier v, SelfTestRunner r, double at) throws Exception {
        fresh(r, at);
        return v.tick(r.engine, "playing", true, at);
    }

    static void ack(SelfTestRunner r, double at) throws Exception {
        r.db.db.execSQL(
                "UPDATE outbox SET status='sent',response=? WHERE action='start' AND"
                        + " status='pending'",
                new Object[] {new JSONObject().put("accepted_at", at).toString()});
    }

    static void missing(NowPlayingVerifier v, SelfTestRunner r, double at) throws Exception {
        check(!tick(v, r, at) && !tick(v, r, at + 15), "Empty read immediately wrote a start");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Accepted start verification waits fifteen seconds",
                () -> {
                    double at = setup(r);
                    r.db.db.execSQL(
                            "UPDATE outbox SET response=?",
                            new Object[] {new JSONObject().put("accepted_at", at).toString()});
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    for (int i = 0; i < 15; i++) tick(v, r, at + i);
                    check(
                            f.calls == 0 && r.actions("start") == 1,
                            "Fresh start polled before grace period");
                    tick(v, r, at + 15);
                    check(f.calls == 1, "First start confirmation missing");
                });
        r.test(
                "Matching-runtime starts receive two bounded confirmations",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.playing("episode", 1);
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    for (int i = 1; i < 100; i++) tick(v, r, at + i);
                    check(f.calls == 1, "Settle window was polled repeatedly");
                    tick(v, r, at + 100);
                    for (int i = 101; i < 1000; i++) tick(v, r, at + i);
                    check(
                            f.calls == 2
                                    && state(r).getString("phase").equals("confirmed")
                                    && r.actions("start") == 1
                                    && r.actions("stop") == 0,
                            "Normal playback gained recurring polling or writes");
                });
        r.test(
                "Two missing readbacks wait for a later fresh local sample",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    check(
                            f.calls == 2 && r.actions("start") == 1,
                            "Missing readbacks wrote before new playback sample");
                    check(
                            !v.tick(r.engine, "playing", true, at + 16),
                            "Same source sample queued recovery");
                    check(
                            tick(v, r, at + 20)
                                    && r.actions("start") == 2
                                    && r.actions("stop") == 0,
                            "Confirmed missing session was not repaired");
                });
        r.test(
                "Missing Now Playing repair preserves actual progress duration and coverage",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    double progress = r.engine.progress(), coverage = r.engine.coverage();
                    r.engine.active.put("position", 300);
                    check(tick(v, r, at + 20), "No repair queued");
                    JSONObject q =
                            r.db.rows("SELECT * FROM outbox WHERE status='pending'")
                                    .getJSONObject(0);
                    check(
                            q.getDouble("progress") == 12.5
                                    && r.engine.coverage() == coverage
                                    && r.engine.active.getDouble("duration") == 2400
                                    && r.actions("stop") == 0
                                    && progress == 10,
                            "Repair fabricated progress or watched history");
                });
        r.test(
                "Pending repair prevents duplicate queue and read flood",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    tick(v, r, at + 20);
                    for (int i = 21; i < 80; i++) tick(v, r, at + i);
                    check(r.actions("start") == 2 && f.calls == 2, "Pending start was duplicated");
                });
        r.test(
                "A single transient empty response never triggers a repair",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    f.playing("episode", 1);
                    tick(v, r, at + 15);
                    tick(v, r, at + 100);
                    check(
                            r.actions("start") == 1
                                    && f.calls == 3
                                    && state(r).getString("phase").equals("confirmed"),
                            "Transient empty read restarted a confirmed session");
                });
        r.test(
                "Delayed autoplay disappearance is caught by the settle check",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.playing("episode", 1);
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    f.reply = new Http.Reply(204, "", 60);
                    tick(v, r, at + 100);
                    tick(v, r, at + 115);
                    check(
                            r.actions("start") == 1 && tick(v, r, at + 120) && f.calls == 3,
                            "Late missing session escaped repair or wrote too soon");
                });
        r.test(
                "Second missing response requires another fresh playback observation",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    v.tick(r.engine, "playing", true, at + 15);
                    check(
                            f.calls == 1 && state(r).getInt("misses") == 1,
                            "One local sample supplied both missing checks");
                });
        r.test(
                "Paused stopped held and standby playback cannot be resurrected",
                () -> {
                    for (String phase :
                            new String[] {
                                "paused",
                                "standby",
                                "identity_hold",
                                "waiting_for_cast",
                                "waiting_for_supported_playback"
                            }) {
                        double at = setup(r);
                        Fake f = new Fake();
                        NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                        missing(v, r, at);
                        fresh(r, at + 20);
                        check(
                                !v.tick(r.engine, phase, true, at + 20)
                                        && r.actions("start") == 1
                                        && !state(r).has("repair_source_time"),
                                "Inactive source was restarted");
                    }
                });
        r.test(
                "Pause arriving during missing readback cancels the deferred repair",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    f.onRead =
                            () -> {
                                try {
                                    r.engine.active.put("state", "PAUSED");
                                } catch (Exception e) {
                                    throw new RuntimeException(e);
                                }
                            };
                    tick(v, r, at + 15);
                    fresh(r, at + 20);
                    check(
                            !v.tick(r.engine, "paused", true, at + 20)
                                    && r.actions("start") == 1
                                    && !state(r).has("repair_source_time"),
                            "Pause during network I/O was overwritten");
                });
        r.test(
                "Ended stale disabled and uncertain-seek sources skip verification",
                () -> {
                    for (String flag :
                            new String[] {
                                "ended",
                                "seek_pending",
                                "netflix_seek_identity_pending",
                                "apple_seek_identity_pending",
                                "now_playing_seek_retained"
                            }) {
                        double at = setup(r);
                        r.engine.active.put(flag, true);
                        Fake f = new Fake();
                        check(
                                !new NowPlayingVerifier(r.db, f).tick(r.engine, "playing", true, at)
                                        && f.calls == 0,
                                "Unsafe source triggered verification");
                    }
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    check(
                            !v.tick(r.engine, "playing", false, at)
                                    && !v.tick(r.engine, "playing", true, at + 16)
                                    && f.calls == 0,
                            "Disabled or stale source checked");
                });
        r.test(
                "Another integration's Now Playing is preserved",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.playing("episode", 2);
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    for (int i = 1; i < 300; i++) tick(v, r, at + i);
                    check(
                            f.calls == 1
                                    && r.actions("start") == 1
                                    && state(r).getString("phase")
                                            .equals("another_item_is_watching"),
                            "External Now Playing was overwritten or polled");
                });
        r.test(
                "Equal numeric movie and episode IDs remain distinct",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.playing("movie", 1);
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    check(
                            r.actions("start") == 1
                                    && state(r).getString("phase")
                                            .equals("another_item_is_watching"),
                            "Another media type was replaced");
                });
        r.test(
                "Malformed or ambiguous successful readbacks never cause repair",
                () -> {
                    for (String body :
                            new String[] {
                                "{broken",
                                "{}",
                                "{\"episode\":{\"ids\":{\"trakt\":1}},\"movie\":{\"ids\":{\"trakt\":1}}}"
                            }) {
                        double at = setup(r);
                        Fake f = new Fake();
                        f.reply = new Http.Reply(200, body, 60);
                        NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                        tick(v, r, at);
                        check(
                                r.actions("start") == 1
                                        && state(r).getString("phase").equals("read_failed"),
                                "Malformed response authorized repair");
                    }
                });
        r.test(
                "Rate-limited readbacks retain server backoff and make no write",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.reply = new Http.Reply(429, "private-body", 1800);
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    tick(v, r, at + 1799);
                    check(
                            f.calls == 1
                                    && state(r).getDouble("next_at") >= at + 1800
                                    && r.actions("start") == 1
                                    && !state(r).toString().contains("private-body"),
                            "Read rate limit ignored or private body retained");
                });
        r.test(
                "Network failures have a persistent finite verification budget",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    f.fail = true;
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    for (int i = 0; i < 4; i++) {
                        tick(v, r, at);
                        at = state(r).getDouble("next_at");
                        v = new NowPlayingVerifier(r.db, f);
                    }
                    tick(v, r, at + 1000);
                    check(
                            f.calls == 4
                                    && state(r).getBoolean("complete")
                                    && r.actions("start") == 1
                                    && !state(r).toString().contains("private-response"),
                            "Failed reads looped indefinitely");
                });
        r.test(
                "A worker restart preserves the second missing-read requirement",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    tick(v, r, at);
                    v = new NowPlayingVerifier(r.db, f);
                    check(
                            !tick(v, r, at + 15) && r.actions("start") == 1,
                            "Restart bypassed missing confirmation");
                    check(
                            tick(v, r, at + 20) && state(r).getInt("repairs") == 1,
                            "Restart lost deferred repair");
                });
        r.test(
                "Final missing read reserves one bounded confirmation across worker updates",
                () -> {
                    for (String reply :
                            new String[] {
                                "missing", "network", "rate_limit", "other_player", "paused"
                            }) {
                        double at = setup(r);
                        Fake f = new Fake();
                        f.playing("episode", 1);
                        NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                        tick(v, r, at);
                        JSONObject saved =
                                state(r).put("reads", 4)
                                        .put("misses", 1)
                                        .put("missing_source_time", at - 1)
                                        .put("checked_at", at - 1)
                                        .put("next_at", at)
                                        .put("complete", true)
                                        .put("phase", "verification_budget_exhausted");
                        r.db.put("watching_check:" + r.engine.active.getString("viewing"), saved);
                        f.reply = new Http.Reply(204, "", 60);
                        f.fail = reply.equals("network");
                        if (reply.equals("rate_limit")) f.reply = new Http.Reply(429, "", 1800);
                        if (reply.equals("other_player")) f.playing("episode", 2);
                        v = new NowPlayingVerifier(r.db, f);
                        if (reply.equals("paused")) {
                            r.engine.active.put("state", "PAUSED").put("last_action", "pause");
                            v.tick(r.engine, "paused", true, at);
                            check(
                                    f.calls == 1 && r.actions("start") == 1,
                                    "Reserved read resumed paused playback");
                            continue;
                        }
                        check(
                                !tick(v, r, at) && f.calls == 2 && state(r).getInt("reads") == 5,
                                "Final missing read could not obtain its confirmation");
                        if (reply.equals("missing")) {
                            check(
                                    !v.tick(r.engine, "playing", true, at + 1),
                                    "Old local sample authorized a repair");
                            check(
                                    tick(v, r, at + 5)
                                            && r.actions("start") == 2
                                            && r.actions("stop") == 0,
                                    "Confirmed absence did not use the existing writer queue");
                        } else {
                            for (int i = 1; i < 6; i++) {
                                v = new NowPlayingVerifier(r.db, f);
                                tick(v, r, at + i * 2000);
                            }
                            check(
                                    f.calls == 2 && r.actions("start") == 1,
                                    "Reserved failure gained repeated reads or overwrote another"
                                            + " player");
                        }
                    }
                });
        r.test(
                "Plex recovery requests one authenticated sample then returns to safety cadence",
                () -> {
                    r.fresh();
                    SelfTestRunner.PlexRig rig = r.new PlexRig();
                    PlexServerSource source = r.rigSource(rig, new PlexWebhookJournal(r.db));
                    source.poll();
                    double now = Store.now(), checked = now - 1;
                    int calls = rig.calls;
                    source.nextAt = now + 60;
                    source.confirmAfter(checked, now);
                    check(source.nextAt <= now, "Recovery kept waiting for the sixty-second poll");
                    source.poll();
                    check(rig.calls == calls + 1, "Recovery did not obtain one server observation");
                    double ordinary = source.nextAt;
                    for (int i = 0; i < 5; i++) source.confirmAfter(checked, now + i);
                    check(
                            source.nextAt == ordinary && ordinary > now,
                            "One pending confirmation repeatedly disabled safety cadence");
                    for (double stale : new double[] {checked - 60, now + 60, Double.NaN})
                        source.confirmAfter(stale, now);
                    check(
                            source.nextAt == ordinary,
                            "Expired or future readback forced a server query");
                });
        r.test(
                "Stale deferred recovery proof expires instead of queuing",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    check(
                            !tick(v, r, at + 46)
                                    && r.actions("start") == 1
                                    && state(r).getString("phase")
                                            .equals("missing_confirmation_expired"),
                            "Old readbacks restarted playback");
                });
        r.test(
                "Unaccepted or rejected later starts block verification of old starts",
                () -> {
                    for (String status :
                            new String[] {
                                "pending", "sending", "needs_review", "shadow", "superseded"
                            }) {
                        double at = setup(r);
                        String viewing = r.engine.active.getString("viewing");
                        r.db.db.execSQL(
                                "INSERT INTO"
                                    + " outbox(viewing,action,episode_id,progress,status,created)"
                                    + " VALUES(?,?,?,?,?,?)",
                                new Object[] {viewing, "start", 1, 10, status, at});
                        Fake f = new Fake();
                        check(
                                !new NowPlayingVerifier(r.db, f).tick(r.engine, "playing", true, at)
                                        && f.calls == 0,
                                "Old start was verified across a newer unaccepted action");
                    }
                });
        r.test(
                "Automatic repair budget survives restart and later accepted starts",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    for (int i = 0; i < 2; i++) {
                        missing(v, r, at);
                        check(tick(v, r, at + 20), "Expected bounded repair missing");
                        ack(r, at + 20);
                        at += 40;
                        v = new NowPlayingVerifier(r.db, f);
                    }
                    tick(v, r, at);
                    for (int i = 1; i < 300; i++) tick(v, r, at + i);
                    check(
                            state(r).getInt("repairs") == 2
                                    && state(r).getString("phase").equals("repair_budget_exhausted")
                                    && r.actions("start") == 3
                                    && f.calls == 5,
                            "Repair budget reset on accepted retry or restart");
                });
        r.test(
                "Repair uses the existing writer and confirms without watched writes",
                () -> {
                    double at = setup(r);
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    tick(v, r, at + 20);
                    MovieTests.Fake api = new MovieTests.Fake(new MediaTarget("episode", 1));
                    MovieTests.writer(r, api).tick();
                    f.playing("episode", 1);
                    tick(v, r, at + 40);
                    check(
                            api.posts == 1
                                    && api.lastPost.equals("/scrobble/start")
                                    && api.lastPayload.getDouble("progress") == 10
                                    && api.stops == 0
                                    && api.history.length() == 0
                                    && state(r).getInt("repairs") == 1
                                    && state(r).getInt("matches") == 1,
                            "Recovery bypassed writer, changed progress or created history");
                });
        for (String app : CatalogOutageTests.APPS)
            r.test(
                    app + " shares accepted-start verification",
                    () -> {
                        double at = setup(r);
                        JSONObject p = CatalogOutageTests.point(app, 0, at, 10);
                        r.engine
                                .active
                                .getJSONObject("mapping")
                                .put("provider_id", p.getString("provider_id"));
                        Fake f = new Fake();
                        NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                        missing(v, r, at);
                        check(
                                tick(v, r, at + 20) && r.actions("stop") == 0,
                                "Service was excluded from the shared repair");
                    });
        r.test(
                "Supported movies share typed accepted-start repair",
                () -> {
                    double at = setup(r);
                    r.engine.active.put("mapping", MovieTests.mapping().put("duration", 2400));
                    r.db.db.execSQL(
                            "UPDATE outbox SET media_type='movie',media_id=1,episode_id=NULL");
                    Fake f = new Fake();
                    NowPlayingVerifier v = new NowPlayingVerifier(r.db, f);
                    missing(v, r, at);
                    tick(v, r, at + 20);
                    JSONObject q =
                            r.db.rows("SELECT * FROM outbox WHERE status='pending'")
                                    .getJSONObject(0);
                    check(
                            q.getString("media_type").equals("movie")
                                    && q.isNull("episode_id")
                                    && q.getLong("media_id") == 1
                                    && r.actions("stop") == 0,
                            "Movie repair borrowed episode identity");
                });
    }
}
