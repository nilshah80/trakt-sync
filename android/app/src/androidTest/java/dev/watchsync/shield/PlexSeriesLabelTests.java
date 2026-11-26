package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** Exact series-label/year matching; no per-show map, credentials or network. */
final class PlexSeriesLabelTests {
    static void check(boolean ok, String message) {
        SelfTestRunner.check(ok, message);
    }

    static JSONObject show(String title, int year, long id) throws Exception {
        return new JSONObject()
                .put(
                        "show",
                        new JSONObject()
                                .put("title", title)
                                .put("year", year)
                                .put("ids", new JSONObject().put("trakt", id)));
    }

    static JSONObject mapping() throws Exception {
        String guid = "plex://episode/5d9c1279e264b7001fcaac34";
        JSONObject meta =
                PlexSource.parse(guid, "Nanny McDead", "S1 • E2 • Castle (2009) • 42m", 2500.498);
        return new JSONObject()
                .put("plex_guid", guid)
                .put("show", "Castle")
                .put("show_year", 2009)
                .put("series_match_method", "terminal_year_qualified_label")
                .put("season", 1)
                .put("episode", 2)
                .put("episode_name", "Nanny McDead")
                .put("duration", 2500.498)
                .put("plex_metadata", meta);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Plex year-qualified series label uses base search and exact year",
                () -> {
                    ArrayList<JSONObject> found =
                            PlexCatalog.seriesCandidates(
                                    new JSONArray()
                                            .put(show("Castle", 2009, 1))
                                            .put(show("Castle", 2016, 2))
                                            .put(show("Castle Rock", 2009, 3)),
                                    "Castle (2009)");
                    check(
                            PlexCatalog.seriesQuery("Castle (2009)").equals("Castle")
                                    && found.size() == 1
                                    && found.get(0).getJSONObject("ids").getLong("trakt") == 1,
                            "Year-qualified show not uniquely selected");
                });
        r.test(
                "Plex exact canonical title with year text retains precedence",
                () -> {
                    ArrayList<JSONObject> found =
                            PlexCatalog.seriesCandidates(
                                    new JSONArray()
                                            .put(show("Doctor Who (2005)", 2005, 1))
                                            .put(show("Doctor Who", 2005, 2)),
                                    "Doctor Who (2005)");
                    check(
                            found.size() == 1
                                    && found.get(0).getJSONObject("ids").getLong("trakt") == 1,
                            "Exact original title was discarded");
                });
        r.test(
                "Plex year-label fallback never guesses another remake",
                () -> {
                    check(
                            PlexCatalog.seriesCandidates(
                                            new JSONArray().put(show("Castle", 2016, 1)),
                                            "Castle (2009)")
                                    .isEmpty(),
                            "Wrong remake selected");
                });
        r.test(
                "Plex duplicate same-title same-year shows remain ambiguous",
                () -> {
                    check(
                            PlexCatalog.seriesCandidates(
                                                    new JSONArray()
                                                            .put(show("Castle", 2009, 1))
                                                            .put(show("Castle", 2009, 2)),
                                                    "Castle (2009)")
                                            .size()
                                    == 2,
                            "Ambiguous series silently selected");
                });
        r.test(
                "Plex nonyear parentheticals and numeric titles stay literal",
                () -> {
                    for (String title :
                            new String[] {
                                "Ghosts (UK)", "1983", "Show (2009) Extra", "Show (1800)"
                            })
                        check(
                                PlexCatalog.seriesQuery(title).equals(title),
                                "Unrelated label text stripped");
                });
        r.test(
                "Plex qualified series cache verifies canonical name year and annotation",
                () -> {
                    JSONObject m = mapping();
                    check(
                            PlexCatalog.verify(m).getString("series_name").equals("Castle (2009)"),
                            "Original player label lost");
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(m.toString()).put("show_year", 2010),
                                new JSONObject(m.toString()).put("show", "Castle Rock"),
                                new JSONObject(m.toString())
                                        .put("series_match_method", "exact_title"),
                                new JSONObject(m.toString())
                                        .put("show", "")
                                        .put(
                                                "plex_metadata",
                                                new JSONObject(
                                                                m.getJSONObject("plex_metadata")
                                                                        .toString())
                                                        .put("series_name", "")),
                                new JSONObject(m.toString())
                                        .put("show", JSONObject.NULL)
                                        .put(
                                                "plex_metadata",
                                                new JSONObject(
                                                                m.getJSONObject("plex_metadata")
                                                                        .toString())
                                                        .put("series_name", JSONObject.NULL))
                            }) {
                        boolean failed = false;
                        try {
                            PlexCatalog.verify(bad);
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(failed, "Conflicting qualified series cache accepted");
                    }
                });
        r.test(
                "Plex ordinary series cache keeps its existing exact-title policy",
                () -> {
                    JSONObject m = mapping();
                    m.put("show", "Castle (2009)");
                    m.remove("show_year");
                    m.remove("series_match_method");
                    check(PlexCatalog.verify(m) != null, "Existing exact-title cache invalidated");
                });
        r.test(
                "Plex qualified label never bypasses episode GUID verification",
                () -> {
                    JSONObject meta = mapping().getJSONObject("plex_metadata"),
                            ep =
                                    new JSONObject()
                                            .put("title", "Nanny McDead")
                                            .put("season", 1)
                                            .put("number", 2)
                                            .put(
                                                    "ids",
                                                    new JSONObject()
                                                            .put("trakt", 1)
                                                            .put(
                                                                    "plex",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "guid",
                                                                                    "000000000000000000000000")));
                    check(
                            PlexCatalog.matchMethod(meta, ep, true).isEmpty(),
                            "Year label bypassed wrong episode GUID");
                });
    }
}
