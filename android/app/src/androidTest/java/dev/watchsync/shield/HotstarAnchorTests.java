package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Exact adjacent title anchors establish order without spelling maps or fuzzy matching. */
final class HotstarAnchorTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject anchor(int provider, int trakt, String title, String id) throws Exception {
        JSONObject m =
                HotstarOrderTests.mapping(100 + trakt, "exact_title_season_order")
                        .put("provider_id", id)
                        .put("show_trakt_id", 1)
                        .put("season", 1)
                        .put("episode", provider)
                        .put("episode_name", title)
                        .put("trakt_season", 1)
                        .put("trakt_episode", trakt)
                        .put("trakt_episode_name", title);
        return m.put(
                "public_catalog_metadata",
                new JSONObject(HotstarOrderTests.provider().toString())
                        .put("canonical_episode_id", id)
                        .put("episode", provider)
                        .put("episode_name", title));
    }

    static JSONArray anchors() throws Exception {
        return new JSONArray()
                .put(anchor(3, 2, "Other title", "87654320"))
                .put(anchor(5, 4, "Following title", "87654322"));
    }

    static JSONArray episodes() throws Exception {
        JSONArray a = HotstarOrderTests.season();
        a.getJSONObject(2).put("title", "Different published title");
        return a;
    }

    static void save(SelfTestRunner r, JSONArray a) throws Exception {
        for (int i = 0; i < a.length(); i++) r.db.mapping(a.getJSONObject(i));
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar unique season title tolerates a leading definite article",
                () -> {
                    for (String name :
                            new String[] {"The Playing Title", "  THE\u00a0Playing Title  "})
                        check(
                                HotstarCatalog.seasonTitle(
                                                        HotstarOrderTests.provider()
                                                                .put("episode_name", name),
                                                        HotstarOrderTests.season())
                                                .getInt("number")
                                        == 3,
                                "Leading article changed the episode target");
                });
        r.test(
                "Hotstar article matching works in either direction and prefers an exact title",
                () -> {
                    JSONArray list = HotstarOrderTests.season();
                    list.getJSONObject(2).put("title", "The Playing Title");
                    check(
                            HotstarCatalog.seasonTitle(HotstarOrderTests.provider(), list)
                                            .getInt("number")
                                    == 3,
                            "Canonical leading article refused");
                    list.put(HotstarOrderTests.episode(5, "Playing title"));
                    check(
                            HotstarCatalog.seasonTitle(HotstarOrderTests.provider(), list)
                                            .getInt("number")
                                    == 5,
                            "Article variant overrode the exact title");
                });
        r.test(
                "Hotstar ambiguous article-normalized titles never guess a season slot",
                () -> {
                    JSONArray list =
                            HotstarOrderTests.season()
                                    .put(HotstarOrderTests.episode(5, "Playing: Title!"));
                    boolean held = false;
                    try {
                        HotstarCatalog.seasonTitle(
                                HotstarOrderTests.provider()
                                        .put("episode_name", "The Playing Title"),
                                list);
                    } catch (IllegalArgumentException expected) {
                        held = true;
                    }
                    check(held, "Ambiguous normalized titles selected an episode");
                });
        r.test(
                "Hotstar article matching preserves substantive words and word boundaries",
                () -> {
                    for (String name :
                            new String[] {
                                "A Playing Title",
                                "Playing",
                                "Theatre Playing Title",
                                "The Different Playing Title"
                            })
                        check(
                                HotstarCatalog.seasonTitle(
                                                HotstarOrderTests.provider()
                                                        .put("episode_name", name),
                                                HotstarOrderTests.season())
                                        == null,
                                "Substantive title difference ignored: " + name);
                });
        r.test(
                "Hotstar article-normalized order resolution caches canonical coordinates",
                () -> {
                    r.fresh();
                    save(r, anchors());
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.list.getJSONObject(2).put("title", "The Playing title");
                    JSONObject point = HotstarOrderTests.point(Store.now(), 1200);
                    HotstarCatalog c = new HotstarCatalog(r.db, f);
                    JSONObject m = c.resolve(point);
                    check(
                            m.getLong("trakt_episode_id") == 103
                                    && m.getInt("episode") == 4
                                    && m.getInt("trakt_episode") == 3
                                    && m.getString("episode_match_method")
                                            .equals("article_normalized_title_season_order"),
                            "Article match lost canonical identity");
                    int calls = f.calls;
                    c.resolve(point);
                    check(f.calls == calls, "Article result did not cache");
                });
        r.test(
                "Hotstar verified article-normalized order can correct an active numbering match",
                () -> {
                    double at = HotstarOrderTests.playing(r, 1200);
                    HotstarOrderTests.correct(
                            r,
                            at,
                            HotstarOrderTests.mapping(103, "article_normalized_title_season_order")
                                    .put("episode_order_policy", 2));
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                            == 103
                                    && r.actions("stop") == 0,
                            "Verified article title correction refused or watched wrong target");
                });
        r.test(
                "Hotstar split-season final episode resolves even when its provider number is absent on Trakt",
                () -> {
                    r.fresh();
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.numberCode = 404;
                    f.list =
                            new JSONArray()
                                    .put(HotstarOrderTests.episode(1, "Combined pilot"))
                                    .put(HotstarOrderTests.episode(2, "Other title"))
                                    .put(HotstarOrderTests.episode(3, "Playing title"));
                    JSONObject m =
                            new HotstarCatalog(r.db, f)
                                    .resolve(HotstarOrderTests.point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 103
                                    && m.getInt("trakt_episode") == 3
                                    && m.getString("episode_match_method")
                                            .equals("exact_title_season_order"),
                            "Missing provider-number endpoint prevented exact canonical match");
                });
        r.test(
                "Hotstar missing numbered episode may use only a unique season article title",
                () -> {
                    r.fresh();
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.numberCode = 404;
                    f.list.getJSONObject(2).put("title", "The Playing Title");
                    JSONObject m =
                            new HotstarCatalog(r.db, f)
                                    .resolve(HotstarOrderTests.point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 103
                                    && m.getString("episode_match_method")
                                            .equals("article_normalized_title_season_order"),
                            "Article match lost after numbered 404");
                });
        r.test(
                "Hotstar missing numbered episode and missing season title never invent an identity",
                () -> {
                    r.fresh();
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.numberCode = 404;
                    f.list = new JSONArray().put(HotstarOrderTests.episode(1, "Unrelated title"));
                    check(
                            new HotstarCatalog(r.db, f)
                                                    .resolve(
                                                            HotstarOrderTests.point(
                                                                    Store.now(), 1200))
                                            == null
                                    && r.db.mapping("87654321") == null,
                            "404 became a guessed episode");
                });
        r.test(
                "Hotstar title variant uses the slot between two exact adjacent anchors",
                () -> {
                    HotstarSeasonOrder.Proof p =
                            HotstarSeasonOrder.bracket(
                                    HotstarOrderTests.provider(), 1, episodes(), anchors());
                    check(
                            p.shifted
                                    && p.episode.getJSONObject("ids").getLong("trakt") == 103
                                    && p.anchors.length() == 2,
                            "Verified order lost or numbering guessed");
                });
        r.test(
                "Hotstar shifted season without both neighbors stays unresolved",
                () -> {
                    JSONArray a = anchors();
                    check(
                            HotstarSeasonOrder.bracket(
                                                            HotstarOrderTests.provider(),
                                                            1,
                                                            episodes(),
                                                            new JSONArray().put(a.get(0)))
                                                    .episode
                                            == null
                                    && HotstarSeasonOrder.bracket(
                                                    HotstarOrderTests.provider(),
                                                    1,
                                                    episodes(),
                                                    new JSONArray().put(a.get(0)))
                                            .shifted,
                            "One anchor became a guessed fixed offset");
                });
        r.test(
                "Hotstar foreign root season and unverified anchors cannot bracket a title",
                () -> {
                    for (String field :
                            new String[] {
                                "provider_show_id",
                                "show_trakt_id",
                                "season",
                                "episode_match_method"
                            }) {
                        JSONArray a = anchors();
                        a.getJSONObject(1)
                                .put(
                                        field,
                                        field.equals("episode_match_method")
                                                ? "exact_numbering_unique_show"
                                                : field.equals("provider_show_id")
                                                        ? "99999999"
                                                        : 2);
                        check(
                                HotstarSeasonOrder.bracket(
                                                        HotstarOrderTests.provider(),
                                                        1,
                                                        episodes(),
                                                        a)
                                                .episode
                                        == null,
                                "Foreign/unverified anchor accepted");
                    }
                });
        r.test(
                "Hotstar anchors require matching public IDs and current full Trakt titles",
                () -> {
                    for (String kind : new String[] {"public-id", "public-title", "trakt-number"}) {
                        JSONArray a = anchors();
                        JSONObject m = a.getJSONObject(1);
                        if (kind.equals("public-id"))
                            m.getJSONObject("public_catalog_metadata")
                                    .put("canonical_episode_id", "99999999");
                        if (kind.equals("public-title"))
                            m.getJSONObject("public_catalog_metadata").put("episode_name", "Wrong");
                        if (kind.equals("trakt-number")) m.put("trakt_episode", 3);
                        check(
                                HotstarSeasonOrder.bracket(
                                                        HotstarOrderTests.provider(),
                                                        1,
                                                        episodes(),
                                                        a)
                                                .episode
                                        == null,
                                "Corrupt cached anchor accepted");
                    }
                });
        r.test(
                "Hotstar conflicting adjacent anchors fail closed",
                () -> {
                    JSONArray a = anchors();
                    a.put(anchor(3, 2, "Other title", "87654323"));
                    boolean failed = false;
                    try {
                        HotstarSeasonOrder.bracket(HotstarOrderTests.provider(), 1, episodes(), a);
                    } catch (IllegalArgumentException e) {
                        failed = true;
                    }
                    check(failed, "Duplicate provider coordinate guessed");
                });
        r.test(
                "Hotstar resolver stores and caches canonical derived coordinates",
                () -> {
                    r.fresh();
                    save(r, anchors());
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.list = episodes();
                    HotstarCatalog c = new HotstarCatalog(r.db, f);
                    JSONObject m = c.resolve(HotstarOrderTests.point(Store.now(), 1200));
                    check(
                            m.getLong("trakt_episode_id") == 103
                                    && m.getInt("episode") == 4
                                    && m.getInt("trakt_episode") == 3
                                    && m.getString("episode_match_method")
                                            .equals("exact_numbering_verified_season_order")
                                    && m.getInt("episode_order_policy") == 3
                                    && m.getJSONArray("season_order_anchors").length() == 2,
                            "Derived order not recorded");
                    int calls = f.calls;
                    c.resolve(HotstarOrderTests.point(Store.now(), 1205));
                    check(f.calls == calls, "Derived result did not cache");
                });
        r.test(
                "Hotstar known shifted order cannot fall back to wrong provider numbering",
                () -> {
                    r.fresh();
                    save(r, new JSONArray().put(anchors().get(0)));
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.list = episodes();
                    check(
                            new HotstarCatalog(r.db, f)
                                                    .resolve(
                                                            HotstarOrderTests.point(
                                                                    Store.now(), 1200))
                                            == null
                                    && r.db.mapping("87654321") == null,
                            "Known order conflict wrote a numbered guess");
                });
        r.test(
                "Hotstar policy-one numbering caches get the stronger order check",
                () -> {
                    r.fresh();
                    save(r, anchors());
                    r.db.mapping(
                            HotstarOrderTests.mapping(104, "exact_numbering_unique_show")
                                    .put("episode_order_policy", 1));
                    HotstarOrderTests.Fake f = new HotstarOrderTests.Fake();
                    f.list = episodes();
                    check(
                            new HotstarCatalog(r.db, f)
                                            .resolve(HotstarOrderTests.point(Store.now(), 1200))
                                            .getLong("trakt_episode_id")
                                    == 103,
                            "Old checked-but-wrong cache bypassed new policy");
                });
        r.test(
                "Hotstar current verified order may correct an active numbering match",
                () -> {
                    double at = HotstarOrderTests.playing(r, 1200);
                    JSONObject m =
                            HotstarOrderTests.mapping(103, "exact_numbering_verified_season_order")
                                    .put("episode_order_policy", 2);
                    HotstarOrderTests.correct(r, at, m);
                    check(
                            r.engine.active.getJSONObject("mapping").getLong("trakt_episode_id")
                                            == 103
                                    && r.actions("stop") == 0,
                            "Verified sequence correction was refused or watched wrong target");
                });
        r.test(
                "Canonical preflight and runtime paths retain provider display numbers",
                () -> {
                    JSONObject m =
                            new JSONObject()
                                    .put("show_trakt_id", 145805)
                                    .put("season", 1)
                                    .put("episode", 10)
                                    .put("trakt_season", 1)
                                    .put("trakt_episode", 9);
                    check(
                            EpisodeCoordinates.path(m).equals("/shows/145805/seasons/1/episodes/9")
                                    && m.getInt("episode") == 10
                                    && EpisodeCoordinates.matches(
                                            m, new JSONObject().put("season", 1).put("number", 9))
                                    && !EpisodeCoordinates.matches(
                                            m, new JSONObject().put("season", 1).put("number", 10)),
                            "Public display number used for canonical lookup");
                });
        r.test(
                "Canonical coordinates preserve normal providers and reject invalid overrides",
                () -> {
                    JSONObject m =
                            new JSONObject()
                                    .put("show_trakt_id", 1)
                                    .put("season", 2)
                                    .put("episode", 3);
                    check(
                            EpisodeCoordinates.path(m).equals("/shows/1/seasons/2/episodes/3"),
                            "Ordinary path changed");
                    boolean refused = false;
                    try {
                        EpisodeCoordinates.path(m.put("trakt_episode", 0));
                    } catch (IllegalArgumentException e) {
                        refused = true;
                    }
                    check(refused, "Invalid canonical override fell back silently");
                });
    }
}
