package dev.watchsync.shield;

import org.json.JSONObject;

/** Real public Hotstar failure: an unescaped quoted nickname in unused descriptions. */
final class PublicJsonLdTests {
    static void check(boolean value, String reason) {
        SelfTestRunner.check(value, reason);
    }

    static String broken() {
        return "{\"@type\":\"VideoObject\",\"name\":\"Correct title\",\"description\":\"Agent \"Wes\" Mitchell arrives\",\"inLanguage\":\"English\",\"duration\":\"PT40M39S\"}";
    }

    static boolean rejected(String raw) {
        try {
            PublicJsonLd.parse(raw);
            return false;
        } catch (Exception expected) {
            return true;
        }
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar malformed free-text description preserves exact episode identity",
                () -> {
                    JSONObject p =
                            HotstarCatalog.parsePublic(
                                    r.fixture("hotstar_unescaped_description.html"), "1271396031");
                    check(
                            p.getString("series_name").equals("FBI: International")
                                    && p.getInt("season") == 4
                                    && p.getInt("episode") == 1
                                    && p.getString("episode_name").equals("A Leader, Not a Tourist")
                                    && p.getDouble("duration") == 2439
                                    && p.getString("provider_show_id").equals("1271395232"),
                            "Identity or duration changed during repair");
                });
        r.test(
                "Malformed description repair cannot bypass canonical episode identity",
                () -> {
                    boolean failed = false;
                    try {
                        HotstarCatalog.parsePublic(
                                r.fixture("hotstar_unescaped_description.html"), "1271396032");
                    } catch (Exception expected) {
                        failed = true;
                    }
                    check(failed, "Wrong canonical episode accepted");
                });
        r.test(
                "Valid escaped JSON description stays on the normal parser path",
                () -> {
                    JSONObject expected =
                            new JSONObject()
                                    .put("name", "Title")
                                    .put("description", "Agent \"Wes\" Mitchell")
                                    .put("inLanguage", "English");
                    JSONObject actual = (JSONObject) PublicJsonLd.parse(expected.toString());
                    check(
                            actual.getString("description")
                                    .equals(expected.getString("description")),
                            "Valid free text was discarded");
                });
        r.test(
                "Invalid description can be ignored without changing name or duration",
                () -> {
                    JSONObject p = (JSONObject) PublicJsonLd.parse(broken());
                    check(
                            p.getString("name").equals("Correct title")
                                    && p.getString("duration").equals("PT40M39S")
                                    && p.getString("description").isEmpty(),
                            "Identity fields were repaired or lost");
                });
        r.test(
                "Malformed identity titles are never repaired",
                () -> {
                    check(
                            rejected(broken().replace("Correct title", "A \"Quoted\" title")),
                            "Invalid identity title was guessed");
                });
        r.test(
                "Truncated description and unsupported field layout fail closed",
                () -> {
                    check(
                            rejected("{\"name\":\"Title\",\"description\":\"Agent \"Wes\"}")
                                    && rejected(broken().replace("inLanguage", "unknownField")),
                            "Unsupported malformed input accepted");
                });
        r.test(
                "JSON-looking metadata inside malformed description is not promoted",
                () -> {
                    check(
                            rejected(
                                    broken().replace(
                                                    "Wes\" Mitchell",
                                                    "Wes\" has \"name\":\"Wrong\" Mitchell")),
                            "Embedded field became identity metadata");
                });
        r.test(
                "Oversized malformed description is bounded",
                () -> {
                    StringBuilder text = new StringBuilder();
                    for (int i = 0; i < 17000; i++) text.append('x');
                    check(
                            rejected(broken().replace("Mitchell arrives", text.toString())),
                            "Oversized free text accepted");
                });
        r.test(
                "Multiple malformed descriptions can be omitted without merging objects",
                () -> {
                    org.json.JSONArray a =
                            (org.json.JSONArray)
                                    PublicJsonLd.parse("[" + broken() + "," + broken() + "]");
                    check(
                            a.length() == 2
                                    && a.getJSONObject(0).getString("name").equals("Correct title")
                                    && a.getJSONObject(1).getString("duration").equals("PT40M39S"),
                            "Objects merged during repair");
                });
        r.test(
                "Repaired metadata keeps provider duration separate from Trakt runtime",
                () -> {
                    JSONObject
                            p =
                                    HotstarCatalog.parsePublic(
                                            r.fixture("hotstar_unescaped_description.html"),
                                            "1271396031"),
                            e =
                                    new JSONObject()
                                            .put("season", 4)
                                            .put("number", 1)
                                            .put("title", "A Leader, Not a Tourist")
                                            .put("runtime", 69)
                                            .put("ids", new JSONObject().put("trakt", 12111596));
                    check(
                            HotstarCatalog.matchMethod(p, e, true).equals("exact_title")
                                    && p.getDouble("duration") == 2439,
                            "Runtime mismatch veto or source-duration replacement");
                });
    }
}
