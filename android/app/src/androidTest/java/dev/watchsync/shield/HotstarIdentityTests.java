package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Asset proof, ambiguity and source safety; synthetic catalog fixtures only. */
final class HotstarIdentityTests {
    static final String ROOT = "1971003111", E13 = "1971036058", E14 = "1971036061";
    static final String TITLE13 = "S1 E13 Day of the Viper", TITLE14 = "S1 E14 I, the Deceased";
    static final String ASSET13 =
            "https://jc-jiol-mediavod.cdn.hotstar.com/hvvod/vod/1234567_1/bpkvod/vod/widevine/0123456789abcdef01234567_v1/0123456789abcdef01234567_v1/index_hst264_androidtv_premium_hs.mpd?example=ignored";
    static final String ASSET14 =
            ASSET13.replace("jc-jiol-mediavod.cdn.hotstar.com", "ak-mediavod.hotstar.com")
                    .replace("1234567_1", "1234568_1");

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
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

    static JSONObject supplied(int ep, double at, double position) throws Exception {
        return cast(ep, at, position).put("provider_id", ep == 13 ? E13 : E14);
    }

    static HotstarIdentity bound(SelfTestRunner r, int ep) throws Exception {
        HotstarIdentity identity =
                new HotstarIdentity(
                        r.db,
                        id -> {
                            throw new AssertionError("Unexpected public request");
                        });
        check(
                identity.bind(
                        ep == 13 ? ASSET13 : ASSET14,
                        ep == 13 ? TITLE13 : TITLE14,
                        supplied(ep, 1000, 30),
                        metadata(ep)),
                "Independent identity did not bind");
        return identity;
    }

    static JSONObject withoutDuration(JSONObject local) {
        local.remove("duration");
        return local;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar public TV identity requires a canonical authority and unencoded path",
                () -> {
                    String page = r.fixture("tracker_episode.html");
                    check(
                            HotstarCatalog.parsePublic(page, "1271336284")
                                            .optString("provider_show_id")
                                            .length()
                                    > 0,
                            "Canonical fixture unavailable");
                    for (String bad :
                            new String[] {
                                page.replace(
                                        "https://www.hotstar.com/in/shows/",
                                        "https://someone@www.hotstar.com/in/shows/"),
                                page.replace(
                                        "https://www.hotstar.com/in/shows/",
                                        "https://www.hotstar.com:8443/in/shows/"),
                                page.replace("/watch", "/watch#fragment"),
                                page.replace("/in/shows/", "/in%2Fshows/")
                            }) {
                        boolean held = false;
                        try {
                            HotstarCatalog.parsePublic(bad, "1271336284");
                        } catch (IllegalArgumentException expected) {
                            held = true;
                        }
                        check(held, "Noncanonical public identity accepted");
                    }
                });
        r.test(
                "Hotstar legacy asset grammar accepts mirrors and rejects untrusted origins or"
                        + " paths",
                () -> {
                    check(
                            !HotstarIdentity.asset(ASSET13).isEmpty()
                                    && HotstarIdentity.asset(ASSET14)
                                            .equals("1234568_1:0123456789abcdef01234567_v1"),
                            "Known asset grammar lost");
                    for (String uri :
                            new String[] {
                                ASSET13.replace("https:", "http:"),
                                ASSET13.replace(".com/", ".com.evil.invalid/"),
                                ASSET13.replace("https://", "https://user@"),
                                ASSET13.replace(".com/", ".com:8443/"),
                                ASSET13 + "#fragment",
                                ASSET13.replace("/hvvod/", "/prefix/hvvod/"),
                                ASSET13.replace("/widevine/", "/other/"),
                                ASSET13.replace("_v1/index_", "_v2/index_"),
                                ASSET13.replace("/1234567_1/", "%2F1234567_1/"),
                                ASSET13.replace(".mpd?", ".m3u8?")
                            })
                        check(HotstarIdentity.asset(uri).isEmpty(), "Untrusted asset accepted");
                });
        r.test(
                "Hotstar unbound legacy asset cannot inherit a colliding title from the prior show",
                () -> {
                    r.fresh();
                    r.db.mapping(mapping(13));
                    r.db.put("active", new JSONObject().put("mapping", mapping(13)));
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("Must not guess a catalog ID");
                                    });
                    check(
                            identity.recover(
                                            ASSET14.replace("1234568_1", "9876543_1"),
                                            TITLE14,
                                            cast(14, 1000, 30))
                                    == null,
                            "Prior-series title/runtime became current asset identity");
                });
        r.test(
                "Hotstar cached title match without a verified asset binding cannot identify"
                        + " playback",
                () -> {
                    r.fresh();
                    r.db.mapping(mapping(13));
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("Must not infer by cached title");
                                    });
                    check(
                            identity.recover(ASSET13, TITLE13, cast(13, 1000, 30)) == null,
                            "Unbound asset inherited a cached identity");
                });
        r.test(
                "Hotstar supplied canonical Cast ID establishes a binding that survives restart",
                () -> {
                    r.fresh();
                    int[] calls = {0};
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        calls[0]++;
                                        return metadata(14);
                                    });
                    check(
                            identity.recover(ASSET14, TITLE14, supplied(14, 1000, 30))
                                    .getString("episode_id")
                                    .equals(E14),
                            "Canonical ID was not validated");
                    HotstarIdentity restarted =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("Bound asset repeated lookup");
                                    });
                    check(
                            restarted
                                            .recover(ASSET14, TITLE14, cast(14, 2000, 1200))
                                            .getString("episode_id")
                                            .equals(E14)
                                    && calls[0] == 1,
                            "Verified binding was lost or repeatedly queried");
                });
        r.test(
                "Hotstar binding never applies to another asset with identical title and runtime",
                () -> {
                    r.fresh();
                    HotstarIdentity identity = bound(r, 14);
                    check(
                            identity.recover(
                                            ASSET14.replace("1234568_1", "9876543_1"),
                                            TITLE14,
                                            cast(14, 1000, 30))
                                    == null,
                            "Asset binding was reused across different media");
                });
        r.test(
                "Hotstar signed query rotation uses the same binding without saving URLs",
                () -> {
                    r.fresh();
                    HotstarIdentity identity = bound(r, 14);
                    for (int n = 0; n < 5; n++)
                        check(
                                identity.recover(
                                                ASSET14 + "&private_signature=" + n,
                                                TITLE14,
                                                cast(14, 1000 + n * 5, 30 + n * 5))
                                        != null,
                                "Query rotation discarded the verified asset");
                    String stored = r.db.rows("SELECT key,value FROM kv").toString();
                    check(
                            !stored.contains("private_signature")
                                    && !stored.contains(".mpd")
                                    && !stored.contains("ignored"),
                            "Stream URL or capability retained");
                });
        r.test(
                "Hotstar rich Cast plus coherent local metadata learns a verified asset binding",
                () -> {
                    r.fresh();
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("Unexpected lookup");
                                    });
                    HotstarSource source = new HotstarSource(null, identity);
                    JSONObject point = source.poll(supplied(14, 1000, 30).put("title", TITLE14));
                    source.remember(point, mapping(14), () -> new JSONArray().put(local(14, 30)));
                    check(
                            point.optBoolean("hotstar_asset_binding_verified")
                                    && HotstarIdentity.key(HotstarIdentity.asset(ASSET14))
                                            .equals(
                                                    "hotstar_asset:"
                                                            + point.optString("hotstar_asset_hash"))
                                    && r.db.get(
                                                    "hotstar_asset:"
                                                            + point.getString("hotstar_asset_hash"))
                                            != null,
                            "Saved binding cannot be verified from the current source");
                    check(
                            identity.recover(ASSET14, TITLE14, cast(14, 1010, 40)) != null,
                            "Verified rich identity did not learn asset");
                });
        r.test(
                "Hotstar learning rejects conflicting local metadata and ambiguous sessions",
                () -> {
                    for (JSONArray locals :
                            new JSONArray[] {
                                new JSONArray().put(local(14, 1000)),
                                new JSONArray().put(local(14, 30).put("ad_break", true)),
                                new JSONArray().put(local(14, 30).put("title", "S1 E14 Other")),
                                new JSONArray().put(local(14, 30).put("duration", 1)),
                                new JSONArray().put(withoutDuration(local(14, 30))),
                                new JSONArray().put(local(14, 30).put("state_code", 2)),
                                new JSONArray().put(local(14, 30)).put(local(14, 30))
                            }) {
                        r.fresh();
                        HotstarIdentity identity = new HotstarIdentity(r.db, id -> metadata(14));
                        HotstarSource source = new HotstarSource(null, identity);
                        JSONObject point =
                                source.poll(supplied(14, 1000, 30).put("title", TITLE14))
                                        .put("hotstar_asset_binding_verified", true)
                                        .put("hotstar_asset_hash", "stale");
                        source.remember(point, mapping(14), () -> locals);
                        check(
                                r.db.rows("SELECT key FROM kv WHERE key LIKE 'hotstar_asset:%'")
                                                        .length()
                                                == 0
                                        && !point.optBoolean("hotstar_asset_binding_verified")
                                        && !point.has("hotstar_asset_hash"),
                                "Conflicting local session saved or reported a binding");
                    }
                });
        r.test(
                "Hotstar supplied ID with conflicting public metadata never binds",
                () -> {
                    for (JSONObject conflict :
                            new JSONObject[] {
                                metadata(14).put("canonical_episode_id", E13),
                                metadata(14).put("episode", 15),
                                metadata(14).put("episode_name", "Other"),
                                metadata(14).put("duration", 1000),
                                metadata(14).put("media_type", "movie")
                            }) {
                        r.fresh();
                        HotstarIdentity identity = new HotstarIdentity(r.db, id -> conflict);
                        check(
                                identity.recover(ASSET14, TITLE14, supplied(14, 1000, 30)) == null
                                        && r.db.rows(
                                                                "SELECT key FROM kv WHERE key LIKE"
                                                                        + " 'hotstar_asset:%'")
                                                        .length()
                                                == 0,
                                "Conflicting canonical metadata was bound");
                    }
                });
        r.test(
                "Hotstar bound asset still rejects changed labels runtime ads and invalid playback",
                () -> {
                    r.fresh();
                    HotstarIdentity identity = bound(r, 14);
                    for (JSONObject point :
                            new JSONObject[] {
                                cast(14, 1000, 30).put("ad_break", true),
                                        cast(14, 1000, 30).put("seek_available", false),
                                cast(14, 1000, 30).put("duration", 2600),
                                        cast(14, 1000, 30).put("state", "IDLE"),
                                cast(14, 1000, 30).put("session_id", ""), cast(14, 1000, 3000)
                            })
                        check(
                                identity.recover(ASSET14, TITLE14, point) == null,
                                "Invalid playback used binding");
                    check(
                            identity.recover(ASSET14, TITLE13, cast(14, 1000, 30)) == null,
                            "Different title reused binding");
                });
        r.test(
                "Hotstar corrupted binding coordinates and missing runtime remain held",
                () -> {
                    for (String field :
                            new String[] {"show_id", "episode_id", "duration", "evidence"}) {
                        r.fresh();
                        HotstarIdentity identity = bound(r, 14);
                        String key = HotstarIdentity.key(HotstarIdentity.asset(ASSET14));
                        JSONObject value = r.db.get(key);
                        value.remove(field);
                        r.db.put(key, value);
                        check(
                                identity.recover(ASSET14, TITLE14, cast(14, 1000, 30)) == null,
                                "Incomplete asset proof accepted: " + field);
                    }
                });
        r.test(
                "Hotstar canonical world path remains independent of asset binding and network",
                () -> {
                    r.fresh();
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError(
                                                "Canonical path performed discovery");
                                    });
                    HotstarSource source = new HotstarSource(null, identity);
                    JSONObject point =
                            source.poll(
                                    cast(13, 1000, 30),
                                    () ->
                                            new JSONArray()
                                                    .put(
                                                            local(13, 30)
                                                                    .put(
                                                                            "uri",
                                                                            HotstarTests.WORLD)));
                    check(
                            point.getString("provider_id").equals("1270000002"),
                            "Canonical local identity regressed");
                });
        r.test(
                "Hotstar bound source freezes on local clock conflict and cannot complete",
                () -> {
                    r.fresh();
                    HotstarSource source = new HotstarSource(null, bound(r, 14));
                    JSONObject first =
                            source.poll(
                                    cast(14, 1000, 2300),
                                    () -> new JSONArray().put(local(14, 2300)));
                    r.engine.observe(first, mapping(14));
                    r.engine.observe(
                            source.poll(
                                    cast(14, 1005, 2305),
                                    () -> new JSONArray().put(local(14, 2305))),
                            mapping(14));
                    r.engine.observe(
                            source.poll(
                                    cast(14, 1010, 2330), () -> new JSONArray().put(local(14, 30))),
                            null);
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                            "Clock conflict completed bound episode");
                });
        r.test(
                "Hotstar movie tracking does not enter the TV asset-binding path",
                () -> {
                    r.fresh();
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("Movie entered TV catalog");
                                    });
                    HotstarSource source = new HotstarSource(null, identity);
                    JSONObject point =
                            source.poll(supplied(14, 1000, 30).put("title", "Fixture movie"));
                    source.remember(
                            point,
                            new JSONObject().put("media_type", "movie"),
                            () -> {
                                throw new AssertionError("Movie requested TV labels");
                            });
                    check(point.getString("state").equals("PLAYING"), "Movie observation changed");
                });
        r.test(
                "Hotstar rich Cast observation does not depend on optional local access",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    JSONObject point =
                            source.poll(
                                    supplied(14, 1000, 30).put("title", TITLE14),
                                    () -> {
                                        throw new SecurityException("No listener access");
                                    });
                    check(
                            point.getString("provider_id").equals(E14),
                            "Rich Cast acquired an optional permission dependency");
                });
    }
}
