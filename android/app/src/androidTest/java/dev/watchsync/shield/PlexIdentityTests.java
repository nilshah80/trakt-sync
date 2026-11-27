package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

final class PlexIdentityTests {
    static JSONObject episode() throws Exception {
        return new JSONObject()
                .put("season", 4)
                .put("number", 1)
                .put("title", "Synthetic Harbor")
                .put(
                        "ids",
                        new JSONObject()
                                .put("trakt", 1)
                                .put("tmdb", 75)
                                .put("tvdb", 76)
                                .put(
                                        "plex",
                                        new JSONObject().put("guid", "222222222222222222222222")));
    }

    static JSONObject meta() throws Exception {
        return PlexSource.parse(
                        "plex://episode/111111111111111111111111",
                        "Synthetic Harbor",
                        "S4 • E1 • Synthetic Series • 42m",
                        2500)
                .put("external_ids", new JSONObject().put("tmdb", "75").put("tvdb", "76"));
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Plex stale published GUID requires agreeing independent episode IDs",
                () -> {
                    JSONObject meta = meta(), ep = episode();
                    SelfTestRunner.check(
                            PlexCatalog.matchMethod(meta, ep, true)
                                    .equals("shared_external_episode_id"),
                            "Shared IDs failed");
                    SelfTestRunner.check(
                            PlexCatalog.matchMethod(
                                            new JSONObject(meta.toString())
                                                    .put("external_ids", new JSONObject()),
                                            ep,
                                            true)
                                    .isEmpty(),
                            "Title/number alone bypassed conflicting GUID");
                    meta.getJSONObject("external_ids").put("tvdb", "77");
                    SelfTestRunner.check(
                            PlexCatalog.matchMethod(meta, ep, true).isEmpty(),
                            "Matching TMDB concealed conflicting TVDB");
                    meta.getJSONObject("external_ids").put("tvdb", "76");
                    ep.put("number", 2);
                    SelfTestRunner.check(
                            PlexCatalog.matchMethod(meta, ep, true).isEmpty(),
                            "Shared ID concealed contradictory episode number");
                });
        r.test(
                "Plex external movie ID fallback still requires the exact year",
                () -> {
                    JSONObject meta =
                            PlexSource.parseMovie(PlexMovieTests.GUID, "Synthetic Film", 2022, 5000)
                                    .put("external_ids", new JSONObject().put("tmdb", "75"));
                    JSONObject film = episode().put("year", 2022);
                    SelfTestRunner.check(
                            PlexMovieCatalog.method(meta, film)
                                    .equals("shared_external_movie_id_year"),
                            "Movie shared ID failed");
                    film.put("year", 2023);
                    SelfTestRunner.check(
                            PlexMovieCatalog.method(meta, film).isEmpty(),
                            "Wrong-year movie accepted");
                });
        r.test(
                "Plex external GUID parsing drops unknown fields and rejects duplicate conflicts",
                () -> {
                    JSONObject row =
                            new JSONObject()
                                    .put(
                                            "Guid",
                                            new JSONArray()
                                                    .put(new JSONObject().put("id", "tmdb://75"))
                                                    .put(
                                                            new JSONObject()
                                                                    .put(
                                                                            "id",
                                                                            "https://example.invalid/private"))
                                                    .put(
                                                            new JSONObject()
                                                                    .put(
                                                                            "id",
                                                                            "imdb://tt1234567")));
                    JSONObject ids = PlexSource.externalIds(row);
                    SelfTestRunner.check(
                            ids.length() == 2 && ids.optString("tmdb").equals("75"),
                            "Unvalidated data retained");
                    row.getJSONArray("Guid").put(new JSONObject().put("id", "tmdb://76"));
                    boolean rejected = false;
                    try {
                        PlexSource.externalIds(row);
                    } catch (IllegalArgumentException expected) {
                        rejected = true;
                    }
                    SelfTestRunner.check(rejected, "Conflicting IDs accepted");
                });
        r.test(
                "Plex metadata corroboration is bound, cached and absent on known mappings",
                () -> {
                    r.fresh();
                    int[] calls = {0};
                    JSONObject detail =
                            PlexMovieTests.raw()
                                    .put("ratingKey", "1")
                                    .put(
                                            "Guid",
                                            new JSONArray()
                                                    .put(new JSONObject().put("id", "tmdb://75")));
                    PlexAccount account =
                            new PlexAccount(r.getTargetContext()) {
                                @Override
                                Http.Reply metadata(JSONObject server, int index, String key)
                                        throws Exception {
                                    calls[0]++;
                                    return new Http.Reply(
                                            200,
                                            new JSONObject()
                                                    .put(
                                                            "MediaContainer",
                                                            new JSONObject()
                                                                    .put(
                                                                            "Metadata",
                                                                            new JSONArray()
                                                                                    .put(detail)))
                                                    .toString(),
                                            60);
                                }
                            };
                    PlexServerSource source =
                            new PlexServerSource(
                                    r.getTargetContext(),
                                    r.db,
                                    new PlexWebhookJournal(r.db),
                                    account);
                    JSONObject server = new JSONObject().put("id", "synthetic-server"),
                            selected = PlexMovieTests.raw().put("ratingKey", "1");
                    source.enrichIds(selected, server);
                    SelfTestRunner.check(
                            PlexSource.externalIds(selected).optString("tmdb").equals("75")
                                    && calls[0] == 1,
                            "Bound detail not used");
                    selected.remove("Guid");
                    source.enrichIds(selected, server);
                    SelfTestRunner.check(calls[0] == 1, "Detail fetched each safety poll");
                    String different = "plex://movie/333333333333333333333333";
                    JSONObject wrong =
                            PlexMovieTests.raw().put("ratingKey", "2").put("guid", different);
                    source.enrichIds(wrong, server);
                    SelfTestRunner.check(
                            PlexSource.externalIds(wrong).length() == 0 && calls[0] == 2,
                            "Another metadata row identified the item");
                    source.enrichIds(wrong, server);
                    SelfTestRunner.check(calls[0] == 2, "Failed optional read flooded the server");
                    r.db.mapping(
                            new JSONObject().put("provider_id", PlexSource.providerId(different)));
                    JSONObject known = new JSONObject(wrong.toString());
                    known.remove("Guid");
                    source.enrichIds(known, server);
                    SelfTestRunner.check(
                            calls[0] == 2, "Known exact mapping needed another metadata read");
                });
    }
}
