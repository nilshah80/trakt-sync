package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Published parent titles replace season branding without restarting a pending viewing. */
final class PrimeParentTitleTests {
    static final String GTI = PrimeEpisodeMatchTests.SHORT_GTI;

    static JSONObject page(SelfTestRunner r) throws Exception {
        JSONObject init = PrimeCatalog.hydration(r.fixture("prime_short_season_episode.html"), GTI);
        JSONObject state = init.getJSONObject("preparations").getJSONObject("body")
                .getJSONObject("btf").getJSONObject("state");
        state.getJSONObject("detail").getJSONObject("detail")
                .getJSONObject(state.getString("pageTitleId"))
                .put("gti", state.getString("pageTitleId"))
                .put("title", "Example: Part2").put("parentTitle", "Example");
        return init;
    }

    static JSONObject season(JSONObject init) throws Exception {
        JSONObject state = init.getJSONObject("preparations").getJSONObject("body")
                .getJSONObject("btf").getJSONObject("state");
        return state.getJSONObject("detail").getJSONObject("detail")
                .getJSONObject(state.getString("pageTitleId"));
    }

    static JSONObject metadata(SelfTestRunner r) throws Exception {
        return PrimeCatalog.parsePublic(MovieTests.html(page(r)), GTI);
    }

    static JSONObject point(SelfTestRunner r, double time, double position) throws Exception {
        return r.point(time, position, "PLAYING", "prime:" + GTI)
                .put("app", "Prime Video").put("prime_gti", GTI)
                .put("duration", 3402).put("session_id", "parent-title");
    }

    static void run(SelfTestRunner r) {
        r.test("Prime uses its published parent series instead of season branding", () -> {
            JSONObject p = metadata(r);
            SelfTestRunner.check(p.getString("series_name").equals("Example")
                    && p.getString("season_title").equals("Example: Part2")
                    && p.getString("parent_series_title").equals("Example")
                    && p.getInt("season") == 2 && p.getInt("episode") == 3,
                    "Published parent identity was ignored or numbering changed");
        });
        r.test("Prime pending parent-title refresh preserves progress viewing and cache", () -> {
            r.fresh();
            JSONObject fresh = metadata(r), legacy = new JSONObject(fresh.toString());
            legacy.remove("season_title");
            legacy.remove("parent_series_title");
            legacy.put("series_name", "Example: Part2");
            JSONObject old = PendingCatalog.provisional(legacy);
            r.db.put(PendingCatalog.providerKey(GTI), old);
            double now = Store.now() - 20;
            JSONObject first = point(r, now, 100);
            PrimeCatalog.enrich(first, old);
            r.engine.observe(first, old);
            JSONObject second = point(r, now + 5, 105);
            PrimeCatalog.enrich(second, old);
            r.engine.observe(second, old);
            String viewing = r.engine.active.getString("viewing");
            double coverage = r.engine.coverage();
            int[] calls = {0, 0};
            PrimeCatalog catalog = new PrimeCatalog(r.db, new PrimeCatalog.Gateway() {
                public JSONObject title(String id) throws Exception {
                    calls[0]++;
                    SelfTestRunner.check(GTI.equals(id), "Wrong GTI refreshed");
                    return fresh;
                }
                public Http.Reply trakt(String path) throws Exception {
                    calls[1]++;
                    if (path.startsWith("/search/")) {
                        SelfTestRunner.check(path.contains("query=Example&")
                                && !path.contains("Part2"), "Season branding leaked into lookup");
                        return new Http.Reply(200, new JSONArray().put(new JSONObject().put("show",
                                new JSONObject().put("title", "Example").put("year", 2020)
                                        .put("ids", new JSONObject().put("trakt", 7)))).toString(), 60);
                    }
                    SelfTestRunner.check(path.equals("/shows/7/seasons/2/episodes/3?extended=full"),
                            "Canonical numbering changed");
                    return new Http.Reply(200, PrimeEpisodeMatchTests.shortEpisode().toString(), 60);
                }
            });
            JSONObject next = point(r, now + 10, 110), resolved = catalog.resolve(next);
            r.engine.observe(next, resolved);
            SelfTestRunner.check(MediaTarget.available(resolved)
                    && viewing.equals(r.engine.active.getString("viewing"))
                    && r.engine.active.getDouble("position") == 110
                    && r.engine.coverage() >= coverage && r.actions("start") == 1
                    && r.actions("stop") == 0 && calls[0] == 1,
                    "Parent-title refresh lost progress or restarted/completed the viewing");
            int reads = calls[1];
            catalog.resolve(point(r, now + 15, 115));
            SelfTestRunner.check(calls[0] == 1 && calls[1] == reads,
                    "Resolved cache added another metadata read");
        });
        r.test("Prime parent-title proof rejects malformed roots and unrelated pending renames", () -> {
            for (Object value : new Object[] {"", "  ", 7, new JSONObject().put("name", "Example")}) {
                JSONObject init = page(r);
                season(init).put("parentTitle", value);
                boolean rejected = false;
                try { PrimeCatalog.parsePublic(MovieTests.html(init), GTI); }
                catch (IllegalArgumentException expected) { rejected = true; }
                SelfTestRunner.check(rejected, "Malformed parent title was accepted");
            }
            JSONObject init = page(r);
            season(init).put("gti", PendingCatalogTests.GTI);
            boolean rejected = false;
            try { PrimeCatalog.parsePublic(MovieTests.html(init), GTI); }
            catch (IllegalArgumentException expected) { rejected = true; }
            SelfTestRunner.check(rejected, "Parent title came from another season");
            JSONObject fresh = metadata(r), legacy = new JSONObject(fresh.toString());
            legacy.remove("season_title");
            legacy.remove("parent_series_title");
            legacy.put("series_name", "Unrelated: Part2");
            SelfTestRunner.check(!PendingCatalog.sameMetadata(legacy, fresh),
                    "Unrelated legacy name bypassed parent proof");
            legacy.put("series_name", "Example: Part2");
            JSONObject conflict = new JSONObject(fresh.toString()).put("parent_series_title", "Other");
            SelfTestRunner.check(!PendingCatalog.sameMetadata(legacy, conflict),
                    "Conflicting parent proof authorized migration");
            legacy.put("season_title", "Example: Part2");
            SelfTestRunner.check(!PendingCatalog.sameMetadata(legacy, fresh),
                    "A current-policy rename bypassed ordinary identity checks");
        });
    }
}
