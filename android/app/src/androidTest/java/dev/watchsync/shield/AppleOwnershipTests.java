package dev.watchsync.shield;

import android.media.session.MediaSession;

import org.json.JSONArray;
import org.json.JSONObject;

/** Ownership and optional-record failures, with synthetic metadata and no account requests. */
final class AppleOwnershipTests {
    static void check(boolean value, String why) {
        SelfTestRunner.check(value, why);
    }

    static AppleTVSource source(SelfTestRunner r) throws Exception {
        r.fresh();
        return new AppleTVSource(r.getTargetContext(), r.db, () -> {});
    }

    static JSONObject at(double time, double position, String state) throws Exception {
        return AppleAccountTests.local()
                .put("app", "Apple TV")
                .put("time", time)
                .put("position", position)
                .put("state", state)
                .put("speed", "PLAYING".equals(state) ? 1 : 0);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple repeated forward and rewind recover without bookmark changes or controls",
                () -> {
                    for (String origin :
                            new String[] {"signed", "watch_next_forward", "watch_next_reverse"}) {
                        boolean watchNext = !origin.equals("signed");
                        AppleTVSource source = source(r);
                        if (watchNext)
                            source.rows.put(
                                    AppleTVTests.meta().put("duration", 3577).put("bookmark", 900));
                        JSONObject mapping =
                                r.mapping("apple_tv:" + AppleTVTests.EP)
                                        .put("provider", "apple_tv")
                                        .put("cast_title", "S2 E4 Test Episode")
                                        .put("duration", 3577);
                        for (int i = 0; i < 3; i++) {
                            JSONObject p =
                                    source.observeLocal(
                                            at(1020 + i * 5, 920 + i * 5, "PLAYING")
                                                    .put(
                                                            "elapsed_realtime_ms",
                                                            (1020 + i * 5) * 1000),
                                            watchNext
                                                    ? new JSONArray()
                                                    : new JSONArray()
                                                            .put(AppleAccountTests.metadata()),
                                            null);
                            r.engine.observe(
                                    p, "PLAYING".equals(p.optString("state")) ? mapping : null);
                        }
                        SelfTestRunner.check(
                                r.actions("start") == 1
                                        && "start".equals(r.engine.active.optString("last_action")),
                                "Fixture did not establish an accepted Trakt start");
                        double time = 1035;
                        for (double position :
                                origin.equals("watch_next_reverse")
                                        ? new double[] {870, 970, 1130, 1000}
                                        : new double[] {970, 870, 1130, 1000}) {
                            JSONObject old =
                                    AppleAccountTests.metadata().put("account_read_at", time);
                            if (watchNext)
                                old.put("event_time_basis", "https_response_date")
                                        .put("source_event_at", 1000)
                                        .put("engaged_at", 999.375)
                                        .put("server_clock_offset_seconds", .625)
                                        .put("server_clock_measured_at", time);
                            JSONObject local =
                                    at(time, position, "PLAYING")
                                            .put("elapsed_realtime_ms", time * 1000);
                            JSONObject held =
                                    source.observeLocal(local, new JSONArray().put(old), null);
                            r.engine.observe(held, null);
                            SelfTestRunner.check(
                                    held.optBoolean("keep_current_now_playing"),
                                    "Seek cleared Now Playing");
                            double anchorAt = time;
                            for (int i = 1; i <= 2; i++) {
                                double at = time + i * 5;
                                local =
                                        at(at, position + i * 5, "PLAYING")
                                                .put("elapsed_realtime_ms", at * 1000);
                                JSONObject anchor =
                                        new JSONObject()
                                                .put("package", AppleTVSource.PACKAGE)
                                                .put("state", "PLAYING")
                                                .put("position", position)
                                                .put("speed", 1)
                                                .put("updated_elapsed_ms", anchorAt * 1000)
                                                .put("anchor_at", anchorAt)
                                                .put("read_at", at);
                                JSONObject p =
                                        source.observeLocal(
                                                local,
                                                new JSONArray().put(old.put("account_read_at", at)),
                                                null,
                                                anchor);
                                r.engine.observe(
                                        p, "PLAYING".equals(p.optString("state")) ? mapping : null);
                                if (i == 2)
                                    SelfTestRunner.check(
                                            "PLAYING".equals(p.optString("state"))
                                                    && Math.abs(
                                                                    p.optDouble("position")
                                                                            - (position + 10 - 46))
                                                            < .001
                                                    && p.getJSONObject("apple_tv_metadata")
                                                            .optBoolean("seek_anchor_verified"),
                                            "Fresh local seek anchor did not recover "
                                                    + origin
                                                    + " checkpoint");
                            }
                            time += 15;
                        }
                        SelfTestRunner.check(
                                r.actions("pause") == 0
                                        && r.actions("stop") == 0
                                        && !r.engine.active.optBoolean(
                                                "apple_seek_identity_pending"),
                                "Unassisted seeks paused or completed the viewing");
                    }
                });
        r.test(
                "Apple seek anchors reject stale conflicting paused and changed-session evidence",
                () -> {
                    r.fresh();
                    for (boolean watchNext : new boolean[] {false, true}) {
                        for (String invalid :
                                new String[] {
                                    "old_anchor",
                                    "stale_anchor",
                                    "clock",
                                    "paused",
                                    "session",
                                    "runtime",
                                    "changed_cursor",
                                    "conflict",
                                    "stale_account",
                                    "future_account",
                                    "changed_bookmark",
                                    "changed_record_time",
                                    "oversized_asset",
                                    "incomplete_cursor"
                                }) {
                            JSONObject prior =
                                    watchNext
                                            ? AppleTVTests.meta()
                                                    .put("duration", 3577)
                                                    .put("bookmark", 900)
                                            : AppleAccountTests.metadata();
                            if ("changed_record_time".equals(invalid)) prior.put("engaged_at", 980);
                            JSONObject accepted =
                                    new AppleTVSource(r.getTargetContext(), r.db, () -> {})
                                            .point(at(1025, 925, "PLAYING"), prior);
                            JSONObject previous = at(1040, 975, "PLAYING");
                            JSONObject local =
                                    at(1045, 980, "PLAYING").put("elapsed_realtime_ms", 1045000);
                            JSONObject event =
                                    AppleAccountTests.metadata().put("account_read_at", 1045);
                            JSONObject anchor =
                                    new JSONObject()
                                            .put("package", AppleTVSource.PACKAGE)
                                            .put("state", "PLAYING")
                                            .put("position", 965)
                                            .put("speed", 1)
                                            .put("updated_elapsed_ms", 1030000)
                                            .put("anchor_at", 1030)
                                            .put("read_at", 1045);
                            JSONArray events = new JSONArray().put(event);
                            if ("old_anchor".equals(invalid)) anchor.put("anchor_at", 1020);
                            if ("stale_anchor".equals(invalid)) anchor.put("read_at", 1000);
                            if ("clock".equals(invalid)) anchor.put("position", 500);
                            if ("paused".equals(invalid)) local.put("state", "PAUSED");
                            if ("session".equals(invalid))
                                local.put("session_id", "different-session");
                            if ("runtime".equals(invalid)) local.put("duration", 3000);
                            if ("changed_cursor".equals(invalid)) event.put("clock_offset", 60);
                            if ("conflict".equals(invalid))
                                events.put(
                                        new JSONObject(event.toString())
                                                .put("episode_id", AppleTVTests.OTHER)
                                                .put("episode_name", "Other"));
                            if ("stale_account".equals(invalid)) event.put("account_read_at", 900);
                            if ("future_account".equals(invalid))
                                event.put("account_read_at", 1050);
                            if ("changed_bookmark".equals(invalid))
                                event.put("bookmark", 910).put("content_bookmark", 864);
                            if ("oversized_asset".equals(invalid))
                                event.put("asset_duration", 9000);
                            if ("incomplete_cursor".equals(invalid))
                                event.remove("content_bookmark");
                            SelfTestRunner.check(
                                    AppleResumeAnchor.seek(
                                                    accepted, previous, local, events, anchor, 1030)
                                            == null,
                                    "Invalid seek proof accepted: " + invalid);
                        }
                    }
                });
        r.test(
                "Apple exclusive ownership requires one live or retained session and no competing"
                        + " player",
                () -> {
                    AppleTVSource source = source(r);
                    check(
                            source.updateLocalOwnership(1, 3, false, false),
                            "New local Apple playback was masked");
                    for (int state : new int[] {2, 4, 5, 6, 8, 9, 10, 11})
                        check(
                                !source.updateLocalOwnership(1, state, false, false)
                                        && source.updateLocalOwnership(1, state, true, false),
                                "Inactive stale or retained playback ownership changed");
                    for (int state : new int[] {0, 1, 7})
                        check(
                                !source.updateLocalOwnership(1, state, true, false),
                                "Dead Apple session acquired ownership");
                    check(
                            !source.updateLocalOwnership(0, 3, false, false)
                                    && !source.updateLocalOwnership(2, 3, true, false)
                                    && !source.updateLocalOwnership(1, 3, true, true),
                            "Missing, ambiguous or competing playback overrode another player");
                });
        r.test(
                "Apple handoff releases retained-token ownership before a later resume",
                () -> {
                    AppleTVSource source = source(r);
                    MediaSession session =
                            new MediaSession(r.getTargetContext(), "isolated-ownership-token");
                    try {
                        String first = source.sessionId(session.getSessionToken());
                        source.programme = AppleTVTests.programme();
                        source.seekProgramme = source.programme;
                        check(
                                !source.updateLocalOwnership(1, 3, true, true),
                                "Competing playback did not release ownership");
                        check(
                                source.retainedSession == null
                                        && source.programme == null
                                        && source.seekProgramme == null,
                                "Handoff retained a prior session's ownership proof");
                        check(
                                !first.equals(source.sessionId(session.getSessionToken())),
                                "The same platform token silently reused an earlier ownership"
                                        + " generation");
                    } finally {
                        session.release();
                    }
                });
        r.test(
                "Apple signed startup remains available when Watch Next permission or provider is"
                        + " unavailable",
                () -> {
                    for (boolean permission : new boolean[] {false, true}) {
                        AppleTVSource source = source(r);
                        source.rows.put(AppleTVTests.meta().put("episode_id", AppleTVTests.OTHER));
                        int[] reads = {0};
                        source.refreshRecords(
                                permission,
                                () -> {
                                    reads[0]++;
                                    throw new UnsupportedOperationException("synthetic provider");
                                });
                        check(
                                source.rows.length() == 0 && reads[0] == (permission ? 1 : 0),
                                "Stale records survived or denied records were queried");
                        source.observeLocal(
                                at(1020, 920, "PLAYING"),
                                new JSONArray().put(AppleAccountTests.metadata()),
                                null);
                        JSONObject result =
                                source.observeLocal(
                                        at(1025, 925, "PLAYING"),
                                        new JSONArray().put(AppleAccountTests.metadata()),
                                        null);
                        check(
                                "PLAYING".equals(result.optString("state"))
                                        && ("apple_tv:" + AppleTVTests.EP)
                                                .equals(result.optString("provider_id")),
                                "An optional local provider blocked verified signed identity");
                    }
                });
        r.test(
                "Apple record failures never authorize startup without matching signed or local"
                        + " identity",
                () -> {
                    AppleTVSource source = source(r);
                    source.refreshRecords(
                            false,
                            () -> {
                                throw new AssertionError("Denied provider read");
                            });
                    for (JSONArray events :
                            new JSONArray[] {
                                new JSONArray(),
                                new JSONArray()
                                        .put(AppleAccountTests.metadata().put("bookmark", 1200))
                            }) {
                        JSONObject result =
                                source.observeLocal(
                                        at(1020, 920, "PLAYING"), events, null, new JSONObject());
                        check(
                                "IDENTITY_HOLD".equals(result.optString("state"))
                                        && source.programme == null,
                                "Optional-record fallback guessed an episode");
                    }
                });
        r.test(
                "Apple unavailable records retry on a change or bounded safety interval",
                () -> {
                    AppleTVSource source = source(r);
                    int[] reads = {0};
                    source.refreshRecords(
                            true,
                            () -> {
                                reads[0]++;
                                throw new UnsupportedOperationException();
                            });
                    source.refreshRecords(
                            true,
                            () -> {
                                throw new AssertionError("Immediate failure retry");
                            });
                    check(
                            reads[0] == 1 && "unavailable".equals(source.recordsPhase),
                            "Record failure was retried every frame");
                    source.readAt -= 61;
                    source.refreshRecords(
                            true,
                            () -> {
                                reads[0]++;
                            });
                    check(
                            reads[0] == 2 && "available".equals(source.recordsPhase),
                            "Record recovery stayed blocked after its safety interval");
                });
        r.test(
                "Apple forward and backward seeks keep bounded identity through pause resume and"
                        + " signed recovery without records",
                () -> {
                    for (double jump : new double[] {40, -40}) {
                        AppleTVSource source = source(r);
                        source.refreshRecords(
                                false,
                                () -> {
                                    throw new AssertionError("Denied provider read");
                                });
                        source.observeLocal(
                                at(1020, 920, "PLAYING"),
                                new JSONArray().put(AppleAccountTests.metadata()),
                                null);
                        source.observeLocal(
                                at(1025, 925, "PLAYING"),
                                new JSONArray().put(AppleAccountTests.metadata()),
                                null);
                        double position = 925 + jump;
                        JSONObject held =
                                source.observeLocal(
                                        at(1030, position, "PLAYING"),
                                        new JSONArray().put(AppleAccountTests.metadata()),
                                        null);
                        check(
                                held.optBoolean("keep_current_now_playing"),
                                "Seek immediately cleared accepted Now Playing");
                        JSONObject paused =
                                source.observeLocal(
                                        at(1032, position, "PAUSED"),
                                        new JSONArray().put(AppleAccountTests.metadata()),
                                        null);
                        check(
                                !paused.optBoolean("keep_current_now_playing"),
                                "Paused seek retained Now Playing");
                        check(
                                source.observeLocal(
                                                at(1035, position + 3, "PLAYING"),
                                                new JSONArray().put(AppleAccountTests.metadata()),
                                                null)
                                        .optBoolean("keep_current_now_playing"),
                                "Resume discarded the bounded seek proof");
                        JSONObject fresh =
                                AppleAccountTests.metadata()
                                        .put("bookmark", position + 3)
                                        .put("content_bookmark", position + 3 - 46)
                                        .put("engaged_at", 1035)
                                        .put("account_read_at", 1035);
                        source.observeLocal(
                                at(1040, position + 8, "PLAYING"),
                                new JSONArray().put(fresh),
                                null);
                        JSONObject recovered =
                                source.observeLocal(
                                        at(1045, position + 13, "PLAYING"),
                                        new JSONArray().put(fresh),
                                        null);
                        check(
                                "PLAYING".equals(recovered.optString("state"))
                                        && Math.abs(
                                                        recovered.optDouble("position")
                                                                - (position - 33))
                                                < .001,
                                "Fresh signed seek proof failed to restore the same content clock");
                    }
                });
    }
}
