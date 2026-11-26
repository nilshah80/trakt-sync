package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Replays sanitized observed player/CDN shapes through discovery, source and Engine. */
final class HotstarIdentityTests {
    static final String ROOT = "1971003111",
            E13 = "1971036058",
            E14 = "1971036061",
            SEASON = "1971009606";
    static final String TITLE13 = "S1 E13 Day of the Viper", TITLE14 = "S1 E14 I, the Deceased";
    static final String ASSET13 =
            "https://jc-jiol-mediavod.cdn.hotstar.com/hvvod/vod/1234567_1/bpkvod/vod/widevine/0123456789abcdef01234567_v1/0123456789abcdef01234567_v1/index_hst264_androidtv_premium_hs.mpd?example=ignored";
    static final String ASSET14 =
            ASSET13.replace("jc-jiol-mediavod.cdn.hotstar.com", "ak-mediavod.hotstar.com")
                    .replace("1234567_1", "1234568_1");
    static final String TAB =
            "/v2/pages/978/spaces/12545/widgets/90986/widgets/168?content_id="
                    + ROOT
                    + "&page_enum=detail&season_content_id="
                    + SEASON
                    + "&season_id="
                    + SEASON
                    + "&wti_name=EpisodeNavigation";
    static final String NEXT =
            TAB.replace("/168?", "/168/items?")
                    + "&token=%7B%22pageNo%22%3A2%2C%22pageSize%22%3A10%2C%22sortOrder%22%3A%22asc%22%7D";

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static String path(int episode) {
        return "/in/shows/magnum-p-i/"
                + ROOT
                + "/"
                + (episode == 13 ? "day-of-the-viper/" + E13 : "i-the-deceased/" + E14)
                + "/watch?ulp_id="
                + ROOT;
    }

    static JSONObject metadata(int episode) throws Exception {
        return new JSONObject()
                .put("canonical_episode_id", episode == 13 ? E13 : E14)
                .put("provider_show_id", ROOT)
                .put("series_name", "Magnum P.I.")
                .put("season", 1)
                .put("episode", episode)
                .put("episode_name", episode == 13 ? "Day of the Viper" : "I, the Deceased")
                .put("duration", episode == 13 ? 2497 : 2347)
                .put("catalog_url", "https://www.hotstar.com/in/" + (episode == 13 ? E13 : E14));
    }

    static JSONObject mapping(int episode) throws Exception {
        return new JSONObject()
                .put("provider_id", episode == 13 ? E13 : E14)
                .put("provider_show_id", ROOT)
                .put("trakt_episode_id", episode == 13 ? 100 : 101)
                .put("show", "Magnum P.I.")
                .put("show_trakt_id", 133967)
                .put("season", 1)
                .put("episode", episode)
                .put("episode_name", episode == 13 ? "Day of the Viper" : "I, the Deceased")
                .put("cast_title", episode == 13 ? TITLE13 : TITLE14)
                .put("duration", episode == 13 ? 2497.04 : 2347.64)
                .put("public_catalog_metadata", metadata(episode));
    }

    static JSONObject cast(int ep, double at, double position) throws Exception {
        return new JSONObject()
                .put("app", "JioHotstar")
                .put("time", at)
                .put("state", "PLAYING")
                .put("session_id", "cast-" + ep)
                .put("provider_id", "")
                .put("title", "")
                .put("position", position)
                .put("duration", ep == 13 ? 2497.04 : 2347.64)
                .put("ad_break", false)
                .put("seek_available", true);
    }

    static JSONObject local(int ep, double position) throws Exception {
        return new JSONObject()
                .put("package", "in.startv.hotstar")
                .put("uri", ep == 13 ? ASSET13 : ASSET14)
                .put("title", ep == 13 ? TITLE13 : TITLE14)
                .put("duration", ep == 13 ? 2497.04 : 2347.64)
                .put("state_code", 3)
                .put("raw_position", position)
                .put("projected_position", position)
                .put("ad_break", false);
    }

    static JSONObject context() throws Exception {
        JSONObject
                tab =
                        new JSONObject()
                                .put("title", "Season 1")
                                .put("is_selected", true)
                                .put("tray_widget_url", TAB),
                data =
                        new JSONObject()
                                .put(
                                        "category_picker",
                                        new JSONObject()
                                                .put(
                                                        "data",
                                                        new JSONObject()
                                                                .put(
                                                                        "tabs",
                                                                        new JSONArray()
                                                                                .put(
                                                                                        new JSONObject()
                                                                                                .put(
                                                                                                        "tab",
                                                                                                        new JSONObject()
                                                                                                                .put(
                                                                                                                        "data",
                                                                                                                        tab))))))
                                .put(
                                        "tray_items",
                                        new JSONObject()
                                                .put(
                                                        "data",
                                                        new JSONObject()
                                                                .put("items", new JSONArray())
                                                                .put("next_tray_url", NEXT)));
        return new JSONObject()
                .put("deviceID", "anonymous-device")
                .put(
                        "cpsData",
                        new JSONObject().put("x-hs-setproxystate", "anonymous-fixture-context"))
                .put(
                        "success",
                        new JSONObject()
                                .put(
                                        "page",
                                        new JSONObject()
                                                .put(
                                                        "spaces",
                                                        new JSONObject()
                                                                .put(
                                                                        "tray",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "widget_wrappers",
                                                                                        new JSONArray()
                                                                                                .put(
                                                                                                        new JSONObject()
                                                                                                                .put(
                                                                                                                        "widget",
                                                                                                                        new JSONObject()
                                                                                                                                .put(
                                                                                                                                        "data",
                                                                                                                                        data))))))));
    }

    static final class Fake implements HotstarCatalog.Gateway, HotstarIdentity.Pages {
        int titles, roots, widgets, trakt;
        boolean offline, cycle, conflict;
        JSONObject public14;
        String suppliedNext = NEXT;

        Fake() throws Exception {
            public14 = metadata(14);
        }

        public JSONObject title(String id) throws Exception {
            titles++;
            if (offline) throw new IllegalStateException("offline");
            if (id.equals(E13)) return metadata(13);
            if (id.equals(E14)) return new JSONObject(public14.toString());
            throw new IllegalArgumentException("Unknown test ID");
        }

        public JSONObject root(String id) throws Exception {
            roots++;
            if (offline) throw new IllegalStateException("offline");
            check(id.equals(ROOT), "Wrong public series requested");
            JSONObject c = context();
            c.getJSONObject("success")
                    .getJSONObject("page")
                    .getJSONObject("spaces")
                    .getJSONObject("tray")
                    .getJSONArray("widget_wrappers")
                    .getJSONObject(0)
                    .getJSONObject("widget")
                    .getJSONObject("data")
                    .getJSONObject("tray_items")
                    .getJSONObject("data")
                    .put("next_tray_url", suppliedNext);
            return c;
        }

        public JSONObject widget(String path, JSONObject c) throws Exception {
            widgets++;
            check(
                    c.getString("deviceID").equals("anonymous-device"),
                    "Lost anonymous continuation context");
            return new JSONObject()
                    .put(
                            "success",
                            new JSONObject()
                                    .put(
                                            "widget",
                                            new JSONObject()
                                                    .put(
                                                            "data",
                                                            new JSONObject()
                                                                    .put(
                                                                            "items",
                                                                            new JSONArray()
                                                                                    .put(
                                                                                            new JSONObject()
                                                                                                    .put(
                                                                                                            "page_slug",
                                                                                                            path(
                                                                                                                    13)))
                                                                                    .put(
                                                                                            new JSONObject()
                                                                                                    .put(
                                                                                                            "page_slug",
                                                                                                            path(
                                                                                                                    14))))
                                                                    .put(
                                                                            "next_tray_url",
                                                                            cycle ? NEXT : ""))));
        }

        public Http.Reply trakt(String path) throws Exception {
            trakt++;
            if (path.startsWith("/search/show?"))
                return new Http.Reply(
                        200,
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put(
                                                        "show",
                                                        new JSONObject()
                                                                .put("title", "Magnum P.I.")
                                                                .put("year", 2018)
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "trakt",
                                                                                        133967))))
                                .toString(),
                        60);
            return new Http.Reply(
                    200,
                    new JSONObject()
                            .put("season", 1)
                            .put("number", 14)
                            .put("title", "I, the Deceased")
                            .put("runtime", 42)
                            .put("ids", new JSONObject().put("trakt", 101))
                            .toString(),
                    60);
        }
    }

    static void prior(SelfTestRunner r) throws Exception {
        r.db.mapping(mapping(13));
        r.db.put("active", new JSONObject().put("mapping", mapping(13)));
    }

    static HotstarIdentity identity(SelfTestRunner r, Fake f) {
        return new HotstarIdentity(r.db, id -> f.title(id), f);
    }

    static boolean rejectedPath(String value) {
        try {
            HotstarIdentity.query(value, ROOT, SEASON);
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    static void live(SelfTestRunner r, String priorId, String targetId) throws Exception {
        // Explicit opt-in instrumentation only; no production account or Trakt access.
        check(
                priorId.matches("[0-9]{8,12}") && targetId.matches("[0-9]{8,12}"),
                "Invalid public episode IDs");
        r.fresh();
        HotstarCatalog catalog = new HotstarCatalog(r.db, new Http(null));
        JSONObject prior = catalog.publicTitle(priorId), target = catalog.publicTitle(targetId);
        r.db.put(
                "active",
                new JSONObject()
                        .put(
                                "mapping",
                                new JSONObject()
                                        .put("provider_id", priorId)
                                        .put(
                                                "provider_show_id",
                                                prior.getString("provider_show_id"))
                                        .put("trakt_episode_id", 1)
                                        .put("public_catalog_metadata", prior)));
        String title =
                "S"
                        + target.getInt("season")
                        + " E"
                        + target.getInt("episode")
                        + " "
                        + target.getString("episode_name");
        JSONObject player = cast(14, Store.now(), 30).put("duration", target.getDouble("duration"));
        HotstarIdentity identity = new HotstarIdentity(r.db, catalog);
        JSONObject found = identity.recover(ASSET14, title, player);
        check(
                found != null
                        && targetId.equals(found.optString("episode_id"))
                        && target.getString("provider_show_id").equals(found.optString("show_id")),
                "Actual public index discovery failed: "
                        + identity.reason
                        + " stage="
                        + identity.stage);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar captured legacy CDN and Akamai hosts share one asset parser",
                () -> {
                    check(
                            !HotstarIdentity.asset(ASSET13).isEmpty()
                                    && HotstarIdentity.asset(ASSET14)
                                            .equals("1234568_1:0123456789abcdef01234567_v1")
                                    && !HotstarIdentity.asset(ASSET13).contains("ignored"),
                            "Observed legacy hosts diverged or query was retained");
                });
        r.test(
                "Hotstar legacy assets reject lookalike origins userinfo ports and fragments",
                () -> {
                    for (String u :
                            new String[] {
                                ASSET14.replace("https:", "http:"),
                                ASSET14.replace(".com/", ".com.evil.invalid/"),
                                ASSET14.replace("https://", "https://someone@"),
                                ASSET14.replace(".com/", ".com:8443/"),
                                ASSET14 + "#fragment",
                                ASSET13.replace(".cdn.hotstar.com", "evilcdn.hotstar.com")
                            })
                        check(HotstarIdentity.asset(u).isEmpty(), "Untrusted asset accepted");
                });
        r.test(
                "Hotstar asset grammar rejects encoded separators changed slots and mismatched repeated assets",
                () -> {
                    for (String u :
                            new String[] {
                                ASSET13.replace("/hvvod/", "/prefix/hvvod/"),
                                ASSET13.replace("/widevine/", "/other/"),
                                ASSET13.replace("_v1/index_", "_v2/index_"),
                                ASSET13.replace("/1234567_1/", "%2F1234567_1/"),
                                ASSET13.replace(".mpd?", ".m3u8?")
                            })
                        check(HotstarIdentity.asset(u).isEmpty(), "Unknown asset grammar accepted");
                });
        r.test(
                "Hotstar index requests use only same-origin declared episode navigation",
                () -> {
                    check(
                            HotstarIdentity.query(NEXT, ROOT, SEASON)
                                    .getString("season_id")
                                    .equals(SEASON),
                            "Published pagination rejected");
                    for (String p :
                            new String[] {
                                "https://evil.invalid" + NEXT,
                                "//evil.invalid" + NEXT,
                                NEXT + "#fragment",
                                NEXT.replace("/items?", "/../playback?"),
                                NEXT.replace(ROOT, "1971009999"),
                                NEXT.replace("season_id=" + SEASON, "season_id=1971009999"),
                                NEXT + "&content_id=" + ROOT,
                                NEXT + "&unknown=value",
                                NEXT.replace("EpisodeNavigation", "Other")
                            })
                        check(rejectedPath(p), "Unexpected path or series sent anonymous context");
                });
        r.test(
                "Hotstar anonymous context contains no account headers or hardcoded app version",
                () -> {
                    JSONObject h = HotstarIdentity.continuationHeaders(context());
                    check(
                            h.length() == 6
                                    && h.has("x-hs-proxystate")
                                    && !h.has("Authorization")
                                    && !h.has("Cookie")
                                    && !h.has("x-hs-usertoken")
                                    && !h.has("X-HS-App"),
                            "Personal credential or version dependency introduced");
                });
        r.test(
                "Hotstar continuation headers reject empty oversized and newline-injected context",
                () -> {
                    for (String s :
                            new String[] {
                                "",
                                "a\r\nInjected: yes",
                                new String(new char[16385]).replace('\0', 'x')
                            }) {
                        JSONObject c = context();
                        c.getJSONObject("cpsData").put("x-hs-setproxystate", s);
                        boolean rejected = false;
                        try {
                            HotstarIdentity.continuationHeaders(c);
                        } catch (Exception e) {
                            rejected = true;
                        }
                        check(rejected, "Unbounded or injected anonymous header accepted");
                    }
                });
        r.test(
                "Hotstar public index parser accepts standard script data and rejects ambiguity",
                () -> {
                    String script =
                            "<script id=\"__NEXT_DATA__\" type=\"application/json\">"
                                    + new JSONObject()
                                            .put(
                                                    "props",
                                                    new JSONObject().put("pageProps", context()))
                                    + "</script>";
                    check(
                            HotstarIdentity.props(script)
                                    .getString("deviceID")
                                    .equals("anonymous-device"),
                            "Public script not parsed");
                    boolean rejected = false;
                    try {
                        HotstarIdentity.props(script + script);
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Multiple index roots accepted");
                });
        r.test(
                "Hotstar published watch paths require the exact series and full episode title",
                () -> {
                    JSONObject l = HotstarIdentity.label(TITLE14);
                    check(
                            HotstarIdentity.episodeId(path(14), ROOT, l).equals(E14)
                                    && HotstarIdentity.episodeId(path(13), ROOT, l).isEmpty()
                                    && HotstarIdentity.episodeId(
                                                    path(14).replace(ROOT, "1971009999"), ROOT, l)
                                            .isEmpty()
                                    && HotstarIdentity.episodeId(
                                                    "https://evil.invalid" + path(14), ROOT, l)
                                            .isEmpty()
                                    && HotstarIdentity.episodeId(
                                                    path(14).replace(
                                                                    "i-the-deceased",
                                                                    "i%2Fthe-deceased"),
                                                    ROOT,
                                                    l)
                                            .isEmpty(),
                            "Unverified published path became canonical identity");
                });
        r.test(
                "Hotstar canonical verification requires series episode numbering title and provider duration",
                () -> {
                    JSONObject l = HotstarIdentity.label(TITLE14);
                    check(
                            HotstarIdentity.matches(metadata(14), E14, ROOT, l, 2347.64),
                            "Correct episode rejected");
                    for (JSONObject p :
                            new JSONObject[] {
                                metadata(14).put("canonical_episode_id", E13),
                                metadata(14).put("provider_show_id", "1971009999"),
                                metadata(14).put("episode", 15),
                                metadata(14).put("season", 2),
                                metadata(14).put("episode_name", "Other"),
                                metadata(14).put("duration", 2500),
                                metadata(14).put("media_type", "movie")
                            })
                        check(
                                !HotstarIdentity.matches(p, E14, ROOT, l, 2347.64),
                                "Conflicting catalog identity accepted");
                });
        r.test(
                "Hotstar known cached episode is freshly checked without an unfinished-age branch",
                () -> {
                    r.fresh();
                    r.db.mapping(mapping(13));
                    Fake f = new Fake();
                    HotstarIdentity i = identity(r, f);
                    check(
                            i.recover(ASSET13, TITLE13, cast(13, 1000, 1200))
                                            .getString("episode_id")
                                            .equals(E13)
                                    && f.titles == 1
                                    && f.roots == 0,
                            "Known canonical episode needlessly required a resume state or index");
                });
        r.test(
                "Hotstar new episode is discovered on the declared second page without incrementing IDs",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    JSONObject ids = identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30));
                    check(
                            ids.getString("episode_id").equals(E14)
                                    && f.roots == 1
                                    && f.widgets == 1
                                    && f.titles == 1,
                            "Second-page discovery guessed or missed the published identity");
                });
        r.test(
                "Hotstar verified legacy playback adds no steady catalog requests",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarIdentity i = identity(r, f);
                    i.recover(ASSET14, TITLE14, cast(14, 1000, 30));
                    for (int t = 0; t < 10; t++)
                        check(
                                i.recover(ASSET14, TITLE14, cast(14, 1005 + t * 5, 35 + t * 5))
                                        != null,
                                "Steady asset lost identity");
                    check(
                            f.roots == 1 && f.widgets == 1 && f.titles == 1,
                            "Steady playback repeatedly queried the catalog");
                });
        r.test(
                "Hotstar duration jitter uses cached identity but a different runtime is held",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarIdentity i = identity(r, f);
                    i.recover(ASSET14, TITLE14, cast(14, 1000, 30));
                    check(
                            i.recover(ASSET14, TITLE14, cast(14, 1005, 35).put("duration", 2347.8))
                                            != null
                                    && i.recover(
                                                    ASSET14,
                                                    TITLE14,
                                                    cast(14, 1010, 40).put("duration", 2600))
                                            == null
                                    && f.roots == 1,
                            "Runtime drift caused queries or wrong-edition tracking");
                });
        r.test(
                "Hotstar unknown title without canonical series context makes no catalog guess",
                () -> {
                    r.fresh();
                    Fake f = new Fake();
                    check(
                            identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30)) == null
                                    && f.roots == 0
                                    && f.titles == 0,
                            "Unknown series was guessed");
                });
        r.test(
                "Hotstar public catalog failures back off and cannot fabricate identity",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    f.offline = true;
                    HotstarIdentity i = identity(r, f);
                    for (int t = 0; t < 12; t++)
                        check(
                                i.recover(ASSET14, TITLE14, cast(14, 1000 + t * 5, 30)) == null,
                                "Unavailable index supplied identity");
                    check(
                            f.roots == 1
                                    && i.recover(ASSET14, TITLE14, cast(14, 1060, 30)) == null
                                    && f.roots == 2,
                            "Public failure caused per-loop requests");
                });
        r.test(
                "Hotstar pagination cycles and wrong-series links fail closed",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    f.cycle = true;
                    check(
                            identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30)) == null
                                    && f.widgets == 1,
                            "Cyclic listing was trusted");
                    f = new Fake();
                    f.suppliedNext = NEXT.replace(ROOT, "1971009999");
                    check(
                            identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30)) == null
                                    && f.widgets == 0,
                            "Cross-series pagination was followed");
                });
        r.test(
                "Hotstar conflicting fresh canonical episode metadata remains held",
                () -> {
                    for (JSONObject p :
                            new JSONObject[] {
                                metadata(14).put("episode", 15),
                                metadata(14).put("provider_show_id", "1971009999"),
                                metadata(14).put("duration", 2600)
                            }) {
                        r.fresh();
                        prior(r);
                        Fake f = new Fake();
                        f.public14 = p;
                        check(
                                identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30))
                                        == null,
                                "Published path bypassed canonical detail verification");
                    }
                });
        r.test(
                "Hotstar conflicting Cast ID ads nonseekable idle or invalid clock cannot trigger recovery",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarIdentity i = identity(r, f);
                    for (JSONObject c :
                            new JSONObject[] {
                                cast(14, 1000, 30).put("provider_id", "not-a-canonical-id"),
                                cast(14, 1000, 30).put("ad_break", true),
                                cast(14, 1000, 30).put("seek_available", false),
                                cast(14, 1000, 30).put("state", "IDLE"),
                                cast(14, 1000, 30).put("session_id", ""),
                                cast(14, 1000, 3000)
                            })
                        check(i.recover(ASSET14, TITLE14, c) == null, "Invalid playback recovered");
                    check(f.roots == 0 && f.titles == 0, "Rejected playback triggered requests");
                });
        r.test(
                "Hotstar partial Cast canonical ID is verified without a series-context guess",
                () -> {
                    r.fresh();
                    Fake f = new Fake();
                    check(
                            identity(r, f)
                                            .recover(
                                                    ASSET14,
                                                    TITLE14,
                                                    cast(14, 1000, 30).put("provider_id", E14))
                                            .getString("episode_id")
                                            .equals(E14)
                                    && f.roots == 0
                                    && f.titles == 1,
                            "Supplied canonical ID did not use exact public validation");
                });
        r.test(
                "Hotstar source replays observed CDN resume and Akamai autoplay through one resolver",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    JSONObject
                            p =
                                    s.poll(
                                            cast(13, 1000, 1200),
                                            () -> new JSONArray().put(local(13, 1200))),
                            next =
                                    s.poll(
                                            cast(14, 1005, 30),
                                            () -> new JSONArray().put(local(14, 30)));
                    check(
                            p.getString("provider_id").equals(E13)
                                    && next.getString("provider_id").equals(E14)
                                    && !next.toString().contains("mpd")
                                    && !next.toString().contains("anonymous-fixture-context"),
                            "Observed transition failed or raw URI/context escaped into durable source");
                });
        r.test(
                "Hotstar canonical world-path replay stays on its existing zero-network route",
                () -> {
                    r.fresh();
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    JSONObject l = local(13, 1200).put("uri", HotstarTests.WORLD);
                    JSONObject p = s.poll(cast(13, 1000, 1200), () -> new JSONArray().put(l));
                    check(
                            p.getString("provider_id").equals("1270000002")
                                    && f.titles == 0
                                    && f.roots == 0,
                            "Canonical world layout gained discovery requests");
                });
        r.test(
                "Hotstar source rejects local clock runtime state ads and label conflicts before discovery",
                () -> {
                    for (JSONObject l :
                            new JSONObject[] {
                                local(14, 1000),
                                local(14, 30).put("duration", 2600),
                                local(14, 30).put("state_code", 2),
                                local(14, 30).put("ad_break", true),
                                local(14, 30).put("title", "Movie")
                            }) {
                        r.fresh();
                        prior(r);
                        Fake f = new Fake();
                        HotstarSource s = new HotstarSource(null, identity(r, f));
                        check(
                                s.poll(cast(14, 1000, 30), () -> new JSONArray().put(l))
                                                .getString("state")
                                                .equals("IDENTITY_HOLD")
                                        && f.roots == 0,
                                "Conflicting feed caused identity lookup or tracking");
                    }
                });
        r.test(
                "Hotstar ambiguous local sessions never establish a usable source",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    check(
                            s.poll(
                                            cast(14, 1000, 30),
                                            () ->
                                                    new JSONArray()
                                                            .put(local(14, 30))
                                                            .put(local(14, 30)))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Multiple local sessions became one programme");
                });
        r.test(
                "Hotstar rich Cast path does not read local metadata or contact public discovery",
                () -> {
                    r.fresh();
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    JSONObject p =
                            s.poll(
                                    cast(14, 1000, 30)
                                            .put("provider_id", E14)
                                            .put("title", TITLE14),
                                    () -> {
                                        throw new IllegalStateException("must not read");
                                    });
                    check(
                            p.getString("provider_id").equals(E14) && f.roots == 0 && f.titles == 0,
                            "Existing rich Cast behavior changed");
                });
        r.test(
                "Hotstar public discovery proves new canonical identity for shared outage completion",
                () -> {
                    r.fresh();
                    double now = Store.now();
                    r.engine.observe(
                            cast(13, now - 10, 2400).put("provider_id", E13).put("title", TITLE13),
                            mapping(13));
                    r.engine.observe(
                            cast(13, now - 5, 2405).put("provider_id", E13).put("title", TITLE13),
                            mapping(13));
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    for (int t = 0; t < 2; t++) {
                        final double pos = 30 + t * 5;
                        JSONObject p =
                                s.poll(
                                        cast(14, now + t * 5, pos),
                                        () -> new JSONArray().put(local(14, pos)));
                        r.engine.observe(SyncService.guardCatalog(p, null), null);
                    }
                    check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Known previous episode waited for the new Trakt match");
                });
        r.test(
                "Hotstar source catalog Engine integration finishes old episode and starts next exactly once",
                () -> {
                    r.fresh();
                    double now = Store.now();
                    r.db.mapping(mapping(13));
                    r.engine.observe(
                            cast(13, now - 10, 2400).put("provider_id", E13).put("title", TITLE13),
                            mapping(13));
                    r.engine.observe(
                            cast(13, now - 5, 2405).put("provider_id", E13).put("title", TITLE13),
                            mapping(13));
                    Fake f = new Fake();
                    HotstarCatalog catalog = new HotstarCatalog(r.db, f);
                    HotstarSource source = new HotstarSource(null, identity(r, f));
                    for (int t = 0; t < 3; t++) {
                        final double pos = 30 + t * 5;
                        JSONObject p =
                                source.poll(
                                        cast(14, now + t * 5, pos),
                                        () -> new JSONArray().put(local(14, pos)));
                        r.engine.observe(p, catalog.resolve(p));
                    }
                    check(
                            r.actions("stop") == 1
                                    && r.engine
                                                    .active
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 101
                                    && r.actions("start") == 2,
                            "End-to-end next-episode tracking lost or duplicated a target");
                });
        r.test(
                "Hotstar source pause resume and partial finish do not mark the current episode watched",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    HotstarSource s = new HotstarSource(null, identity(r, f));
                    double now = Store.now();
                    for (int t = 0; t < 2; t++) {
                        final double pos = 30 + t * 5;
                        r.engine.observe(
                                s.poll(
                                        cast(14, now + t * 5, pos),
                                        () -> new JSONArray().put(local(14, pos))),
                                mapping(14));
                    }
                    r.engine.observe(
                            s.poll(
                                    cast(14, now + 10, 35).put("state", "PAUSED"),
                                    () -> new JSONArray().put(local(14, 35).put("state_code", 2))),
                            mapping(14));
                    r.engine.observe(
                            s.poll(
                                    cast(14, now + 15, 35),
                                    () -> new JSONArray().put(local(14, 35))),
                            mapping(14));
                    r.engine.observe(
                            s.poll(
                                    cast(14, now + 20, 40)
                                            .put("state", "IDLE")
                                            .put("idle_reason", "FINISHED"),
                                    () -> new JSONArray()),
                            null);
                    check(
                            r.actions("stop") == 0
                                    && r.actions("pause") >= 1
                                    && !r.engine.active.optBoolean("completed"),
                            "Ordinary pause or partial stop created watched history");
                });
        r.test(
                "Hotstar anonymous catalog context is never retained in SQLite",
                () -> {
                    r.fresh();
                    prior(r);
                    Fake f = new Fake();
                    identity(r, f).recover(ASSET14, TITLE14, cast(14, 1000, 30));
                    check(
                            !r.db.rows("SELECT value FROM kv")
                                            .toString()
                                            .contains("anonymous-fixture-context")
                                    && !r.db.rows("SELECT value FROM mappings")
                                            .toString()
                                            .contains("anonymous-fixture-context"),
                            "Anonymous continuation context persisted");
                });
    }
}
