package dev.watchsync.shield;

import org.json.JSONObject;

/**
 * Alternate titles require verified canonical numbering and a unique show; dates/runtime are
 * informational.
 */
final class PrimeEpisodeMatchTests {
    static final String GTI = "amzn1.dv.gti.8973e91d-35b2-4202-9dca-b8d3a88f0c73";
    static final String SHORT_GTI = "amzn1.dv.gti.5b622933-0df0-45af-895d-82e612344bd3";

    static JSONObject shortEpisode() throws Exception {
        return new JSONObject()
                .put("title", "Live Free and Die")
                .put("season", 2)
                .put("number", 3)
                .put("runtime", 50)
                .put("ids", new JSONObject().put("trakt", 13610799));
    }

    static JSONObject prime() throws Exception {
        return new JSONObject()
                .put("series_name", "The Lord of the Rings: The Rings of Power")
                .put("season", 3)
                .put("episode", 1)
                .put("episode_name", "Marnûkh")
                .put("duration", 4413)
                .put("release_date", "2026-11-11");
    }

    static JSONObject episode() throws Exception {
        return new JSONObject()
                .put("season", 3)
                .put("number", 1)
                .put("title", "The Life of Celeborn")
                .put("runtime", 70)
                .put("first_aired", "2026-11-11T08:00:00.000Z")
                .put("ids", new JSONObject().put("trakt", 13858160));
    }

    static void check(boolean value, String reason) {
        SelfTestRunner.check(value, reason);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Prime series selection uses canonical episodes without season-year guesses",
                () -> {
                    for (String mode :
                            new String[] {
                                "cold", "legacy_pending", "ambiguous_remakes",
                                "other_episode_missing", "other_episode_unavailable"
                            }) {
                        r.fresh();
                        JSONObject init =
                                PrimeCatalog.hydration(
                                        r.fixture("prime_short_season_episode.html"), SHORT_GTI);
                        JSONObject body = init.getJSONObject("preparations").getJSONObject("body"),
                                atf = body.getJSONObject("atf").getJSONObject("state"),
                                state = body.getJSONObject("btf").getJSONObject("state"),
                                details = state.getJSONObject("detail").getJSONObject("detail");
                        details.getJSONObject(state.getString("pageTitleId"))
                                .put("title", "Example Series Season 1")
                                .put("seasonNumber", 1)
                                .put("releaseYear", 2024);
                        details.getJSONObject(SHORT_GTI)
                                .put("title", "Pilot")
                                .put("episodeNumber", 1);
                        state.getJSONObject("self")
                                .getJSONObject(SHORT_GTI)
                                .put("sequenceNumber", 1);
                        atf.getJSONObject("self").getJSONObject(SHORT_GTI).put("sequenceNumber", 1);
                        JSONObject provider =
                                PrimeCatalog.parsePublic(MovieTests.html(init), SHORT_GTI);
                        boolean pending = mode.equals("legacy_pending"),
                                ambiguous = mode.equals("ambiguous_remakes"),
                                another = ambiguous || mode.startsWith("other_episode_");
                        if (pending) {
                            JSONObject legacy = PendingCatalog.provisional(provider);
                            legacy.getJSONObject("prime_metadata").remove("season_release_year");
                            legacy.getJSONObject("prime_metadata").put("year", 2024);
                            r.db.put(PendingCatalog.providerKey(SHORT_GTI), legacy);
                        }
                        PrimeCatalog catalog =
                                new PrimeCatalog(
                                        r.db,
                                        new PrimeCatalog.Gateway() {
                                            public JSONObject title(String id) throws Exception {
                                                check(
                                                        !pending && id.equals(SHORT_GTI),
                                                        "Cached provider identity was fetched"
                                                                + " again");
                                                return provider;
                                            }

                                            public Http.Reply trakt(String path) throws Exception {
                                                if (path.startsWith("/search/show?")) {
                                                    org.json.JSONArray hits =
                                                            new org.json.JSONArray()
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "show",
                                                                                            new JSONObject()
                                                                                                    .put(
                                                                                                            "title",
                                                                                                            "Example"
                                                                                                                + " Series")
                                                                                                    .put(
                                                                                                            "year",
                                                                                                            1997)
                                                                                                    .put(
                                                                                                            "ids",
                                                                                                            new JSONObject()
                                                                                                                    .put(
                                                                                                                            "trakt",
                                                                                                                            42))));
                                                    if (another)
                                                        hits.put(
                                                                new JSONObject()
                                                                        .put(
                                                                                "show",
                                                                                new JSONObject()
                                                                                        .put(
                                                                                                "title",
                                                                                                "Example"
                                                                                                    + " Series")
                                                                                        .put(
                                                                                                "year",
                                                                                                2024)
                                                                                        .put(
                                                                                                "ids",
                                                                                                new JSONObject()
                                                                                                        .put(
                                                                                                                "trakt",
                                                                                                                43))));
                                                    return new Http.Reply(200, hits.toString(), 60);
                                                }
                                                check(
                                                        path.equals(
                                                                        "/shows/42/seasons/1/episodes/1?extended=full")
                                                                || another
                                                                        && path.equals(
                                                                                "/shows/43/seasons/1/episodes/1?extended=full"),
                                                        "Wrong canonical episode requested");
                                                if (path.startsWith("/shows/43/") && !ambiguous)
                                                    return new Http.Reply(
                                                            mode.equals("other_episode_missing")
                                                                    ? 404
                                                                    : 503,
                                                            "{}",
                                                            60);
                                                return new Http.Reply(
                                                        200,
                                                        new JSONObject()
                                                                .put("title", "First Case")
                                                                .put("season", 1)
                                                                .put("number", 1)
                                                                .put("runtime", 45)
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "trakt",
                                                                                        path
                                                                                                        .startsWith(
                                                                                                                "/shows/42/")
                                                                                                ? 42001
                                                                                                : 43001))
                                                                .toString(),
                                                        60);
                                            }
                                        });
                        JSONObject point =
                                new JSONObject()
                                        .put("app", "Prime Video")
                                        .put("state", "PLAYING")
                                        .put("prime_gti", SHORT_GTI)
                                        .put("provider_id", "prime:" + SHORT_GTI)
                                        .put("source", "native_prime_exact_local_mediasession")
                                        .put("position", 60)
                                        .put("session_id", "fixture-prime-session")
                                        .put("time", Store.now())
                                        .put("seek_available", true)
                                        .put("reported_duration", -1);
                        JSONObject mapping = null;
                        boolean unavailable = false;
                        try {
                            mapping = catalog.resolve(point);
                        } catch (IllegalStateException expected) {
                            if (!mode.equals("other_episode_unavailable")) throw expected;
                            unavailable = true;
                        }
                        if (mode.equals("other_episode_unavailable"))
                            check(
                                    unavailable && mapping == null
                                            && r.db.mapping("prime:" + SHORT_GTI) == null,
                                    "An unavailable candidate was treated as a missing episode");
                        else if (ambiguous)
                            check(
                                    PendingCatalog.verified(mapping),
                                    "Distribution year selected a remake");
                        else
                            check(
                                    mapping != null
                                            && mapping.optLong("trakt_episode_id") == 42001
                                            && mapping.optString("episode_match_method")
                                                    .equals("exact_numbering_unique_show")
                                            && mapping.getDouble("duration")
                                                    == provider.getDouble("duration")
                                            && !PendingCatalog.unresolved(mapping),
                                    "Distribution year excluded the unique canonical series");
                    }
                });
        r.test(
                "Prime abbreviated public season label preserves exact episode identity",
                () -> {
                    JSONObject p =
                            PrimeCatalog.parsePublic(
                                    r.fixture("prime_short_season_episode.html"), SHORT_GTI);
                    check(
                            p.getString("series_name").equals("Dexter: Resurrection")
                                    && p.getInt("season") == 2
                                    && p.getInt("episode") == 3
                                    && p.getDouble("duration") == 3402
                                    && PrimeEpisodeMatch.method(p, shortEpisode(), true)
                                            .equals("exact_title"),
                            "Short season label corrupted show or episode");
                });
        r.test(
                "Prime season suffixes must match the structured season number",
                () -> {
                    for (String title :
                            new String[] {
                                "Example S2",
                                "Example S02",
                                "Example - S2",
                                "Example: S 2",
                                "Example Season 2",
                                "Example - Season 02"
                            })
                        check(
                                PrimeCatalog.seriesTitle(title, 2).equals("Example"),
                                "Supported season suffix retained: " + title);
                });
        r.test(
                "Prime ordinary numbers and embedded S labels remain in show names",
                () -> {
                    for (String title :
                            new String[] {
                                "Warehouse 13",
                                "Class of 09",
                                "S2 Investigates",
                                "ProjectS2",
                                "Dexter: Resurrection"
                            })
                        check(
                                PrimeCatalog.seriesTitle(title, 2).equals(title),
                                "Real show name altered: " + title);
                });
        r.test(
                "Prime conflicting season suffix cannot override canonical numbering",
                () -> {
                    for (String title :
                            new String[] {"Example S3", "Example S12", "Example Season 3", "S2"}) {
                        boolean failed = false;
                        try {
                            PrimeCatalog.seriesTitle(title, 2);
                        } catch (IllegalArgumentException e) {
                            failed = true;
                        }
                        check(failed, "Conflicting season accepted: " + title);
                    }
                    JSONObject
                            init =
                                    PrimeCatalog.hydration(
                                            r.fixture("prime_short_season_episode.html"),
                                            SHORT_GTI),
                            state =
                                    init.getJSONObject("preparations")
                                            .getJSONObject("body")
                                            .getJSONObject("btf")
                                            .getJSONObject("state");
                    state.getJSONObject("detail")
                            .getJSONObject("detail")
                            .getJSONObject(state.getString("pageTitleId"))
                            .put("seasonNumber", 3);
                    boolean failed = false;
                    try {
                        PrimeCatalog.parsePublic(MovieTests.html(init), SHORT_GTI);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Published S2 accepted against structured season 3");
                });
        r.test(
                "Prime shortened season resolves through canonical show episode and cache",
                () -> {
                    r.fresh();
                    JSONObject provider =
                            PrimeCatalog.parsePublic(
                                    r.fixture("prime_short_season_episode.html"), SHORT_GTI);
                    int[] calls = {0};
                    PrimeCatalog c =
                            new PrimeCatalog(
                                    r.db,
                                    new PrimeCatalog.Gateway() {
                                        public JSONObject title(String id) throws Exception {
                                            calls[0]++;
                                            check(id.equals(SHORT_GTI), "Wrong GTI fetched");
                                            return provider;
                                        }

                                        public Http.Reply trakt(String path) throws Exception {
                                            calls[0]++;
                                            if (path.startsWith("/search/show?")) {
                                                check(
                                                        !path.contains("S2")
                                                                && path.contains("Dexter"),
                                                        "Season label leaked into search");
                                                JSONObject show =
                                                        new JSONObject()
                                                                .put(
                                                                        "title",
                                                                        "Dexter: Resurrection")
                                                                .put("year", 2025)
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "trakt",
                                                                                        249647));
                                                return new Http.Reply(
                                                        200,
                                                        new org.json.JSONArray()
                                                                .put(
                                                                        new JSONObject()
                                                                                .put("show", show))
                                                                .toString(),
                                                        60);
                                            }
                                            check(
                                                    path.equals(
                                                            "/shows/249647/seasons/2/episodes/3?extended=full"),
                                                    "Wrong canonical episode requested");
                                            return new Http.Reply(
                                                    200, shortEpisode().toString(), 60);
                                        }
                                    });
                    JSONObject p =
                            new JSONObject()
                                    .put("prime_gti", SHORT_GTI)
                                    .put("provider_id", "prime:" + SHORT_GTI)
                                    .put("reported_duration", -1);
                    JSONObject m = c.resolve(p);
                    check(
                            m.getLong("trakt_episode_id") == 13610799
                                    && m.getInt("season") == 2
                                    && m.getInt("episode") == 3
                                    && m.getDouble("duration") == 3402
                                    && calls[0] == 3,
                            "Canonical match or provider runtime lost");
                    c.resolve(p);
                    check(calls[0] == 3, "Cache added repeated lookup");
                });
        r.test(
                "Prime TV resolver and cache retain their existing gateway flow",
                () -> {
                    r.fresh();
                    JSONObject provider =
                            PrimeCatalog.parsePublic(
                                    r.fixture("prime_title_conflict_episode.html"), GTI);
                    int[] calls = {0};
                    PrimeCatalog c =
                            new PrimeCatalog(
                                    r.db,
                                    new PrimeCatalog.Gateway() {
                                        public JSONObject title(String id) throws Exception {
                                            calls[0]++;
                                            check(id.equals(GTI), "Wrong TV GTI requested");
                                            return provider;
                                        }

                                        public Http.Reply trakt(String path) throws Exception {
                                            calls[0]++;
                                            if (path.startsWith("/search/show?")) {
                                                JSONObject show =
                                                        new JSONObject()
                                                                .put(
                                                                        "title",
                                                                        provider.getString(
                                                                                "series_name"))
                                                                .put("year", 2022)
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put("trakt", 1));
                                                return new Http.Reply(
                                                        200,
                                                        new org.json.JSONArray()
                                                                .put(
                                                                        new JSONObject()
                                                                                .put("show", show))
                                                                .toString(),
                                                        60);
                                            }
                                            return new Http.Reply(200, episode().toString(), 60);
                                        }
                                    });
                    JSONObject p =
                            new JSONObject()
                                    .put("prime_gti", GTI)
                                    .put("provider_id", "prime:" + GTI)
                                    .put("reported_duration", -1);
                    JSONObject m = c.resolve(p);
                    check(
                            m.getLong("trakt_episode_id") == 13858160
                                    && MediaTarget.mapping(m).type.equals("episode")
                                    && calls[0] == 3,
                            "TV resolution changed");
                    c.resolve(p);
                    check(
                            calls[0] == 3
                                    && p.getDouble("duration") == provider.getDouble("duration"),
                            "TV cache repeated requests or changed duration");
                });
        r.test(
                "Prime exact episode title keeps its existing matching path",
                () -> {
                    JSONObject p = prime();
                    p.remove("release_date");
                    check(
                            PrimeEpisodeMatch.method(p, episode().put("title", "Marnûkh"), false)
                                    .equals("exact_title"),
                            "Exact title acquired extra requirements");
                });
        r.test(
                "Prime different title matches canonical numbering and unique show",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(prime(), episode(), true)
                                    .equals("exact_numbering_unique_show"),
                            "Verified numbered episode rejected");
                });
        r.test(
                "Prime alternate title cannot select among ambiguous series",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(prime(), episode(), false).isEmpty(),
                            "Ambiguous show accepted");
                });
        r.test(
                "Prime batch-release adjacent episode cannot share the fallback",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(prime(), episode().put("number", 2), true)
                                            .isEmpty()
                                    && PrimeEpisodeMatch.method(
                                                    prime(), episode().put("season", 2), true)
                                            .isEmpty(),
                            "Wrong season/episode accepted");
                });
        r.test(
                "Prime alternate title accepts missing or invalid informational dates",
                () -> {
                    check(
                            !PrimeEpisodeMatch.method(
                                                    prime().put("release_date", ""),
                                                    episode(),
                                                    true)
                                            .isEmpty()
                                    && !PrimeEpisodeMatch.method(
                                                    prime().put("release_date", "2026-02-30"),
                                                    episode(),
                                                    true)
                                            .isEmpty(),
                            "Date veto remained");
                });
        r.test(
                "Prime different release days and absent air timestamps do not veto identity",
                () -> {
                    check(
                            !PrimeEpisodeMatch.method(
                                                    prime(),
                                                    episode()
                                                            .put(
                                                                    "first_aired",
                                                                    "2026-11-12T08:00:00.000Z"),
                                                    true)
                                            .isEmpty()
                                    && !PrimeEpisodeMatch.method(
                                                    prime(), episode().put("first_aired", ""), true)
                                            .isEmpty(),
                            "Date veto remained");
                });
        r.test(
                "Prime title fallback tolerates stale missing or malformed Trakt runtime",
                () -> {
                    check(
                            !PrimeEpisodeMatch.method(prime(), episode().put("runtime", 40), true)
                                            .isEmpty()
                                    && !PrimeEpisodeMatch.method(
                                                    prime(), episode().put("runtime", 0), true)
                                            .isEmpty()
                                    && !PrimeEpisodeMatch.method(
                                                    prime(), episode().put("runtime", "NaN"), true)
                                            .isEmpty(),
                            "Trakt runtime vetoed verified identity");
                });
        r.test(
                "Prime progress still requires a valid provider duration",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(prime().put("duration", 0), episode(), true)
                                            .isEmpty()
                                    && PrimeEpisodeMatch.method(
                                                    prime().put("duration", "NaN"), episode(), true)
                                            .isEmpty(),
                            "Invalid source duration accepted");
                });
        r.test(
                "Prime large runtime discrepancy cannot bypass numbering or show ambiguity",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(
                                                    prime(),
                                                    episode().put("runtime", 40).put("number", 2),
                                                    true)
                                            .isEmpty()
                                    && PrimeEpisodeMatch.method(
                                                    prime(), episode().put("runtime", 40), false)
                                            .isEmpty(),
                            "Runtime independence weakened identity checks");
                });
        r.test(
                "Prime placeholders and missing episode IDs cannot establish a match",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(prime(), episode().put("title", ""), true)
                                            .isEmpty()
                                    && PrimeEpisodeMatch.method(
                                                    prime(),
                                                    episode().put("ids", new JSONObject()),
                                                    true)
                                            .isEmpty(),
                            "Missing identity accepted");
                });
        r.test(
                "Prime specials do not enter regular episode title fallback",
                () -> {
                    check(
                            PrimeEpisodeMatch.method(
                                            prime().put("season", 0),
                                            episode().put("season", 0),
                                            true)
                                    .isEmpty(),
                            "Special treated as regular TV");
                });
        r.test(
                "Prime public release date parsing is strict and locale stable",
                () -> {
                    check(
                            PrimeEpisodeMatch.releaseDate("Nov 11, 2026").equals("2026-11-11")
                                    && PrimeEpisodeMatch.releaseDate("Feb 30, 2026").isEmpty()
                                    && PrimeEpisodeMatch.releaseDate("Nov 11, 2026 trailing")
                                            .isEmpty()
                                    && PrimeEpisodeMatch.releaseDate("").isEmpty(),
                            "Release date parser accepted invalid input");
                });
        r.test(
                "Prime canonical public parser retains the exact episode release date",
                () -> {
                    JSONObject p =
                            PrimeCatalog.parsePublic(
                                    r.fixture("prime_title_conflict_episode.html"), GTI);
                    check(
                            p.getString("series_name")
                                            .equals("The Lord of the Rings: The Rings of Power")
                                    && p.getInt("season") == 3
                                    && p.getInt("episode") == 1
                                    && p.getString("release_date").equals("2026-11-11")
                                    && PrimeEpisodeMatch.method(p, episode(), true)
                                            .equals("exact_numbering_unique_show"),
                            "Public fields lost or changed");
                });
        r.test(
                "Unresolved Prime identity pauses old viewing instead of reporting active tracking",
                () -> {
                    r.fresh();
                    r.send(0, 30, "PLAYING", "a");
                    r.send(5, 35, "PLAYING", "a");
                    JSONObject
                            raw =
                                    r.point(10, 15, "PLAYING", "prime:" + GTI)
                                            .put("app", "Prime Video"),
                            held = SyncService.guardCatalog(raw, null);
                    r.engine.observe(held, null);
                    check(
                            held.getString("state").equals("IDENTITY_HOLD")
                                    && held.getString("reported_state").equals("PLAYING")
                                    && raw.getString("state").equals("PLAYING")
                                    && r.actions("pause") == 1
                                    && r.actions("stop") == 0
                                    && r.engine.active.getDouble("position") == 35,
                            "Unresolved title changed viewing or appeared tracked");
                });
        r.test(
                "Shared catalog guard preserves resolved samples and existing holds",
                () -> {
                    JSONObject raw =
                            r.point(10, 15, "PLAYING", "prime:" + GTI).put("app", "Prime Video");
                    check(
                            SyncService.guardCatalog(raw, new JSONObject()) == raw,
                            "Resolved sample held");
                    raw.put("state", "AD_HOLD");
                    check(SyncService.guardCatalog(raw, null) == raw, "Ad hold changed");
                    raw.put("state", "PLAYING").put("app", "Sony LIV");
                    check(
                            SyncService.guardCatalog(raw, null).optBoolean("catalog_pending")
                                    && raw.getString("state").equals("PLAYING"),
                            "Shared guard missed Sony or mutated raw source");
                    raw.put("app", "Jellyfin");
                    check(
                            SyncService.guardCatalog(raw, null) == raw,
                            "External integration changed");
                });
    }
}
