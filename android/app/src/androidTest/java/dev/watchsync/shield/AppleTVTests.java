package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic local records only; no Apple account or Trakt requests. */
final class AppleTVTests {
    static final String EP = "umc.cmc.aaaaaaaaaaaa",
            SERIES = "umc.cmc.bbbbbbbbbbbb",
            OTHER = "umc.cmc.cccccccccccc";

    static JSONObject meta() throws Exception {
        return AppleTVSource.metadata(
                        "Test Show",
                        "Test Episode",
                        "2",
                        "4",
                        1000,
                        "https://tv.apple.com/episode/" + EP + "?showId=" + SERIES,
                        SERIES)
                .put("bookmark", 100)
                .put("engaged_at", 1000);
    }

    static JSONObject local(double at, double pos, String state) throws Exception {
        return new JSONObject()
                .put("time", at)
                .put("position", pos)
                .put("duration", 1000)
                .put("state", state)
                .put("speed", state.equals("PLAYING") ? 1 : 0)
                .put("session_id", "synthetic-local-session");
    }

    static JSONObject programme() throws Exception {
        return local(1100, 200, "PLAYING")
                .put("provider_id", "apple_tv:" + EP)
                .put("apple_tv_metadata", meta());
    }

    static AppleTVSource replay(SelfTestRunner r) throws Exception {
        r.fresh();
        AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
        s.programme = s.point(local(1100, 200, "PLAYING"), meta());
        s.previous = local(1100, 200, "PLAYING");
        s.rows = new JSONArray().put(meta());
        return s;
    }

    static void send(SelfTestRunner r, double at, double position, String state) throws Exception {
        String id = "apple_tv:fixture";
        r.engine.observe(r.point(at, position, state, id).put("app", "Apple TV"), r.mapping(id));
    }

    static JSONObject held(double at, boolean retain) throws Exception {
        return new JSONObject()
                .put("app", "Apple TV")
                .put("time", at)
                .put("state", "IDENTITY_HOLD")
                .put("same_episode_seek_pending", true)
                .put("retained_provider_id", "apple_tv:fixture")
                .put("keep_current_now_playing", retain);
    }

    static JSONObject cast(double position) throws Exception {
        return new JSONObject()
                .put("state", "PLAYING")
                .put("duration", 1000)
                .put("position", position)
                .put("seek_available", true);
    }

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple local playback can be probed behind an unsupported retained Cast receiver",
                () -> {
                    JSONObject roon = new JSONObject().put("app", "Roon");
                    check(
                            SyncService.readAppleSource(roon, "Roon")
                                    && SyncService.readAppleSource(null, "Roon")
                                    && SyncService.readAppleSource(null, "")
                                    && SyncService.readAppleSource(
                                            new JSONObject().put("app", "Apple TV"), "Apple TV"),
                            "An unsupported receiver label still masks local Apple playback");
                });
        r.test(
                "Apple local fallback cannot override another supported provider or Jellyfin",
                () -> {
                    for (String app :
                            new String[] {
                                "Netflix",
                                "Plex",
                                "Prime Video",
                                "Sony LIV",
                                "JioHotstar",
                                "Jellyfin"
                            })
                        check(
                                !SyncService.readAppleSource(null, app)
                                        && !SyncService.readAppleSource(
                                                new JSONObject().put("app", app), "")
                                        && !SyncService.readAppleSource(
                                                new JSONObject().put("app", "Roon"), app),
                                "Apple crossed provider ownership: " + app);
                });
        r.test(
                "Positive local Apple ownership from another adapter reaches the Apple reader",
                () -> {
                    for (String receiver : new String[] {"Plex", "Netflix", "Roon", ""})
                        check(
                                SyncService.readAppleSource(
                                        new JSONObject().put("app", AppleTVSource.PACKAGE),
                                        receiver),
                                "A local Apple package hint was discarded behind " + receiver);
                });
        r.test(
                "Apple fallback respects competing playing buffering and seek sessions",
                () -> {
                    for (int state : new int[] {3, 4, 5, 6, 8, 9, 10, 11})
                        check(
                                PlaybackClocks.activeState(state),
                                "A competing active session was ignored: " + state);
                    for (int state : new int[] {0, 1, 2, 7})
                        check(
                                !PlaybackClocks.activeState(state),
                                "An inactive session masked Apple: " + state);
                });
        r.test(
                "Apple paused or buffering local fallback requires the same retained token",
                () -> {
                    check(
                            AppleTVSource.localStateAllowed(3, false),
                            "A new playing session was ignored");
                    for (int state : new int[] {2, 4, 5, 6, 8, 9, 10, 11})
                        check(
                                !AppleTVSource.localStateAllowed(state, false)
                                        && AppleTVSource.localStateAllowed(state, true),
                                "Unknown or retained local session mishandled: " + state);
                    for (int state : new int[] {0, 1, 7})
                        check(
                                !AppleTVSource.localStateAllowed(state, true),
                                "Stopped or failed session was treated as live");
                });
        r.test(
                "Unsupported Cast label alone cannot identify or scrobble an Apple episode",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p =
                            s.observeLocal(local(1100, 200, "PLAYING"), new JSONArray(), null);
                    r.engine.observe(p, null);
                    check(
                            p.optString("state").equals("IDENTITY_HOLD")
                                    && s.programme == null
                                    && r.actions("start") == 0,
                            "Fallback guessed an episode without clock-bound metadata");
                });
        r.test(
                "Apple verified local fallback starts once after unrelated or package-name routing",
                () -> {
                    for (String receiver :
                            new String[] {
                                "Roon", "Plex", "Prime Video", "JioHotstar", "Sony LIV"
                            }) {
                        r.fresh();
                        AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                        s.rows = new JSONArray().put(meta());
                        check(
                                SyncService.readAppleSource(
                                                new JSONObject()
                                                        .put(
                                                                "app",
                                                                receiver.equals("Plex")
                                                                        ? AppleTVSource.PACKAGE
                                                                        : receiver),
                                                receiver)
                                        || s.updateLocalOwnership(1, 3, false, false),
                                "Replay never reached local source");
                        r.engine.observe(
                                s.observeLocal(
                                        local(1100, 200, "PLAYING").put("app", "Apple TV"),
                                        new JSONArray(),
                                        null),
                                null);
                        for (int i = 1; i <= 2; i++) {
                            JSONObject p =
                                    s.observeLocal(
                                            local(1100 + i * 5, 200 + i * 5, "PLAYING")
                                                    .put("app", "Apple TV"),
                                            new JSONArray(),
                                            null);
                            r.engine.observe(
                                    p,
                                    r.mapping(p.getString("provider_id"))
                                            .put("duration", p.getDouble("duration"))
                                            .put("cast_title", p.getString("title")));
                        }
                        check(
                                r.actions("start") == 1
                                        && r.engine
                                                .active
                                                .getJSONObject("mapping")
                                                .getString("provider_id")
                                                .equals("apple_tv:" + EP),
                                "Proved local playback did not replace the unrelated receiver"
                                        + " exactly once");
                    }
                });
        r.test(
                "Apple retained local pause clears without finishing and resume restarts",
                () -> {
                    r.fresh();
                    send(r, 0, 90, "PLAYING");
                    send(r, 5, 95, "PLAYING");
                    check(
                            AppleTVSource.localStateAllowed(2, true),
                            "Known pause lost local ownership");
                    send(r, 10, 95, "PAUSED");
                    check(
                            r.actions("pause") == 1
                                    && r.actions("stop") == 0
                                    && !r.engine.active.optBoolean("ended"),
                            "Local pause became a completed application switch");
                    send(r, 15, 95, "PLAYING");
                    check(
                            r.actions("start") == 2,
                            "Same-session local resume did not restart tracking");
                });
        r.test(
                "Apple transient Cast clock disagreement retains without bypassing proof",
                () -> {
                    AppleTVSource s = replay(r);
                    JSONObject held =
                            s.transientHold(
                                    local(1105, 240, "PLAYING"), cast(205), "clock_disagreement");
                    check(
                            held.optBoolean("keep_current_now_playing") && s.programme == null,
                            "Transient clock split cleared entry");
                    check(
                            s.observeLocal(local(1110, 245, "PLAYING"), new JSONArray(), null)
                                    .optString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Clock agreement alone reused pre-seek identity");
                });
        r.test(
                "Apple transient buffering freezes progress and has a deadline",
                () -> {
                    AppleTVSource s = replay(r);
                    JSONObject held =
                            s.transientHold(local(1105, 200, "BUFFERING"), null, "buffering");
                    check(
                            held.optBoolean("keep_current_now_playing")
                                    && s.seekProgramme.optDouble("position") == 200,
                            "Buffering cleared or advanced viewing");
                    s.seekAt = 980;
                    check(
                            !s.transientHold(local(1110, 200, "BUFFERING"), null, "buffering")
                                    .optBoolean("keep_current_now_playing"),
                            "Buffering renewed retention");
                });
        r.test(
                "Apple ad, pause and changed-runtime disagreement never retain",
                () -> {
                    for (JSONObject c :
                            new JSONObject[] {
                                cast(205).put("ad_break", true),
                                cast(205).put("state", "PAUSED"),
                                cast(205).put("duration", 1050),
                                cast(205).put("seek_available", false)
                            }) {
                        AppleTVSource s = replay(r);
                        check(
                                !s.transientHold(local(1105, 240, "PLAYING"), c, "disagreement")
                                        .optBoolean("keep_current_now_playing"),
                                "Unsafe clock split retained entry");
                    }
                });
        r.test(
                "Apple next-episode clock split cannot retain near-credits identity",
                () -> {
                    AppleTVSource s = replay(r);
                    s.previous = local(1100, 950, "PLAYING");
                    s.programme = s.point(s.previous, meta());
                    check(
                            !s.transientHold(local(1105, 955, "PLAYING"), cast(0), "disagreement")
                                    .optBoolean("keep_current_now_playing"),
                            "Next episode retained old entry");
                });
        r.test(
                "Apple forward seek retains only a bounded pending identity",
                () -> {
                    AppleTVSource s = replay(r);
                    JSONObject held =
                            s.observeLocal(local(1105, 240, "PLAYING"), new JSONArray(), null);
                    check(
                            held.optBoolean("keep_current_now_playing")
                                    && held.optBoolean("same_episode_seek_pending")
                                    && s.programme == null
                                    && s.seekProgramme.optDouble("position") == 200,
                            "Seek advanced unverified progress or cleared identity");
                });
        r.test(
                "Apple rewind retains Now Playing without trusting the new clock",
                () -> {
                    AppleTVSource s = replay(r);
                    JSONObject held =
                            s.observeLocal(local(1105, 140, "PLAYING"), new JSONArray(), null);
                    check(
                            held.optBoolean("keep_current_now_playing") && !held.has("position"),
                            "Rewind supplied unverified progress");
                });
        r.test(
                "Apple paused seek clears Now Playing while awaiting proof",
                () -> {
                    AppleTVSource s = replay(r);
                    JSONObject held =
                            s.observeLocal(local(1105, 140, "PAUSED"), new JSONArray(), null);
                    check(
                            held.optBoolean("same_episode_seek_pending")
                                    && !held.optBoolean("keep_current_now_playing"),
                            "Paused seek retained Now Playing");
                });
        r.test(
                "Apple repeated seeks do not extend retention deadline",
                () -> {
                    AppleTVSource s = replay(r);
                    s.observeLocal(local(1105, 240, "PLAYING"), new JSONArray(), null);
                    s.observeLocal(local(1110, 300, "PLAYING"), new JSONArray(), null);
                    check(
                            s.seekAt == 1105
                                    && AppleTVSource.seekRetained(
                                            s.seekProgramme, local(1225, 415, "PLAYING"), s.seekAt)
                                    && !AppleTVSource.seekRetained(
                                            s.seekProgramme, local(1226, 416, "PLAYING"), s.seekAt),
                            "Repeated seeks renewed deadline");
                });
        r.test(
                "Apple retention timeout clears instead of extending stale identity",
                () -> {
                    AppleTVSource s = replay(r);
                    s.observeLocal(local(1105, 240, "PLAYING"), new JSONArray(), null);
                    s.seekAt = 980;
                    JSONObject held =
                            s.observeLocal(local(1110, 245, "PLAYING"), new JSONArray(), null);
                    check(
                            !held.optBoolean("keep_current_now_playing") && s.seekProgramme == null,
                            "Expired seek retained identity");
                });
        r.test(
                "Apple new session and restart cannot retain an old entry",
                () -> {
                    check(
                            !AppleTVSource.ordinarySeek(
                                            programme(),
                                            local(1100, 200, "PLAYING"),
                                            local(1105, 240, "PLAYING")
                                                    .put("session_id", "replacement"))
                                    && !AppleTVSource.ordinarySeek(
                                            programme(),
                                            local(1100, 200, "PLAYING"),
                                            local(1105, 0, "PLAYING")),
                            "New session or restart retained old identity");
                });
        r.test(
                "Apple near-end to beginning is never an ordinary seek",
                () -> {
                    check(
                            !AppleTVSource.ordinarySeek(
                                    programme(),
                                    local(1100, 950, "PLAYING"),
                                    local(1105, 60, "PLAYING")),
                            "Autoplay kept old episode");
                });
        r.test(
                "Apple old local bookmark cannot coincidentally rebind after a seek",
                () -> {
                    AppleTVSource s = replay(r);
                    s.rows = new JSONArray().put(meta().put("bookmark", 240));
                    JSONObject held =
                            s.observeLocal(local(1105, 345, "PLAYING"), new JSONArray(), null);
                    check(
                            held.optString("state").equals("IDENTITY_HOLD") && s.programme == null,
                            "Pre-seek record re-established identity");
                });
        r.test(
                "Apple fresh post-seek bookmark restores the same identity",
                () -> {
                    AppleTVSource s = replay(r);
                    String id = s.programme.getString("provider_id");
                    s.observeLocal(local(1105, 240, "PLAYING"), new JSONArray(), null);
                    s.rows =
                            new JSONArray()
                                    .put(meta().put("bookmark", 240).put("engaged_at", 1105));
                    s.observeLocal(local(1110, 245, "PLAYING"), new JSONArray(), null);
                    JSONObject point =
                            s.observeLocal(local(1115, 250, "PLAYING"), new JSONArray(), null);
                    check(
                            point.optString("state").equals("PLAYING")
                                    && point.getString("provider_id").equals(id)
                                    && point.getDouble("position") == 250
                                    && s.seekProgramme == null,
                            "Fresh seek failed to recover");
                });
        r.test(
                "Apple stale feeds cannot bootstrap a new show",
                () -> {
                    AppleTVSource s = replay(r);
                    s.programme = s.previous = null;
                    check(
                            s.observeLocal(local(5000, 200, "PLAYING"), new JSONArray(), null)
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Old shelf identity bootstrapped");
                });
        r.test(
                "Apple same-runtime autoplay accepts only fresh different identity",
                () -> {
                    AppleTVSource s = replay(r);
                    s.previous = local(1100, 950, "PLAYING");
                    s.programme = s.point(s.previous, meta());
                    s.observeLocal(local(1105, 60, "PLAYING"), new JSONArray(), null);
                    s.rows =
                            new JSONArray()
                                    .put(
                                            meta().put("episode_id", OTHER)
                                                    .put("episode", 5)
                                                    .put("episode_name", "Next")
                                                    .put("bookmark", 60)
                                                    .put("engaged_at", 1105));
                    s.observeLocal(local(1110, 65, "PLAYING"), new JSONArray(), null);
                    JSONObject point =
                            s.observeLocal(local(1115, 70, "PLAYING"), new JSONArray(), null);
                    check(
                            point.getString("provider_id").equals("apple_tv:" + OTHER)
                                    && point.getString("title").equals("S2 E5 Next"),
                            "Autoplay stayed on old episode");
                });
        r.test(
                "Apple old player heading cannot restore prior episode after autoplay",
                () -> {
                    AppleTVSource s = replay(r);
                    s.previous = local(1100, 950, "PLAYING");
                    s.programme = s.point(s.previous, meta());
                    JSONObject label =
                            ApplePlayerLabel.parse("S2, E4 · Test Episode, Test Show")
                                    .put("player_label_verified", true)
                                    .put("origin_package", AppleTVSource.PACKAGE)
                                    .put("label_observations", 2);
                    JSONObject o =
                            new JSONObject()
                                    .put("at", 1105)
                                    .put("first_at", 1103)
                                    .put("session_id", "synthetic-local-session")
                                    .put("duration", 1000)
                                    .put("metadata", label);
                    s.observeLocal(local(1105, 60, "PLAYING"), new JSONArray(), o);
                    check(
                            s.observeLocal(local(1110, 65, "PLAYING"), new JSONArray(), o)
                                    .optString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Old heading was reused on the next poll");
                });
        r.test(
                "Apple seek hold preserves Trakt entry and freezes completion evidence",
                () -> {
                    r.fresh();
                    send(r, 0, 40, "PLAYING");
                    send(r, 5, 45, "PLAYING");
                    r.engine.observe(held(10, true), null);
                    check(
                            r.actions("pause") == 0
                                    && r.engine.active.optDouble("position") == 45
                                    && r.engine.active.optBoolean("apple_seek_identity_pending"),
                            "Retained seek paused or changed progress");
                });
        r.test(
                "Apple uncertain seek cannot authorize watched history",
                () -> {
                    r.fresh();
                    send(r, 0, 90, "PLAYING");
                    send(r, 5, 95, "PLAYING");
                    r.engine.observe(held(10, true), null);
                    r.engine.finish("test_switch");
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                            "Pending identity marked watched");
                });
        r.test(
                "Apple confirmed seek updates existing Trakt entry once",
                () -> {
                    r.fresh();
                    send(r, 0, 40, "PLAYING");
                    send(r, 5, 45, "PLAYING");
                    r.engine.observe(held(10, true), null);
                    send(r, 20, 70, "PLAYING");
                    send(r, 25, 75, "PLAYING");
                    check(
                            r.actions("start") == 2
                                    && r.actions("pause") == 0
                                    && !r.engine.active.optBoolean("apple_seek_identity_pending"),
                            "Recovered seek duplicated or failed to refresh start");
                });
        r.test(
                "Apple real pause during retention clears and resume restarts",
                () -> {
                    r.fresh();
                    send(r, 0, 40, "PLAYING");
                    send(r, 5, 45, "PLAYING");
                    r.engine.observe(held(10, true), null);
                    r.engine.observe(held(15, false), null);
                    check(r.actions("pause") == 1, "Paused pending seek kept Now Playing");
                    send(r, 20, 70, "PLAYING");
                    check(r.actions("start") == 2, "Resume did not restore tracking");
                });
        r.test(
                "Apple hold cannot retain a different provider",
                () -> {
                    r.fresh();
                    r.send(0, 40, "PLAYING", "a");
                    r.send(5, 45, "PLAYING", "a");
                    r.engine.observe(held(10, true), null);
                    check(
                            r.actions("pause") == 1
                                    && !r.engine.active.optBoolean("now_playing_seek_retained"),
                            "Apple held another provider");
                });
        r.test(
                "Apple seek expiry pauses retained Now Playing",
                () -> {
                    r.fresh();
                    send(r, 0, 40, "PLAYING");
                    send(r, 5, 45, "PLAYING");
                    r.engine.observe(held(10, true), null);
                    r.engine.observe(
                            new JSONObject()
                                    .put("app", "Apple TV")
                                    .put("time", 135)
                                    .put("state", "IDENTITY_HOLD"),
                            null);
                    check(
                            r.actions("pause") == 1 && r.actions("stop") == 0,
                            "Timeout kept entry or marked watched");
                });
        r.test(
                "Apple retains the real Android token between clock reads",
                () -> {
                    r.fresh();
                    android.media.session.MediaSession session =
                            new android.media.session.MediaSession(
                                    r.getTargetContext(), "inactive-apple-token-test");
                    try {
                        AppleTVSource source =
                                new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                        String id = source.sessionId(session.getSessionToken());
                        check(
                                id.equals(source.sessionId(session.getSessionToken()))
                                        && source.retainedSession.equals(session.getSessionToken())
                                        && source.sessionChanges == 1,
                                "Same Binder token lost identity");
                    } finally {
                        session.release();
                    }
                });
        r.test(
                "Apple changed real token starts a new proof session",
                () -> {
                    r.fresh();
                    android.media.session.MediaSession
                            a =
                                    new android.media.session.MediaSession(
                                            r.getTargetContext(), "inactive-apple-a"),
                            b =
                                    new android.media.session.MediaSession(
                                            r.getTargetContext(), "inactive-apple-b");
                    try {
                        AppleTVSource source =
                                new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                        String first = source.sessionId(a.getSessionToken());
                        check(
                                !first.equals(source.sessionId(b.getSessionToken()))
                                        && source.sessionChanges == 2,
                                "Different Binder token inherited proof");
                    } finally {
                        a.release();
                        b.release();
                    }
                });
        r.test(
                "Apple diagnostic row omits intent capabilities and account fields",
                () -> {
                    android.database.MatrixCursor c =
                            new android.database.MatrixCursor(AppleTVSource.COLUMNS);
                    c.addRow(
                            new Object[] {
                                AppleTVSource.PACKAGE,
                                "Example",
                                "Pilot",
                                "1",
                                "1",
                                1000000,
                                100000,
                                1000000,
                                0,
                                3,
                                "https://tv.apple.com/episode/"
                                        + EP
                                        + "?showId="
                                        + SERIES
                                        + "&token=private-capability",
                                SERIES
                            });
                    try {
                        c.moveToFirst();
                        String summary = AppleTVSource.recordSummary(c).toString();
                        check(
                                summary.contains(EP)
                                        && summary.contains(SERIES)
                                        && !summary.contains("private-capability")
                                        && !summary.contains("intent_uri")
                                        && !summary.contains("https://"),
                                "Diagnostic leaked raw capability");
                    } finally {
                        c.close();
                    }
                });
        r.test(
                "Apple regular episode IDs are separated from series ID",
                () -> {
                    JSONObject m = meta();
                    check(
                            m.getString("episode_id").equals(EP)
                                    && m.getString("series_id").equals(SERIES)
                                    && m.getInt("episode") == 4,
                            "Episode/series ID confusion");
                });
        r.test(
                "Apple ambiguous episode IDs fail closed",
                () -> {
                    boolean failed = false;
                    try {
                        AppleTVSource.metadata(
                                "Show",
                                "Episode",
                                "1",
                                "1",
                                1000,
                                EP + " " + OTHER + " " + SERIES,
                                SERIES);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Ambiguous public ID accepted");
                });
        r.test(
                "Apple nonnumbered items do not become TV episodes",
                () -> {
                    boolean failed = false;
                    try {
                        AppleTVSource.metadata(
                                "Show", "Bonus", "Specials", "1", 1000, EP + " " + SERIES, SERIES);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Special accepted as regular TV");
                });
        r.test(
                "Apple missing episode title is rejected",
                () -> {
                    boolean failed = false;
                    try {
                        AppleTVSource.metadata(
                                "Show", "", "1", "1", 1000, EP + " " + SERIES, SERIES);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Missing title accepted");
                });
        r.test(
                "Apple series-only records cannot identify an episode",
                () -> {
                    boolean failed = false;
                    try {
                        AppleTVSource.metadata("Show", "Episode", "1", "1", 1000, SERIES, SERIES);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Series mistaken for episode");
                });
        r.test(
                "Apple bookmark timestamp is correlated with current live clock",
                () -> {
                    check(
                            AppleTVSource.clockAgrees(meta(), local(1100, 200, "PLAYING")),
                            "Coherent playing record rejected");
                });
        r.test(
                "Apple clock proof rejects plausible title at a wrong position",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(1100, 260, "PLAYING")),
                            "Wrong episode clock accepted");
                });
        r.test(
                "Apple clock proof rejects different duration",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(
                                    meta(), local(1100, 200, "PLAYING").put("duration", 1050)),
                            "Wrong runtime accepted");
                });
        r.test(
                "Apple old Continue Watching timestamp cannot bootstrap",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(2901, 200, "PLAYING")),
                            "Old recommendation accepted");
                });
        r.test(
                "Apple future bookmark timestamp is rejected",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(995, 100, "PLAYING")),
                            "Future record accepted");
                });
        r.test(
                "Apple paused proof uses stationary raw bookmark",
                () -> {
                    check(
                            AppleTVSource.clockAgrees(meta(), local(1010, 100, "PAUSED"))
                                    && !AppleTVSource.clockAgrees(
                                            meta(), local(1010, 110, "PAUSED")),
                            "Paused clock was projected as playing");
                });
        r.test(
                "Apple paused startup rejects stale bookmark",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(1121, 100, "PAUSED")),
                            "Stale paused recommendation accepted");
                });
        r.test(
                "Apple buffering cannot establish identity",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(1100, 200, "BUFFERING")),
                            "Buffering established identity");
                });
        r.test(
                "Apple invalid progress does not establish identity",
                () -> {
                    check(
                            !AppleTVSource.clockAgrees(meta(), local(1100, -1, "PLAYING"))
                                    && !AppleTVSource.clockAgrees(
                                            meta(), local(1100, 1003, "PLAYING")),
                            "Out-of-range local progress accepted");
                });
        r.test(
                "Apple multiple clock-coherent episodes are held",
                () -> {
                    boolean failed = false;
                    try {
                        AppleTVSource.select(
                                new JSONArray()
                                        .put(meta())
                                        .put(
                                                new JSONObject(meta().toString())
                                                        .put("episode_id", OTHER)),
                                local(1100, 200, "PLAYING"));
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Ambiguous episodes selected");
                });
        r.test(
                "Apple duplicate identical records are harmless",
                () -> {
                    check(
                            AppleTVSource.select(
                                            new JSONArray().put(meta()).put(meta()),
                                            local(1100, 200, "PLAYING"))
                                    != null,
                            "Identical duplicate rejected");
                });
        r.test(
                "Apple unrelated stale records cannot win selection",
                () -> {
                    JSONObject wrong =
                            new JSONObject(meta().toString())
                                    .put("episode_id", OTHER)
                                    .put("engaged_at", 500);
                    check(
                            AppleTVSource.select(
                                            new JSONArray().put(wrong).put(meta()),
                                            local(1100, 200, "PLAYING"))
                                    .getString("episode_id")
                                    .equals(EP),
                            "Unrelated record selected");
                });
        r.test(
                "Apple confirmed identity survives a real pause",
                () -> {
                    check(
                            AppleTVSource.mayRetain(
                                    programme(),
                                    local(1100, 200, "PLAYING"),
                                    local(1105, 205, "PAUSED"),
                                    new JSONArray().put(meta())),
                            "Confirmed pause lost identity");
                });
        r.test(
                "Apple changed Android session requires new proof",
                () -> {
                    check(
                            !AppleTVSource.mayRetain(
                                    programme(),
                                    local(1100, 200, "PLAYING"),
                                    local(1105, 205, "PLAYING").put("session_id", "different"),
                                    new JSONArray().put(meta())),
                            "New session inherited identity");
                });
        r.test(
                "Apple seek reset requires fresh bookmark proof",
                () -> {
                    check(
                            !AppleTVSource.mayRetain(
                                    programme(),
                                    local(1100, 200, "PLAYING"),
                                    local(1105, 40, "PLAYING"),
                                    new JSONArray().put(meta())),
                            "Seek blindly retained old identity");
                });
        r.test(
                "Apple forward jump cannot masquerade as continuous playback",
                () -> {
                    check(
                            AppleTVSource.boundary(
                                    local(1100, 200, "PLAYING"), local(1105, 240, "PLAYING")),
                            "Forward seek not gated");
                });
        r.test(
                "Apple same-duration next episode reset requires proof",
                () -> {
                    check(
                            AppleTVSource.boundary(
                                    local(1100, 950, "PLAYING"), local(1105, 60, "PLAYING")),
                            "Same-runtime next inherited old identity");
                });
        r.test(
                "Apple removed or changed record cannot retain identity",
                () -> {
                    check(
                            !AppleTVSource.mayRetain(
                                    programme(),
                                    local(1100, 200, "PLAYING"),
                                    local(1105, 205, "PLAYING"),
                                    new JSONArray()),
                            "Removed record retained");
                    JSONObject wrong = meta().put("episode_name", "Different");
                    check(
                            !AppleTVSource.mayRetain(
                                    programme(),
                                    local(1100, 200, "PLAYING"),
                                    local(1105, 205, "PLAYING"),
                                    new JSONArray().put(wrong)),
                            "Changed title retained");
                });
        r.test(
                "Apple Trakt match requires exact numbering and title",
                () -> {
                    JSONObject e =
                            new JSONObject()
                                    .put("season", 2)
                                    .put("number", 4)
                                    .put("title", "Test Episode")
                                    .put("runtime", 17)
                                    .put("ids", new JSONObject().put("trakt", 1));
                    check(
                            (!AppleTVCatalog.matchMethod(meta(), e, false).isEmpty())
                                    && !(!AppleTVCatalog.matchMethod(
                                                    meta(),
                                                    new JSONObject(e.toString()).put("number", 5),
                                                    false)
                                            .isEmpty())
                                    && !(!AppleTVCatalog.matchMethod(
                                                    meta(),
                                                    new JSONObject(e.toString())
                                                            .put("title", "Other"),
                                                    false)
                                            .isEmpty()),
                            "Trakt numbering/title mismatch accepted");
                });
        r.test(
                "Apple verified title and numbering ignore Trakt runtime disagreement",
                () -> {
                    JSONObject e =
                            new JSONObject()
                                    .put("season", 2)
                                    .put("number", 4)
                                    .put("title", "Test Episode")
                                    .put("runtime", 30)
                                    .put("ids", new JSONObject().put("trakt", 1));
                    check(
                            (!AppleTVCatalog.matchMethod(meta(), e, false).isEmpty()),
                            "Trakt runtime vetoed verified episode");
                });
        r.test(
                "Apple playback routes away from Netflix account reader",
                () -> {
                    check(
                            Engine.supported("Apple TV")
                                    && !SyncService.readNetflixSource(
                                            new JSONObject().put("app", "Apple TV"),
                                            "Apple TV",
                                            ""),
                            "Apple ownership routing failed");
                });
        r.test(
                "Apple uses existing pause resume engine without premature history",
                () -> {
                    r.fresh();
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                r.point(i * 5, i * 5, "PLAYING", "a").put("app", "Apple TV"),
                                r.mapping("a"));
                    r.engine.observe(
                            r.point(10, 10, "PAUSED", "a").put("app", "Apple TV"), r.mapping("a"));
                    r.engine.observe(
                            r.point(15, 10, "PLAYING", "a").put("app", "Apple TV"), r.mapping("a"));
                    check(
                            r.actions("start") == 2
                                    && r.actions("pause") == 1
                                    && r.actions("stop") == 0,
                            "Apple controls or history guard failed");
                });
        r.test(
                "Apple Cast idle without explicit completion or during ads cannot authorize an end",
                () -> {
                    JSONObject programme = programme().put("cast_session_id", "cast-a");
                    for (String reason : new String[] {"", "CANCELLED", "ERROR", "INTERRUPTED"}) {
                        JSONObject terminal =
                                new JSONObject()
                                        .put("app", "Apple TV")
                                        .put("state", "IDLE")
                                        .put("session_id", "cast-a")
                                        .put("duration", 1000)
                                        .put("time", 1105)
                                        .put("idle_reason", reason);
                        check(
                                !AppleTVSource.castTerminal(terminal, programme, 2),
                                "Generic idle became a watched boundary: " + reason);
                    }
                    JSONObject ad =
                            new JSONObject()
                                    .put("app", "Apple TV")
                                    .put("state", "IDLE")
                                    .put("session_id", "cast-a")
                                    .put("duration", 1000)
                                    .put("time", 1105)
                                    .put("idle_reason", "FINISHED")
                                    .put("ad_break", true);
                    check(
                            !AppleTVSource.castTerminal(ad, programme, 2),
                            "An advertisement ended the accepted programme");
                    JSONObject finished = new JSONObject(ad.toString()).put("ad_break", false);
                    for (int state : new int[] {3, 4, 5, 6, 8, 9, 10, 11})
                        check(
                                !AppleTVSource.castTerminal(finished, programme, state),
                                "Cast idle bypassed a moving or unsettled local player");
                    check(
                            !AppleTVSource.castTerminal(
                                    new JSONObject(finished.toString()).put("time", "Infinity"),
                                    programme,
                                    2),
                            "Invalid terminal time authorized completion");
                });
        r.test(
                "Apple bound Cast FINISHED preserves a terminal boundary",
                () -> {
                    JSONObject p = programme().put("cast_session_id", "cast-a"),
                            c =
                                    new JSONObject()
                                            .put("app", "Apple TV")
                                            .put("state", "IDLE")
                                            .put("session_id", "cast-a")
                                            .put("duration", 1000)
                                            .put("time", 1105)
                                            .put("idle_reason", "FINISHED");
                    check(AppleTVSource.castTerminal(c, p, 2), "Bound terminal signal rejected");
                });
        r.test(
                "Apple another Cast session cannot finish the accepted episode",
                () -> {
                    JSONObject p = programme().put("cast_session_id", "cast-a"),
                            c =
                                    new JSONObject()
                                            .put("app", "Apple TV")
                                            .put("state", "IDLE")
                                            .put("session_id", "cast-b")
                                            .put("duration", 1000)
                                            .put("time", 1105)
                                            .put("idle_reason", "FINISHED");
                    check(
                            !AppleTVSource.castTerminal(c, p, 2),
                            "Different session authorized completion");
                });
        r.test(
                "Apple pause near credits is not a terminal signal",
                () -> {
                    JSONObject p = programme().put("cast_session_id", "cast-a"),
                            c =
                                    new JSONObject()
                                            .put("app", "Apple TV")
                                            .put("state", "PAUSED")
                                            .put("session_id", "cast-a")
                                            .put("duration", 1000)
                                            .put("time", 1105)
                                            .put("idle_reason", "FINISHED");
                    check(!AppleTVSource.castTerminal(c, p, 2), "Pause authorized history");
                });
        r.test(
                "Apple stale or changed-runtime terminal signal is rejected",
                () -> {
                    JSONObject p = programme().put("cast_session_id", "cast-a"),
                            c =
                                    new JSONObject()
                                            .put("app", "Apple TV")
                                            .put("state", "IDLE")
                                            .put("session_id", "cast-a")
                                            .put("duration", 1000)
                                            .put("time", 1000)
                                            .put("idle_reason", "FINISHED");
                    check(!AppleTVSource.castTerminal(c, p, 2), "Stale terminal accepted");
                    c.put("time", 1105).put("duration", 1050);
                    check(!AppleTVSource.castTerminal(c, p, 2), "Wrong runtime terminal accepted");
                });
        r.test(
                "Apple explicit end creates a single qualified watched write",
                () -> {
                    r.fresh();
                    r.engine.observe(
                            r.point(0, 90, "PLAYING", "a").put("app", "Apple TV"), r.mapping("a"));
                    r.engine.observe(
                            r.point(5, 95, "PLAYING", "a").put("app", "Apple TV"), r.mapping("a"));
                    for (int t = 10; t <= 20; t += 5)
                        r.engine.observe(r.point(t, 95, "IDLE", "a").put("app", "Apple TV"), null);
                    check(r.actions("stop") == 1, "Apple repeated end duplicated watched history");
                });
        r.test(
                "Apple qualified episode transition completes once",
                () -> {
                    r.fresh();
                    r.engine.observe(
                            r.point(0, 90, "PLAYING", "a").put("app", "Apple TV"), r.mapping("a"));
                    r.engine.observe(
                            r.point(5, 95, "PLAYING", "a").put("app", "Apple TV"), r.mapping("a"));
                    r.engine.observe(
                            r.point(10, 1, "PLAYING", "b").put("app", "Apple TV"), r.mapping("b"));
                    r.engine.observe(
                            r.point(15, 6, "PLAYING", "b").put("app", "Apple TV"), r.mapping("b"));
                    check(
                            r.actions("stop") == 1 && r.actions("start") == 2,
                            "Apple completion/next engine failed");
                });
    }
}
