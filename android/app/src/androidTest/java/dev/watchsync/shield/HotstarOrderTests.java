package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Split/combined provider numbering; fake catalog and writer only. */
final class HotstarOrderTests {
    static void check(boolean b, String why) {
        SelfTestRunner.check(b, why);
    }

    static JSONObject provider() throws Exception {
        return new JSONObject()
                .put("canonical_episode_id", "87654321")
                .put("provider_show_id", "12345678")
                .put("series_name", "Example")
                .put("season", 1)
                .put("episode", 4)
                .put("episode_name", "Playing title")
                .put("duration", 2400)
                .put("catalog_url", "https://www.hotstar.com/in/87654321");
    }

    static JSONObject episode(int n, String title) throws Exception {
        return new JSONObject()
                .put("season", 1)
                .put("number", n)
                .put("title", title)
                .put("ids", new JSONObject().put("trakt", 100 + n));
    }

    static JSONArray season() throws Exception {
        return new JSONArray()
                .put(episode(1, "Combined pilot"))
                .put(episode(2, "Other title"))
                .put(episode(3, "Playing title"))
                .put(episode(4, "Following title"));
    }

    static JSONObject point(double at, double pos) throws Exception {
        return CatalogOutageTests.point("JioHotstar", 1, at, pos)
                .put("hotstar_show_id", "12345678")
                .put("duration", 2400)
                .put("title", "S1 E4 Playing title")
                .put("source", "native_hotstar_matching_mediasession_and_cast");
    }

    static JSONObject mapping(int id, String method) throws Exception {
        return new JSONObject()
                .put("provider_id", "87654321")
                .put("provider_show_id", "12345678")
                .put("cast_title", "S1 E4 Playing title")
                .put("show", "Example")
                .put("duration", 2400)
                .put("trakt_episode_id", id)
                .put("episode_match_method", method)
                .put("episode_order_policy", method.equals("exact_title_season_order") ? 1 : 0);
    }

    static final class Fake implements HotstarCatalog.Gateway {
        int calls;
        JSONArray list;
        JSONObject numbered, metadata;
        int seasonCode = 200, numberCode = 200;
        String alias;

        Fake() throws Exception {
            metadata = provider();
            list = season();
            numbered = episode(4, "Following title");
        }

        public JSONObject title(String id) throws Exception {
            calls++;
            check(id.equals("87654321"), "Wrong canonical provider ID");
            return new JSONObject(metadata.toString());
        }

        public Http.Reply trakt(String path) throws Exception {
            calls++;
            if (path.equals("/shows/1/aliases") && alias != null)
                return new Http.Reply(
                        200, new JSONArray().put(new JSONObject().put("title", alias)).toString(), 60);
            if (path.startsWith("/search/show?"))
                return new Http.Reply(
                        200,
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put(
                                                        "show",
                                                        new JSONObject()
                                                                .put("title", "Example")
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put("trakt", 1))))
                                .toString(),
                        60);
            if (path.equals("/shows/1/seasons/1/episodes/4?extended=full"))
                return new Http.Reply(numberCode, numbered.toString(), 60);
            check(
                    path.equals("/shows/1/seasons/1?extended=full"),
                    "Unbounded or unexpected catalog route");
            return new Http.Reply(seasonCode, list.toString(), 60);
        }
    }

    static double playing(SelfTestRunner r, int progress) throws Exception {
        r.fresh();
        double at = Store.now();
        JSONObject m = mapping(104, "exact_numbering_unique_show");
        r.engine.observe(point(at - 20, progress - 5), m);
        r.engine.observe(point(at - 15, progress), m);
        return at;
    }

    static void correct(SelfTestRunner r, double at, JSONObject m) throws Exception {
        r.engine.observe(point(at - 10, 1200), m);
        r.engine.observe(point(at - 5, 1205), m);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar title identifies split versus combined season numbering without an offset table",
                () -> {
                    JSONObject e = HotstarCatalog.seasonTitle(provider(), season());
                    check(
                            e != null
                                    && e.getInt("number") == 3
                                    && e.getJSONObject("ids").getLong("trakt") == 103,
                            "Exact title lost to provider episode number");
                });
        r.test(
                "Hotstar renamed episode may still use the shared numbering fallback",
                () -> {
                    check(
                            HotstarCatalog.seasonTitle(
                                            provider()
                                                    .put("episode_name", "Alternate edition title"),
                                            season())
                                    == null,
                            "Unrelated title selected");
                });
        r.test(
                "Hotstar season title comparison handles punctuation case and Unicode",
                () -> {
                    check(
                            HotstarCatalog.seasonTitle(
                                                    provider()
                                                            .put("episode_name", "PLAYING: Title!"),
                                                    season())
                                            .getInt("number")
                                    == 3,
                            "Normalized exact title failed");
                    check(
                            HotstarCatalog.seasonTitle(
                                                    provider().put("episode_name", "Alpha & Beta"),
                                                    new JSONArray()
                                                            .put(episode(4, "Unrelated numbered title"))
                                                            .put(episode(5, "Alpha and Beta")))
                                            .getInt("number")
                                    == 5,
                            "Conjunction spelling hid the exact title at another number");
                });
        r.test(
                "Hotstar official series alias requires matching numbered episode title",
                () -> {
                    for (boolean matchingAlias : new boolean[] {false, true})
                        for (boolean matchingEpisode : new boolean[] {false, true}) {
                            r.fresh();
                            Fake f = new Fake();
                            f.metadata.put("series_name", "Example and the Lighthouse");
                            f.alias = matchingAlias ? "Example and the Lighthouse" : "Example at Sea";
                            if (matchingEpisode) f.numbered = episode(4, "Playing title");
                            JSONObject result =
                                    new HotstarCatalog(r.db, f).resolve(point(Store.now(), 100));
                            if (matchingAlias && matchingEpisode)
                                check(result != null && result.getLong("trakt_episode_id") == 104
                                                && "Example".equals(result.getString("show")),
                                        "Verified series alias failed");
                            else check(result == null, "Unproven alias or episode accepted");
                        }
                });
        r.test(
                "Hotstar conjunction correction rechecks old cache and never completes wrong target",
                () -> {
                    r.fresh();
                    Fake f = new Fake();
                    f.metadata.put("episode_name", "Alpha & Beta");
                    f.numbered = episode(4, "Unrelated numbered title");
                    f.list = new JSONArray().put(f.numbered);
                    HotstarCatalog c = new HotstarCatalog(r.db, f);
                    double at = Store.now();
                    JSONObject p = point(at - 20, 1000).put("title", "S1 E4 Alpha & Beta");
                    JSONObject old = c.resolve(p).put("episode_order_policy", 2);
                    r.db.mapping(old);
                    check(HotstarCatalog.orderRecheck(old), "Previous matching policy stayed trusted");
                    r.engine.observe(p, old);
                    r.engine.observe(new JSONObject(p.toString()).put("time", at - 15), old);
                    f.list.put(episode(5, "Alpha and Beta"));
                    JSONObject corrected =
                            new HotstarCatalog(r.db, f)
                                    .resolve(new JSONObject(p.toString()).put("time", at - 10));
                    check(
                            corrected.getLong("trakt_episode_id") == 105
                                    && corrected.getInt("episode") == 4
                                    && corrected.getInt("trakt_episode") == 5
                                    && corrected.optInt("episode_order_policy") >= 3
                                    && "exact_title_season_order".equals(
                                            corrected.optString("episode_match_method")),
                            "Old numbering cache hid the canonical conjunction title");
                    r.engine.observe(new JSONObject(p.toString()).put("time", at - 10), corrected);
                    r.engine.observe(new JSONObject(p.toString()).put("time", at - 5), corrected);
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id") == 105
                                    && r.actions("stop") == 0,
                            "Correction completed the wrong target or failed to replace it");
                    boolean ambiguous = false;
                    try {
                        HotstarCatalog.seasonTitle(
                                f.metadata,
                                new JSONArray()
                                        .put(episode(4, "Alpha & Beta"))
                                        .put(episode(5, "Alpha and Beta")));
                    } catch (IllegalArgumentException expected) {
                        ambiguous = true;
                    }
                    check(ambiguous, "Equivalent conjunction titles selected an ambiguous slot");
                });
        r.test(
                "Hotstar ambiguous season titles fail closed",
                () -> {
                    boolean refused = false;
                    try {
                        HotstarCatalog.seasonTitle(
                                provider(), season().put(episode(5, "Playing title")));
                    } catch (IllegalArgumentException e) {
                        refused = true;
                    }
                    check(refused, "Duplicate title became numbering fallback");
                });
        r.test(
                "Hotstar wrong season invalid IDs and duplicate episodes fail closed",
                () -> {
                    for (JSONObject bad :
                            new JSONObject[] {
                                episode(5, "Playing title").put("season", 2),
                                episode(5, "Playing title").put("ids", new JSONObject()),
                                episode(3, "Different title"),
                                episode(5, "Other title")
                                        .put("ids", new JSONObject().put("trakt", 103))
                            }) {
                        boolean refused = false;
                        try {
                            HotstarCatalog.seasonTitle(provider(), season().put(bad));
                        } catch (IllegalArgumentException e) {
                            refused = true;
                        }
                        check(refused, "Malformed season list accepted");
                    }
                });
        r.test(
                "Hotstar order resolution caches the exact target with provider duration and numbering",
                () -> {
                    r.fresh();
                    Fake fake = new Fake();
                    HotstarCatalog c = new HotstarCatalog(r.db, fake);
                    JSONObject m = c.resolve(point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 103
                                    && m.getInt("episode") == 4
                                    && m.getInt("trakt_episode") == 3
                                    && m.getString("episode_match_method")
                                            .equals("exact_title_season_order")
                                    && m.getDouble("duration") == 2400
                                    && fake.calls == 4,
                            "Wrong target or source timeline changed");
                    c.resolve(point(Store.now(), 1205));
                    check(fake.calls == 4, "Cached target repeatedly queried season");
                });
        r.test(
                "Hotstar old numbering-only caches are revalidated once",
                () -> {
                    r.fresh();
                    r.db.mapping(mapping(104, "exact_numbering_unique_show"));
                    Fake fake = new Fake();
                    HotstarCatalog c = new HotstarCatalog(r.db, fake);
                    check(
                            c.resolve(point(Store.now(), 1200)).getLong("trakt_episode_id") == 103
                                    && fake.calls == 4,
                            "Legacy numbering cache bypassed order check");
                    c.resolve(point(Store.now(), 1205));
                    check(fake.calls == 4, "Revalidated cache did not settle");
                });
        r.test(
                "Hotstar exact numbered title adds no season request",
                () -> {
                    r.fresh();
                    Fake fake = new Fake();
                    fake.numbered = episode(4, "Playing title");
                    JSONObject m = new HotstarCatalog(r.db, fake).resolve(point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 104
                                    && m.getString("episode_match_method").equals("exact_title")
                                    && fake.calls == 3,
                            "Exact path gained season polling");
                });
        r.test(
                "Hotstar true alternate title retains fallback after bounded season check",
                () -> {
                    r.fresh();
                    Fake fake = new Fake();
                    fake.list = new JSONArray().put(episode(4, "Trakt edition title"));
                    fake.numbered = episode(4, "Trakt edition title");
                    HotstarCatalog c = new HotstarCatalog(r.db, fake);
                    JSONObject m = c.resolve(point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 104
                                    && m.getString("episode_match_method")
                                            .equals("exact_numbering_unique_show")
                                    && !HotstarCatalog.orderRecheck(m),
                            "Shared fallback removed or cache never settled");
                });
        r.test(
                "Hotstar failed season lookup cannot retain an unchecked numbering match",
                () -> {
                    r.fresh();
                    Fake fake = new Fake();
                    fake.seasonCode = 500;
                    boolean refused = false;
                    try {
                        new HotstarCatalog(r.db, fake).resolve(point(Store.now(), 1200));
                    } catch (IllegalStateException e) {
                        refused = true;
                    }
                    check(
                            refused && r.db.mapping("87654321") == null,
                            "Unavailable order check wrote a guess");
                });
        r.test(
                "Hotstar correction clears wrong Now Playing and preserves real viewing evidence",
                () -> {
                    double at = playing(r, 1200);
                    double coverage = r.engine.coverage();
                    String old = r.engine.active.getString("viewing");
                    JSONObject m = mapping(103, "exact_title_season_order");
                    r.engine.observe(point(at - 10, 1200), m);
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                            == 104
                                    && r.actions("pause") == 1,
                            "Single correction sample rebound target");
                    r.engine.observe(point(at - 5, 1205), m);
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                            == 103
                                    && !old.equals(r.engine.active.getString("viewing"))
                                    && r.engine.coverage() == coverage
                                    && r.actions("stop") == 0
                                    && r.actions("start") == 2
                                    && r.db.get("resume:87654321")
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 103,
                            "Correction lost evidence or wrote wrong history");
                });
        r.test(
                "Hotstar correcting near end never marks the wrong target watched",
                () -> {
                    double at = playing(r, 2300);
                    correct(r, at, mapping(103, "exact_title_season_order"));
                    check(
                            r.actions("stop") == 0
                                    && r.engine
                                                    .active
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 103,
                            "Retarget used normal watched completion");
                    r.engine.active.put("position", 2350);
                    r.engine.finish("actual_end");
                    JSONObject row =
                            r.db.rows("SELECT media_id FROM outbox WHERE action='stop'")
                                    .getJSONObject(0);
                    check(row.getLong("media_id") == 103, "End retained the incorrect episode ID");
                });
        r.test(
                "Hotstar correction requires distinct fresh frames and verified method",
                () -> {
                    double at = playing(r, 1200);
                    JSONObject m = mapping(103, "exact_title_season_order"),
                            p = point(at - 10, 1200);
                    r.engine.observe(p, m);
                    r.engine.observe(p, m);
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                    == 104,
                            "Duplicate frame rebound target");
                    r.engine.observe(
                            point(at - 5, 1205), mapping(103, "exact_numbering_unique_show"));
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                            == 104
                                    && r.actions("stop") == 0,
                            "Unverified target correction accepted");
                });
        r.test(
                "Hotstar correction never uses ad stale changed-title or paused frames",
                () -> {
                    for (String kind : new String[] {"ad", "stale", "title", "pause"}) {
                        double at = playing(r, 1200);
                        JSONObject p = point(at - 10, 1200);
                        if (kind.equals("ad")) p.put("ad_break", true);
                        if (kind.equals("stale")) p.put("time", at - 90);
                        if (kind.equals("title")) p.put("title", "S1 E4 Other");
                        if (kind.equals("pause")) p.put("state", "PAUSED");
                        r.engine.observe(p, mapping(103, "exact_title_season_order"));
                        r.engine.observe(
                                new JSONObject(p.toString()).put("time", p.getDouble("time") + 5),
                                mapping(103, "exact_title_season_order"));
                        check(
                                r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                                == 104
                                        && r.actions("stop") == 0,
                                "Invalid correction proof accepted: " + kind);
                    }
                });
    }
}
