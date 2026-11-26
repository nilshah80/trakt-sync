package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

final class SonyEpisodeOrderTests {
    static JSONObject data(SelfTestRunner r) throws Exception {
        return new JSONObject(r.fixture("sony_absolute_order.json"));
    }

    static JSONObject prove(JSONObject d) throws Exception {
        return SonyEpisodeOrder.prove(
                d.getJSONObject("target"), d.getJSONObject("show"), d.getJSONArray("episodes"));
    }

    static JSONObject source(JSONObject d, int n) throws Exception {
        JSONArray es =
                d.getJSONObject("target").getJSONObject("order_range").getJSONArray("episodes");
        for (int i = 0; i < es.length(); i++)
            if (es.getJSONObject(i).optInt("episode") == n) return es.getJSONObject(i);
        throw new AssertionError("Missing fixture source");
    }

    static JSONObject episode(JSONObject d, int n) throws Exception {
        JSONArray es = d.getJSONArray("episodes");
        for (int i = 0; i < es.length(); i++)
            if (es.getJSONObject(i).optInt("number") == n) return es.getJSONObject(i);
        throw new AssertionError("Missing fixture episode");
    }

    static void no(JSONObject d, String reason) throws Exception {
        SelfTestRunner.check(prove(d) == null, reason);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Sony real E228 translated title resolves by five bracketing absolute-order anchors",
                () -> {
                    JSONObject proof = prove(data(r));
                    SelfTestRunner.check(
                            proof != null
                                    && proof.getLong("trakt_episode_id") == 1494722
                                    && proof.getInt("season") == 1
                                    && proof.getInt("episode") == 228
                                    && proof.getJSONArray("anchors").length() == 5,
                            "Real Sony order proof failed");
                });
        r.test(
                "Sony absolute order rejects one-sided title anchors",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 234).put("title", "A different translation");
                    no(d, "No following anchor accepted");
                });
        r.test(
                "Sony absolute order needs at least three independent anchors",
                () -> {
                    JSONObject d = data(r);
                    for (int n : new int[] {223, 225, 226})
                        episode(d, n).put("title", "Unmatched title " + n);
                    no(d, "Only two anchors accepted");
                });
        r.test(
                "Sony unique contradictory nearby title defeats order proof",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 227).put("number_abs", 226);
                    no(d, "Conflicting anchor ignored");
                });
        r.test(
                "Sony anchors cannot cross a canonical season boundary",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 227).put("season", 2);
                    no(d, "Different season accepted");
                });
        r.test(
                "Sony incomplete range cannot prove ordinal identity",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target").getJSONObject("order_range").put("complete", false);
                    no(d, "Incomplete page scan accepted");
                });
        r.test(
                "Sony duplicate provider sequence defeats a complete-size range",
                () -> {
                    JSONObject d = data(r);
                    source(d, 229)
                            .put("episode", 228)
                            .put("absolute_number", 228)
                            .put("asset_stem", "Show_Set_Adaalat_Ep0228");
                    no(d, "Duplicate sequence accepted");
                });
        r.test(
                "Sony source filename and absolute sequence must agree",
                () -> {
                    JSONObject d = data(r);
                    source(d, 229).put("absolute_number", 230);
                    no(d, "Sequence disagreement accepted");
                });
        r.test(
                "Sony repeated provider content ID cannot prove order",
                () -> {
                    JSONObject d = data(r);
                    source(d, 229).put("content_id", source(d, 228).getLong("content_id"));
                    no(d, "Repeated content ID accepted");
                });
        r.test(
                "Sony range is explicitly an episode range and never guessed season three",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target").getJSONObject("order_range").put("type", "SEASON");
                    no(d, "Season container accepted as absolute range");
                });
        r.test(
                "Sony order rejects different provider parent series",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target")
                            .getJSONObject("order_range")
                            .put("provider_show_id", 9);
                    no(d, "Wrong parent series accepted");
                });
        r.test(
                "Sony order rejects a different show year",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("show").put("year", 2016);
                    no(d, "Remake year accepted");
                });
        r.test(
                "Sony order rejects target asset substitution",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target").put("content_id", 1000065888L);
                    no(d, "Wrong public content ID accepted");
                });
        r.test(
                "Sony order requires published Trakt absolute numbering",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 228).remove("number_abs");
                    no(d, "Guessed Trakt absolute number accepted");
                });
        r.test(
                "Sony order rejects ambiguous target absolute numbers",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 229).put("number_abs", 228);
                    no(d, "Ambiguous target accepted");
                });
        r.test(
                "Sony duplicate Trakt IDs cannot establish independent anchors",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 227)
                            .getJSONObject("ids")
                            .put("trakt", episode(d, 226).getJSONObject("ids").getLong("trakt"));
                    no(d, "Repeated Trakt episode ID accepted");
                });
        r.test(
                "Sony order respects explicit conflicting canonical season",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target").put("season", 2);
                    no(d, "Explicit provider season ignored");
                });
        r.test(
                "Sony proven order ignores informational release-date discrepancies",
                () -> {
                    JSONObject d = data(r);
                    d.getJSONObject("target").put("release_date", "2014-01-01");
                    SelfTestRunner.check(
                            prove(d) != null, "Release date vetoed proven episode order");
                });
        r.test(
                "Sony ordering keeps Trakt runtime informational",
                () -> {
                    JSONObject d = data(r);
                    episode(d, 228).put("runtime", 69);
                    SelfTestRunner.check(prove(d) != null, "Runtime veto returned");
                });
        r.test(
                "Sony ambiguous title anchors cannot count twice",
                () -> {
                    JSONObject d = data(r);
                    JSONArray es = d.getJSONArray("episodes");
                    for (int n : new int[] {223, 225, 226, 227, 234}) {
                        JSONObject copy = new JSONObject(episode(d, n).toString());
                        copy.put("number", n + 1000).put("number_abs", n + 1000);
                        es.put(copy);
                    }
                    no(d, "Ambiguous anchor names counted");
                });
        r.test(
                "Sony ad duration and terminal states cannot complete mapped episode",
                () -> {
                    r.fresh();
                    JSONObject m = r.mapping("sony:fixture");
                    for (int i = 0; i < 3; i++)
                        r.engine.observe(
                                r.point(i * 5, 94 + i, "PLAYING", "sony:fixture")
                                        .put("app", "Sony LIV"),
                                m);
                    double coverage = r.engine.coverage();
                    for (int i = 0; i < 6; i++)
                        r.engine.observe(
                                r.point(15 + i * 5, i * 5, "AD_HOLD", "sony:fixture")
                                        .put("app", "Sony LIV")
                                        .put("duration", 30)
                                        .put("hold_reason", "ad_or_nonseekable"),
                                null);
                    SelfTestRunner.check(
                            r.engine.coverage() == coverage
                                    && r.engine.active.getDouble("position") == 96
                                    && r.actions("stop") == 0
                                    && r.actions("pause") == 1,
                            "Ad duration completed episode or changed coverage");
                    r.engine.observe(
                            r.point(50, 96, "PLAYING", "sony:fixture").put("app", "Sony LIV"), m);
                    r.engine.observe(
                            r.point(55, 97, "PLAYING", "sony:fixture").put("app", "Sony LIV"), m);
                    SelfTestRunner.check(
                            r.actions("start") == 2
                                    && r.actions("stop") == 0
                                    && r.engine.coverage() == coverage + 1,
                            "Ad time leaked across resumed programme");
                });
    }
}
