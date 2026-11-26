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

    static void run(SelfTestRunner r) {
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
