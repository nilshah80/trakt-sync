package dev.watchsync.shield;

import org.json.JSONObject;

/** Regression for a single FINISHED followed by erased Prime metadata. */
final class PrimeTerminalTests {
    static final String GTI = "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e";

    static JSONObject point(SelfTestRunner r, double time, double pos, String state)
            throws Exception {
        return r.point(time, pos, state, "prime:" + GTI)
                .put("app", "Prime Video")
                .put("prime_gti", GTI)
                .put("source", "native_prime_matching_mediasession_and_pinned_cast");
    }

    static JSONObject map(SelfTestRunner r) throws Exception {
        return r.mapping("prime:" + GTI).put("provider", "prime");
    }

    static void play(SelfTestRunner r, double at, double pos) throws Exception {
        r.fresh();
        r.engine.observe(point(r, at - 5, pos - 5, "PLAYING"), map(r));
        r.engine.observe(point(r, at, pos, "PLAYING"), map(r));
    }

    static void legacyEnd(SelfTestRunner r, double at) throws Exception {
        play(r, at - 5, 95);
        // Persist the exact state left by the old build after its first IDLE.
        JSONObject end = point(r, at, 95, "IDLE");
        r.db.put("last_source", end);
        r.engine.active.put("state", "IDLE").put("position", 95).put("last_seen", at);
        r.db.put("active", r.engine.active);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Prime local ad flag holds progress even when Cast reports content",
                () -> {
                    r.fresh();
                    PrimeSource source = new PrimeSource(r.getTargetContext());
                    JSONObject cast =
                            point(r, Store.now(), 95, "PLAYING")
                                    .put("provider_id", GTI)
                                    .put("seek_available", true);
                    android.media.session.PlaybackState state =
                            new android.media.session.PlaybackState.Builder()
                                    .setState(
                                            android.media.session.PlaybackState.STATE_PLAYING,
                                            95000,
                                            1,
                                            android.os.SystemClock.elapsedRealtime())
                                    .build();
                    android.media.MediaMetadata.Builder metadata =
                            new android.media.MediaMetadata.Builder()
                                    .putString(
                                            android.media.MediaMetadata.METADATA_KEY_MEDIA_ID, GTI)
                                    .putLong(
                                            android.media.MediaMetadata.METADATA_KEY_DURATION,
                                            100000);
                    JSONObject content = source.bind(cast, metadata.build(), state);
                    SelfTestRunner.check(
                            "PLAYING".equals(content.optString("state")),
                            "Coherent content rejected");
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                new JSONObject(content.toString()).put("time", i * 5), map(r));
                    metadata.putLong("android.media.metadata.ADVERTISEMENT", 1);
                    JSONObject ad = source.bind(cast, metadata.build(), state);
                    r.engine.observe(ad, null);
                    SelfTestRunner.check(
                            "AD_HOLD".equals(ad.optString("state"))
                                    && r.actions("pause") == 1
                                    && r.actions("stop") == 0
                                    && !r.engine.active.optBoolean("completed"),
                            "Advertisement became trusted completion");
                });
        r.test(
                "Prime single bound FINISHED completes without another metadata sample",
                () -> {
                    play(r, 10, 95);
                    r.engine.observe(point(r, 15, 95, "IDLE"), null);
                    r.engine.gap(60);
                    SelfTestRunner.check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "One-shot terminal was lost");
                });
        r.test(
                "Prime repeated FINISHED and restart do not duplicate completion",
                () -> {
                    play(r, 10, 95);
                    JSONObject end = point(r, 15, 95, "IDLE");
                    r.db.put("last_source", end);
                    r.engine.observe(end, null);
                    r.engine.observe(end, null);
                    r.engine = new Engine(r.db);
                    r.engine.recoverPrimeFinished();
                    SelfTestRunner.check(r.actions("stop") == 1, "Terminal replay duplicated stop");
                });
        r.test(
                "Prime FINISHED below eighty-five percent remains partial",
                () -> {
                    play(r, 10, 30);
                    r.engine.observe(point(r, 15, 30, "IDLE"), null);
                    SelfTestRunner.check(
                            r.actions("stop") == 0
                                    && r.engine.active.optBoolean("ended")
                                    && !r.engine.active.optBoolean("completed"),
                            "Partial episode marked watched");
                });
        r.test(
                "Prime pause near the end cannot become FINISHED",
                () -> {
                    play(r, 10, 95);
                    r.engine.observe(point(r, 15, 95, "PAUSED"), null);
                    SelfTestRunner.check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("ended"),
                            "Pause created watched history");
                });
        r.test(
                "Prime unconfirmed IDLE still needs two observations",
                () -> {
                    play(r, 10, 95);
                    r.engine.observe(point(r, 15, 95, "IDLE").put("idle_reason", ""), null);
                    SelfTestRunner.check(r.actions("stop") == 0, "Ambiguous idle completed early");
                });
        r.test(
                "Prime missing or ad terminal evidence cannot bypass confirmation",
                () -> {
                    JSONObject p = point(r, 15, 95, "IDLE");
                    SelfTestRunner.check(
                            !PrimeSource.confirmedFinished(
                                            new JSONObject(p.toString()).put("session_id", ""))
                                    && !PrimeSource.confirmedFinished(
                                            new JSONObject(p.toString()).put("ad_break", true))
                                    && !PrimeSource.confirmedFinished(
                                            new JSONObject(p.toString()).put("prime_gti", "wrong"))
                                    && !PrimeSource.confirmedFinished(
                                            new JSONObject(p.toString()).put("source", "other")),
                            "Incomplete terminal accepted");
                });
        r.test(
                "Prime terminal must belong to the remembered Cast session",
                () -> {
                    PrimeSource source = new PrimeSource(null);
                    source.remember(point(r, 10, 95, "PLAYING"));
                    JSONObject cast =
                            point(r, 15, 95, "IDLE")
                                    .put("provider_id", GTI)
                                    .put("session_id", "other");
                    SelfTestRunner.check(
                            !PrimeSource.confirmedFinished(source.terminal(cast)),
                            "Other session finished this episode");
                });
        r.test(
                "Prime hold cannot authorize a terminal observation",
                () -> {
                    PrimeSource source = new PrimeSource(null);
                    source.remember(point(r, 10, 95, "PLAYING"));
                    source.held = true;
                    SelfTestRunner.check(
                            !PrimeSource.confirmedFinished(
                                    source.terminal(
                                            point(r, 15, 95, "IDLE").put("provider_id", GTI))),
                            "Held identity authorized stop");
                });
        r.test(
                "Prime interrupted legacy terminal is recovered once from durable evidence",
                () -> {
                    legacyEnd(r, Store.now() - 300);
                    r.engine = new Engine(r.db);
                    r.engine.recoverPrimeFinished();
                    r.engine = new Engine(r.db);
                    r.engine.recoverPrimeFinished();
                    SelfTestRunner.check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine
                                            .active
                                            .optString("end_reason")
                                            .equals("confirmed_prime_finished_recovered"),
                            "Durable finish recovery failed");
                });
        r.test(
                "Prime recovery rejects a newer playback observation",
                () -> {
                    legacyEnd(r, Store.now() - 300);
                    r.engine.active.put("state", "PLAYING").put("last_seen", Store.now());
                    r.db.put("active", r.engine.active);
                    r.engine.recoverPrimeFinished();
                    SelfTestRunner.check(
                            r.actions("stop") == 0, "Old terminal completed resumed playback");
                });
        r.test(
                "Prime recovery rejects a different stored title or clock",
                () -> {
                    legacyEnd(r, Store.now() - 300);
                    JSONObject end = r.db.get("last_source");
                    r.db.put(
                            "last_source",
                            new JSONObject(end.toString()).put("title", "Other episode"));
                    r.engine.recoverPrimeFinished();
                    r.db.put(
                            "last_source",
                            new JSONObject(end.toString()).put("time", end.getDouble("time") - 5));
                    r.engine.recoverPrimeFinished();
                    SelfTestRunner.check(
                            r.actions("stop") == 0, "Conflicting durable terminal accepted");
                });
        r.test(
                "Prime recovery rejects a newer source hold",
                () -> {
                    legacyEnd(r, Store.now() - 300);
                    r.db.put("last_source", r.db.get("last_source").put("state", "AD_HOLD"));
                    r.engine.recoverPrimeFinished();
                    SelfTestRunner.check(
                            r.actions("stop") == 0, "Source hold replayed as completion");
                });
    }
}
