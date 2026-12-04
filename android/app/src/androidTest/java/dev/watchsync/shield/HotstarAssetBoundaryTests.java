package dev.watchsync.shield;

import org.json.JSONObject;

/** Different unbound assets may end a known viewing, never identify a new title. */
final class HotstarAssetBoundaryTests {
    static HotstarSource source(SelfTestRunner r) {
        return new HotstarSource(
                null,
                new HotstarIdentity(
                        r.db,
                        id -> {
                            throw new AssertionError("Opaque asset triggered a catalog guess");
                        }));
    }

    static void prior(SelfTestRunner r, double now) throws Exception {
        r.fresh();
        HotstarSource source = source(r);
        for (int i = 0; i < 2; i++)
            r.engine.observe(
                    source.local(LocalPlaybackTests.row().put("time", now - 15 + i * 5)),
                    r.mapping("87654321"));
        r.engine.standby();
        r.engine = new Engine(r.db);
    }

    static JSONObject next(double now) throws Exception {
        return LocalPlaybackTests.row()
                .put("time", now)
                .put("raw_position", 5)
                .put("duration", 120)
                .put("title", "S1 E2 Next")
                .put("uri", HotstarIdentityTests.ASSET14);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar unknown successor completes only the known qualified item after restart",
                () -> {
                    double now = Store.now();
                    prior(r, now);
                    double coverage = r.engine.coverage();
                    HotstarSource source = source(r);
                    for (int i = 0; i < 2; i++) {
                        JSONObject held =
                                source.local(next(now + i * 5).put("raw_position", 5 + i * 5));
                        SelfTestRunner.check(
                                "IDENTITY_HOLD".equals(held.optString("state"))
                                        && held.optString("provider_id").isEmpty()
                                        && !held.toString().contains(".mpd"),
                                "Unknown successor was identified or its URI retained");
                        r.engine.observe(held, null);
                        if (i == 0)
                            SelfTestRunner.check(
                                    r.actions("stop") == 0,
                                    "One opaque-asset observation completed the prior viewing");
                    }
                    SelfTestRunner.check(
                            r.actions("stop") == 1
                                    && r.actions("start") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.progress() == 95
                                    && r.engine.coverage() == coverage,
                            "Known completion still depended on the unknown successor ID");
                    r.engine = new Engine(r.db);
                    r.engine.observe(source.local(next(now + 10)), null);
                    SelfTestRunner.check(
                            r.actions("stop") == 1,
                            "Repeated unknown successor duplicated old completion");
                });
        r.test(
                "Hotstar opaque-asset boundary rejects conflicting partial ad and same-item"
                        + " evidence",
                () -> {
                    for (String invalid :
                            new String[] {
                                "partial",
                                "same_episode",
                                "same_runtime",
                                "ad",
                                "nonseekable",
                                "paused",
                                "stale",
                                "origin",
                                "bound_conflict",
                                "old_source"
                            }) {
                        double now = Store.now();
                        prior(r, now);
                        HotstarSource source = source(r);
                        if ("partial".equals(invalid)) r.engine.active.put("position", 84.99);
                        if ("old_source".equals(invalid)) r.engine.active.put("source", "unknown");
                        if ("bound_conflict".equals(invalid)) HotstarIdentityTests.bound(r, 14);
                        for (int i = 0; i < 2; i++) {
                            JSONObject raw = next(now + i * 5);
                            if ("same_episode".equals(invalid))
                                raw.put("title", "S1 E1 Other label");
                            if ("same_runtime".equals(invalid)) raw.put("duration", 100);
                            if ("ad".equals(invalid)) raw.put("ad_break", true);
                            if ("nonseekable".equals(invalid)) raw.put("seek_available", false);
                            if ("paused".equals(invalid)) raw.put("state_code", 2);
                            if ("stale".equals(invalid)) raw.put("time", now - 40 + i * 5);
                            if ("origin".equals(invalid))
                                raw.put("uri", "https://untrusted.invalid/item.mpd");
                            r.engine.observe(source.local(raw), null);
                        }
                        SelfTestRunner.check(
                                r.actions("stop") == 0,
                                "Invalid opaque-asset boundary completed: " + invalid);
                    }
                });
    }
}
