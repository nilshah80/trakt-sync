package dev.watchsync.shield;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import org.json.JSONObject;

final class SonySourceTests {
    static MediaMetadata metadata(boolean ad) {
        return new MediaMetadata.Builder()
                .putString(
                        MediaMetadata.METADATA_KEY_MEDIA_URI,
                        "https://cdn.sonyliv.com/Show_Test_Ep0001.mpd?private-signature=omitted")
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Test Show")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 1000000)
                .putLong("android.media.metadata.ADVERTISEMENT", ad ? 1 : 0)
                .build();
    }

    static PlaybackState state(int code, long position, long age) {
        return new PlaybackState.Builder()
                .setState(
                        code,
                        position,
                        code == PlaybackState.STATE_PLAYING ? 1 : 0,
                        android.os.SystemClock.elapsedRealtime() - age)
                .build();
    }

    static JSONObject cast(double at, double position, String state) throws Exception {
        return new JSONObject()
                .put("app", "Sony LIV")
                .put("time", at)
                .put("state", state)
                .put("title", "Test Show")
                .put("position", position)
                .put("duration", 1000)
                .put("session_id", "fixture-sony-session")
                .put("seek_available", true)
                .put("ad_break", false)
                .put("speed", 1);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Sony local advertisement is held even without a Cast ad flag",
                () -> {
                    SonySource source = new SonySource(r.getTargetContext());
                    JSONObject p =
                            source.bind(
                                    cast(Store.now(), 950, "PLAYING"),
                                    metadata(true),
                                    state(PlaybackState.STATE_PLAYING, 950000, 0));
                    SelfTestRunner.check(
                            p.optString("state").equals("AD_HOLD") && source.held,
                            "Local advertisement became episode playback");
                });
        r.test(
                "Sony stale Cast playing cannot override a local pause",
                () -> {
                    SonySource source = new SonySource(r.getTargetContext());
                    JSONObject p =
                            source.bind(
                                    cast(Store.now(), 950, "PLAYING"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PAUSED, 950000, 0));
                    SelfTestRunner.check(
                            p.optString("hold_reason").equals("state_disagreement"),
                            "Contradictory local pause was ignored");
                });
        r.test(
                "Sony paused Cast cannot override a local playing clock",
                () -> {
                    SonySource source = new SonySource(r.getTargetContext());
                    JSONObject p =
                            source.bind(
                                    cast(Store.now(), 950, "PAUSED"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PLAYING, 950000, 0));
                    SelfTestRunner.check(
                            p.optString("state").equals("AD_HOLD"),
                            "Contradictory paused clock accepted");
                });
        r.test(
                "Sony coarse local anchor can agree through bounded clock projection",
                () -> {
                    SonySource source = new SonySource(r.getTargetContext());
                    JSONObject p =
                            source.bind(
                                    cast(Store.now(), 950, "PLAYING"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PLAYING, 940000, 10000));
                    SelfTestRunner.check(
                            p.optString("state").equals("PLAYING")
                                    && !p.toString().contains("private-signature"),
                            "Coherent projected playback rejected or URI persisted");
                });
        r.test(
                "Sony mismatched clock remains held",
                () -> {
                    SonySource source = new SonySource(r.getTargetContext());
                    JSONObject p =
                            source.bind(
                                    cast(Store.now(), 950, "PLAYING"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PLAYING, 600000, 0));
                    SelfTestRunner.check(
                            p.optString("hold_reason").equals("clock_disagreement"),
                            "Different clock accepted");
                });
        r.test(
                "Sony local-only ad freezes trusted content progress and cannot finish it",
                () -> {
                    r.fresh();
                    SonySource source = new SonySource(r.getTargetContext());
                    double at = Store.now();
                    JSONObject a =
                            source.bind(
                                    cast(at - 5, 950, "PLAYING"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PLAYING, 950000, 0));
                    JSONObject b =
                            source.bind(
                                    cast(at, 955, "PLAYING"),
                                    metadata(false),
                                    state(PlaybackState.STATE_PLAYING, 955000, 0));
                    JSONObject m =
                            new JSONObject()
                                    .put("provider_id", a.getString("provider_id"))
                                    .put("cast_title", a.getString("title"))
                                    .put("duration", 1000)
                                    .put("trakt_episode_id", 1);
                    r.engine.observe(a, m);
                    r.engine.observe(b, m);
                    double progress = r.engine.progress(), coverage = r.engine.coverage();
                    JSONObject ad =
                            source.bind(
                                    cast(at + 5, 999, "PLAYING"),
                                    metadata(true),
                                    state(PlaybackState.STATE_PLAYING, 999000, 0));
                    r.engine.observe(ad, null);
                    r.engine.observe(new JSONObject(ad.toString()).put("time", at + 10), null);
                    SelfTestRunner.check(
                            r.engine.progress() == progress
                                    && r.engine.coverage() == coverage
                                    && r.actions("stop") == 0
                                    && r.actions("pause") == 1,
                            "Ad time advanced completion or coverage");
                    JSONObject idle = cast(at + 15, 1000, "IDLE");
                    SelfTestRunner.check(
                            source.terminal(idle) == null,
                            "Ad hold emitted a stale episode terminal");
                });
    }
}
