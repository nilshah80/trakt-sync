package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;

/** Public edition schema and synthetic resolver/engine replays; no accounts or network. */
final class PrimeMovieEditionTests {
    static final String GTI = "amzn1.dv.gti.f8bbd7ea-f3cd-faf1-4daf-1dcf1f2e6eba";
    static final String ORIGINAL = "amzn1.dv.gti.4e17de87-633d-499d-aa54-23315d8d0b2d";
    static final String OTHER = "amzn1.dv.gti.aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject init(SelfTestRunner r) throws Exception {
        return PrimeCatalog.hydration(r.fixture("prime_movie_editions.html"), GTI);
    }

    static JSONObject state(JSONObject init) throws Exception {
        return init.getJSONObject("preparations")
                .getJSONObject("body")
                .getJSONObject("btf")
                .getJSONObject("state");
    }

    static JSONArray groups(JSONObject init) throws Exception {
        return state(init).getJSONObject("containers").getJSONArray(GTI);
    }

    static JSONArray cards(JSONObject init) throws Exception {
        return groups(init).getJSONObject(0).getJSONArray("entities");
    }

    static JSONObject parsed(JSONObject init) throws Exception {
        return PrimeMovieCatalog.parsePublic(MovieTests.html(init), GTI);
    }

    static JSONObject copy(JSONObject value) throws Exception {
        return new JSONObject(value.toString());
    }

    static JSONObject point(double at, double pos) throws Exception {
        return new JSONObject()
                .put("app", "Prime Video")
                .put("provider_id", "prime:" + GTI)
                .put("prime_gti", GTI)
                .put("title", "")
                .put("duration", -0.001)
                .put("reported_duration", -0.001)
                .put("position", pos)
                .put("time", at)
                .put("state", "PLAYING")
                .put("speed", 1)
                .put("session_id", "synthetic-prime-movie");
    }

    static JSONObject movie() throws Exception {
        return new JSONObject()
                .put("title", "Agent Sai Srinivasa Athreya")
                .put("year", 2019)
                .put("runtime", 144)
                .put(
                        "ids",
                        new JSONObject()
                                .put("trakt", 454534)
                                .put("imdb", "tt10214826")
                                .put("slug", "agent-sai-srinivasa-athreya-2019"));
    }

    static final class Rig {
        final SelfTestRunner r;
        final PrimeCatalog catalog;
        JSONObject metadata, original, full;
        JSONArray primaryHits = new JSONArray(), originalHits = new JSONArray();
        final ArrayList<String> paths = new ArrayList<>();
        int providerReads;
        boolean forbidNetwork;

        Rig(SelfTestRunner runner) throws Exception {
            r = runner;
            r.fresh();
            metadata = parsed(init(r));
            original =
                    new JSONObject()
                            .put("media_type", "movie")
                            .put("gti", ORIGINAL)
                            .put("title", "Agent Sai Srinivasa Athreya")
                            .put("year", 2019)
                            .put("duration", 7976);
            full = movie();
            originalHits.put(new JSONObject().put("movie", movie()));
            catalog =
                    new PrimeCatalog(
                            r.db,
                            new PrimeCatalog.Gateway() {
                                public Http.Reply trakt(String path) throws Exception {
                                    if (forbidNetwork)
                                        throw new AssertionError("Unexpected network");
                                    paths.add(path);
                                    if (path.startsWith("/search/movie?"))
                                        return new Http.Reply(
                                                200,
                                                (path.contains(
                                                                        "query="
                                                                                + URLEncoder.encode(
                                                                                        original
                                                                                                .getString(
                                                                                                        "title"),
                                                                                        "UTF-8")
                                                                                + "&")
                                                                ? originalHits
                                                                : primaryHits)
                                                        .toString(),
                                                60);
                                    if (path.startsWith("/movies/"))
                                        return new Http.Reply(200, full.toString(), 60);
                                    throw new AssertionError("Unexpected endpoint");
                                }

                                public JSONObject title(String id) throws Exception {
                                    if (forbidNetwork)
                                        throw new AssertionError("Unexpected provider request");
                                    providerReads++;
                                    if (id.equals(GTI)) return copy(metadata);
                                    if (id.equals(ORIGINAL)) return copy(original);
                                    throw new AssertionError("Unlinked provider ID requested");
                                }
                            });
        }

        JSONObject resolve() throws Exception {
            return catalog.resolve(point(100, 500));
        }

        void rejected() throws Exception {
            boolean failed = false;
            try {
                resolve();
            } catch (IllegalArgumentException e) {
                failed = true;
            }
            check(failed && r.db.mapping("prime:" + GTI) == null, "Conflicting edition mapped");
        }
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Prime fixture binds Hindi GTI to explicit original-version cards",
                () -> {
                    JSONObject m = parsed(init(r));
                    check(
                            m.getDouble("duration") == 7986
                                    && m.getString("title").equals("Agent Sai (HIndi)")
                                    && m.getJSONArray("original_versions").length() == 2
                                    && PrimeMovieCatalog.originalLink(m, null)
                                            .getString("gti")
                                            .equals(ORIGINAL),
                            "Public edition schema missed");
                });
        r.test(
                "Prime recommendations cannot serve as an edition relationship",
                () -> {
                    JSONObject x = init(r);
                    groups(x).getJSONObject(0).put("containerType", "StandardCarousel");
                    check(
                            parsed(x).getJSONArray("original_versions").length() == 0,
                            "Recommendation carousel accepted");
                });
        r.test(
                "Prime another owner cannot publish the current movie editions",
                () -> {
                    JSONObject x = init(r);
                    JSONObject containers = state(x).getJSONObject("containers");
                    containers.put(OTHER, containers.get(GTI));
                    containers.remove(GTI);
                    check(
                            parsed(x).getJSONArray("original_versions").length() == 0,
                            "Unrelated owner bound editions");
                });
        r.test(
                "Prime alternate-audio labels alone cannot claim original identity",
                () -> {
                    JSONObject x = init(r);
                    for (int i = 0; i < 2; i++)
                        cards(x).getJSONObject(i)
                                .put(
                                        "variantMessages",
                                        new JSONArray().put("Alternate audio language"));
                    check(
                            parsed(x).getJSONArray("original_versions").length() == 0,
                            "Dub guessed as original");
                });
        r.test(
                "Prime original cards require Movie type year and valid GTI",
                () -> {
                    for (String field : new String[] {"entityType", "releaseYear", "titleID"}) {
                        JSONObject x = init(r);
                        cards(x).getJSONObject(0)
                                .put(
                                        field,
                                        field.equals("entityType")
                                                ? "Episode"
                                                : field.equals("releaseYear")
                                                        ? "2020"
                                                        : "https://evil.invalid/movie");
                        check(
                                parsed(x).getJSONArray("original_versions").length() == 0,
                                "Invalid original accepted: " + field);
                    }
                });
        r.test(
                "Prime null or structured original names cannot become titles",
                () -> {
                    for (Object value :
                            new Object[] {
                                JSONObject.NULL, new JSONObject().put("text", "Agent Sai")
                            }) {
                        JSONObject x = init(r);
                        cards(x).getJSONObject(0).put("title", value);
                        check(
                                parsed(x).getJSONArray("original_versions").length() == 0,
                                "Invalid title coerced");
                    }
                });
        r.test(
                "Prime original-edition list has a bounded budget",
                () -> {
                    JSONObject x = init(r);
                    JSONArray c = cards(x);
                    JSONObject base = copy(c.getJSONObject(0));
                    for (char a = 'a'; a <= 'd'; a++)
                        c.put(
                                copy(base)
                                        .put(
                                                "titleID",
                                                "amzn1.dv.gti."
                                                        + String.join(
                                                                "",
                                                                java.util.Collections.nCopies(
                                                                        8, String.valueOf(a)))
                                                        + "-bbbb-cccc-dddd-eeeeeeeeeeee"));
                    check(
                            parsed(x).getJSONArray("original_versions").length() == 0,
                            "Unbounded edition list accepted");
                });
        r.test(
                "Prime repeated identical original offers are deduplicated",
                () -> {
                    JSONObject x = init(r);
                    cards(x).put(1, copy(cards(x).getJSONObject(0)));
                    check(
                            parsed(x).getJSONArray("original_versions").length() == 1,
                            "Duplicate offers inflated proof");
                });
        r.test(
                "Prime competing original titles remain held",
                () -> {
                    Rig rig = new Rig(r);
                    rig.metadata
                            .getJSONArray("original_versions")
                            .getJSONObject(1)
                            .put("title", "Another Movie");
                    check(
                            rig.resolve() == null && rig.providerReads == 1,
                            "Competing originals selected");
                });
        r.test(
                "Prime fallback creates a canonical movie mapping at Hindi runtime",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    check(
                            m.getLong("trakt_movie_id") == 454534
                                    && m.getDouble("duration") == 7986
                                    && m.getString("prime_gti").equals(GTI)
                                    && m.getString("cast_title").equals("Agent Sai (HIndi)")
                                    && m.getString("title").equals("Agent Sai Srinivasa Athreya")
                                    && m.getJSONObject("prime_original_metadata")
                                                    .getDouble("duration")
                                            == 7976
                                    && m.getString("movie_match_method")
                                            .equals("prime_original_version_exact_title_year")
                                    && MediaTarget.mapping(m).type.equals("movie"),
                            "Fallback changed physical edition/runtime or canonical movie");
                    check(
                            rig.providerReads == 2
                                    && rig.paths.size() == 3
                                    && r.db.get("trakt_runtime:movie:454534").getDouble("seconds")
                                            == 8640,
                            "Fallback exceeded normal discovery budget or replaced Hindi runtime");
                });
        r.test(
                "Prime primary exact match avoids the original-page fallback",
                () -> {
                    Rig rig = new Rig(r);
                    rig.metadata.put("title", rig.full.getString("title"));
                    JSONObject m = rig.resolve();
                    check(
                            !m.has("prime_original_metadata")
                                    && rig.providerReads == 1
                                    && rig.paths.size() == 2,
                            "Exact match made edition requests");
                });
        r.test(
                "Prime primary ambiguity cannot be bypassed by fallback",
                () -> {
                    Rig rig = new Rig(r);
                    rig.metadata.put("title", "Local Title");
                    JSONObject a = movie().put("title", "Local Title"), b = copy(a);
                    b.getJSONObject("ids").put("trakt", 2);
                    rig.primaryHits
                            .put(new JSONObject().put("movie", a))
                            .put(new JSONObject().put("movie", b));
                    check(
                            rig.resolve() == null && rig.providerReads == 1,
                            "Fallback bypassed primary ambiguity");
                });
        r.test(
                "Prime original-title ambiguity cannot create a mapping",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject other = movie();
                    other.getJSONObject("ids").put("trakt", 2);
                    rig.originalHits.put(new JSONObject().put("movie", other));
                    check(
                            rig.resolve() == null && r.db.mapping("prime:" + GTI) == null,
                            "Ambiguous original mapped");
                });
        r.test(
                "Prime original page must match linked GTI title year and type",
                () -> {
                    for (String field :
                            new String[] {"gti", "title", "year", "media_type", "duration"}) {
                        Rig rig = new Rig(r);
                        rig.original.put(
                                field,
                                field.equals("gti")
                                        ? OTHER
                                        : field.equals("title")
                                                ? "Other"
                                                : field.equals("year")
                                                        ? 2020
                                                        : field.equals("duration") ? 0 : "episode");
                        rig.rejected();
                        check(rig.paths.size() == 1, "Conflicting original reached Trakt detail");
                    }
                });
        r.test(
                "Prime original resolution still rejects a different full movie ID",
                () -> {
                    Rig rig = new Rig(r);
                    rig.full.getJSONObject("ids").put("trakt", 2);
                    rig.rejected();
                });
        r.test(
                "Prime original resolution still rejects all-name or year conflict",
                () -> {
                    for (String field : new String[] {"title", "year"}) {
                        Rig rig = new Rig(r);
                        rig.full.put(field, field.equals("title") ? "Other Movie" : 2020);
                        if (field.equals("title"))
                            rig.full.getJSONObject("ids").put("slug", "other-movie-2019");
                        rig.rejected();
                    }
                });
        r.test(
                "Prime cached original mapping needs no recurring catalog requests",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    int reads = rig.providerReads, calls = rig.paths.size();
                    rig.forbidNetwork = true;
                    JSONObject p = point(110, 510);
                    check(
                            rig.catalog.resolve(p).getLong("trakt_movie_id")
                                            == m.getLong("trakt_movie_id")
                                    && p.getDouble("duration") == 7986
                                    && p.getString("media_type").equals("movie")
                                    && rig.providerReads == reads
                                    && rig.paths.size() == calls,
                            "Cache repeated network or changed edition runtime");
                });
        r.test(
                "Prime restart verification refreshes both linked public pages",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    rig.catalog.verify(m);
                    check(
                            rig.providerReads == 4,
                            "Restart did not verify playing and original GTIs");
                });
        r.test(
                "Prime missing original relationship invalidates saved fallback",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    rig.metadata.put("original_versions", new JSONArray());
                    boolean failed = false;
                    try {
                        rig.catalog.verify(m);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Missing relationship retained cached identity");
                });
        r.test(
                "Prime changed original page invalidates saved fallback",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    rig.original.put("title", "Another Movie");
                    boolean failed = false;
                    try {
                        rig.catalog.verify(m);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Changed original retained target");
                });
        r.test(
                "Prime original runtime changes never replace Hindi duration",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    rig.original.put("duration", 8640);
                    check(
                            rig.catalog.verify(m).getDouble("duration") == 7986
                                    && m.getDouble("duration") == 7986,
                            "Original runtime became progress runtime");
                });
        r.test(
                "Prime saved edition mapping rejects target and Hindi-runtime changes",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    for (String field : new String[] {"trakt_movie_id", "duration", "cast_title"}) {
                        JSONObject bad = copy(m);
                        bad.put(
                                field,
                                field.equals("trakt_movie_id")
                                        ? 2
                                        : field.equals("duration") ? 8640 : "Other Dub");
                        boolean failed = false;
                        try {
                            PrimeMovieCatalog.verify(rig.metadata, bad);
                        } catch (IllegalArgumentException e) {
                            failed = true;
                        }
                        check(failed, "Changed cache accepted: " + field);
                    }
                });
        r.test(
                "Prime edition fallback works without a movie-specific name rule",
                () -> {
                    Rig rig = new Rig(r);
                    rig.metadata.put("title", "Unrelated Local Dub").put("year", 2020);
                    for (int i = 0;
                            i < rig.metadata.getJSONArray("original_versions").length();
                            i++)
                        rig.metadata
                                .getJSONArray("original_versions")
                                .getJSONObject(i)
                                .put("title", "Different Canonical Film")
                                .put("year", 2020);
                    rig.original.put("title", "Different Canonical Film").put("year", 2020);
                    rig.full.put("title", "Different Canonical Film").put("year", 2020);
                    rig.originalHits =
                            new JSONArray().put(new JSONObject().put("movie", copy(rig.full)));
                    check(
                            rig.resolve()
                                    .getString("movie_match_method")
                                    .startsWith("prime_original_version_"),
                            "Fallback depended on a hardcoded title");
                });
        r.test(
                "Prime below-eighty-five Hindi progress stays unfinished",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    for (int i = 0; i < 2; i++) {
                        JSONObject p = point(100 + i * 5, 6700 + i * 5);
                        PrimeCatalog.enrich(p, m);
                        r.engine.observe(p, m);
                    }
                    r.engine.finish("test_application_changed");
                    check(
                            r.actions("stop") == 0 && !r.engine.active.optBoolean("completed"),
                            "Partial Hindi movie marked watched");
                });
        r.test(
                "Prime completion uses Hindi progress rather than longer Trakt runtime",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject m = rig.resolve();
                    for (int i = 0; i < 2; i++) {
                        JSONObject p = point(100 + i * 5, 7200 + i * 5);
                        PrimeCatalog.enrich(p, m);
                        r.engine.observe(p, m);
                    }
                    r.engine.finish("test_application_changed");
                    check(
                            r.actions("stop") == 1
                                    && r.engine.progress() >= 90
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.active.getDouble("duration") == 7986,
                            "Longer Trakt runtime prevented Hindi completion");
                });
        r.test(
                "Prime alternate identity cannot override an actual runtime conflict",
                () -> {
                    Rig rig = new Rig(r);
                    JSONObject p = point(100, 500).put("reported_duration", 7000);
                    boolean failed = false;
                    try {
                        rig.catalog.resolve(p);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(
                            failed && r.db.mapping("prime:" + GTI) == null,
                            "Edition fallback bypassed live runtime conflict");
                });
    }
}
