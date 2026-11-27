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
