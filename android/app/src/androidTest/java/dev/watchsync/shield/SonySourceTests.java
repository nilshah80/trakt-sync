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

    static JSONObject local(double at, double position) throws Exception {
        return new JSONObject()
                .put("time", at)
                .put("package", "com.sonyliv")
                .put("session_id", "fixture-local-sony")
                .put(
                        "uri",
                        "https://sonynondrmvod.akamaized.net/DASH/example/Show_Test_Ep0001_HD.mpd?signature=private")
                .put("title", "Test Show")
                .put("display_subtitle", "3")
                .put("duration", 1000)
                .put("raw_position", position)
                .put("projected_position", position + 300)
                .put("state_code", PlaybackState.STATE_PLAYING)
                .put("speed", 1)
                .put("ad_break", false)
                .put("seek_available", true);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Sony manifest identity accepts the provider CDN and rejects foreign authorities",
                () -> {
                    String path = "/DASH/example/Show_Test_Ep0001_HD_std.mpd";
                    for (String host :
                            new String[] {"cdn.sonyliv.com", "sonynondrmvod.akamaized.net"}) {
                        SelfTestRunner.check(
                                SonySource.asset("https://" + host + path + "?signature=private")
                                        .equals("Show_Test_Ep0001"),
                                "Published Sony CDN manifest was rejected");
                    }
                    for (String uri :
                            new String[] {
                                "http://cdn.sonyliv.com" + path,
                                "https://unrelated.akamaized.net" + path,
                                "https://sonynondrmvod.akamaized.net.example.org" + path,
                                "https://cdn.sonyliv.com.example.org" + path,
                                "https://user@cdn.sonyliv.com" + path,
                                "https://cdn.sonyliv.com:8443" + path,
                                "https://cdn.sonyliv.com" + path + "/extra",
                                "https://cdn.sonyliv.com/DASH/Show_Test_Ep0001_HD%2Fstd.mpd",
                                "https://cdn.sonyliv.com/DASH/Show_Test_Ep1234567.mpd",
                                "https://cdn.sonyliv.com/other.mpd?asset=Show_Test_Ep0001"
                            }) {
                        SelfTestRunner.check(
                                SonySource.asset(uri).isEmpty(),
                                "Untrusted or malformed manifest supplied Sony identity");
                    }
                });
        r.test(
                "Sony local acquisition retains exact public identity without Cast or a media URL",
                () -> {
                    double at = Store.now();
                    SonySource source = new SonySource(null);
                    JSONObject raw = local(at, 400);
                    JSONObject p =
                            LocalPlayback.reportedPlayer(
                                    new JSONObject().put("app", "com.sonyliv").put("time", at),
                                    "Plex",
                                    () -> null,
                                    () -> null,
                                    () -> source.local(raw));
                    SelfTestRunner.check(
                            "Sony LIV".equals(p.optString("app"))
                                    && "PLAYING".equals(p.optString("state"))
                                    && p.optString("provider_id").equals("sony:Show_Test_Ep0001")
                                    && p.optString("series_title").equals("Test Show")
                                    && p.optString("sony_bundle").equals("3")
                                    && p.optDouble("position") == 400
                                    && p.optDouble("duration") == 1000
                                    && CatalogBoundary.identity(p)
                                            .equals(p.optString("provider_id"))
                                    && !p.has("uri")
                                    && !p.toString().contains("signature")
                                    && !p.toString().contains("https://"),
                            "Local Sony identity/clock was lost, projected, or leaked its URL");
                });
        r.test(
                "Sony local ads freeze progress and resume before guarded pause and completion",
                () -> {
                    for (String signal : new String[] {"flag", "seek", "both"}) {
                        r.fresh();
                        SonySource source = new SonySource(null);
                        double at = Store.now() - 80;
                        JSONObject first = source.local(local(at, 900));
                        JSONObject mapping =
                                new JSONObject()
                                        .put("provider_id", first.getString("provider_id"))
                                        .put("provider", "sonyliv")
                                        .put("cast_title", first.getString("title"))
                                        .put("show", "Test Show")
                                        .put("duration", 1000)
                                        .put("trakt_episode_id", 1);
                        r.engine.observe(first, mapping);
                        r.engine.observe(source.local(local(at + 5, 905)), mapping);
                        double progress = r.engine.progress(), coverage = r.engine.coverage();
                        JSONObject ad = local(at + 10, 3);
                        if (!signal.equals("seek")) ad.put("ad_break", true);
                        if (!signal.equals("flag")) ad.put("seek_available", false);
                        JSONObject held = source.local(ad);
                        r.engine.observe(held, null);
                        r.engine.observe(
                                new JSONObject(held.toString()).put("time", at + 15), null);
                        SelfTestRunner.check(
                                held.optString("state").equals("AD_HOLD")
                                        && r.engine.progress() == progress
                                        && r.engine.coverage() == coverage
                                        && r.actions("stop") == 0
                                        && r.actions("pause") == 1
                                        && CatalogBoundary.identity(held).isEmpty(),
                                "Local " + signal + " ad counted as content or completion");
                        JSONObject staleEnd =
                                source.local(
                                        local(at + 20, 999)
                                                .put("state_code", PlaybackState.STATE_STOPPED));
                        SelfTestRunner.check(
                                !"IDLE".equals(staleEnd.optString("state")),
                                "Ad hold donated a stale Sony terminal");
                        r.engine.observe(source.local(local(at + 25, 910)), mapping);
                        r.engine.observe(source.local(local(at + 30, 915)), mapping);
                        JSONObject pause =
                                source.local(
                                        local(at + 35, 915)
                                                .put("state_code", PlaybackState.STATE_PAUSED)
                                                .put("speed", 0));
                        r.engine.observe(pause, mapping);
                        SelfTestRunner.check(
                                pause.optString("state").equals("PAUSED") && r.actions("stop") == 0,
                                "Ordinary local pause marked Sony watched");
                        r.engine.observe(source.local(local(at + 40, 920)), mapping);
                        r.engine.observe(source.local(local(at + 45, 925)), mapping);
                        double beforeEnd = r.engine.progress();
                        for (int i = 0; i < 2; i++) {
                            JSONObject end =
                                    source.local(
                                            local(at + 50 + i * 5, 999)
                                                    .put("state_code", PlaybackState.STATE_STOPPED)
                                                    .put("speed", 0));
                            SelfTestRunner.check(
                                    "IDLE".equals(end.optString("state"))
                                            && end.optDouble("position") == 925,
                                    "Local Sony terminal invented progress or lost identity");
                            r.engine.observe(end, mapping);
                        }
                        SelfTestRunner.check(
                                r.actions("stop") == 1
                                        && r.engine.active.optBoolean("completed")
                                        && r.engine.progress() == beforeEnd,
                                "Qualified local Sony completion was lost or duplicated");
                    }
                });
        r.test(
                "Sony local metadata and terminal conflicts remain held",
                () -> {
                    for (String invalid :
                            new String[] {
                                "uri",
                                "title",
                                "session",
                                "negative",
                                "past_end",
                                "duration",
                                "speed",
                                "competing"
                            }) {
                        SonySource source = new SonySource(null);
                        JSONObject raw = local(Store.now(), 100);
                        if (invalid.equals("uri"))
                            raw.put("uri", "https://example.org/Show_Test_Ep0001.mpd");
                        if (invalid.equals("title")) raw.put("title", "");
                        if (invalid.equals("session")) raw.put("session_id", "");
                        if (invalid.equals("negative")) raw.put("raw_position", -1);
                        if (invalid.equals("past_end")) raw.put("raw_position", 1006);
                        if (invalid.equals("duration")) raw.put("duration", 0);
                        if (invalid.equals("speed")) raw.put("speed", 0);
                        if (invalid.equals("competing"))
                            raw.put("hold_reason", "competing_local_playback");
                        JSONObject p = source.local(raw);
                        SelfTestRunner.check(
                                "AD_HOLD".equals(p.optString("state"))
                                        && CatalogBoundary.identity(p).isEmpty(),
                                "Unsafe local Sony proof accepted: " + invalid);
                    }
                    for (String conflict :
                            new String[] {
                                "asset", "session", "title", "duration", "stale", "ad", "seek"
                            }) {
                        SonySource source = new SonySource(null);
                        double at = Store.now() - 5;
                        source.local(local(at, 950));
                        JSONObject raw =
                                local(at + 5, 999).put("state_code", PlaybackState.STATE_STOPPED);
                        if (conflict.equals("asset"))
                            raw.put("uri", "https://cdn.sonyliv.com/Show_Test_Ep0002.mpd");
                        if (conflict.equals("session")) raw.put("session_id", "another-session");
                        if (conflict.equals("title")) raw.put("title", "Different Show");
                        if (conflict.equals("duration")) raw.put("duration", 1100);
                        if (conflict.equals("stale")) raw.put("time", at + 31);
                        if (conflict.equals("ad")) raw.put("ad_break", true);
                        if (conflict.equals("seek")) raw.put("seek_available", false);
                        SelfTestRunner.check(
                                !"IDLE".equals(source.local(raw).optString("state")),
                                "Conflicting local proof emitted a Sony terminal: " + conflict);
                    }
                });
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
