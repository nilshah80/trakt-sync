package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic public credits and canonical catalog only; no provider/account access. */
final class NetflixMovieCreditsTests {
    static final String SOURCE = "The Crossing - New Chapter",
            TARGET = "The Crossing: The Untold New Chapter";

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject person(String name, long id) throws Exception {
        return new JSONObject().put("name", name)
                .put("ids", new JSONObject().put("trakt", id));
    }

    static JSONObject ld() throws Exception {
        JSONArray actors = new JSONArray();
        for (String name : new String[] {"Performer One", "Performer Two", "Performer Three"})
            actors.put(new JSONObject().put("@type", "Person").put("name", name));
        return new JSONObject().put("@type", "Movie")
                .put("url", "https://www.netflix.com/title/12").put("name", SOURCE)
                .put("actors", actors).put("directors", new JSONArray().put(
                        new JSONObject().put("@type", "Person").put("name", "Example Director")));
    }

    static String html(JSONObject ld) {
        return "<script type='application/ld+json'>" + ld + "</script>";
    }

    static JSONObject point(String title) throws Exception {
        JSONObject point = NetflixMovieTests.point(Store.now(), 1000, "PLAYING").put("title", title);
        point.getJSONObject("netflix_metadata").put("title", title);
        return point;
    }

    static JSONObject point() throws Exception {
        return point(SOURCE);
    }

    static JSONObject movie(long id) throws Exception {
        return NetflixMovieTests.movie(id).put("title", TARGET);
    }

    static JSONObject people() throws Exception {
        JSONArray cast = new JSONArray();
        for (int i = 1; i <= 3; i++)
            cast.put(new JSONObject().put("person", person(
                    new String[] {"Performer One", "Performer Two", "Performer Three"}[i - 1], i)));
        return new JSONObject().put("cast", cast).put("crew", new JSONObject().put("directing",
                new JSONArray().put(new JSONObject().put("job", "Director")
                        .put("person", person("Example Director", 4)))));
    }

    static final class Rig implements NetflixMovieCatalog.Gateway {
        String variant = "valid";
        String sourceTitle = SOURCE, targetTitle = TARGET;
        int publicReads, calls;

        public Http.Reply get(String path) throws Exception {
            calls++;
            if (path.startsWith("/search/")) {
                JSONArray hits = new JSONArray().put(new JSONObject().put("movie",
                        movie(1).put("title", targetTitle)));
                if (variant.equals("ambiguous")) hits.put(new JSONObject().put("movie",
                        movie(2).put("title", targetTitle)));
                return new Http.Reply(200, hits.toString(), 60,
                        variant.equals("truncated") ? 2 : variant.equals("unknown_pages") ? -1 : 1,
                        hits.length());
            }
            if (path.equals("/movies/1?extended=full")) {
                JSONObject detail = movie(1).put("title", targetTitle);
                if (variant.equals("year")) detail.put("year", 2025);
                if (variant.equals("id")) detail.getJSONObject("ids").put("trakt", 2);
                return new Http.Reply(200, detail.toString(), 60);
            }
            if (path.equals("/movies/1/people")) {
                JSONObject credits = people();
                if (variant.equals("two_cast")) credits.getJSONArray("cast").remove(2);
                if (variant.equals("director")) credits.getJSONObject("crew")
                        .getJSONArray("directing").getJSONObject(0).put("job", "Assistant Director");
                if (variant.equals("people_http")) return new Http.Reply(503, "{}", 60);
                return new Http.Reply(200, credits.toString(), 60);
            }
            throw new AssertionError("Unexpected catalog path: " + path);
        }

        public JSONObject publicMovie(long id) throws Exception {
            publicReads++;
            check(id == 12, "A search result supplied the Netflix request ID");
            if (variant.equals("missing_public")) return null;
            JSONObject published = ld().put("name", sourceTitle);
            if (variant.equals("public_title")) published.put("name", "Another Movie");
            if (variant.equals("public_id")) published.put("url", "https://www.netflix.com/title/13");
            return NetflixMovieCredits.parse(html(published), id);
        }
    }

    static void run(SelfTestRunner r) {
        r.test("Netflix parenthetical subtitle and acronym punctuation still require credits",
                () -> {
                    for (String[] titles : new String[][] {
                            {"A.B Mission Sparrow (Forest: The Hidden Trail)",
                                    "A.B: Mission Sparrow"},
                            {"The Crossing (The Old Journey)", "The Crossing"},
                            {"The Crossing (The Old Journey: New Chapter)",
                                    "The Crossing (A Published Alternate)"}}) {
                        r.fresh();
                        Rig rig = new Rig();
                        rig.sourceTitle = titles[0];
                        rig.targetTitle = titles[1];
                        JSONObject mapping = new NetflixMovieCatalog(r.db, rig)
                                .resolve(point(titles[0]));
                        check(mapping != null && mapping.getLong("trakt_movie_id") == 1
                                        && rig.publicReads == 1 && rig.calls == 4
                                        && NetflixMovieCatalog.verify(mapping).getLong("netflix_id") == 12
                                        && mapping.getDouble("duration") == 7200,
                                "Parenthetical/acronym title failed the existing credit fallback");
                        new NetflixMovieCatalog(r.db, path -> {
                            throw new AssertionError("Saved title proof made another request");
                        }).resolve(point(titles[0]));
                    }
                    for (String variant : new String[] {"ambiguous", "unknown_pages", "truncated",
                            "year", "id", "director", "two_cast", "public_title", "public_id"}) {
                        r.fresh();
                        Rig rig = new Rig();
                        rig.variant = variant;
                        rig.sourceTitle = "A.B Mission Sparrow (Forest: The Hidden Trail)";
                        rig.targetTitle = "A.B: Mission Sparrow";
                        JSONObject mapping = null;
                        try {
                            mapping = new NetflixMovieCatalog(r.db, rig)
                                    .resolve(point(rig.sourceTitle));
                        } catch (IllegalArgumentException | IllegalStateException expected) {
                        }
                        check(mapping == null, "Title parsing bypassed proof: " + variant);
                    }
                    for (String title : new String[] {"Unrelated (The Crossing)",
                            "The Crossing (Nested (Alternate))", "The Crossing (Unclosed"}) {
                        check(!NetflixMovieCredits.candidate(
                                        point(title).getJSONObject("netflix_metadata"),
                                        movie(1).put("title", "The Crossing")),
                                "Malformed or embedded title became a candidate");
                    }
                });
        r.test("Netflix alternate subtitle needs canonical year, director and three cast names",
                () -> {
                    r.fresh();
                    Rig rig = new Rig();
                    JSONObject mapping = new NetflixMovieCatalog(r.db, rig).resolve(point());
                    check(mapping != null && mapping.getLong("trakt_movie_id") == 1
                                    && mapping.getString("movie_match_method")
                                            .equals("published_credits_title_year")
                                    && NetflixMovieCatalog.verify(mapping).getLong("netflix_id") == 12
                                    && mapping.getDouble("duration") == 7200,
                            "Published credits failed to bridge an alternate subtitle");
                    check(rig.publicReads == 1 && rig.calls == 4,
                            "Fallback repeated or exceeded its bounded catalog reads");
                    new NetflixMovieCatalog(r.db, path -> {
                        throw new AssertionError("Verified cached movie contacted a catalog");
                    }).resolve(point());
                    check(r.actions("start") == 0 && r.actions("stop") == 0,
                            "Catalog matching wrote playback/history");
                });
        r.test("Netflix credits fallback holds ambiguous, incomplete and conflicting evidence",
                () -> {
                    for (String variant : new String[] {"ambiguous", "truncated", "unknown_pages",
                            "year", "id", "two_cast", "director", "people_http", "missing_public",
                            "public_title", "public_id"}) {
                        r.fresh();
                        Rig rig = new Rig();
                        rig.variant = variant;
                        JSONObject mapping = null;
                        try {
                            mapping = new NetflixMovieCatalog(r.db, rig).resolve(point());
                        } catch (IllegalArgumentException | IllegalStateException expected) {
                        }
                        check(mapping == null, "Unsafe alternate-title match: " + variant);
                        if (variant.equals("ambiguous") || variant.equals("truncated")
                                || variant.equals("unknown_pages"))
                            check(rig.publicReads == 0, "Unbounded/ambiguous search fetched a page");
                    }
                });
        r.test("Netflix public credits reject wrong origins, IDs, types and duplicate movies",
                () -> {
                    for (String variant : new String[] {"foreign", "query", "userinfo", "port",
                            "encoded", "id", "type", "duplicate", "actors", "director"}) {
                        JSONObject published = ld();
                        String url = published.getString("url");
                        if (variant.equals("foreign")) url = "https://example.invalid/title/12";
                        if (variant.equals("query")) url += "?id=12";
                        if (variant.equals("userinfo")) url = "https://user@www.netflix.com/title/12";
                        if (variant.equals("port")) url = "https://www.netflix.com:444/title/12";
                        if (variant.equals("encoded")) url = "https://www.netflix.com/title%2f12";
                        if (variant.equals("id")) url += "0";
                        if (variant.equals("type")) published.put("@type", "TVSeries");
                        if (variant.equals("actors")) published.put("actors", new JSONArray()
                                .put(new JSONObject().put("@type", "Person").put("name", "Duplicate"))
                                .put(new JSONObject().put("@type", "Person").put("name", "Duplicate"))
                                .put(new JSONObject().put("@type", "Person").put("name", "Duplicate")));
                        if (variant.equals("director")) published.remove("directors");
                        published.put("url", url);
                        String page = html(published);
                        if (variant.equals("duplicate")) page += page;
                        boolean rejected = false;
                        try { NetflixMovieCredits.parse(page, 12); }
                        catch (IllegalArgumentException expected) { rejected = true; }
                        check(rejected, "Unsafe public movie metadata: " + variant);
                    }
                });
        r.test("Netflix persisted credit proof cannot move to another target or identity",
                () -> {
                    r.fresh();
                    JSONObject mapping = new NetflixMovieCatalog(r.db, new Rig()).resolve(point());
                    check(mapping != null, "Credits fixture was not resolved");
                    for (String variant : new String[] {"netflix_id", "trakt_id", "year", "title",
                            "actors", "director", "prefix"}) {
                        JSONObject bad = new JSONObject(mapping.toString());
                        JSONObject proof = bad.getJSONObject("movie_identity_evidence");
                        if (variant.equals("netflix_id")) proof.put("netflix_id", 13);
                        if (variant.equals("trakt_id")) proof.put("trakt_id", 2);
                        if (variant.equals("year")) proof.put("year", 2025);
                        if (variant.equals("title")) proof.put("source_title", "Another Film");
                        if (variant.equals("actors")) proof.put("target_actors", new JSONArray());
                        if (variant.equals("director")) proof.put("target_directors", new JSONArray());
                        if (variant.equals("prefix")) bad.getJSONObject("trakt_movie_metadata")
                                .put("title", "A Different Film: New Chapter");
                        boolean rejected = false;
                        try { NetflixMovieCatalog.verify(bad); }
                        catch (IllegalArgumentException expected) { rejected = true; }
                        check(rejected, "Altered saved credit proof was accepted: " + variant);
                    }
                });
    }
}
