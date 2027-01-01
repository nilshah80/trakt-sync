package dev.watchsync.shield;

import android.media.session.PlaybackState;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic canonical local movie acquisition through the existing catalog and engine. */
final class HotstarLocalMovieTests {
    static final String ID = "1270000099", TITLE = "Example Feature";
    static final String URI =
            "https://media.cdn.hotstar.com/videos/hotstar/example/"
                    + ID
                    + "/v3/1234567890000/asset/master.mpd?example=ignored";
    static final String INTERNATIONAL_URI =
            "https://media.cdn.hotstar.com/videos/hotstarint/v3/"
                    + ID
                    + "/1700000000000/asset/master.mpd?example=ignored";

    static String[] paths() {
        return new String[] {
            URI,
            INTERNATIONAL_URI,
            INTERNATIONAL_URI.replace("/videos/", "/gsvod1/movies-prod-origin1/videos/"),
            INTERNATIONAL_URI.replace(
                    "asset/master.mpd?example=ignored",
                    "87654321/master.mpd?movie_id=12345678")
        };
    }

    static JSONObject local(String uri, double now, double position, int state) throws Exception {
        return new JSONObject()
                .put("package", "in.startv.hotstar")
                .put("time", now)
                .put("uri", uri)
                .put("title", TITLE)
                .put("duration", 7200)
                .put("raw_position", position)
                .put("projected_position", position)
                .put("state_code", state)
                .put("session_id", "local-movie")
                .put("seek_available", true)
                .put("ad_break", false);
    }

    static JSONObject metadata() throws Exception {
        JSONObject movie =
                new JSONObject()
                        .put("@type", "Movie")
                        .put("contentType", "MOVIE")
                        .put("name", TITLE)
                        .put("releaseYear", "2022")
                        .put("duration", "PT2H")
                        .put("url", "https://www.hotstar.com/in/movies/example/" + ID);
        return HotstarMovieCatalog.parsePublic(HotstarMovieTests.html(movie), ID);
    }

    static JSONObject canonical(long id) throws Exception {
        return new JSONObject()
                .put("title", TITLE)
                .put("year", 2022)
                .put("runtime", 118)
                .put("ids", new JSONObject().put("trakt", id));
    }

    static HotstarCatalog catalog(SelfTestRunner r) {
        return new HotstarCatalog(
                r.db,
                new HotstarCatalog.Gateway() {
                    public JSONObject title(String id) throws Exception {
                        SelfTestRunner.check(
                                ID.equals(id), "Local movie requested a different public ID");
                        return metadata();
                    }

                    public Http.Reply trakt(String path) throws Exception {
                        return new Http.Reply(
                                200,
                                path.startsWith("/search/")
                                        ? new JSONArray()
                                                .put(new JSONObject().put("movie", canonical(7)))
                                                .toString()
                                        : canonical(7).toString(),
                                60);
                    }
                });
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar canonical local movie reaches the existing typed movie catalog",
                () -> {
                    for (String uri : paths()) {
                        r.fresh();
                        double now = Store.now();
                        HotstarSource source = new HotstarSource(null);
                        JSONObject point =
                                source.local(local(uri, now, 1000, PlaybackState.STATE_PLAYING));
                        SelfTestRunner.check(
                                "PLAYING".equals(point.optString("state"))
                                        && ID.equals(point.optString("provider_id"))
                                        && "movie".equals(point.optString("media_type"))
                                        && !point.has("hotstar_show_id")
                                        && !point.toString().contains("master.mpd"),
                                "Local movie was held before its canonical public catalog check");
                        JSONObject mapping = catalog(r).resolve(point);
                        SelfTestRunner.check(
                                mapping != null
                                        && "movie".equals(MediaTarget.mapping(mapping).type)
                                        && mapping.getLong("trakt_movie_id") == 7
                                        && mapping.getDouble("duration") == 7200
                                        && !mapping.has("trakt_episode_id")
                                        && CatalogBoundary.identity(point).equals(ID),
                                "Local movie changed identity, type or provider duration");
                        new HotstarCatalog(
                                        r.db,
                                        new HotstarCatalog.Gateway() {
                                            public JSONObject title(String id) {
                                                throw new AssertionError(
                                                        "Cached local movie fetched a page");
                                            }

                                            public Http.Reply trakt(String path) {
                                                throw new AssertionError(
                                                        "Cached local movie searched Trakt");
                                            }
                                        })
                                .resolve(
                                        source.local(
                                                local(
                                                        uri,
                                                        now + 5,
                                                        1005,
                                                        PlaybackState.STATE_PLAYING)));
                    }
                });
        r.test(
                "Hotstar local movie pause resume seek and qualified standalone end stay typed",
                () -> {
                    for (String uri : paths())
                        for (double end : new double[] {1200, 6600}) {
                            r.fresh();
                            double now = Store.now();
                            HotstarSource source = new HotstarSource(null);
                            JSONObject point =
                                    source.local(local(uri, now, 1000, PlaybackState.STATE_PLAYING));
                            JSONObject mapping = catalog(r).resolve(point);
                            r.engine.observe(point, mapping);
                            r.engine.observe(
                                    source.local(local(uri, now + 5, 1005, PlaybackState.STATE_PLAYING)),
                                    mapping);
                            r.engine.observe(
                                    source.local(local(uri, now + 10, 1005, PlaybackState.STATE_PAUSED)),
                                    mapping);
                            SelfTestRunner.check(
                                    r.actions("stop") == 0 && r.actions("pause") > 0,
                                    "An ordinary movie pause became watched");
                            for (int i = 0; i < 6; i++)
                                r.engine.observe(
                                        source.local(
                                                local(
                                                        uri,
                                                        now + 15 + i * 5,
                                                        end + i * 5,
                                                        PlaybackState.STATE_PLAYING)),
                                        mapping);
                            for (int i = 0; i < 3; i++)
                                r.engine.observe(
                                        source.local(
                                                local(
                                                        uri,
                                                        now + 45 + i * 5,
                                                        end + 25,
                                                        PlaybackState.STATE_STOPPED)),
                                        mapping);
                            SelfTestRunner.check(
                                    r.actions("stop") == (end == 6600 ? 1 : 0),
                                    "Local movie end was lost, duplicated or completed a partial play");
                            JSONArray actions = r.db.rows("SELECT media_type,media_id FROM outbox");
                            for (int i = 0; i < actions.length(); i++)
                                SelfTestRunner.check(
                                        "movie".equals(actions.getJSONObject(i).optString("media_type"))
                                                && actions.getJSONObject(i).optLong("media_id") == 7,
                                        "Local movie generated episode actions");
                        }
                });
        r.test(
                "Hotstar local movie path guards retain ad origin and identity holds",
                () -> {
                    for (String path :
                            new String[] {
                                URI.replace(
                                        "media.cdn.hotstar.com", "media.cdn.hotstar.com.invalid"),
                                URI.replace("https:", "http:"),
                                URI.replace("/videos/", "/unknown/videos/"),
                                URI.replace("/v3/", "/v9/"),
                                URI.replace("/" + ID + "/v3/", "/12345678/" + ID + "/v3/"),
                                URI.replace("/" + ID + "/", "/123/"),
                                URI.replace("/" + ID + "/", "/%31" + ID.substring(1) + "/"),
                                URI.replace("/" + ID + "/v3/", "/asset/v3/") + "&id=" + ID,
                                INTERNATIONAL_URI.replace("https:", "http:"),
                                INTERNATIONAL_URI.replace(
                                        "media.cdn.hotstar.com", "media.cdn.hotstar.com.invalid"),
                                INTERNATIONAL_URI.replace("/videos/", "/unknown/videos/"),
                                INTERNATIONAL_URI.replace("/hotstarint/", "/hotstarintl/"),
                                INTERNATIONAL_URI.replace("/v3/", "/v9/"),
                                INTERNATIONAL_URI.replace("/" + ID + "/", "/123/"),
                                INTERNATIONAL_URI.replace(
                                        "/" + ID + "/", "/%31" + ID.substring(1) + "/"),
                                INTERNATIONAL_URI.replace("1700000000000", "1270000002"),
                                INTERNATIONAL_URI.replace("1700000000000", "170000000000"),
                                INTERNATIONAL_URI.replace("1700000000000", "17000000000000"),
                                INTERNATIONAL_URI.replace("1700000000000", "%31000000000000"),
                                INTERNATIONAL_URI.replace("/" + ID + "/", "/extra/" + ID + "/"),
                                INTERNATIONAL_URI.replace("/" + ID + "/", "/asset/") + "&id=" + ID,
                                HotstarTests.URL,
                                HotstarTests.ALTERNATE,
                                HotstarTests.HOTSTARINT_V3_SUFFIX
                            }) {
                        JSONObject held =
                                new HotstarSource(null)
                                        .local(
                                                local(
                                                        path,
                                                        Store.now(),
                                                        1000,
                                                        PlaybackState.STATE_PLAYING));
                        SelfTestRunner.check(
                                "IDENTITY_HOLD".equals(held.optString("state")),
                                "An unverified path supplied a movie ID");
                    }
                    for (String conflict : new String[] {"ad", "seek", "clock", "session"}) {
                        JSONObject raw =
                                local(
                                        INTERNATIONAL_URI,
                                        Store.now(),
                                        1000,
                                        PlaybackState.STATE_PLAYING);
                        if (conflict.equals("ad")) raw.put("ad_break", true);
                        if (conflict.equals("seek")) raw.put("seek_available", false);
                        if (conflict.equals("clock")) raw.put("raw_position", -1);
                        if (conflict.equals("session")) raw.put("session_id", "");
                        SelfTestRunner.check(
                                "IDENTITY_HOLD"
                                        .equals(
                                                new HotstarSource(null)
                                                        .local(raw)
                                                        .optString("state")),
                                "Local movie bypassed a guard: " + conflict);
                    }
                });
    }
}
