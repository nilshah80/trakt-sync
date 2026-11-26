package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Real public schema plus isolated type, identity, ad and completion regressions. */
final class HotstarMovieTests {
    static final String ID = "1271721971";

    static void check(boolean ok, String message) {
        SelfTestRunner.check(ok, message);
    }

    static JSONObject meta(SelfTestRunner r) throws Exception {
        return HotstarMovieCatalog.parsePublic(r.fixture("hotstar_movie.html"), ID);
    }

    static JSONObject point() throws Exception {
        return new JSONObject()
                .put("app", "JioHotstar")
                .put("provider_id", ID)
                .put("title", "Mahendragiri Varahi")
                .put("duration", 9245.75)
                .put("position", 5000)
                .put("time", 10)
                .put("speed", 1)
                .put("state", "PLAYING")
                .put("session_id", "movie-test")
                .put("seek_available", true)
                .put("ad_break", false);
    }

    static JSONObject movie() throws Exception {
        return new JSONObject()
                .put("title", "Mahendragiri Vaaraahi")
                .put("year", 2026)
                .put("runtime", 154)
                .put(
                        "ids",
                        new JSONObject()
                                .put("trakt", 1395659)
                                .put("slug", "mahendragiri-vaaraahi-2026")
                                .put("plex", new JSONObject().put("slug", "mahendragiri-varahi")));
    }

    static JSONObject mapping(SelfTestRunner r) throws Exception {
        return new HotstarMovieCatalog(
                        r.db,
                        (String path) ->
                                path.startsWith("/search/movie?")
                                        ? new Http.Reply(
                                                200,
                                                new JSONArray()
                                                        .put(new JSONObject().put("movie", movie()))
                                                        .toString(),
                                                60)
                                        : new Http.Reply(200, movie().toString(), 60))
                .resolve(point(), meta(r));
    }

    static String html(JSONObject movie) throws Exception {
        return "<script type=\"application/ld+json\">"
                + movie
                + "</script><script type=\"application/ld+json\">"
                + new JSONObject().put("@type", "WebSite").put("url", movie.getString("url"))
                + "</script>";
    }

    static JSONObject publicMovie() throws Exception {
        return new JSONObject()
                .put("@type", "Movie")
                .put("contentType", "MOVIE")
                .put("name", "Mahendragiri Varahi")
                .put("releaseYear", "2026")
                .put("duration", "PT2H34M5S")
                .put("url", "https://www.hotstar.com/in/movies/mahendragiri-varahi/" + ID);
    }

    static void reject(JSONObject m) throws Exception {
        boolean failed = false;
        try {
            HotstarMovieCatalog.parsePublic(html(m), ID);
        } catch (Exception e) {
            failed = true;
        }
        check(failed, "Unsafe movie accepted");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar catalog routes explicit Movie metadata through the same verified gateway",
                () -> {
                    r.fresh();
                    HotstarCatalog catalog =
                            new HotstarCatalog(
                                    r.db,
                                    new HotstarCatalog.Gateway() {
                                        public JSONObject title(String id) throws Exception {
                                            check(
                                                    ID.equals(id),
                                                    "Movie request changed provider identity");
                                            return meta(r);
                                        }

                                        public Http.Reply trakt(String path) throws Exception {
                                            return new Http.Reply(
                                                    200,
                                                    path.startsWith("/search/movie?")
                                                            ? new JSONArray()
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "movie",
                                                                                            movie()))
                                                                    .toString()
                                                            : movie().toString(),
                                                    60);
                                        }
                                    });
                    JSONObject result = catalog.resolve(point());
                    check(
                            result.getLong("trakt_movie_id") == 1395659
                                    && "movie".equals(result.getString("media_type")),
                            "Shared catalog failed explicit Movie routing");
                });
        r.test(
                "Hotstar Movie fixture has explicit type canonical ID year and runtime",
                () -> {
                    JSONObject m = meta(r);
                    check(
                            m.getString("media_type").equals("movie")
                                    && m.getString("canonical_movie_id").equals(ID)
                                    && m.getInt("year") == 2026
                                    && m.getDouble("duration") == 9245,
                            "Public Movie parse failed");
                });
        r.test(
                "Hotstar Movie canonical ID and host must agree",
                () -> {
                    reject(
                            publicMovie()
                                    .put(
                                            "url",
                                            "https://www.hotstar.com/in/movies/test/1271721972"));
                    reject(
                            publicMovie()
                                    .put(
                                            "url",
                                            "https://www.hotstar.com.evil.invalid/in/movies/test/"
                                                    + ID));
                    reject(
                            publicMovie()
                                    .put(
                                            "url",
                                            "https://user@www.hotstar.com/in/movies/test/" + ID));
                });
        r.test(
                "Hotstar trailers episodes and missing explicit type cannot become movies",
                () -> {
                    reject(publicMovie().put("@type", "TVEpisode"));
                    reject(publicMovie().put("contentType", "TRAILER"));
                    JSONObject m = publicMovie();
                    m.remove("contentType");
                    reject(m);
                });
        r.test(
                "Hotstar Movie requires a nonempty title exact year and positive runtime",
                () -> {
                    reject(publicMovie().put("name", ""));
                    reject(publicMovie().put("releaseYear", "2026.5"));
                    reject(publicMovie().put("releaseYear", 0));
                    reject(publicMovie().put("duration", "PT0S"));
                });
        r.test(
                "Hotstar null or structured names cannot become literal movie titles",
                () -> {
                    reject(publicMovie().put("name", JSONObject.NULL));
                    reject(
                            publicMovie()
                                    .put(
                                            "name",
                                            new JSONObject().put("text", "Mahendragiri Varahi")));
                });
        r.test(
                "Shared movie null aliases cannot match a movie named null",
                () -> {
                    JSONObject
                            m =
                                    new JSONObject()
                                            .put("media_type", "movie")
                                            .put("title", "null")
                                            .put("year", 2026),
                            other =
                                    new JSONObject()
                                            .put("title", "Different")
                                            .put("year", 2026)
                                            .put("original_title", JSONObject.NULL)
                                            .put(
                                                    "ids",
                                                    new JSONObject()
                                                            .put("trakt", 1)
                                                            .put("slug", JSONObject.NULL)
                                                            .put(
                                                                    "plex",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "slug",
                                                                                    JSONObject
                                                                                            .NULL)));
                    check(
                            !MovieMatch.matches(m, other)
                                    && MovieMatch.matches(
                                            m,
                                            new JSONObject(other.toString()).put("title", "null")),
                            "JSON null treated as a published alias");
                });
        r.test(
                "Hotstar Movie requires agreeing canonical page and unique Movie record",
                () -> {
                    String fixture = r.fixture("hotstar_movie.html");
                    boolean duplicate = false, conflict = false;
                    try {
                        HotstarMovieCatalog.parsePublic(
                                fixture
                                        + "<script type=\"application/ld+json\">"
                                        + publicMovie()
                                        + "</script>",
                                ID);
                    } catch (Exception e) {
                        duplicate = true;
                    }
                    try {
                        HotstarMovieCatalog.parsePublic(
                                fixture.replace("\"@type\": \"WebSite\"", "\"@type\": \"Other\""),
                                ID);
                    } catch (Exception e) {
                        conflict = true;
                    }
                    check(duplicate && conflict, "Ambiguous/missing canonical page accepted");
                });
        r.test(
                "Shared movie match uses published alternate slug without phonetic guessing",
                () -> {
                    JSONObject m = meta(r), trakt = movie();
                    check(
                            MovieMatch.method(m, trakt).equals("published_plex_slug_year"),
                            "Published spelling variant missed");
                    trakt.getJSONObject("ids").remove("plex");
                    check(!MovieMatch.matches(m, trakt), "Unpublished spelling similarity guessed");
                });
        r.test(
                "Shared movie match rejects remake year and non-movie provider metadata",
                () -> {
                    check(
                            !MovieMatch.matches(meta(r), movie().put("year", 2025))
                                    && !MovieMatch.matches(
                                            meta(r).put("media_type", "episode"), movie()),
                            "Wrong year/type matched");
                });
        r.test(
                "Shared movie match accepts original names and year-qualified published slugs",
                () -> {
                    JSONObject m = meta(r), trakt = movie();
                    trakt.getJSONObject("ids").remove("plex");
                    trakt.put("original_title", "Mahendragiri Varahi");
                    check(
                            MovieMatch.method(m, trakt).equals("original_title_year"),
                            "Original name missed");
                    trakt.remove("original_title");
                    trakt.getJSONObject("ids").put("slug", "mahendragiri-varahi-2026");
                    check(
                            MovieMatch.method(m, trakt).equals("published_slug_year"),
                            "Published slug missed");
                });
        r.test(
                "Hotstar Movie resolver emits typed movie mapping at actual Cast runtime",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    check(
                            MediaTarget.mapping(m).type.equals("movie")
                                    && m.getLong("trakt_movie_id") == 1395659
                                    && !m.has("trakt_episode_id")
                                    && m.getDouble("duration") == 9245.75
                                    && m.getString("cast_title").equals("Mahendragiri Varahi")
                                    && r.db.mapping(ID) != null,
                            "Movie mapping wrong");
                });
        r.test(
                "Hotstar Movie live ID title and runtime must match public metadata",
                () -> {
                    r.fresh();
                    HotstarMovieCatalog c =
                            new HotstarMovieCatalog(
                                    r.db,
                                    (String path) -> {
                                        throw new AssertionError(
                                                "Network requested for conflicting identity");
                                    });
                    for (JSONObject p :
                            new JSONObject[] {
                                point().put("provider_id", "1271721972"),
                                point().put("title", "Another Movie"),
                                point().put("duration", 9200)
                            }) {
                        boolean bad = false;
                        try {
                            c.resolve(p, meta(r));
                        } catch (IllegalArgumentException e) {
                            bad = true;
                        }
                        check(bad, "Live identity conflict accepted");
                    }
                });
        r.test(
                "Hotstar Movie ambiguity cannot create a mapping",
                () -> {
                    r.fresh();
                    JSONObject a = movie(), b = movie();
                    b.getJSONObject("ids").put("trakt", 1395660);
                    JSONObject m =
                            new HotstarMovieCatalog(
                                            r.db,
                                            (String path) ->
                                                    new Http.Reply(
                                                            200,
                                                            new JSONArray()
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "movie",
                                                                                            a))
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "movie",
                                                                                            b))
                                                                    .toString(),
                                                            60))
                                    .resolve(point(), meta(r));
                    check(m == null && r.db.mapping(ID) == null, "Ambiguous movie mapped");
                });
        r.test(
                "Hotstar Movie cached IDs cannot be swapped across targets",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    boolean bad = false;
                    try {
                        HotstarMovieCatalog.verify(meta(r), m.put("trakt_movie_id", 1));
                    } catch (IllegalArgumentException e) {
                        bad = true;
                    }
                    check(bad, "Cached movie target changed without proof");
                });
        r.test(
                "Hotstar Movie cache validates type canonical ID and public runtime",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(m.toString()).put("media_type", "episode"),
                                new JSONObject(m.toString()).put("provider_id", "1271721972"),
                                new JSONObject(m.toString()).put("duration", 9100)
                            }) {
                        boolean failed = false;
                        try {
                            HotstarMovieCatalog.verify(meta(r), bad);
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(failed, "Bad movie cache accepted");
                    }
                });
        r.test(
                "Hotstar Movie cache avoids further catalog calls and enriches type",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r), p = point();
                    HotstarMovieCatalog.enrich(p, m);
                    check(
                            p.getString("media_type").equals("movie")
                                    && p.getDouble("duration") == 9245.75,
                            "Cached movie changed live runtime");
                });
        r.test(
                "Hotstar Movie native start and partial stop use movie outbox namespace",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(), m);
                    r.engine.observe(point().put("time", 15).put("position", 5005), m);
                    JSONObject row =
                            r.db.rows("SELECT * FROM outbox ORDER BY id DESC LIMIT 1")
                                    .getJSONObject(0);
                    check(
                            row.getString("media_type").equals("movie")
                                    && row.isNull("episode_id")
                                    && row.getLong("media_id") == 1395659,
                            "Movie started as episode");
                    r.engine.finish("application_changed");
                    check(r.actions("stop") == 0, "Partial movie marked watched");
                });
        r.test(
                "Hotstar rich Cast metadata cannot bypass ad or nonseekable holds",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    source.poll(point());
                    check(
                            source.poll(point().put("ad_break", true))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && source.poll(point().put("seek_available", false))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD"),
                            "Rich ad metadata bypassed guards");
                });
        r.test(
                "Hotstar ad terminal cannot finish the retained movie",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    source.poll(point());
                    source.poll(point().put("ad_break", true));
                    check(
                            source.poll(point().put("state", "IDLE").put("idle_reason", "FINISHED"))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Ad terminal became movie completion");
                });
        r.test(
                "Hotstar real movie terminal stays bound to ID session and final position",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    source.poll(point());
                    JSONObject p =
                            source.poll(
                                    point().put("state", "IDLE")
                                            .put("time", 20)
                                            .put("position", 9240)
                                            .put("idle_reason", "FINISHED"));
                    check(
                            p.getString("provider_id").equals(ID)
                                    && p.getDouble("position") == 9240
                                    && p.getString("state").equals("IDLE"),
                            "Bound movie terminal lost final progress");
                });
        r.test(
                "Hotstar unbound terminal or unresolved movie catalog cannot advance viewing",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    source.poll(point());
                    check(
                            source.poll(
                                                    point().put("provider_id", "1271721972")
                                                            .put("state", "IDLE"))
                                            .getString("state")
                                            .equals("IDENTITY_HOLD")
                                    && SyncService.guardCatalog(point(), null)
                                            .getString("state")
                                            .equals("IDENTITY_HOLD"),
                            "Unverified movie boundary accepted");
                });
        r.test(
                "Hotstar single bound FINISHED completes a qualified movie once",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    HotstarSource source = new HotstarSource(null);
                    JSONObject p = point().put("position", 9000);
                    r.engine.observe(source.poll(p), m);
                    r.engine.observe(
                            source.poll(
                                    new JSONObject(p.toString())
                                            .put("time", 15)
                                            .put("position", 9005)),
                            m);
                    JSONObject end =
                            source.poll(
                                    new JSONObject(p.toString())
                                            .put("time", 20)
                                            .put("state", "IDLE")
                                            .put("idle_reason", "FINISHED")
                                            .put("position", 9245));
                    r.engine.observe(end, null);
                    r.engine.observe(end, null);
                    check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "One-shot Hotstar finish lost or duplicated");
                });
        r.test(
                "Hotstar single early FINISHED stays partial",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    HotstarSource source = new HotstarSource(null);
                    r.engine.observe(source.poll(point()), m);
                    r.engine.observe(source.poll(point().put("time", 15).put("position", 5005)), m);
                    r.engine.observe(
                            source.poll(
                                    point().put("time", 20)
                                            .put("state", "IDLE")
                                            .put("idle_reason", "FINISHED")
                                            .put("position", 5010)),
                            null);
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                            "Early finish marked watched");
                });
        r.test(
                "Hotstar terminal confirmation rejects raw expired or impossible events",
                () -> {
                    check(
                            !HotstarSource.confirmedFinished(
                                    point().put("state", "IDLE").put("idle_reason", "FINISHED")),
                            "Unbound finish accepted");
                    HotstarSource source = new HotstarSource(null);
                    source.poll(point());
                    check(
                            source.poll(
                                            point().put("time", 100)
                                                    .put("state", "IDLE")
                                                    .put("idle_reason", "FINISHED"))
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Stale terminal inherited movie");
                    source.poll(point());
                    JSONObject end =
                            source.poll(
                                    point().put("time", 15)
                                            .put("state", "IDLE")
                                            .put("idle_reason", "FINISHED")
                                            .put("position", 20000));
                    check(
                            !HotstarSource.confirmedFinished(end),
                            "Impossible end position confirmed");
                });
    }
}
