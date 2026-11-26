package dev.watchsync.shield;

import org.json.JSONObject;

/** Simulate a timed-out old stop settling after the next item's accepted checks. */
final class CompletionRecheckTests {
    static final class Rig {
        final SelfTestRunner r;
        final double at;
        final NowPlayingVerifierTests.Fake remote = new NowPlayingVerifierTests.Fake();
        final NowPlayingVerifier verifier;
        final Writer writer;
        final JSONObject stop;

        Rig(SelfTestRunner r) throws Exception {
            this.r = r;
            at = NowPlayingVerifierTests.setup(r);
            remote.playing("episode", 1);
            verifier = new NowPlayingVerifier(r.db, remote);
            NowPlayingVerifierTests.tick(verifier, r, at);
            NowPlayingVerifierTests.tick(verifier, r, at + 120);
            r.db.put("active", r.engine.active);
            r.db.db.execSQL(
                    "INSERT INTO outbox(viewing,action,episode_id,media_type,media_id,progress,status,created,baseline) VALUES('previous-viewing','stop',2,'episode',2,95,'uncertain',?,'[]')",
                    new Object[] {at - 200});
            stop = r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
            writer =
                    new Writer(
                            r.db,
                            null,
                            (path, payload, auth) -> {
                                SelfTestRunner.check(
                                        payload == null
                                                && path.equals(
                                                        "/users/me/history/episodes/2?limit=100"),
                                        "Reconciliation repeated a write or read another item");
                                return new Http.Reply(
                                        200,
                                        "[{\"id\":99,\"episode\":{\"ids\":{\"trakt\":2}}}]",
                                        60);
                            });
        }

        void settle() throws Exception {
            writer.reconcile(stop);
        }

        void tick(double offset) throws Exception {
            NowPlayingVerifierTests.tick(verifier, r, at + offset);
        }
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Repeated completion notice cannot create continuous verification polling",
                () -> {
                    Rig x = new Rig(r);
                    x.settle();
                    x.tick(130);
                    x.tick(145);
                    x.tick(160);
                    int calls = x.remote.calls;
                    x.settle();
                    x.tick(175);
                    x.tick(190);
                    SelfTestRunner.check(
                            calls == 4 && x.remote.calls == calls && r.actions("start") == 1,
                            "Completion notices reset a finished read budget");
                });
        r.test(
                "Failed completion-recheck checkpoint retains its durable notice",
                () -> {
                    Rig x = new Rig(r);
                    x.remote.reply = new Http.Reply(204, "", 60);
                    x.settle();
                    PersistenceTests.reject(r, "kv", "WHEN NEW.key='active'");
                    boolean failed = false;
                    try {
                        x.tick(130);
                    } catch (android.database.SQLException expected) {
                        failed = true;
                    } finally {
                        r.db.db.execSQL("DROP TRIGGER fixture_reject");
                    }
                    SelfTestRunner.check(
                            failed
                                    && r.db.get(NowPlayingVerifier.COMPLETION_RECHECK) != null
                                    && NowPlayingVerifierTests.state(r)
                                            .optString("phase")
                                            .equals("confirmed"),
                            "Failed recheck lost its completion notice or advanced its durable state");
                    x.tick(145);
                    x.tick(160);
                    x.tick(175);
                    x.tick(180);
                    SelfTestRunner.check(
                            r.actions("start") == 2 && r.actions("stop") == 1,
                            "Retry lost the bounded recovery or repeated watched history");
                });

        r.test(
                "Late reconciled completion rechecks the next item's missing Now Playing",
                () -> {
                    Rig x = new Rig(r);
                    x.remote.reply = new Http.Reply(204, "", 60);
                    x.settle();
                    x.tick(130);
                    x.tick(145);
                    x.tick(160);
                    x.tick(165);
                    SelfTestRunner.check(
                            r.actions("start") == 2 && r.actions("stop") == 1,
                            "Late old completion left the already-confirmed next item blank");
                    SelfTestRunner.check(
                            NowPlayingVerifierTests.state(r).optInt("repairs") == 1
                                    && x.remote.calls == 4,
                            "Completion recovery bypassed its bounded read/repair path");
                });
        r.test(
                "Late completion recheck cannot overwrite a different current player",
                () -> {
                    Rig x = new Rig(r);
                    x.remote.playing("episode", 3);
                    x.settle();
                    x.tick(130);
                    x.tick(145);
                    x.tick(160);
                    SelfTestRunner.check(
                            r.actions("start") == 1 && x.remote.calls == 3,
                            "Completion recheck was missing or overwrote another player");
                });
        r.test(
                "Late completion recheck cannot restart paused playback",
                () -> {
                    Rig x = new Rig(r);
                    x.remote.reply = new Http.Reply(204, "", 60);
                    x.settle();
                    r.engine.active.put("state", "PAUSED").put("last_action", "pause");
                    x.verifier.tick(r.engine, "paused", true, x.at + 130);
                    x.verifier.tick(r.engine, "paused", true, x.at + 160);
                    SelfTestRunner.check(
                            r.actions("start") == 1 && x.remote.calls == 2,
                            "Paused player was resurrected by completion recovery");
                });
    }
}
