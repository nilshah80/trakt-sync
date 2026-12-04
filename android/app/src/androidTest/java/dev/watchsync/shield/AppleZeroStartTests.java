package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Signed zero events plus original device clocks; no real account or playback access. */
final class AppleZeroStartTests {
    static JSONObject row() throws Exception {
        return AppleTVTests.meta()
                .put("duration", 3224)
                .put("bookmark", 0)
                .put("asset_duration", 3449)
                .put("engaged_at", 1023)
                .put("account_read_at", 1100)
                .put("account_event_bound", true)
                .put("reader_package", "dev.watchsync.shield")
                .put("content_cursor_pending", true)
                .put("account_completed", false);
    }

    static JSONObject local(double at) throws Exception {
        return AppleTVTests.local(at, at - 1000, "PLAYING")
                .put("app", "Apple TV")
                .put("duration", 3224)
                .put("elapsed_realtime_ms", at * 1000);
    }

    static JSONObject anchor(double at) throws Exception {
        return new JSONObject()
                .put("package", AppleTVSource.PACKAGE)
                .put("state", "PLAYING")
                .put("position", 20)
                .put("speed", 1)
                .put("updated_elapsed_ms", 1020000)
                .put("anchor_at", 1020)
                .put("read_at", at);
    }

    static JSONObject select(JSONObject row, JSONObject local, JSONObject anchor, double boundary)
            throws Exception {
        return AppleResumeAnchor.zeroStart(new JSONArray().put(row), local, anchor, boundary);
    }

    static JSONObject mapping() throws Exception {
        return AppleResumeAnchorTests.mapping()
                .put("duration", 3224)
                .put("apple_tv_metadata", row());
    }

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static AppleTVSource acquire(SelfTestRunner r) throws Exception {
        r.fresh();
        AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
        s.rows = new JSONArray();
        check(
                s.observeLocal(local(1100), new JSONArray().put(row()), null, anchor(1100))
                        .getString("state")
                        .equals("IDENTITY_HOLD"),
                "One frame acquired identity");
        check(
                s.observeLocal(local(1105), new JSONArray().put(row()), null, anchor(1105))
                        .getString("state")
                        .equals("PLAYING"),
                "Zero start did not acquire");
        return s;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple delayed startup accepts a reaffirmed original timeline and conservative 85"
                        + " percent padding",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    source.rows = new JSONArray();
                    source.zeroBoundaryAt = source.lastBoundaryAt = 1037;
                    source.previous = local(1145).put("duration", 2317);
                    JSONObject event =
                            row().put("duration", 2317)
                                    .put("asset_duration", 2549)
                                    .put("engaged_at", 1029)
                                    .put("account_read_at", 1150);
                    JSONObject original =
                            anchor(1150)
                                    .put("position", 124)
                                    .put("anchor_at", 1124)
                                    .put("updated_elapsed_ms", 1124000);
                    check(
                            source.observeLocal(
                                            local(1150).put("duration", 2317),
                                            new JSONArray().put(event),
                                            null,
                                            original)
                                    .optString("state")
                                    .equals("IDENTITY_HOLD"),
                            "One original-anchor sample acquired a startup identity");
                    JSONObject p =
                            source.observeLocal(
                                    local(1155).put("duration", 2317),
                                    new JSONArray().put(event),
                                    null,
                                    new JSONObject(original.toString()).put("read_at", 1155));
                    check(
                            "PLAYING".equals(p.optString("state"))
                                    && p.optBoolean("progress_is_lower_bound")
                                    && p.getJSONObject("apple_tv_metadata")
                                                    .getDouble("content_offset_upper_bound")
                                            == 239,
                            "Published startup correction or previous-policy padding still blocked"
                                    + " identity");
                    JSONObject verified = p.getJSONObject("apple_tv_metadata");
                    for (double raw : new double[] {0, 500, 2317})
                        for (double prefix : new double[] {0, 116, 232})
                            for (double jitter : new double[] {-5, 0, 5}) {
                                double minimum =
                                        source.point(
                                                        local(1155)
                                                                .put("duration", 2317)
                                                                .put(
                                                                        "position",
                                                                        Math.max(0, raw + jitter)),
                                                        verified)
                                                .getDouble("position");
                                double actual = Math.min(2317, Math.max(0, raw - prefix));
                                check(
                                        minimum <= actual,
                                        "Reaffirmed startup overstated content progress");
                            }
                    double end =
                            source.point(
                                            local(1155).put("duration", 2317).put("position", 2317),
                                            verified)
                                    .getDouble("position");
                    check(
                            end >= 2317 * Engine.WATCHED_FRACTION && end < 2317,
                            "Conservative startup cannot qualify at the current watched policy");
                });
        r.test(
                "Apple reaffirmed startup still rejects old anchors real seeks stale proof and"
                        + " excess padding",
                () -> {
                    for (String invalid :
                            new String[] {
                                "old_anchor",
                                "forward",
                                "rewind",
                                "stale",
                                "excess_padding",
                                "event_lag"
                            }) {
                        JSONObject event =
                                row().put("duration", 2317)
                                        .put("asset_duration", 2549)
                                        .put("engaged_at", 1029)
                                        .put("account_read_at", 1150);
                        JSONObject l = local(1150).put("duration", 2317);
                        JSONObject a =
                                anchor(1150)
                                        .put("position", 124)
                                        .put("anchor_at", 1124)
                                        .put("updated_elapsed_ms", 1124000);
                        if ("old_anchor".equals(invalid)) a = anchor(1150);
                        if ("forward".equals(invalid)) {
                            a.put("position", 224);
                            l.put("position", 250);
                        }
                        if ("rewind".equals(invalid)) {
                            a.put("position", 24);
                            l.put("position", 50);
                        }
                        if ("stale".equals(invalid)) a.put("read_at", 1120);
                        if ("excess_padding".equals(invalid)) event.put("asset_duration", 2700);
                        if ("event_lag".equals(invalid)) event.put("engaged_at", 1040);
                        check(
                                select(event, l, a, 1037) == null,
                                "Unsafe startup proof accepted: " + invalid);
                    }
                });
        r.test(
                "Apple calibrated event continuity follows the raw signed timestamp",
                () -> {
                    JSONObject
                            a =
                                    row().put("zero_start_verified", true)
                                            .put("source_event_at", 1029)
                                            .put("server_clock_offset_seconds", 6)
                                            .put("server_clock_measured_at", 1100)
                                            .put("event_time_basis", "https_response_date"),
                            b =
                                    new JSONObject(a.toString())
                                            .put("engaged_at", 1022.5)
                                            .put("server_clock_offset_seconds", 6.5);
                    check(
                            AppleAccountBridge.sameZeroEvent(a, b),
                            "Clock-sample jitter changed the signed initial event");
                });
        r.test(
                "Apple new server event cannot hide behind an equal normalized time",
                () -> {
                    JSONObject
                            a =
                                    row().put("source_event_at", 1029)
                                            .put("server_clock_offset_seconds", 6)
                                            .put("server_clock_measured_at", 1100)
                                            .put("event_time_basis", "https_response_date"),
                            b =
                                    new JSONObject(a.toString())
                                            .put("source_event_at", 1030)
                                            .put("server_clock_offset_seconds", 7);
                    check(
                            !AppleAccountBridge.sameEventTime(a, b),
                            "A changed event timestamp was mistaken for clock calibration");
                });
        r.test(
                "Apple calibrated continuity rejects stale malformed or untrusted clock evidence",
                () -> {
                    JSONObject a =
                            row().put("source_event_at", 1029)
                                    .put("server_clock_offset_seconds", 6)
                                    .put("server_clock_measured_at", 1100)
                                    .put("event_time_basis", "https_response_date");
                    for (String kind : new String[] {"source", "time", "bound", "stale"}) {
                        JSONObject b = new JSONObject(a.toString());
                        if (kind.equals("source")) b.put("event_time_basis", "other");
                        if (kind.equals("time")) b.put("engaged_at", 1024);
                        if (kind.equals("bound")) b.put("server_clock_offset_seconds", 301);
                        if (kind.equals("stale")) b.put("server_clock_measured_at", 1000);
                        check(
                                !AppleAccountBridge.sameEventTime(a, b),
                                "Bad calibration renewed an event: " + kind);
                    }
                });
        r.test(
                "Apple accepted zero event remains playing across a fresh clock calibration",
                () -> {
                    AppleTVSource s = acquire(r);
                    s.programme
                            .getJSONObject("apple_tv_metadata")
                            .put("source_event_at", 1029)
                            .put("server_clock_offset_seconds", 6)
                            .put("server_clock_measured_at", 1100)
                            .put("event_time_basis", "https_response_date");
                    JSONObject next =
                            row().put("engaged_at", 1022.5)
                                    .put("source_event_at", 1029)
                                    .put("server_clock_offset_seconds", 6.5)
                                    .put("server_clock_measured_at", 1110)
                                    .put("account_read_at", 1110)
                                    .put("event_time_basis", "https_response_date");
                    check(
                            s.observeLocal(
                                            local(1110),
                                            new JSONArray().put(next),
                                            null,
                                            anchor(1110))
                                    .getString("state")
                                    .equals("PLAYING"),
                            "A harmless UTC calibration paused the same known viewing");
                });
        r.test(
                "Apple signed clock uses current projected Android position rather than a leading"
                        + " Cast sample",
                () -> {
                    check(
                            PlaybackClocks.matchedLocal(1434.372, 89, 1431.4) == 1431.4,
                            "Cast position replaced the original Android observation");
                });
        r.test(
                "Apple advancing raw Android position is not projected twice",
                () -> {
                    check(
                            PlaybackClocks.matchedLocal(200, 200, 228) == 200,
                            "Already-advancing Android clock was double projected");
                });
        r.test(
                "Apple corroborated local clock rejects invalid or disagreeing samples",
                () -> {
                    check(
                            Double.isNaN(PlaybackClocks.matchedLocal(300, 200, 228))
                                    && Double.isNaN(
                                            PlaybackClocks.matchedLocal(Double.NaN, 200, 228))
                                    && Double.isNaN(PlaybackClocks.matchedLocal(200, -1, 200)),
                            "Invalid Cast/local pair accepted");
                });
        r.test(
                "Apple precise signed event agrees with the paired Android observation time",
                () -> {
                    JSONObject m =
                            row().put("duration", 2529)
                                    .put("asset_duration", 2718)
                                    .put("bookmark", 1201)
                                    .put("content_bookmark", 1112)
                                    .put("clock_offset", 89)
                                    .put("engaged_at", 4719.924)
                                    .put("account_read_at", 4950);
                    m.remove("content_cursor_pending");
                    JSONObject l =
                            local(4950)
                                    .put("duration", 2529)
                                    .put(
                                            "position",
                                            PlaybackClocks.matchedLocal(1434.372, 89, 1431.4));
                    check(
                            AppleAccountBridge.clockAgrees(m, l)
                                    && !AppleAccountBridge.clockAgrees(
                                            m,
                                            new JSONObject(l.toString())
                                                    .put("position", 1434.372)
                                                    .put("time", 4947.5)),
                            "Mixed-time Cast pair still blocks a valid signed bookmark");
                });
        r.test(
                "Apple current original-state proof survives the Cast polling delay",
                () -> {
                    JSONObject l =
                            local(1100).put("position", PlaybackClocks.matchedLocal(104, 20, 100));
                    check(
                            AppleResumeAnchor.live(anchor(1100), l)
                                    && !AppleResumeAnchor.live(
                                            anchor(1100),
                                            new JSONObject(l.toString()).put("time", 1097)),
                            "Original proof still uses the older Cast timestamp");
                });
        r.test(
                "Apple delayed zero-start acquisition survives a continuous observation gap",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.previous = local(1050);
                    s.acquisitionStarted = true;
                    check(
                            s.observeLocal(
                                                    local(1100),
                                                    new JSONArray().put(row()),
                                                    null,
                                                    anchor(1100))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.lastBoundaryAt == 1085
                                    && s.zeroBoundaryAt == 0,
                            "Gap lost strict general boundary or acquired on one frame");
                    check(
                            s.observeLocal(
                                            local(1105),
                                            new JSONArray().put(row().put("account_read_at", 1105)),
                                            null,
                                            anchor(1105))
                                    .getString("state")
                                    .equals("PLAYING"),
                            "Continuous gap permanently blocked original zero-start proof");
                });
        r.test(
                "Apple continuous gap cannot directly retain an identity without fresh original"
                        + " proof",
                () -> {
                    AppleTVSource s = acquire(r);
                    JSONObject p =
                            s.observeLocal(
                                    local(1200),
                                    new JSONArray().put(row().put("account_read_at", 1200)),
                                    null,
                                    null);
                    check(
                            p.getString("state").equals("IDENTITY_HOLD")
                                    && s.programme == null
                                    && s.lastBoundaryAt == 1185,
                            "Gap retained a stale programme without original proof");
                });
        r.test(
                "Apple real seek after a gap still rejects the old initial event",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.previous = local(1050);
                    JSONObject l = local(1100).put("position", 150),
                            a = anchor(1100).put("position", 70).put("anchor_at", 1020);
                    check(
                            s.observeLocal(l, new JSONArray().put(row()), null, a)
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.zeroBoundaryAt == 1085,
                            "Seek crossed the zero-start identity boundary");
                });
        r.test(
                "Apple gap classification requires unchanged session duration states and clocks",
                () -> {
                    for (String kind :
                            new String[] {
                                "session",
                                "duration",
                                "paused",
                                "speed",
                                "elapsed",
                                "cast",
                                "position",
                                "long",
                                "missing"
                            }) {
                        JSONObject before = local(1050), after = local(1100);
                        if (kind.equals("session")) after.put("session_id", "different");
                        if (kind.equals("duration")) after.put("duration", 3227);
                        if (kind.equals("paused")) before.put("state", "PAUSED");
                        if (kind.equals("speed")) after.put("speed", 2);
                        if (kind.equals("elapsed")) after.put("elapsed_realtime_ms", 1103000);
                        if (kind.equals("cast")) after.put("cast_session_id", "changed");
                        if (kind.equals("position")) after.put("position", 110);
                        if (kind.equals("long")) after = local(2900);
                        if (kind.equals("missing")) before.remove("elapsed_realtime_ms");
                        check(
                                !AppleTVSource.continuousGap(before, after),
                                "Unverified gap accepted: " + kind);
                    }
                });
        r.test(
                "Apple precise old bookmark cannot use the zero-start gap exception",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.previous = local(1050);
                    JSONObject exact =
                            row().put("bookmark", 23)
                                    .put("content_bookmark", 23)
                                    .put("clock_offset", 0);
                    exact.remove("content_cursor_pending");
                    check(
                            s.observeLocal(
                                                    local(1100),
                                                    new JSONArray().put(exact),
                                                    null,
                                                    anchor(1100))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.programme == null,
                            "Precise bookmark bypassed the ordinary acquisition boundary");
                });
        r.test(
                "Apple zero-start recovery preserves preceding real boundaries across later gaps",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.zeroBoundaryAt = s.lastBoundaryAt = 1040;
                    s.previous = local(1050);
                    check(
                            s.observeLocal(
                                                    local(1100),
                                                    new JSONArray().put(row()),
                                                    null,
                                                    anchor(1100))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && s.zeroBoundaryAt == 1040,
                            "Observation gap erased a prior real seek boundary");
                });
        r.test(
                "Apple bound zero start permits a delayed initial event",
                () -> {
                    JSONObject m = select(row(), local(1100), anchor(1100), 0);
                    check(
                            m != null
                                    && m.getBoolean("zero_start_verified")
                                    && m.getDouble("initial_event_lag_seconds") == 23
                                    && m.getDouble("content_offset_upper_bound") == 232
                                    && !m.has("clock_offset")
                                    && !m.has("content_bookmark"),
                            "Missing cursor was guessed or valid start rejected");
                });
        r.test(
                "Apple original zero-start proof rejects wrong or old origins",
                () -> {
                    check(
                            select(row().put("engaged_at", 1040), local(1100), anchor(1100), 0)
                                            == null
                                    && select(
                                                    row().put("engaged_at", 990),
                                                    local(1100),
                                                    anchor(1100),
                                                    0)
                                            == null
                                    && select(row(), local(1100), anchor(1100), 1031) == null,
                            "Unrelated event crossed start/boundary window");
                });
        r.test(
                "Apple zero-start proof rejects stale reads wrong runtime and missing identity",
                () -> {
                    for (JSONObject m :
                            new JSONObject[] {
                                row().put("account_read_at", 900),
                                row().put("reader_package", "other"),
                                row().put("duration", 3333),
                                row().put("episode_id", "bad"),
                                row().put("account_completed", true),
                                row().put("bookmark", 1)
                            })
                        check(
                                select(m, local(1100), anchor(1100), 0) == null,
                                "Untrusted zero event accepted");
                });
        r.test(
                "Apple unbounded padding or invented precise cursors cannot use zero start",
                () -> {
                    for (JSONObject m :
                            new JSONObject[] {
                                row().put("asset_duration", 4000),
                                row().put("asset_duration", 3200),
                                row().put("clock_offset", 0),
                                row().put("content_bookmark", 0)
                            })
                        check(
                                select(m, local(1100), anchor(1100), 0) == null,
                                "Unbounded or fake precise clock accepted");
                });
        r.test(
                "Apple zero start requires agreeing original local clocks and playing speed",
                () -> {
                    check(
                            select(row(), local(1100).put("position", 150), anchor(1100), 0) == null
                                    && select(
                                                    row(),
                                                    local(1100).put("state", "PAUSED"),
                                                    anchor(1100),
                                                    0)
                                            == null
                                    && select(row(), local(1100), anchor(1100).put("speed", 2), 0)
                                            == null
                                    && select(row(), local(1100), null, 0) == null,
                            "Clock disagreement acquired identity");
                });
        r.test(
                "Apple ambiguous simultaneous zero events never choose a title",
                () -> {
                    JSONObject other =
                            row().put("episode_id", AppleTVTests.OTHER)
                                    .put("episode", 5)
                                    .put("episode_name", "Other");
                    check(
                            AppleResumeAnchor.zeroStart(
                                            new JSONArray().put(row()).put(other),
                                            local(1100),
                                            anchor(1100),
                                            0)
                                    == null,
                            "Ambiguous zero-start identity selected");
                });
        r.test(
                "Apple mid-view worker recovery can use the original published origin",
                () -> {
                    JSONObject m =
                            select(
                                    row().put("account_read_at", 1900),
                                    local(1900),
                                    anchor(1900)
                                            .put("position", 500)
                                            .put("anchor_at", 1500)
                                            .put("updated_elapsed_ms", 1500000),
                                    0);
                    check(m != null, "Published nonzero anchor lost original start proof");
                });
        r.test(
                "Apple minimum progress never exceeds content for any padding placement",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject m = select(row(), local(1100), anchor(1100), 0);
                    for (int asset = 0; asset <= 3449; asset += 31)
                        for (int prefix = 0; prefix <= 225; prefix += 15)
                            for (int jitter = -5; jitter <= 5; jitter += 5) {
                                double
                                        minimum =
                                                s.point(
                                                                local(1100)
                                                                        .put(
                                                                                "position",
                                                                                Math.min(
                                                                                        3224,
                                                                                        Math.max(
                                                                                                0,
                                                                                                asset
                                                                                                        + jitter))),
                                                                m)
                                                        .getDouble("position"),
                                        actual = Math.min(3224, Math.max(0, asset - prefix));
                                check(
                                        minimum <= actual,
                                        "Minimum overstated real content progress");
                            }
                });
        r.test(
                "Apple zero source confirms twice without controls or TV listings",
                () -> {
                    AppleTVSource s = acquire(r);
                    check(
                            s.programme.optBoolean("progress_is_lower_bound")
                                    && s.programme.getDouble("position") == 0
                                    && s.programme
                                            .getJSONObject("apple_tv_metadata")
                                            .getBoolean("zero_start_verified"),
                            "Cold zero source lacks bounded progress proof");
                });
        r.test(
                "Apple zero-start continuity needs fresh unchanged canonical event",
                () -> {
                    AppleTVSource s = acquire(r);
                    JSONObject p =
                            s.observeLocal(
                                    local(1110),
                                    new JSONArray().put(row().put("account_read_at", 1110)),
                                    null,
                                    anchor(1110));
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getJSONObject("apple_tv_metadata")
                                            .getBoolean("zero_start_verified"),
                            "Fresh same event lost proof");
                    check(
                            !AppleAccountBridge.continuesAccepted(
                                    s.programme,
                                    local(1110),
                                    local(1115),
                                    row().put("engaged_at", 1024)),
                            "Changed initial event renewed proof");
                });
        r.test(
                "Apple precise published cursor replaces minimum progress",
                () -> {
                    AppleTVSource s = acquire(r);
                    JSONObject prior = row().put("account_read_at", 1500);
                    s.programme =
                            s.point(
                                    local(1495),
                                    s.programme
                                            .getJSONObject("apple_tv_metadata")
                                            .put("account_read_at", 1500));
                    s.previous = local(1495);
                    JSONObject exact =
                            row().put("bookmark", 500)
                                    .put("content_bookmark", 386)
                                    .put("clock_offset", 114)
                                    .put("engaged_at", 1500)
                                    .put("account_read_at", 1500);
                    exact.remove("content_cursor_pending");
                    JSONObject p =
                            s.observeLocal(
                                    local(1500), new JSONArray().put(exact), null, anchor(1500));
                    check(
                            p.getDouble("position") == 386
                                    && !p.optBoolean("progress_is_lower_bound"),
                            "Precise cursor did not replace bound");
                });
        r.test(
                "Apple original state projection respects Android's duration clamp",
                () -> {
                    JSONObject a = anchor(4500), l = local(4500).put("position", 3224);
                    check(
                            AppleResumeAnchor.live(a, l)
                                    && select(row().put("account_read_at", 4500), l, a, 0) == null,
                            "Original projection ignored clamp or expired zero event accepted");
                });
        r.test(
                "Unverified pending cursor cannot be converted into a playing point",
                () -> {
                    r.fresh();
                    boolean refused = false;
                    try {
                        new AppleTVSource(r.getTargetContext(), r.db, () -> {})
                                .point(local(1100), row());
                    } catch (SecurityException e) {
                        refused = true;
                    }
                    check(refused, "Unverified zero candidate produced playback");
                });
        r.test(
                "Bounded progress floor causes no fake seek or observed coverage",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject m = select(row(), local(1100), anchor(1100), 0), map = mapping();
                    for (int at = 1100; at <= 1220; at += 5)
                        r.engine.observe(s.point(local(at), m), map);
                    check(
                            r.engine.active.optBoolean("progress_is_lower_bound")
                                    && !r.engine.active.optBoolean("seek_pending")
                                    && r.actions("start") == 1
                                    && r.engine.coverage() == 0
                                    && r.actions("stop") == 0,
                            "Minimum plateau invented a seek, coverage or watched write");
                });
        r.test(
                "Bounded completion still requires minimum eighty-five percent and an end",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject m = select(row(), local(1100), anchor(1100), 0), map = mapping();
                    for (int at = 3700; at <= 3705; at += 5)
                        r.engine.observe(s.point(local(at), m), map);
                    r.engine.finish("partial_switch");
                    check(
                            !r.engine.active.optBoolean("completed") && r.actions("stop") == 0,
                            "Sub-eighty-five minimum created history");
                    r.fresh();
                    s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    for (int at = 4200; at <= 4205; at += 5)
                        r.engine.observe(s.point(local(at), m), map);
                    check(r.actions("stop") == 0, "Playing minimum completed early");
                    r.engine.finish("finished");
                    check(
                            r.engine.active.optBoolean("completed") && r.actions("stop") == 1,
                            "Qualified minimum did not finish");
                });
        r.test(
                "Bounded progress receives expiry protection even with matching runtimes",
                () -> {
                    NowPlayingLeaseTests.setup(r, 2400, Store.now() - 2400, 31);
                    r.engine.active.put("progress_is_lower_bound", true);
                    NowPlayingLeaseTests.Fake f = new NowPlayingLeaseTests.Fake();
                    check(
                            new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && r.actions("stop") == 0
                                    && f.watchingCalls == 1,
                            "Minimum progress could expire before playback");
                });
        r.test(
                "Apple exact padded clock becomes a minimum at Android's duration cap",
                () -> {
                    r.fresh();
                    JSONObject exact =
                            row().put("duration", 3224.5)
                                    .put("bookmark", 3000)
                                    .put("content_bookmark", 2886)
                                    .put("clock_offset", 114);
                    exact.remove("content_cursor_pending");
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = s.point(local(4224).put("position", 3224), exact);
                    check(
                            p.optBoolean("progress_is_lower_bound")
                                    && p.getDouble("position") == 3103
                                    && p.getString("progress_basis")
                                            .equals("android_duration_clamp"),
                            "Capped getter was presented as exact progress");
                });
        r.test(
                "Apple capped clock cannot create a false seek or early completion",
                () -> {
                    r.fresh();
                    JSONObject exact =
                            row().put("bookmark", 3000)
                                    .put("content_bookmark", 2886)
                                    .put("clock_offset", 114);
                    exact.remove("content_cursor_pending");
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    for (int at = 4218; at <= 4223; at += 5)
                        r.engine.observe(s.point(local(at), exact), mapping());
                    for (int at = 4228; at <= 4300; at += 5)
                        r.engine.observe(
                                s.point(local(at).put("position", 3224), exact), mapping());
                    check(
                            !r.engine.active.optBoolean("seek_pending")
                                    && r.actions("start") == 1
                                    && r.actions("stop") == 0
                                    && r.engine.active.optBoolean("progress_is_lower_bound"),
                            "Capped state froze lease recovery or completed while playing");
                });
    }
}
