package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Shared fallback wiring and runtime independence across all six TV adapters. */
final class EpisodeMatchTests {
    static final String[] PROVIDERS = {
        "Prime Video", "JioHotstar", "Netflix", "Plex", "Apple TV", "Sony LIV"
    };
    static final String GUID = "plex://episode/000000000000000000000001";

    static JSONObject source(String provider) throws Exception {
        JSONObject m =
                new JSONObject()
                        .put("series_name", "Example")
                        .put("episode_name", "Provider title")
                        .put("season", 2)
                        .put("episode", 4)
                        .put("duration", 4164.558)
                        .put("release_date", "2026-11-11");
        if (provider.equals("JioHotstar"))
            m.put("canonical_episode_id", "1271652480").put("provider_show_id", "1271652472");
        if (provider.equals("Netflix"))
            m.put("netflix_id", 12)
                    .put("metadata_exact_episode_id", true)
                    .put("show", "Example")
                    .put("episode_title", "Provider title")
                    .put("original_air_date", "2026-11-11");
        if (provider.equals("Plex")) m.put("plex_guid", GUID);
        if (provider.equals("Apple TV"))
            m.put("episode_id", "umc.cmc.aaaaaaaaaaaa").put("series_id", "umc.cmc.bbbbbbbbbbbb");
        if (provider.equals("Sony LIV")) m.put("content_id", 1).put("asset_stem", "Show_Ep0004");
        return m;
    }

    static JSONObject episode() throws Exception {
        return new JSONObject()
                .put("season", 2)
                .put("number", 4)
                .put("title", "Trakt alternate title")
                .put("runtime", 40)
                .put("first_aired", "2026-11-11T08:00:00.000Z")
                .put("ids", new JSONObject().put("trakt", 11));
    }

    static String method(String provider, JSONObject m, JSONObject e, boolean unique)
            throws Exception {
        if (provider.equals("Prime Video")) return PrimeEpisodeMatch.method(m, e, unique);
        if (provider.equals("JioHotstar")) return HotstarCatalog.matchMethod(m, e, unique);
        if (provider.equals("Netflix"))
            return NetflixCatalog.matchMethod(m, m.optDouble("duration"), e, unique);
        if (provider.equals("Plex")) return PlexCatalog.matchMethod(m, e, unique);
        if (provider.equals("Apple TV")) return AppleTVCatalog.matchMethod(m, e, unique);
        return SonyCatalog.matchMethod(m, e, unique);
    }

    static void check(boolean value, String why) {
        SelfTestRunner.check(value, why);
    }

    static void run(SelfTestRunner r) {
        for (String provider : PROVIDERS) {
            r.test(
                    provider
                            + " fallback ignores disagreement between published release and UTC air date",
                    () -> {
                        JSONObject e =
                                episode()
                                        .put("released", "2026-11-11")
                                        .put("first_aired", "2026-11-10T05:00:00.000Z");
                        check(
                                method(provider, source(provider), e, true)
                                        .equals("exact_numbering_unique_show"),
                                "Date fields vetoed canonical numbering");
                    });
            r.test(
                    provider + " fallback ignores conflicting published release date",
                    () -> {
                        JSONObject e = episode().put("released", "2026-11-12");
                        check(
                                method(provider, source(provider), e, true)
                                        .equals("exact_numbering_unique_show"),
                                "Explicit release date vetoed identity");
                    });
            r.test(
                    provider
                            + " fallback tolerates 69-minute provider versus 40-minute Trakt runtime",
                    () -> {
                        check(
                                method(provider, source(provider), episode(), true)
                                        .equals("exact_numbering_unique_show"),
                                "Shared fallback not wired or runtime veto remains");
                    });
            r.test(
                    provider + " original exact-title path stays ahead of numbering fallback",
                    () -> {
                        JSONObject m = source(provider);
                        m.remove("release_date");
                        m.remove("original_air_date");
                        String result =
                                method(
                                        provider,
                                        m,
                                        episode().put("title", "Provider title").put("runtime", 0),
                                        false);
                        check(
                                result.startsWith("exact_title"),
                                "Exact match gained fallback requirements");
                    });
            r.test(
                    provider
                            + " alternate-title fallback rejects ambiguous show and adjacent episode",
                    () -> {
                        check(
                                method(provider, source(provider), episode(), false).isEmpty()
                                        && method(
                                                        provider,
                                                        source(provider),
                                                        episode().put("number", 5),
                                                        true)
                                                .isEmpty(),
                                "Ambiguous or wrong episode matched");
                    });
            r.test(
                    provider
                            + " alternate-title fallback works with missing dates and activity timestamps",
                    () -> {
                        JSONObject m = source(provider);
                        m.remove("release_date");
                        m.remove("original_air_date");
                        m.put("account_activity_at", 1794384000000L)
                                .put("last_engagement_time_utc_millis", 1794384000000L);
                        check(
                                method(provider, m, episode(), true)
                                                .equals("exact_numbering_unique_show")
                                        && method(
                                                        provider,
                                                        source(provider),
                                                        episode()
                                                                .put(
                                                                        "first_aired",
                                                                        "2026-11-12T08:00:00.000Z"),
                                                        true)
                                                .equals("exact_numbering_unique_show"),
                                "Missing or differing dates vetoed canonical identity");
                    });
        }
        r.test(
                "Shared matching requires verified canonical source identity",
                () -> {
                    check(
                            EpisodeMatch.method(
                                            source("Prime Video"), episode(), true, false, false)
                                    .isEmpty(),
                            "Unverified provider identity accepted");
                });
        r.test(
                "Malformed explicit release date is informational only",
                () -> {
                    check(
                            EpisodeMatch.method(
                                            source("Prime Video"),
                                            episode().put("released", "2026-02-30"),
                                            true,
                                            true,
                                            false)
                                    .equals("exact_numbering_unique_show"),
                            "Malformed date became a veto");
                });
        r.test(
                "Shared matching preserves valid provider duration for progress",
                () -> {
                    for (String provider : PROVIDERS)
                        check(
                                method(
                                                provider,
                                                source(provider).put("duration", 0),
                                                episode().put("title", "Provider title"),
                                                true)
                                        .isEmpty(),
                                "Invalid provider duration accepted: " + provider);
                });
        r.test(
                "Plex shared episode GUID is primary when catalog labels differ",
                () -> {
                    JSONObject e = episode();
                    e.getJSONObject("ids")
                            .put(
                                    "plex",
                                    new JSONObject()
                                            .put(
                                                    "guid",
                                                    GUID.substring("plex://episode/".length())));
                    JSONObject m = source("Plex");
                    m.remove("release_date");
                    check(
                            PlexCatalog.matchMethod(m, e, false).equals("shared_episode_id"),
                            "Verified shared ID lost primary status");
                    e.put("number", 5);
                    check(
                            PlexCatalog.matchMethod(m, e, true).isEmpty(),
                            "Shared ID bypassed contradictory numbering");
                });
        r.test(
                "Plex conflicting published GUID overrides matching title and release day",
                () -> {
                    JSONObject e = episode().put("title", "Provider title");
                    e.getJSONObject("ids")
                            .put("plex", new JSONObject().put("guid", "000000000000000000000002"));
                    check(
                            PlexCatalog.matchMethod(source("Plex"), e, true).isEmpty(),
                            "Conflicting external ID accepted");
                });
        r.test(
                "Plex null published GUID is absent and permits guarded fallback",
                () -> {
                    JSONObject e = episode();
                    e.getJSONObject("ids")
                            .put("plex", new JSONObject().put("guid", JSONObject.NULL));
                    check(
                            PlexCatalog.matchMethod(source("Plex"), e, true)
                                    .equals("exact_numbering_unique_show"),
                            "Null shared ID treated as conflict");
                });
        r.test(
                "Sony bundle year and guessed Trakt season cannot authorize title fallback",
                () -> {
                    JSONObject m = source("Sony LIV");
                    m.remove("season");
                    m.put("sony_bundle", 2026);
                    check(
                            SonyCatalog.matchMethod(m, episode(), true).isEmpty()
                                    && SonyCatalog.matchMethod(
                                                    m,
                                                    episode().put("title", "Provider title"),
                                                    true)
                                            .equals("exact_title_across_seasons"),
                            "Unknown season was guessed or primary match regressed");
                });
        r.test(
                "Netflix hidden numbering cannot enter shared fallback",
                () -> {
                    check(
                            NetflixCatalog.matchMethod(
                                            source("Netflix").put("hidden_episode_numbers", true),
                                            4164.558,
                                            episode(),
                                            true)
                                    .isEmpty(),
                            "Hidden numbering accepted");
                });
        r.test(
                "Apple missing canonical public IDs cannot enter fallback",
                () -> {
                    check(
                            AppleTVCatalog.matchMethod(
                                            source("Apple TV").put("episode_id", ""),
                                            episode(),
                                            true)
                                    .isEmpty(),
                            "Missing Apple ID accepted");
                });
        r.test(
                "Shared show candidates require exact name year and valid identity",
                () -> {
                    JSONArray hits =
                            new JSONArray()
                                    .put(
                                            new JSONObject()
                                                    .put(
                                                            "show",
                                                            new JSONObject()
                                                                    .put("title", "Example")
                                                                    .put("year", 2022)
                                                                    .put(
                                                                            "ids",
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "trakt",
                                                                                            1))))
                                    .put(
                                            new JSONObject()
                                                    .put(
                                                            "show",
                                                            new JSONObject()
                                                                    .put("title", "Example")
                                                                    .put("year", 2025)
                                                                    .put(
                                                                            "ids",
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "trakt",
                                                                                            2))));
                    check(
                            EpisodeMatch.shows(hits, "Example", 2022).size() == 1
                                    && EpisodeMatch.shows(hits, "Example", 0).size() == 2
                                    && EpisodeMatch.shows(hits, "Other", 0).isEmpty(),
                            "Show ambiguity/year filtering incorrect");
                });
        r.test(
                "Shared release-day parser rejects dates derived from year or invalid calendar day",
                () -> {
                    check(
                            EpisodeMatch.isoDate("2026").isEmpty()
                                    && EpisodeMatch.isoDate("2026-02-30").isEmpty()
                                    && EpisodeMatch.isoDate("2026-11-11T08:00:00.000Z")
                                            .equals("2026-11-11"),
                            "Untrusted release date accepted");
                });
        r.test(
                "Shared runtime annotation caches Trakt duration without changing source duration",
                () -> {
                    r.fresh();
                    JSONObject m = new JSONObject().put("duration", 4164.558);
                    EpisodeMatch.annotate(r.db, m, episode(), "exact_numbering_unique_show");
                    check(
                            m.getDouble("duration") == 4164.558
                                    && m.getDouble("trakt_runtime_seconds") == 2400
                                    && r.db.get("trakt_runtime:11").getDouble("seconds") == 2400,
                            "Informational runtime changed progress duration");
                });
        r.test(
                "Shared runtime annotation accepts absent catalog duration",
                () -> {
                    r.fresh();
                    JSONObject m = new JSONObject().put("duration", 4164.558);
                    JSONObject e = episode();
                    e.remove("runtime");
                    EpisodeMatch.annotate(r.db, m, e, "exact_numbering_unique_show");
                    check(
                            m.getDouble("duration") == 4164.558
                                    && r.db.get("trakt_runtime:11") == null,
                            "Missing Trakt runtime vetoed identity");
                });
        r.test(
                "Plex authenticated session preserves original release date without another request",
                () -> {
                    JSONObject s =
                            new JSONObject()
                                    .put("type", "episode")
                                    .put("guid", GUID)
                                    .put("title", "Provider title")
                                    .put("grandparentTitle", "Example")
                                    .put("parentIndex", 2)
                                    .put("index", 4)
                                    .put("duration", 4164558)
                                    .put("viewOffset", 10000)
                                    .put("originallyAvailableAt", "2026-11-11")
                                    .put(
                                            "Player",
                                            new JSONObject()
                                                    .put("state", "playing")
                                                    .put("machineIdentifier", "test-player"))
                                    .put("sessionKey", "test-session");
                    check(
                            PlexServerSource.point(s, "test-server", 100)
                                    .getJSONObject("plex_metadata")
                                    .getString("release_date")
                                    .equals("2026-11-11"),
                            "Original release date discarded");
                });
    }
}
