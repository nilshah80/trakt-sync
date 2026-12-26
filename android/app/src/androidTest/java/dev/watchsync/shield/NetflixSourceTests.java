package dev.watchsync.shield;

import android.media.session.PlaybackState;

import org.json.JSONObject;

final class NetflixSourceTests {
    static final int[] TRANSITIONS = {
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING
    };

    static JSONObject episode(long id, int number, double bookmark) throws Exception {
        return NetflixHistoryProofTests.meta(bookmark)
                .put("netflix_id", id)
                .put("show", "Synthetic Series")
                .put("episode", number)
                .put("metadata_series_id", 100)
                .put("metadata_previous_episode_id", number > 1 ? id - 1 : 0);
    }

    static NetflixSource legacySource(SelfTestRunner r) throws Exception {
        r.fresh();
        NetflixSource source = new NetflixSource(r.getTargetContext(), r.db);
        r.db.put(
                "active",
                new JSONObject()
                        .put(
                                "mapping",
                                new JSONObject()
                                        .put("provider_id", "netflix:12")
                                        .put("show", "Synthetic Series")
                                        .put("season", 1)
                                        .put("episode", 6)
                                        .put("duration", 2700))
                        .put("position", 2500)
                        .put("last_seen", 1995));
        source.resetAt = 2000;
        source.resetOldId = "12";
        source.localPlaying = true;
        return source;
    }

    static JSONObject pendingMetadata(boolean movie, double bookmark) throws Exception {
        return (movie ? NetflixMovieTests.meta(bookmark) : episode(12, 6, bookmark))
                .put("account_activity_at", 2000000);
    }

    static NetflixSource pendingSource(SelfTestRunner r, boolean movie) throws Exception {
        r.fresh();
        NetflixSource source = new NetflixSource(r.getTargetContext(), r.db);
        source.localPlaying = true;
        source.resetAt = 1900;
        source.resetOldId = "99";
        for (int mark : new int[] {60, 120})
            SelfTestRunner.check(
                    source.legacyIdentity(
                                    pendingMetadata(movie, mark),
                                    null,
                                    null,
                                    mark,
                                    2000 + mark,
                                    2000 + mark,
                                    "local-token")
                            == null,
                    "Pending fixture acquired without three publications");
        source.lastPosition = 120;
        return source;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Netflix owned movie end reaches completion before idle Plex fallback",
                () -> {
                    for (String receiver : new String[] {"", "Plex", "Prime Video"}) {
                        r.fresh();
                        JSONObject map = NetflixMovieTests.mapping(r);
                        double now = Store.now();
                        r.engine.observe(NetflixMovieTests.point(now - 10, 6600, "PLAYING"), map);
                        r.engine.observe(NetflixMovieTests.point(now - 5, 6605, "PLAYING"), map);
                        for (int i = 0; i < 2; i++) {
                            SelfTestRunner.check(
                                    SyncService.readNetflixSource(null, receiver, "Netflix"),
                                    "Retained Cast receiver hid the known Netflix owner's local"
                                        + " end");
                            JSONObject end =
                                    NetflixMovieTests.point(now + i * 5, 6605, "IDLE")
                                            .put("idle_reason", "LOCAL_SESSION_ENDED");
                            SelfTestRunner.check(
                                    !PlexServerSource.eligible(end, receiver, "Netflix")
                                            && !PlexServerSource.webhookEligible(
                                                    end, true, "Netflix"),
                                    "Plex probe could replace an unconsumed Netflix terminal");
                            r.engine.observe(end, map);
                            if (i == 0)
                                SelfTestRunner.check(
                                        r.actions("stop") == 0,
                                        "Unconfirmed local end bypassed the existing two-frame"
                                            + " guard");
                        }
                        SelfTestRunner.check(
                                r.actions("stop") == 1
                                        && r.engine.active.optBoolean("completed")
                                        && r.engine.progress() < 100,
                                "Standalone Netflix movie end waited for another title or changed"
                                    + " progress");
                        SelfTestRunner.check(
                                PlexServerSource.eligible(null, "Plex", "")
                                        && PlexServerSource.webhookEligible(null, true, ""),
                                "Finishing Netflix permanently blocked Plex acquisition");
                    }
                });
        r.test(
                "Netflix end recovery cannot steal active playback or turn a pause/seek into an"
                    + " end",
                () -> {
                    JSONObject playing =
                            new JSONObject().put("app", "Prime Video").put("state", "PLAYING");
                    JSONObject plexEnd = new JSONObject().put("app", "Plex").put("state", "IDLE");
                    SelfTestRunner.check(
                            !SyncService.readNetflixSource(playing, "Prime Video", "Netflix")
                                    && !SyncService.readNetflixSource(null, "Plex", "")
                                    && !SyncService.readNetflixSource(null, "Plex", "Prime Video")
                                    && SyncService.readNetflixSource(plexEnd, "Plex", "Netflix")
                                    && PlexServerSource.eligible(plexEnd, "Plex", "Plex")
                                    && PlexServerSource.webhookEligible(plexEnd, true, "Plex"),
                            "Owner recovery bypassed another player or used an ended/foreign"
                                + " owner");
                    for (String state :
                            new String[] {"PLAYING", "PAUSED", "IDENTITY_HOLD", "BUFFERING"})
                        SelfTestRunner.check(
                                PlexServerSource.webhookEligible(
                                        new JSONObject().put("app", "Netflix").put("state", state),
                                        true,
                                        "Netflix"),
                                "Nonterminal state blocked the ordinary ownership check: " + state);
                });
        r.test(
                "Netflix seek during acquisition rechecks only its correlated pending identity",
                () -> {
                    for (boolean movie : new boolean[] {false, true}) {
                        NetflixSource source = pendingSource(r, movie);
                        String selected = source.resetIdentity("99", "local-token", 2130);
                        SelfTestRunner.check(
                                selected.equals("12") && source.accepted == null,
                                "Acquisition seek kept the obsolete ID or accepted its hint");
                        source.resetAt = 2130;
                        source.resetOldId = selected;
                        SelfTestRunner.check(
                                source.legacyIdentity(
                                                pendingMetadata(movie, 120),
                                                null,
                                                null,
                                                35,
                                                2135,
                                                2120,
                                                "local-token")
                                        == null,
                                "A pre-reset snapshot supplied recovery proof");
                        for (int elapsed : new int[] {10, 70, 130}) {
                            double at = 2130 + elapsed, position = 30 + elapsed;
                            JSONObject result =
                                    source.legacyIdentity(
                                            pendingMetadata(movie, position),
                                            null,
                                            null,
                                            position,
                                            at,
                                            at,
                                            "local-token");
                            SelfTestRunner.check(
                                    (result != null) == (elapsed == 130),
                                    "Pending seek lost recovery or borrowed pre-seek samples");
                        }
                        SelfTestRunner.check(
                                r.actions("start") == 0 && r.actions("stop") == 0,
                                "An acquisition hint wrote playback or history");
                    }
                });
        r.test(
                "Netflix pending reset hint rejects unbound clocks and preserves established"
                        + " playback",
                () -> {
                    for (String variant :
                            new String[] {
                                "missing",
                                "stale",
                                "future",
                                "session",
                                "empty_session",
                                "clock",
                                "cleared_clock",
                                "accepted",
                                "checkpoint"
                            }) {
                        NetflixSource source = pendingSource(r, true);
                        double now = 2130;
                        String token = "local-token";
                        if (variant.equals("missing")) source.historyProof.clear();
                        if (variant.equals("stale")) now = 2220;
                        if (variant.equals("future")) now = 2119;
                        if (variant.equals("session")) token = "another";
                        if (variant.equals("empty_session")) token = "";
                        if (variant.equals("clock")) source.lastPosition = 500;
                        if (variant.equals("cleared_clock")) source.historyProof.clock.clear();
                        if (variant.equals("accepted"))
                            source.accepted = NetflixMovieTests.meta(120);
                        if (variant.equals("checkpoint"))
                            source.playingCheckpoint =
                                    NetflixMovieTests.point(2120, 120, "PLAYING");
                        SelfTestRunner.check(
                                source.resetIdentity("99", token, now).equals("99"),
                                "Untrusted pending hint changed the reset target: " + variant);
                    }
                });
        r.test(
                "Netflix legacy successor discovery keeps its bounded fast refresh budget",
                () -> {
                    NetflixSource source = legacySource(r);
                    source.identityWaitAt = source.nextEpisodeWaitAt = 2000;
                    JSONObject sample =
                            new JSONObject()
                                    .put("history_source", NetflixHistoryProof.LEGACY)
                                    .put("updated_at_epoch_ms", 2170000)
                                    .put("known_episode_candidate", episode(12, 6, 2500))
                                    .put(
                                            "metadata_hint",
                                            new JSONObject().put("candidate", episode(13, 7, 120)));
                    SelfTestRunner.check(
                            source.refreshInterval(true, 2180, sample) == 20,
                            "Legacy hint was discarded before the transition refresh decision");
                    SelfTestRunner.check(
                            source.accepted == null,
                            "A faster metadata read must not accept the hinted episode");
                    for (String invalid :
                            new String[] {
                                "wrong-series", "wrong-predecessor", "unrelated", "stale", "future"
                            }) {
                        JSONObject bad = new JSONObject(sample.toString());
                        JSONObject hint =
                                bad.getJSONObject("metadata_hint").getJSONObject("candidate");
                        if (invalid.equals("wrong-series")) hint.put("metadata_series_id", 999);
                        if (invalid.equals("wrong-predecessor"))
                            hint.put("metadata_previous_episode_id", 999);
                        if (invalid.equals("unrelated")) hint.put("episode", 9);
                        if (invalid.equals("stale")) bad.put("updated_at_epoch_ms", 2000000);
                        if (invalid.equals("future")) bad.put("updated_at_epoch_ms", 2200000);
                        SelfTestRunner.check(
                                source.refreshInterval(true, 2180, bad) == 60,
                                "Unverified successor entered fast acquisition: " + invalid);
                    }
                    SelfTestRunner.check(
                            source.refreshInterval(false, 2180, sample) == 60
                                    && source.refreshInterval(
                                                    true,
                                                    2300,
                                                    new JSONObject(sample.toString())
                                                            .put("updated_at_epoch_ms", 2300000))
                                            == 120,
                            "Successor acquisition exceeded its playing/time budget");
                });
        r.test(
                "Netflix season successor requires canonical finale linkage and advancing proof",
                () -> {
                    NetflixSource source = legacySource(r);
                    for (int mark : new int[] {60, 120, 180}) {
                        JSONObject hint =
                                episode(13, 1, mark)
                                        .put("season", 2)
                                        .put("metadata_series_id", 100)
                                        .put("metadata_previous_episode_id", 12);
                        JSONObject pinned = episode(12, 6, 2500).put("metadata_series_id", 100);
                        JSONObject result =
                                source.legacyIdentity(
                                        episode(12, 6, 2500),
                                        hint,
                                        pinned,
                                        mark + 20,
                                        2000 + mark,
                                        2000 + mark,
                                        "local-token");
                        SelfTestRunner.check(
                                (result != null) == (mark == 180),
                                "Cross-season successor was lost or accepted without three"
                                        + " publications");
                        if (result != null) {
                            SelfTestRunner.check(
                                    result.optBoolean("legacy_bound_metadata_correlated")
                                            && result.optInt("season") == 2
                                            && result.optInt("episode") == 1,
                                    "Season transition borrowed the previous episode identity");
                        }
                    }
                });
        r.test(
                "Netflix successor identity is independent of the prior watched threshold",
                () -> {
                    for (int season : new int[] {1, 2}) {
                        for (double priorPosition : new double[] {1200, 2250}) {
                            NetflixSource source = legacySource(r);
                            JSONObject priorMap =
                                    r.db.get("active")
                                            .getJSONObject("mapping")
                                            .put("trakt_episode_id", 1)
                                            .put("cast_title", "Prior episode");
                            for (int at : new int[] {1990, 1995})
                                r.engine.observe(
                                        r.point(
                                                        at,
                                                        priorPosition - (1995 - at),
                                                        "PLAYING",
                                                        "netflix:12")
                                                .put("app", "Netflix")
                                                .put("duration", 2700)
                                                .put("title", "Prior episode"),
                                        priorMap);
                            for (int mark : new int[] {60, 120, 180}) {
                                JSONObject hint =
                                        episode(13, season == 1 ? 7 : 1, mark)
                                                .put("season", season)
                                                .put("metadata_previous_episode_id", 12);
                                JSONObject result =
                                        source.legacyIdentity(
                                                episode(12, 6, priorPosition),
                                                hint,
                                                episode(12, 6, priorPosition),
                                                mark + 20,
                                                2000 + mark,
                                                2000 + mark,
                                                "local-token");
                                SelfTestRunner.check(
                                        (result != null) == (mark == 180),
                                        "Partial prior blocked a canonical successor or bypassed"
                                                + " proof");
                            }
                            JSONObject nextMap =
                                    new JSONObject(priorMap.toString())
                                            .put("provider_id", "netflix:13")
                                            .put("trakt_episode_id", 2)
                                            .put("season", season)
                                            .put("episode", season == 1 ? 7 : 1)
                                            .put("cast_title", "Next episode");
                            for (int at : new int[] {2180, 2185})
                                r.engine.observe(
                                        r.point(at, 200 + (at - 2180), "PLAYING", "netflix:13")
                                                .put("app", "Netflix")
                                                .put("duration", 2700)
                                                .put("title", "Next episode"),
                                        nextMap);
                            SelfTestRunner.check(
                                    r.actions("stop") == 0
                                            && r.actions("start") == 2
                                            && r.engine
                                                    .active
                                                    .getJSONObject("mapping")
                                                    .optString("provider_id")
                                                    .equals("netflix:13"),
                                    "Successor failed to start or fabricated a watched prior");
                        }
                    }
                });
        r.test(
                "Netflix season successor rejects absent conflicting and out-of-bound evidence",
                () -> {
                    for (String invalid :
                            new String[] {
                                "missing-finale",
                                "wrong-finale",
                                "missing-pinned-series",
                                "missing-series",
                                "other-series",
                                "skip-season",
                                "not-first",
                                "negative-position",
                                "expired",
                                "hidden"
                            }) {
                        NetflixSource source = legacySource(r);
                        JSONObject hint =
                                episode(13, 1, 60)
                                        .put("season", 2)
                                        .put("metadata_series_id", 100)
                                        .put("metadata_previous_episode_id", 12);
                        JSONObject pinned = episode(12, 6, 2500).put("metadata_series_id", 100);
                        JSONObject prior = r.db.get("active");
                        switch (invalid) {
                            case "missing-finale":
                                hint.remove("metadata_previous_episode_id");
                                break;
                            case "wrong-finale":
                                hint.put("metadata_previous_episode_id", 11);
                                break;
                            case "missing-pinned-series":
                                pinned.remove("metadata_series_id");
                                break;
                            case "missing-series":
                                hint.remove("metadata_series_id");
                                break;
                            case "other-series":
                                pinned.put("metadata_series_id", 101);
                                break;
                            case "skip-season":
                                hint.put("season", 3);
                                break;
                            case "not-first":
                                hint.put("episode", 2);
                                break;
                            case "negative-position":
                                prior.put("position", -1);
                                break;
                            case "expired":
                                source.resetAt = 1000;
                                break;
                            case "hidden":
                                hint.put("hidden_episode_numbers", true);
                                break;
                        }
                        SelfTestRunner.check(
                                !NetflixSource.legacyHintEligible(
                                        hint, pinned, null, prior, source.resetAt, "12", 2060),
                                "Invalid season transition accepted: " + invalid);
                    }
                });
        r.test(
                "Netflix legacy bound hints reject missing or conflicting prior identity",
                () -> {
                    for (String invalid :
                            new String[] {
                                "cold", "no-reset", "future-reset", "expired", "other-provider",
                                "missing-link", "ended", "completed", "wrong-pinned",
                                        "wrong-series",
                                "skip", "season", "hidden", "runtime", "old-coordinates"
                            }) {
                        NetflixSource source = legacySource(r);
                        JSONObject hint = episode(13, 7, 60), pinned = episode(12, 6, 2500);
                        JSONObject prior = r.db.get("active");
                        switch (invalid) {
                            case "cold":
                                prior = null;
                                break;
                            case "no-reset":
                                source.resetAt = 0;
                                break;
                            case "future-reset":
                                source.resetAt = 2200;
                                break;
                            case "expired":
                                source.resetAt = 1000;
                                break;
                            case "other-provider":
                                prior.getJSONObject("mapping").put("provider_id", "plex:12");
                                break;
                            case "missing-link":
                                hint.remove("metadata_previous_episode_id");
                                break;
                            case "ended":
                                prior.put("ended", true);
                                break;
                            case "completed":
                                prior.put("completed", true);
                                break;
                            case "wrong-pinned":
                                pinned.put("netflix_id", 99);
                                break;
                            case "wrong-series":
                                hint.put("show", "Another Series");
                                break;
                            case "skip":
                                hint.put("episode", 8);
                                break;
                            case "season":
                                hint.put("season", 2);
                                break;
                            case "hidden":
                                hint.put("hidden_episode_numbers", true);
                                break;
                            case "runtime":
                                pinned.put("metadata_duration_raw", 2600);
                                break;
                            case "old-coordinates":
                                prior.getJSONObject("mapping").put("episode", 5);
                                break;
                        }
                        SelfTestRunner.check(
                                !NetflixSource.legacyHintEligible(
                                        hint, pinned, null, prior, source.resetAt, "12", 2060),
                                "Invalid bound hint accepted: " + invalid);
                    }
                });
        r.test(
                "Netflix legacy bound metadata cannot bypass playback and publication clock proof",
                () -> {
                    for (String invalid :
                            new String[] {
                                "paused",
                                "empty-token",
                                "token-change",
                                "duplicate",
                                "frozen",
                                "stale",
                                "future",
                                "unrelated-clock"
                            }) {
                        NetflixSource source = legacySource(r);
                        if (invalid.equals("paused")) source.localPlaying = false;
                        for (int mark : new int[] {60, 120, 180}) {
                            double bookmark =
                                    invalid.equals("frozen") || invalid.equals("duplicate")
                                            ? 60
                                            : mark;
                            double position =
                                    invalid.equals("unrelated-clock") ? mark + 600 : mark + 20;
                            double read = 2000 + mark;
                            if (invalid.equals("duplicate")) read = 2060;
                            if (invalid.equals("stale")) read -= 200;
                            if (invalid.equals("future")) read += 10;
                            String token =
                                    invalid.equals("empty-token")
                                            ? ""
                                            : invalid.equals("token-change") && mark == 180
                                                    ? "other-token"
                                                    : "local-token";
                            SelfTestRunner.check(
                                    source.legacyIdentity(
                                                    episode(12, 6, 2500),
                                                    episode(13, 7, bookmark),
                                                    episode(12, 6, 2500),
                                                    position,
                                                    2000 + mark,
                                                    read,
                                                    token)
                                            == null,
                                    "Invalid clock gained autoplay identity: " + invalid);
                        }
                    }
                });
        r.test(
                "Netflix legacy known resume needs proof and established hint continuity stays"
                        + " fresh",
                () -> {
                    NetflixSource source = legacySource(r);
                    for (int mark : new int[] {60, 120, 180}) {
                        JSONObject result =
                                source.legacyIdentity(
                                        episode(12, 6, 2500),
                                        episode(12, 6, mark),
                                        episode(12, 6, mark),
                                        mark + 20,
                                        2000 + mark,
                                        2000 + mark,
                                        "local-token");
                        SelfTestRunner.check(
                                (result != null) == (mark == 180),
                                "Known resume skipped proof or failed to restore");
                        if (result != null) source.accepted = result;
                    }
                    SelfTestRunner.check(
                            source.legacyIdentity(
                                            episode(12, 6, 2500),
                                            episode(12, 6, 180),
                                            episode(12, 6, 180),
                                            205,
                                            2185,
                                            2185,
                                            "local-token")
                                    != null,
                            "Verified metadata needed another three publications");
                    JSONObject conflict =
                            source.legacyIdentity(
                                    episode(12, 6, 2500),
                                    episode(12, 7, 180),
                                    episode(12, 6, 180),
                                    205,
                                    2190,
                                    2190,
                                    "local-token");
                    SelfTestRunner.check(
                            conflict == null || conflict.optInt("episode") == 6,
                            "Conflicting numbering reused verified identity");
                });
        r.test(
                "Netflix legacy autoplay correlates exact next-episode metadata despite stale"
                        + " activity",
                () -> {
                    NetflixSource source = legacySource(r);
                    for (int mark : new int[] {60, 120, 180}) {
                        JSONObject result =
                                source.legacyIdentity(
                                        episode(12, 6, 2500),
                                        episode(13, 7, mark),
                                        episode(12, 6, 2500),
                                        mark + 20,
                                        2000 + mark,
                                        2000 + mark,
                                        "local-token");
                        SelfTestRunner.check(
                                (result != null) == (mark == 180),
                                "Hint bypassed proof or stale activity blocked correlated"
                                        + " autoplay");
                        if (result != null)
                            SelfTestRunner.check(
                                    result.optLong("netflix_id") == 13,
                                    "Previous episode reused for autoplay");
                    }
                });

        r.test(
                "Netflix seek and skip states are buffering, never terminal",
                () -> {
                    for (int code : TRANSITIONS)
                        SelfTestRunner.check(
                                NetflixSource.playbackState(code, false).equals("BUFFERING"),
                                "Nonterminal state became a stop: " + code);
                });
        r.test(
                "Netflix genuine pause and terminal states remain distinct",
                () -> {
                    SelfTestRunner.check(
                            NetflixSource.playbackState(PlaybackState.STATE_PAUSED, false)
                                            .equals("PAUSED")
                                    && NetflixSource.playbackState(PlaybackState.STATE_PAUSED, true)
                                            .equals("BUFFERING"),
                            "Pause debounce changed");
                    for (int code :
                            new int[] {
                                PlaybackState.STATE_NONE,
                                PlaybackState.STATE_STOPPED,
                                PlaybackState.STATE_ERROR
                            })
                        SelfTestRunner.check(
                                NetflixSource.playbackState(code, false).equals("IDLE"),
                                "Real stop lost its boundary");
                });
        r.test(
                "Netflix duplicate or competing active sessions hold identity",
                () -> {
                    SelfTestRunner.check(
                            NetflixSource.localConflict(2, PlaybackState.STATE_PAUSED, false)
                                            .equals("multiple_netflix_sessions")
                                    && NetflixSource.localConflict(
                                                    1, PlaybackState.STATE_PLAYING, false)
                                            .isEmpty(),
                            "Session uniqueness guard incorrect");
                    for (int code : TRANSITIONS)
                        SelfTestRunner.check(
                                !NetflixSource.localConflict(1, code, true).isEmpty()
                                        && !NetflixSource.otherPlaybackTakesOver(code, true),
                                "Competing player turned a seek into an end");
                    SelfTestRunner.check(
                            !NetflixSource.localConflict(1, PlaybackState.STATE_PLAYING, true)
                                    .isEmpty(),
                            "Two playing apps were accepted");
                });
        r.test(
                "Netflix prolonged forward/rewind cannot mark a near-end episode watched",
                () -> {
                    for (int code : TRANSITIONS) {
                        r.fresh();
                        JSONObject mapping = r.mapping("netflix:1");
                        r.engine.observe(
                                r.point(0, 90, "PLAYING", "netflix:1").put("app", "Netflix"),
                                mapping);
                        r.engine.observe(
                                r.point(5, 95, "PLAYING", "netflix:1").put("app", "Netflix"),
                                mapping);
                        double coverage = r.engine.coverage();
                        for (int i = 0; i < 3; i++)
                            r.engine.observe(
                                    r.point(
                                                    10 + i * 5,
                                                    99,
                                                    NetflixSource.playbackState(code, false),
                                                    "netflix:1")
                                            .put("app", "Netflix"),
                                    mapping);
                        SelfTestRunner.check(
                                r.actions("stop") == 0
                                        && r.engine.progress() == 95
                                        && r.engine.coverage() == coverage,
                                "Seeking advanced trusted progress or completed Netflix");
                    }
                });
        r.test(
                "Netflix ambiguous playback clears Now Playing without creating history",
                () -> {
                    r.fresh();
                    JSONObject mapping = r.mapping("netflix:1");
                    r.engine.observe(
                            r.point(0, 90, "PLAYING", "netflix:1").put("app", "Netflix"), mapping);
                    r.engine.observe(
                            r.point(5, 95, "PLAYING", "netflix:1").put("app", "Netflix"), mapping);
                    NetflixSource source = new NetflixSource(r.getTargetContext(), r.db);
                    JSONObject held =
                            source.hold(
                                    NetflixSource.localConflict(
                                            1, PlaybackState.STATE_PLAYING, true),
                                    10);
                    r.engine.observe(held, null);
                    r.engine.observe(new JSONObject(held.toString()).put("time", 15), null);
                    SelfTestRunner.check(
                            r.actions("stop") == 0
                                    && r.actions("pause") == 1
                                    && !r.engine.active.optBoolean("ended"),
                            "Ambiguous player completed or retained active tracking");
                });
    }
}
