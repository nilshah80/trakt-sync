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

    static JSONObject mapping(JSONObject point, long id) throws Exception {
        JSONObject m = point.getJSONObject("apple_tv_metadata");
        return new JSONObject()
                .put("provider", "apple_tv")
                .put("provider_id", point.getString("provider_id"))
                .put("cast_title", point.getString("title"))
                .put("trakt_episode_id", id)
                .put("apple_tv_metadata", m)
                .put("duration", m.getDouble("duration"))
                .put("season", m.getInt("season"))
                .put("episode", m.getInt("episode"))
                .put("show", m.getString("series_name"))
                .put("episode_name", m.getString("episode_name"));
    }

    static JSONObject nextMetadata(double at) throws Exception {
        return meta(at).put("episode_id", AppleTVTests.OTHER)
                .put("episode", meta(at).getInt("episode") + 1)
                .put("episode_name", "Successor")
                .put("duration", 1800)
                .put("asset_duration", 1800)
                .put("clock_offset", 0)
                .put("bookmark", 10)
                .put("content_bookmark", 10)
                .put("engaged_at", at);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple credits pause and clamped resume preserve only the guarded end checkpoint",
                () -> {
                    for (String variant :
                            new String[] {"valid", "no_done", "stale", "session", "partial"}) {
                        r.fresh();
                        AppleTVSource s = source(r);
                        if (variant.equals("partial")) s.programme.put("position", 1000);
                        JSONObject old = new JSONObject(s.programme.toString()),
                                map = mapping(old, 2);
                        r.engine.observe(new JSONObject(old.toString()).put("time", 1995), map);
                        r.engine.observe(old, map);
                        double coverage = r.engine.coverage();
                        r.engine.observe(
                                s.observeLocal(local(2010), new JSONArray(), null, anchor(2010)),
                                null);
                        check(
                                s.programme == null
                                        && s.boundaryProgramme != null
                                        && r.actions("stop") == 0,
                                "A credits pause lost the checkpoint or completed without proof");
                        r.engine.observe(
                                s.observeLocal(playing(2020), new JSONArray(), null, anchor(2020)),
                                null);
                        check(
                                s.programme == null
                                        && s.boundaryProgramme != null
                                        && s.seekProgramme == null
                                        && r.actions("stop") == 0,
                                "The clamped resume erased the end checkpoint or accepted progress");
                        JSONObject event = done(2050).put("engaged_at", 2050);
                        if (variant.equals("stale")) event.put("account_read_at", 1900);
                        JSONArray events =
                                variant.equals("no_done")
                                        ? new JSONArray()
                                        : new JSONArray().put(event);
                        for (int i = 0; i < 3; i++) {
                            double at = 2050 + i * 5;
                            JSONObject paused = local(at).put("position", 3092),
                                    clock = anchor(at)
                                            .put("position", 3092)
                                            .put("updated_elapsed_ms", 2050000)
                                            .put("anchor_at", 2050);
                            if (variant.equals("session")) paused.put("session_id", "another");
                            r.engine.observe(s.observeLocal(paused, events, null, clock), map);
                        }
                        check(
                                r.actions("stop") == (variant.equals("valid") ? 1 : 0),
                                "Credits end qualification failed: " + variant);
                        check(
                                r.engine.active.getDouble("position") == old.getDouble("position")
                                        && r.engine.coverage() == coverage,
                                "Retained completion checkpoint inflated progress or coverage");
                        s.close();
                    }
                });
        r.test(
                "Apple Watch Next episode completes on signed done without a successor",
                () -> {
                    for (String variant :
                            new String[] {
                                "valid", "no_done", "stale", "identity", "session", "seek", "anchor"
                            }) {
                        r.fresh();
                        JSONObject known = programme(r);
                        known.put("source", "native_apple_tv_watch_next_and_mediasession");
                        JSONObject metadata = known.getJSONObject("apple_tv_metadata");
                        for (String field :
                                new String[] {
                                    "account_event_bound", "reader_package", "asset_duration",
                                    "content_bookmark", "clock_offset", "account_read_at"
                                }) metadata.remove(field);
                        known.remove("asset_position");
                        JSONObject ended = done(2100), paused = local(2100), clock = anchor(2100);
                        if (variant.equals("no_done")) ended.put("account_completed", false);
                        if (variant.equals("stale")) ended.put("account_read_at", 1900);
                        if (variant.equals("identity")) ended.put("episode_id", AppleTVTests.OTHER);
                        if (variant.equals("session")) paused.put("session_id", "another");
                        if (variant.equals("anchor")) clock.put("anchor_at", 1900);
                        JSONObject result =
                                ApplePlaybackEnd.select(
                                        known,
                                        new JSONArray().put(ended),
                                        paused,
                                        clock,
                                        variant.equals("seek"));
                        check(
                                (result != null) == variant.equals("valid"),
                                "Watch Next done boundary: " + variant);
                        if (variant.equals("valid")) {
                            AppleTVSource source = source(r);
                            source.programme = known;
                            JSONObject map = mapping(known, 2);
                            r.engine.observe(
                                    new JSONObject(known.toString()).put("time", 1995), map);
                            r.engine.observe(known, map);
                            double position = r.engine.active.getDouble("position");
                            for (int i = 0; i < 3; i++) {
                                double at = 2100 + i * 5;
                                r.engine.observe(
                                        source.observeLocal(
                                                local(at),
                                                new JSONArray().put(ended),
                                                null,
                                                anchor(at)),
                                        map);
                            }
                            check(
                                    r.actions("stop") == 1
                                            && r.engine.active.optBoolean("completed")
                                            && r.engine.active.getDouble("position") == position,
                                    "Watch Next end waited for a successor or inflated progress");
                        }
                    }
                });
        r.test(
                "Apple qualified handoff completes before a verified new show stays paused",
                () -> {
                    for (boolean watchNext : new boolean[] {false, true}) {
                        for (String variant :
                                new String[] {
                                    "valid",
                                    "partial",
                                    "ordinary_pause",
                                    "session",
                                    "clock",
                                    "stale",
                                    "origin",
                                    "ambiguous"
                                }) {
                            r.fresh();
                            AppleTVSource s = source(r);
                            if (watchNext)
                                s.programme =
                                        s.point(
                                                playing(2000),
                                                AppleTVTests.meta().put("duration", 2852));
                            if (variant.equals("partial")) s.programme.put("position", 1000);
                            JSONObject old = new JSONObject(s.programme.toString());
                            JSONObject oldMapping = mapping(old, 2);
                            r.engine.observe(
                                    new JSONObject(old.toString()).put("time", 1995), oldMapping);
                            r.engine.observe(old, oldMapping);
                            r.engine.active.put("apple_seek_identity_pending", true);
                            double coverage = r.engine.coverage();
                            JSONObject event =
                                    AppleZeroStartTests.row()
                                            .put("episode_id", AppleTVTests.OTHER)
                                            .put("series_id", "umc.cmc.dddddddddddd")
                                            .put("series_name", "Another Series")
                                            .put("season", 3)
                                            .put("episode", 1)
                                            .put("episode_name", "New Chapter")
                                            .put("duration", 1800)
                                            .put("asset_duration", 1900)
                                            .put("engaged_at", 1999)
                                            .put("account_read_at", 2005);
                            if (variant.equals("stale")) event.put("account_read_at", 1800);
                            if (variant.equals("origin")) event.put("engaged_at", 1900);
                            JSONArray events = new JSONArray().put(event);
                            if (variant.equals("ambiguous"))
                                events.put(
                                        new JSONObject(event.toString())
                                                .put("episode_id", "umc.cmc.eeeeeeeeeeee"));
                            for (int i = 0; i < 4; i++) {
                                double at = 2005 + i * 5;
                                JSONObject local =
                                        local(at).put("duration", 1800).put("position", 6);
                                if (variant.equals("ordinary_pause"))
                                    local.put("duration", 2852).put("position", 2852);
                                if (variant.equals("session")) local.put("session_id", "other");
                                JSONObject anchor =
                                        anchor(at)
                                                .put("position", 6)
                                                .put("updated_elapsed_ms", 2005000)
                                                .put("anchor_at", 2005);
                                if (variant.equals("clock")) anchor.put("position", 20);
                                JSONObject p = s.observeLocal(local, events, null, anchor);
                                r.engine.observe(
                                        p,
                                        "PAUSED".equals(p.optString("state"))
                                                ? mapping(p, 3)
                                                : null);
                            }
                            JSONObject ended = r.db.get("resume:" + old.getString("provider_id"));
                            if (variant.equals("valid")) {
                                check(
                                        r.actions("stop") == 1
                                                && ended != null
                                                && ended.optBoolean("completed")
                                                && ended.optDouble("position")
                                                        == old.optDouble("position")
                                                && ended.optDouble("coverage_percent") == coverage
                                                && r.actions("start") == 1,
                                        "Different-show paused target failed qualified completion"
                                                + " or inflated evidence");
                            } else
                                check(
                                        r.actions("stop") == 0,
                                        "Unsafe paused handoff completed: " + variant);
                        }
                    }
                });
        r.test(
                "Apple verified successor finalizes only the frozen qualified prior after seek"
                        + " expiry",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    JSONObject old = s.programme, oldMapping = mapping(old, 2);
                    r.engine.observe(new JSONObject(old.toString()).put("time", 1995), oldMapping);
                    r.engine.observe(old, oldMapping);
                    JSONObject held =
                            new JSONObject()
                                    .put("app", "Apple TV")
                                    .put("time", 2005)
                                    .put("state", "IDENTITY_HOLD")
                                    .put("same_episode_seek_pending", true)
                                    .put("keep_current_now_playing", true)
                                    .put("retained_provider_id", old.getString("provider_id"));
                    r.engine.observe(held, null);
                    s.beginBoundary(playing(2005).put("position", 2500));
                    s.previous = playing(2130).put("position", 2625);
                    s.seekHold(s.previous);
                    check(s.seekProgramme == null, "Fixture did not expire seek retention");
                    JSONObject metadata = nextMetadata(2135);
                    for (int i = 0; i < 3; i++) {
                        JSONObject local =
                                playing(2135 + i * 5)
                                        .put("duration", 1800)
                                        .put("position", 10 + i * 5);
                        JSONObject p = s.observeLocal(local, new JSONArray().put(metadata), null);
                        r.engine.observe(
                                p, "PLAYING".equals(p.optString("state")) ? mapping(p, 3) : null);
                    }
                    JSONObject ended = r.db.get("resume:" + old.getString("provider_id"));
                    check(
                            r.actions("stop") == 1
                                    && ended.optBoolean("completed")
                                    && ended.getDouble("position") == 2498
                                    && r.engine
                                                    .active
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 3,
                            "Signed successor did not preserve the conservative clamped progress");
                });
        r.test(
                "Apple next-item end proof rejects unqualified or conflicting boundaries",
                () -> {
                    r.fresh();
                    JSONObject old = programme(r),
                            before = playing(2130).put("position", 2800),
                            local = playing(2135).put("duration", 1800).put("position", 10);
                    JSONObject proof = AppleTVSource.handoffBoundary(old, before, local);
                    JSONObject p =
                            new AppleTVSource(r.getTargetContext(), r.db, () -> {})
                                    .point(local, nextMetadata(2135))
                                    .put("apple_previous_boundary", proof);
                    JSONObject active =
                            new JSONObject(old.toString())
                                    .put("mapping", mapping(old, 2))
                                    .put("last_seen", 2000)
                                    .put("started_at", 1995)
                                    .put("apple_seek_identity_pending", true);
                    check(
                            proof != null
                                    && AppleTVSource.confirmedHandoff(active, p, mapping(p, 3)),
                            "Qualified boundary fixture was rejected");
                    JSONObject chained =
                            new JSONObject(old.toString())
                                    .put("apple_previous_boundary", new JSONObject(old.toString()))
                                    .put("unused_payload", "not needed for completion");
                    JSONObject bounded = AppleTVSource.handoffBoundary(chained, before, local);
                    check(
                            bounded != null
                                    && !bounded.has("apple_previous_boundary")
                                    && !bounded.has("unused_payload"),
                            "Successive handoffs accumulated historical checkpoint data");
                    for (String invalid :
                            new String[] {
                                "session",
                                "series",
                                "number",
                                "unsigned",
                                "expired",
                                "future",
                                "inflated",
                                "partial",
                                "runtime",
                                "reused"
                            }) {
                        JSONObject a = new JSONObject(active.toString()),
                                b = new JSONObject(p.toString());
                        switch (invalid) {
                            case "session":
                                b.put("session_id", "other");
                                break;
                            case "series":
                                b.getJSONObject("apple_tv_metadata")
                                        .put("series_id", "umc.cmc.cccccccccccc");
                                break;
                            case "number":
                                b.getJSONObject("apple_tv_metadata").put("episode", 99);
                                break;
                            case "unsigned":
                                b.getJSONObject("apple_tv_metadata")
                                        .put("account_event_bound", false);
                                break;
                            case "expired":
                                b.put("time", 4000);
                                break;
                            case "future":
                                b.getJSONObject("apple_previous_boundary").put("time", 2140);
                                break;
                            case "inflated":
                                b.getJSONObject("apple_previous_boundary").put("position", 2800);
                                break;
                            case "partial":
                                b.getJSONObject("apple_previous_boundary").put("position", 1000);
                                break;
                            case "runtime":
                                b.getJSONObject("apple_previous_boundary")
                                        .put("next_player_duration", 1900);
                                break;
                            case "reused":
                                a.put("started_at", 2140);
                                break;
                        }
                        check(
                                !AppleTVSource.confirmedHandoff(a, b, mapping(p, 3)),
                                "Unsafe successor proof: " + invalid);
                    }
                    check(
                            AppleTVSource.handoffBoundary(
                                                    old,
                                                    new JSONObject(before.toString())
                                                            .put("position", 2500),
                                                    local)
                                            == null
                                    && AppleTVSource.handoffBoundary(
                                                    old,
                                                    before,
                                                    new JSONObject(local.toString())
                                                            .put("duration", 2852))
                                            == null,
                            "Below-threshold content after offset or same-runtime boundary"
                                    + " completed");
                });
        r.test(
                "Apple timeline recovery keeps its verified current ID for account refresh without"
                        + " accepting progress",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    JSONObject original = s.programme.getJSONObject("apple_tv_metadata");
                    JSONObject changed = playing(2010).put("position", 1800);
                    s.beginBoundary(changed);
                    check(
                            s.programme == null && s.seekProgramme != null,
                            "Fixture did not enter guarded same-episode timeline recovery");
                    check(
                            AppleTVSource.contentId(original)
                                    .equals(
                                            AppleTVSource.contentId(
                                                    AppleTVSource.accountMetadata(
                                                            s.programme, null, s.seekProgramme))),
                            "Timeline recovery discarded the canonical ID before the signed read");
                    JSONObject newer =
                            new JSONObject(original.toString())
                                    .put("episode_id", "umc.cmc.bbbbbbbbbbbb");
                    check(
                            AppleTVSource.accountMetadata(null, newer, s.seekProgramme) == newer,
                            "Retained identity hid a newly verified candidate");
                    s.seekHold(playing(2140).put("position", 1930));
                    check(
                            s.seekProgramme == null
                                    && AppleTVSource.accountMetadata(null, null, s.seekProgramme)
                                            == null,
                            "Canonical read hint extended the expired seek retention window");
                });
        r.test(
                "Apple successor discovery can reuse only its unfinished verified persisted target",
                () -> {
                    JSONObject p = programme(r), m = p.getJSONObject("apple_tv_metadata");
                    JSONObject map =
                            new JSONObject()
                                    .put("provider", "apple_tv")
                                    .put("provider_id", p.getString("provider_id"))
                                    .put("apple_tv_metadata", m)
                                    .put("duration", m.getDouble("duration"))
                                    .put("season", m.getInt("season"))
                                    .put("episode", m.getInt("episode"))
                                    .put("show", m.getString("series_name"))
                                    .put("episode_name", m.getString("episode_name"));
                    JSONObject active =
                            new JSONObject(p.toString()).put("mapping", map).put("last_seen", 2000);
                    JSONObject local = playing(3100).put("duration", 1800).put("position", 1100);
                    JSONObject recovered = AppleTVSource.successorCheckpoint(active);
                    check(
                            recovered != null
                                    && !AppleTVSource.successorPrior(
                                                    recovered, local, recovered.getDouble("time"))
                                            .isEmpty(),
                            "Update lost an eligible canonical predecessor discovery hint");
                    JSONObject pending =
                            new JSONObject(active.toString())
                                    .put("apple_seek_identity_pending", true);
                    JSONObject pendingReference = AppleTVSource.successorCheckpoint(pending);
                    check(
                            pendingReference != null
                                    && !AppleTVSource.successorPrior(
                                                    pendingReference,
                                                    local,
                                                    pendingReference.getDouble("time"))
                                            .isEmpty()
                                    && pending.optBoolean("apple_seek_identity_pending"),
                            "Unresolved seek discarded discovery context or accepted progress");
                    for (String invalid : new String[] {"ended", "provider", "catalog_conflict"}) {
                        JSONObject bad = new JSONObject(active.toString());
                        switch (invalid) {
                            case "ended":
                                bad.put("ended", true);
                                break;
                            case "provider":
                                bad.getJSONObject("mapping").put("provider", "other");
                                break;
                            case "catalog_conflict":
                                bad.getJSONObject("mapping").put("season", 99);
                                break;
                        }
                        check(
                                AppleTVSource.successorCheckpoint(bad) == null,
                                "Unsafe persisted successor context: " + invalid);
                    }
                });
        r.test(
                "Apple successor discovery is independent of watched qualification",
                () -> {
                    JSONObject before = programme(r),
                            next = playing(2010).put("duration", 1800).put("position", 60);
                    check(
                            AppleTVSource.successorPrior(before, next, 2005)
                                    .equals(
                                            AppleTVSource.contentId(
                                                    before.getJSONObject("apple_tv_metadata"))),
                            "Verified predecessor lost its successor discovery hint");
                    check(
                            !AppleTVSource.successorPrior(
                                            new JSONObject(before.toString()).put("position", 1000),
                                            next,
                                            2005)
                                    .isEmpty(),
                            "Partial prior blocked independently verified successor discovery");
                    for (String invalid :
                            new String[] {
                                "invalid-position",
                                "same-runtime",
                                "paused",
                                "expired",
                                "future",
                                "ad",
                                "foreign",
                                "late-position"
                            }) {
                        JSONObject p = new JSONObject(before.toString()),
                                l = new JSONObject(next.toString());
                        double boundary = 2005;
                        switch (invalid) {
                            case "invalid-position":
                                p.put("position", -1);
                                break;
                            case "same-runtime":
                                l.put("duration", AppleTVSource.playerDuration(p));
                                break;
                            case "paused":
                                l.put("state", "PAUSED");
                                break;
                            case "expired":
                                boundary = 100;
                                break;
                            case "future":
                                boundary = 2011;
                                break;
                            case "ad":
                                l.put("ad_break", true);
                                break;
                            case "foreign":
                                p.put("source", "unverified");
                                break;
                            case "late-position":
                                l.put("position", 1801);
                                break;
                        }
                        check(
                                AppleTVSource.successorPrior(p, l, boundary).isEmpty(),
                                "Unsafe successor reference: " + invalid);
                    }
                });
        r.test(
                "Apple terminal session loss preserves the recent qualified end checkpoint",
                () -> {
                    r.fresh();
                    AppleTVSource s = source(r);
                    JSONObject p = s.programme;
                    JSONObject map =
                            r.mapping(p.getString("provider_id"))
                                    .put("provider", "apple_tv")
                                    .put("duration", 2852)
                                    .put("cast_title", p.getString("title"));
                    r.engine.observe(new JSONObject(p.toString()).put("time", 1995), map);
                    r.engine.observe(p, map);
                    JSONObject held =
                            s.observeLocal(local(2010), new JSONArray(), null, anchor(2010));
                    r.engine.observe(held, null);
                    r.engine.standby();
                    JSONObject end = s.localTerminal("LOCAL_APPLE_SESSION_REMOVED", 2015);
                    check(
                            end != null
                                    && "IDLE".equals(end.optString("state"))
                                    && end.getDouble("position") == p.getDouble("position")
                                    && ApplePlaybackEnd.ownedTerminal(r.engine.active, end),
                            "Session loss discarded or inflated the last trusted checkpoint");
                    r.engine.observe(end, map);
                    check(
                            ApplePlaybackEnd.mayProbeStandby(r.engine.active, 2010, 2020),
                            "First terminal sample prevented its required confirmation");
                    r.engine.observe(s.localTerminal("LOCAL_APPLE_SESSION_REMOVED", 2020), map);
                    check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Standby terminal duplicated or lost the qualified completion");
                });
        r.test(
                "Apple terminal checkpoint rejects seek conflicts stale clocks and foreign"
                        + " sessions",
                () -> {
                    for (String invalid :
                            new String[] {
                                "ordinary-seek",
                                "stale",
                                "future",
                                "session",
                                "runtime",
                                "ad",
                                "partial"
                            }) {
                        r.fresh();
                        AppleTVSource s = source(r);
                        JSONObject l = local(2010);
                        if (invalid.equals("ordinary-seek")) l.put("position", 1800);
                        s.observeLocal(l, new JSONArray(), null, anchor(2010));
                        check(s.boundaryProgramme != null, "Fixture lost its boundary checkpoint");
                        if (invalid.equals("stale")) s.boundaryProgramme.put("time", 1800);
                        if (invalid.equals("future")) s.boundaryProgramme.put("time", 2020);
                        if (invalid.equals("session")) s.previous.put("session_id", "other");
                        if (invalid.equals("runtime")) s.previous.put("duration", 3000);
                        if (invalid.equals("ad")) s.previous.put("ad_break", true);
                        if (invalid.equals("partial")) s.boundaryProgramme.put("position", 1000);
                        check(
                                s.localTerminal("LOCAL_APPLE_SESSION_REMOVED", 2015) == null,
                                "Uncertain terminal borrowed checkpoint: " + invalid);
                    }
                });
        r.test(
                "Apple standby checks are bounded to a recent owned qualified viewing",
                () -> {
                    r.fresh();
                    JSONObject p = programme(r);
                    JSONObject map =
                            r.mapping(p.getString("provider_id"))
                                    .put("provider", "apple_tv")
                                    .put("duration", 2852)
                                    .put("cast_title", p.getString("title"));
                    r.engine.observe(new JSONObject(p.toString()).put("time", 1995), map);
                    r.engine.observe(p, map);
                    JSONObject active = r.engine.active;
                    check(
                            ApplePlaybackEnd.mayProbeStandby(
                                    new JSONObject(active.toString())
                                            .put(
                                                    "source",
                                                    "native_apple_tv_watch_next_and_mediasession"),
                                    2010,
                                    2010),
                            "Qualified Watch Next end was not checked during standby handoff");
                    check(
                            ApplePlaybackEnd.mayProbeStandby(active, 2010, 2010)
                                    && ApplePlaybackEnd.mayProbeStandby(active, 2010, 2069)
                                    && !ApplePlaybackEnd.mayProbeStandby(active, 2010, 2070)
                                    && !ApplePlaybackEnd.mayProbeStandby(active, 2010, 2009)
                                    && !ApplePlaybackEnd.mayProbeStandby(active, 0, 2010),
                            "Standby drain window was absent or unbounded");
                    for (String invalid :
                            new String[] {"ended", "seek", "partial", "stale", "other-provider"}) {
                        JSONObject bad = new JSONObject(active.toString());
                        if (invalid.equals("ended")) bad.put("ended", true);
                        if (invalid.equals("seek")) bad.put("apple_seek_identity_pending", true);
                        if (invalid.equals("partial")) bad.put("position", 1000);
                        if (invalid.equals("stale")) bad.put("last_seen", 1800);
                        if (invalid.equals("other-provider"))
                            bad.getJSONObject("mapping").put("provider", "prime");
                        check(
                                !ApplePlaybackEnd.mayProbeStandby(bad, 2010, 2010),
                                "Standby probe escaped ownership: " + invalid);
                    }
                    JSONObject paused = new JSONObject(p.toString()).put("state", "PAUSED");
                    check(
                            !ApplePlaybackEnd.ownedTerminal(active, paused),
                            "An ordinary pause became a terminal");
                    JSONObject other =
                            new JSONObject(p.toString())
                                    .put("state", "IDLE")
                                    .put("provider_id", "other");
                    check(
                            !ApplePlaybackEnd.ownedTerminal(active, other),
                            "Another episode's terminal ended the active viewing");
                });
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
