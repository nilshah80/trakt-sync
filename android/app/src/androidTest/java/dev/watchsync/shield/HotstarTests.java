package dev.watchsync.shield;

import org.json.JSONObject;

final class HotstarTests {
    static final String URL =
            "https://assets.cdn.hotstar.com/videos/hotstarint/v3/12345678/87654321/asset/master.mpd?example=ignored";
    static final String ALTERNATE =
            "https://hses8-vod-cf.cdn.hotstar.com/videos/hotstar/asset_namespace/12345678/87654321/v3/asset/master.mpd?example=ignored";
    static final String WORLD =
            "https://hses9-vod-jiol.cdn.hotstar.com/videos/world/asset_namespace/1260000001/1270000002/v3/asset/master.mpd?example=ignored";

    static void check(boolean x, String why) {
        SelfTestRunner.check(x, why);
    }

    static boolean rejected(String value) {
        try {
            HotstarSource.ids(value);
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar world CDN layout extracts only its canonical show and episode slots",
                () -> {
                    JSONObject m = HotstarSource.ids(WORLD);
                    check(
                            m.length() == 2
                                    && m.getString("show_id").equals("1260000001")
                                    && m.getString("episode_id").equals("1270000002")
                                    && !m.toString().contains("ignored"),
                            "World layout failed or retained stream capabilities");
                });
        r.test(
                "Hotstar world layout preserves trusted origin checks",
                () -> {
                    for (String value :
                            new String[] {
                                WORLD.replace("https:", "http:"),
                                WORLD.replace(
                                        ".cdn.hotstar.com/", ".cdn.hotstar.com.evil.invalid/"),
                                WORLD.replace("https://", "https://someone@")
                            }) check(rejected(value), "Untrusted world origin accepted");
                });
        r.test(
                "Hotstar world layout rejects changed versions encoded separators and ambiguous slots",
                () -> {
                    for (String value :
                            new String[] {
                                WORLD.replace("/world/", "/worldly/"),
                                WORLD.replace("/v3/", "/v9/"),
                                WORLD.replace("asset_namespace/", "asset_namespace/extra/"),
                                WORLD.replace("1270000002/", "1260000001/"),
                                WORLD.replace("1270000002/", "123/"),
                                WORLD.replace("/1260000001/", "%2F1260000001/"),
                                WORLD.replace(
                                        "asset_namespace/",
                                        new String(new char[129]).replace('\0', 'x') + "/")
                            }) check(rejected(value), "Unknown or ambiguous world path accepted");
                });
        r.test(
                "Hotstar extracts only canonical public episode identifiers",
                () -> {
                    JSONObject m = HotstarSource.ids(URL);
                    check(
                            m.length() == 2
                                    && m.getString("show_id").equals("12345678")
                                    && m.getString("episode_id").equals("87654321")
                                    && !m.toString().contains("ignored"),
                            "URI or query leaked into identity");
                });
        r.test(
                "Hotstar alternate CDN layout retains only canonical show and episode IDs",
                () -> {
                    JSONObject m = HotstarSource.ids(ALTERNATE);
                    check(
                            m.length() == 2
                                    && m.getString("show_id").equals("12345678")
                                    && m.getString("episode_id").equals("87654321")
                                    && !m.toString().contains("ignored"),
                            "Alternate layout failed or retained signed URI");
                });
        r.test(
                "Hotstar alternate layout requires the trusted HTTPS CDN origin",
                () -> {
                    for (String value :
                            new String[] {
                                ALTERNATE.replace("https:", "http:"),
                                ALTERNATE.replace(
                                        ".cdn.hotstar.com/", ".cdn.hotstar.com.evil.invalid/"),
                                ALTERNATE.replace("https://", "https://someone@")
                            }) check(rejected(value), "Untrusted alternate origin accepted");
                });
        r.test(
                "Hotstar alternate layout requires canonical slots and known version",
                () -> {
                    for (String value :
                            new String[] {
                                ALTERNATE.replace("/v3/", "/v9/"),
                                ALTERNATE.replace("/hotstar/", "/unknown/"),
                                ALTERNATE.replace("asset_namespace/", "asset_namespace/extra/"),
                                ALTERNATE.replace("87654321/", "12345678/"),
                                ALTERNATE.replace("87654321/", "123/"),
                                ALTERNATE.replace("12345678/", "not-an-id/")
                            })
                        check(rejected(value), "Unknown or ambiguous alternate layout accepted");
                });
        r.test(
                "Hotstar path cannot be recovered from a query or decoded separators",
                () -> {
                    for (String value :
                            new String[] {
                                "https://assets.cdn.hotstar.com/unknown?next=/hotstarint/v3/12345678/87654321/",
                                ALTERNATE.replace("/12345678/", "%2F12345678/"),
                                ALTERNATE.replace("/videos/", "/prefix/videos/"),
                                URL.replace("/videos/", "/prefix/videos/")
                            }) check(rejected(value), "Noncanonical embedded path accepted");
                });
        r.test(
                "Hotstar asset numbers and query IDs never replace the canonical pair",
                () -> {
                    for (String url : new String[] {ALTERNATE, WORLD}) {
                        JSONObject expected = HotstarSource.ids(url),
                                m =
                                        HotstarSource.ids(
                                                url.replace(
                                                        "asset/master.mpd?example=ignored",
                                                        "11111111/22222222/master.mpd?episode_id=33333333&show_id=44444444"));
                        check(
                                m.getString("show_id").equals(expected.getString("show_id"))
                                        && m.getString("episode_id")
                                                .equals(expected.getString("episode_id")),
                                "Asset or query number became identity");
                    }
                });
        r.test(
                "Hotstar legacy layout without videos prefix remains supported",
                () -> {
                    check(
                            HotstarSource.ids(URL.replace("/videos/", "/"))
                                    .getString("episode_id")
                                    .equals("87654321"),
                            "Existing origin layout regressed");
                });
        r.test(
                "Apple capped viewing completes on a verified alternate Hotstar identity during catalog outage",
                () -> {
                    double at = CatalogOutageTests.prepare(r, "Apple TV", 96.25);
                    r.engine.active.put("seek_pending", true);
                    r.db.put("active", r.engine.active);
                    r.engine = new Engine(r.db);
                    JSONObject ids = HotstarSource.ids(ALTERNATE),
                            p =
                                    CatalogOutageTests.point("JioHotstar", 1, at - 10, 20)
                                            .put("provider_id", ids.getString("episode_id"))
                                            .put("hotstar_show_id", ids.getString("show_id"))
                                            .put(
                                                    "source",
                                                    "native_hotstar_matching_mediasession_and_cast");
                    r.engine.observe(CatalogOutageTests.held(p), null);
                    check(r.actions("stop") == 0, "One new frame finished Apple");
                    r.engine.observe(
                            CatalogOutageTests.held(
                                    new JSONObject(p.toString())
                                            .put("time", at - 5)
                                            .put("position", 25)),
                            null);
                    check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.progress() == 96.25
                                    && r.actions("start") == 1,
                            "Persisted Apple completion waited for the next Trakt match or started an unknown item");
                });
        r.test(
                "Hotstar fallback rejects non-HTTPS media origins",
                () -> {
                    check(rejected(URL.replace("https:", "http:")), "Plain HTTP accepted");
                });
        r.test(
                "Hotstar fallback rejects lookalike origins",
                () -> {
                    check(
                            rejected(
                                            URL.replace(
                                                    "assets.cdn.hotstar.com",
                                                    "assets.cdn.hotstar.com.evil.invalid"))
                                    && rejected(
                                            URL.replace(
                                                    "assets.cdn.hotstar.com",
                                                    "evilcdn.hotstar.com")),
                            "Untrusted origin accepted");
                });
        r.test(
                "Hotstar fallback rejects userinfo in origin",
                () -> {
                    check(
                            rejected(URL.replace("https://", "https://someone@")),
                            "Origin userinfo accepted");
                });
        r.test(
                "Hotstar fallback rejects unknown stream layout",
                () -> {
                    check(
                            rejected(URL.replace("hotstarint/v3/", "unknown/")),
                            "Unknown path accepted");
                });
        r.test(
                "Hotstar fallback rejects a series ID reused as episode ID",
                () -> {
                    check(
                            rejected(URL.replace("87654321", "12345678")),
                            "Series mistaken for episode");
                });
        r.test(
                "Hotstar fallback accepts missing Cast identity",
                () -> {
                    check(
                            HotstarSource.labelsAgree("", "", "87654321", "S1 E8 Test"),
                            "Missing identity could not recover");
                });
        r.test(
                "Hotstar fallback never replaces conflicting content identity",
                () -> {
                    check(
                            !HotstarSource.labelsAgree("11111111", "", "87654321", "S1 E8 Test"),
                            "Conflicting Cast identity overwritten");
                });
        r.test(
                "Hotstar fallback never replaces a conflicting title",
                () -> {
                    check(
                            !HotstarSource.labelsAgree("", "S1 E7 Other", "87654321", "S1 E8 Test"),
                            "Conflicting title overwritten");
                });
        r.test(
                "Hotstar rich episode transition replaces the fallback terminal context",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    JSONObject a =
                            new JSONObject()
                                    .put("provider_id", "12345678")
                                    .put("title", "S1 E1 First")
                                    .put("duration", 100)
                                    .put("position", 50)
                                    .put("seek_available", true)
                                    .put("session_id", "same-player")
                                    .put("time", 1)
                                    .put("state", "PLAYING");
                    source.poll(a);
                    source.poll(
                            new JSONObject(a.toString())
                                    .put("provider_id", "87654321")
                                    .put("title", "S1 E2 Second"));
                    JSONObject end =
                            source.poll(
                                    new JSONObject()
                                            .put("provider_id", "")
                                            .put("title", "")
                                            .put("duration", 100)
                                            .put("position", 50)
                                            .put("seek_available", true)
                                            .put("session_id", "same-player")
                                            .put("time", 2)
                                            .put("state", "IDLE"));
                    check(
                            end.getString("provider_id").equals("87654321"),
                            "Old episode inherited a new item terminal event");
                });
        r.test(
                "Clock matching accepts already-advancing raw playback position",
                () -> {
                    check(
                            PlaybackClocks.matchedCast(200, 200, 228) == 200,
                            "Raw clock incorrectly extrapolated twice");
                });
        r.test(
                "Clock matching accepts standard timestamp-projected position",
                () -> {
                    check(
                            PlaybackClocks.matchedCast(228, 200, 228) == 228,
                            "Standard projected clock rejected");
                });
        r.test(
                "Clock matching rejects both local clocks disagreeing with Cast",
                () -> {
                    check(
                            Double.isNaN(PlaybackClocks.matchedCast(300, 200, 228)),
                            "Clock conflict accepted");
                });
        r.test(
                "Clock matching rejects invalid Cast or raw position",
                () -> {
                    check(
                            Double.isNaN(PlaybackClocks.matchedCast(Double.NaN, 0, 0))
                                    && Double.isNaN(PlaybackClocks.matchedCast(1, -1, 1)),
                            "Invalid local clock accepted");
                });
    }
}
