package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

final class HotstarTests {
    static final String URL =
            "https://assets.cdn.hotstar.com/videos/hotstarint/v3/12345678/87654321/asset/master.mpd?example=ignored";
    static final String ALTERNATE =
            "https://hses8-vod-cf.cdn.hotstar.com/videos/hotstar/asset_namespace/12345678/87654321/v3/asset/master.mpd?example=ignored";
    static final String WORLD =
            "https://hses9-vod-jiol.cdn.hotstar.com/videos/world/asset_namespace/1260000001/1270000002/v3/asset/master.mpd?example=ignored";
    static final String DIRECT =
            WORLD.replace("hses9-vod-jiol.cdn.hotstar.com", "hses9.hotstar.com");
    static final String DISNEY = WORLD.replace("/world/", "/disney/");
    static final String HOTSTARINT_V3_SUFFIX =
            WORLD.replace("/world/asset_namespace/", "/hotstarint/");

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
                "Hotstar canonical path contract covers CDN direct-host and legacy layouts",
                () -> {
                    for (String[] row :
                            new String[][] {
                                {URL, "12345678", "87654321"},
                                {
                                    URL.replace("/videos/", "/gsvod1/movies-prod-origin1/videos/"),
                                    "12345678",
                                    "87654321"
                                },
                                {URL.replace("/videos/", "/"), "12345678", "87654321"},
                                {ALTERNATE, "12345678", "87654321"},
                                {WORLD, "1260000001", "1270000002"},
                                {DISNEY, "1260000001", "1270000002"},
                                {HOTSTARINT_V3_SUFFIX, "1260000001", "1270000002"},
                                {
                                    HOTSTARINT_V3_SUFFIX.replace(
                                            "/videos/", "/gsvod1/movies-prod-origin1/videos/"),
                                    "1260000001",
                                    "1270000002"
                                },
                                {
                                    WORLD.replace("/videos/", "/gsvod1/movies-prod-origin1/videos/"),
                                    "1260000001",
                                    "1270000002"
                                },
                                {DIRECT, "1260000001", "1270000002"},
                                {
                                    DIRECT.replace("hses9.hotstar.com", "HSES9.HOTSTAR.COM"),
                                    "1260000001",
                                    "1270000002"
                                },
                                {
                                    DIRECT.replace("hses9.hotstar.com", "hses8.hotstar.com:443"),
                                    "1260000001",
                                    "1270000002"
                                }
                            }) {
                        JSONObject ids = HotstarSource.ids(row[0]);
                        check(
                                ids.length() == 2
                                        && ids.getString("show_id").equals(row[1])
                                        && ids.getString("episode_id").equals(row[2])
                                        && !ids.toString().contains("ignored"),
                                "Canonical identity lost or raw stream data retained");
                    }
                });
        r.test(
                "Hotstar origin contract rejects untrusted authorities for each supported layout",
                () -> {
                    for (String url :
                            new String[] {
                                URL, ALTERNATE, WORLD, DIRECT, DISNEY, HOTSTARINT_V3_SUFFIX,
                                URL.replace("/videos/", "/gsvod1/movies-prod-origin1/videos/")
                            }) {
                        String host = new java.net.URI(url).getHost();
                        for (String bad :
                                new String[] {
                                    url.replace("https:", "http:"),
                                    url.replace(host, host + ".evil.invalid"),
                                    url.replace(host, "someone@" + host),
                                    url.replace(host, host + ":8443"),
                                    url + "#fragment"
                                }) check(rejected(bad), "Untrusted media authority accepted");
                    }
                    for (String host :
                            new String[] {
                                "evilhses9.hotstar.com",
                                "hses.hotstar.com",
                                "hses9.example.com",
                                "www.hotstar.com",
                                "evilcdn.hotstar.com"
                            })
                        check(
                                rejected(DIRECT.replace("hses9.hotstar.com", host)),
                                "Lookalike media origin accepted");
                });
        r.test(
                "Hotstar canonical grammar rejects embedded paths changed slots and unknown"
                    + " versions",
                () -> {
                    for (String prefix :
                            new String[] {
                                "/prefix/",
                                "/gsvod1/movies-prod-origin2/",
                                "/gsvod1/movies-prod-origin1/extra/",
                                "/extra/gsvod1/movies-prod-origin1/",
                                "/gsvod1/movies-prod-origin1/gsvod1/movies-prod-origin1/",
                                "/gsvod1/movies-prod-origin1/../",
                                "/gsvod1%2Fmovies-prod-origin1/"
                            })
                        check(
                                rejected(URL.replace("/videos/", prefix + "videos/")),
                                "Unrecognized or nested storage prefix was accepted");
                    for (String url : new String[] {ALTERNATE, WORLD, DIRECT, DISNEY}) {
                        String show = url.equals(ALTERNATE) ? "12345678" : "1260000001";
                        String episode = url.equals(ALTERNATE) ? "87654321" : "1270000002";
                        for (String bad :
                                new String[] {
                                    url.replace("/v3/", "/v9/"),
                                    url.replace("/videos/", "/prefix/videos/"),
                                    url.replace("/" + show + "/", "%2F" + show + "/"),
                                    url.replace(episode, show),
                                    url.replace(episode, "123"),
                                    url.replace(show, "not-an-id"),
                                    url.replace("asset_namespace/", "asset_namespace/extra/"),
                                    url.replace(
                                            "asset_namespace/",
                                            new String(new char[129]).replace('\0', 'x') + "/"),
                                    url.replace("/world/", "/worldly/")
                                            .replace("/hotstar/", "/unknown/")
                                            .replace("/disney/", "/disneyplus/")
                                }) check(rejected(bad), "Unknown or ambiguous path accepted");
                    }
                    check(
                            rejected(URL.replace("hotstarint/v3/", "unknown/"))
                                    && rejected(URL.replace("/videos/", "/prefix/videos/"))
                                    && rejected(URL.replace("87654321", "12345678"))
                                    && rejected(
                                            "https://assets.cdn.hotstar.com/unknown?next=/hotstarint/v3/12345678/87654321/"),
                            "Legacy grammar or embedded-query guard regressed");
                    for (String bad :
                            new String[] {
                                HOTSTARINT_V3_SUFFIX.replace("/v3/", "/v9/"),
                                HOTSTARINT_V3_SUFFIX.replace("/videos/", "/prefix/videos/"),
                                HOTSTARINT_V3_SUFFIX.replace("/hotstarint/", "/hotstarintl/"),
                                HOTSTARINT_V3_SUFFIX.replace("/hotstarint/", "/hotstarint/extra/"),
                                HOTSTARINT_V3_SUFFIX.replace("/1260000001/", "%2F1260000001/"),
                                HOTSTARINT_V3_SUFFIX.replace("1270000002", "1260000001"),
                                HOTSTARINT_V3_SUFFIX.replace("1270000002", "123"),
                                HOTSTARINT_V3_SUFFIX.replace("1260000001", "not-an-id")
                            }) check(rejected(bad), "Hotstarint suffix grammar accepted an invalid path");
                });
        r.test(
                "Hotstar asset and query identifiers cannot replace canonical path slots",
                () -> {
                    for (String url :
                            new String[] {ALTERNATE, WORLD, DIRECT, DISNEY, HOTSTARINT_V3_SUFFIX}) {
                        JSONObject before = HotstarSource.ids(url),
                                after =
                                        HotstarSource.ids(
                                                url.replace(
                                                        "asset/master.mpd?example=ignored",
                                                        "11111111/22222222/master.mpd?episode_id=33333333&show_id=44444444"));
                        check(
                                before.toString().equals(after.toString()),
                                "Asset suffix or query became identity");
                    }
                });
        r.test(
                "Hotstar labels may be missing but conflicting Cast identity remains guarded",
                () -> {
                    check(
                            HotstarSource.labelsAgree("", "", "87654321", "S1 E8 Test")
                                    && !HotstarSource.labelsAgree(
                                            "11111111", "", "87654321", "S1 E8 Test")
                                    && !HotstarSource.labelsAgree(
                                            "", "S1 E7 Other", "87654321", "S1 E8 Test"),
                            "Missing or conflicting Cast labels changed semantics");
                });
        r.test(
                "Playback clock contract covers raw projected conflicting and invalid coordinates",
                () -> {
                    check(
                            PlaybackClocks.matchedCast(200, 200, 228) == 200
                                    && PlaybackClocks.matchedCast(228, 200, 228) == 228
                                    && Double.isNaN(PlaybackClocks.matchedCast(300, 200, 228))
                                    && Double.isNaN(PlaybackClocks.matchedCast(Double.NaN, 0, 0))
                                    && Double.isNaN(PlaybackClocks.matchedCast(1, -1, 1)),
                            "Playback clock contract regressed");
                });
        r.test(
                "Hotstar direct origin replaces a different prior show using matching local"
                    + " playback",
                () -> {
                    JSONObject local = HotstarIdentityTests.local(13, 30).put("uri", DIRECT);
                    HotstarSource source = new HotstarSource(null);
                    source.programme =
                            HotstarIdentityTests.cast(14, 100, 2300)
                                    .put("provider_id", HotstarIdentityTests.E14);
                    JSONObject result =
                            source.poll(
                                    HotstarIdentityTests.cast(13, 105, 30),
                                    () -> new JSONArray().put(local));
                    check(
                            "1260000001".equals(result.optString("hotstar_show_id"))
                                    && "1270000002".equals(result.optString("provider_id"))
                                    && "PLAYING".equals(result.optString("state"))
                                    && !source.held,
                            "Direct canonical identity remained dependent on the prior series");
                });
        r.test(
                "Apple capped viewing completes on a verified alternate Hotstar identity during"
                    + " catalog outage",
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
                            "Persisted Apple completion waited for the next Trakt match or started"
                                + " an unknown item");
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
    }
}
