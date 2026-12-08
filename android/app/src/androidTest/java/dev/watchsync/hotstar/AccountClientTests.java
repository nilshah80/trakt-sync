package dev.watchsync.hotstar;

import android.app.Instrumentation;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic fixed-request/parser checks in a separate UID. No real account requests. */
public final class AccountClientTests extends Instrumentation {
    int passed, failed;
    StringBuilder failures = new StringBuilder();

    interface Test {
        void run() throws Exception;
    }

    void test(String name, Test action) {
        try {
            action.run();
            passed++;
        } catch (Throwable e) {
            failed++;
            failures.append(name).append(": ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public void onCreate(Bundle b) {
        super.onCreate(b);
        start();
    }

    static JSONObject card() throws Exception {
        JSONObject clock =
                new JSONObject()
                        .put("content_id", "87654321")
                        .put("duration", "2000000")
                        .put("resume_at", "100000")
                        .put("timestamp", "1000000");
        JSONObject navigation =
                new JSONObject()
                        .put(
                                "page_slug",
                                "/in/shows/fixture/12345678/pilot/87654321/watch?ulp_id=12345678");
        JSONObject action = new JSONObject().put("page_navigation", navigation);
        JSONObject actions = new JSONObject().put("on_click", new JSONArray().put(action));
        return new JSONObject()
                .put("data", new JSONObject().put("cw_info", clock).put("actions", actions));
    }

    static String feed(JSONObject card) throws Exception {
        JSONArray items = new JSONArray().put(new JSONObject().put("cw_card", card));
        JSONObject widget = new JSONObject().put("data", new JSONObject().put("items", items));
        JSONObject wrapper = new JSONObject().put("template", "GridWidget").put("widget", widget);
        JSONObject content = new JSONObject().put("widget_wrappers", new JSONArray().put(wrapper));
        JSONObject page =
                new JSONObject()
                        .put("id", "tray_details")
                        .put("spaces", new JSONObject().put("content", content));
        return new JSONObject().put("success", new JSONObject().put("page", page)).toString();
    }

    public void onStart() {
        test(
                "Fixed read cannot become a player or account mutation",
                () -> {
                    String url = AccountClient.ORIGIN + AccountClient.METADATA;
                    check(AccountClient.allowed(url, "GET", ""));
                    check(
                            AccountClient.allowed(
                                    AccountClient.ORIGIN + AccountClient.BOOTSTRAP,
                                    "POST",
                                    AccountClient.BOOTSTRAP_BODY));
                    check(
                            !AccountClient.allowed(
                                    AccountClient.ORIGIN + AccountClient.BOOTSTRAP,
                                    "POST",
                                    AccountClient.BOOTSTRAP_BODY.replace("p13n-cw", "watch")));
                    for (String bad :
                            new String[] {
                                url + "?watch=1",
                                url.replace("www.hotstar.com", "evil.invalid"),
                                url.replace("https://", "http://"),
                                AccountClient.ORIGIN + "/api/internal/bff/v2/pages/watch"
                            }) check(!AccountClient.allowed(bad, "GET", ""));
                    for (String method : new String[] {"POST", "PUT", "DELETE"})
                        check(!AccountClient.allowed(url, method, ""));
                    check(!AccountClient.allowed(url, "GET", "{\"mutation\":true}"));
                    check(
                            !AccountClient.allowed(
                                    AccountClient.ORIGIN + "/api/internal/bff/v2/start",
                                    "POST",
                                    ""));
                });
        test(
                "Canonical CW card decodes millisecond clocks without private payloads",
                () -> {
                    JSONObject c = card();
                    c.put("token", "PRIVATE");
                    JSONArray rows = AccountClient.parse(feed(c), 1000);
                    check(
                            rows.length() == 1
                                    && rows.getJSONObject(0).getDouble("position") == 100
                                    && rows.getJSONObject(0).getDouble("duration") == 2000
                                    && rows.getJSONObject(0).getDouble("event_at") == 1000
                                    && !rows.toString().contains("PRIVATE"));
                    JSONObject home = new JSONObject(feed(card()));
                    JSONObject page = home.getJSONObject("success").getJSONObject("page");
                    page.put("id", "home");
                    JSONObject wrapper =
                            page.getJSONObject("spaces")
                                    .getJSONObject("content")
                                    .getJSONArray("widget_wrappers")
                                    .getJSONObject(0);
                    wrapper.put("template", "CWTrayWidget");
                    wrapper.getJSONObject("widget")
                            .getJSONObject("data")
                            .put("items", new JSONArray().put(card().getJSONObject("data")));
                    check(AccountClient.parse(home.toString(), 1000).length() == 1);
                    wrapper.put("template", "RecommendationTray");
                    try {
                        AccountClient.parse(home.toString(), 1000);
                        throw new AssertionError();
                    } catch (AccountClient.Failure held) {
                        check(held.phase.equals("empty_feed"));
                    }
                    try {
                        AccountClient.parse(
                                "{\"page\":{\"id\":\"home\"},\"cookies\":\"PRIVATE\"}", 1000);
                        throw new AssertionError();
                    } catch (AccountClient.Failure expected) {
                        check(
                                expected.diagnostic != null
                                        && !expected.diagnostic.toString().contains("PRIVATE"));
                    }
                    try {
                        AccountClient.parse(
                                "{\"success\":{\"page\":{\"id\":\"onboarding_profile\"}}}", 1000);
                        throw new AssertionError();
                    } catch (AccountClient.Failure expected) {
                        check(expected.phase.equals("profile_required"));
                    }
                });
        test(
                "Canonical link origin path and query stay bounded",
                () -> {
                    String p = "/in/shows/fixture/12345678/pilot/87654321/watch";
                    check(AccountClient.ids(p) != null);
                    for (String bad :
                            new String[] {
                                "https://evil.invalid" + p,
                                "//evil.invalid" + p,
                                p + "?token=x",
                                p + "#fragment",
                                p.replace("/12345678/", "/1234%35%3678/"),
                                p.replace("/87654321/", "/12345678/")
                            }) check(AccountClient.ids(bad) == null);
                });
        test(
                "Mismatched or invalid progress never supplies identity",
                () -> {
                    for (String field :
                            new String[] {"content_id", "duration", "resume_at", "timestamp"}) {
                        JSONObject c = card(),
                                clock = c.getJSONObject("data").getJSONObject("cw_info");
                        clock.put(field, field.equals("content_id") ? "11111111" : "-1");
                        check(AccountClient.parse(feed(c), 1000).length() == 0);
                    }
                    JSONObject c = card();
                    c.getJSONObject("data").getJSONObject("cw_info").put("timestamp", "1100000");
                    check(AccountClient.parse(feed(c), 1000).length() == 0);
                });
        test(
                "Header capture excludes unrelated credentials and injected values",
                () -> {
                    java.util.Map<String, String> h = new java.util.HashMap<>();
                    h.put("X-Hs-Usertoken", "fixture-token");
                    h.put("Authorization", "PRIVATE");
                    h.put("Cookie", "PRIVATE");
                    h.put("X-Hs-App", "bad\r\nInjected: yes");
                    JSONObject saved = AccountClient.headers(h);
                    check(
                            saved.length() == 1
                                    && saved.has("x-hs-usertoken")
                                    && !saved.toString().contains("PRIVATE"));
                    JSONObject session =
                            new JSONObject()
                                    .put(
                                            "headers",
                                            new JSONObject()
                                                    .put("x-hs-usertoken", "fixture-token")
                                                    .put("x-hs-device-id", "fixture-device"))
                                    .put(
                                            "session_generation",
                                            "12345678-1234-1234-1234-123456789abc")
                                    .put(
                                            "cookies",
                                            "userHID=fixture-household; userPID=fixture-profile;"
                                                    + " userUP=old; other=keep");
                    JSONObject request = AccountClient.requestHeaders(session);
                    check(
                            request.getString("x-hs-pid").equals("fixture-profile")
                                    && request.getString("x-hs-hid").equals("fixture-household"));
                    String fresh = "fixture-refreshed-token-01234567890123456789";
                    JSONObject rotated = AccountClient.rotatedSession(session, fresh);
                    check(AccountClient.cookieToken(rotated).equals(fresh));
                    try {
                        AccountClient.cookieToken(
                                new JSONObject()
                                        .put(
                                                "cookies",
                                                "userUP="
                                                        + fresh
                                                        + "; userUP="
                                                        + fresh
                                                        + "-conflict"));
                        throw new AssertionError();
                    } catch (AccountClient.Failure expected) {
                        check(expected.phase.equals("sign_in_required"));
                    }
                    check(
                            rotated.getJSONObject("headers")
                                            .getString("x-hs-usertoken")
                                            .equals(fresh)
                                    && rotated.getString("cookies").contains("userUP=" + fresh)
                                    && !rotated.getString("cookies").contains("userUP=old")
                                    && rotated.getString("cookies").contains("other=keep")
                                    && AccountClient.requestHeaders(rotated)
                                            .getString("x-hs-pid")
                                            .equals("fixture-profile"));
                    JSONObject context =
                            AccountClient.responseSession(
                                    rotated,
                                    new JSONObject().put("x-hs-setproxystate", "fixture-context"));
                    check(
                            context.getJSONObject("headers")
                                            .getString("x-hs-proxystate")
                                            .equals("fixture-context")
                                    && context.getString("session_generation")
                                            .equals(rotated.getString("session_generation")));
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject().put("x-hs-pid", "different-profile"),
                                new JSONObject().put("x-hs-setproxystate", "bad\r\nInjected: true")
                            }) {
                        try {
                            AccountClient.responseSession(rotated, bad);
                            throw new AssertionError();
                        } catch (AccountClient.Failure expected) {
                            check(
                                    expected.phase.equals("profile_changed")
                                            || expected.phase.equals("invalid_session_update"));
                        }
                    }
                    session.put("cookies", "userPID=first; userPID=second");
                    try {
                        AccountClient.requestHeaders(session);
                        throw new AssertionError();
                    } catch (AccountClient.Failure expected) {
                        check(expected.phase.equals("profile_required"));
                    }
                });
        test(
                "Sign-in does not open media playback or foreign origins",
                () -> {
                    for (String bad :
                            new String[] {
                                "https://www.hotstar.com/in/shows/fixture/87654321/watch",
                                "https://www.hotstar.com/api/internal/bff/v2/pages/watch?content_id=87654321",
                                "https://www.hotstar.com/example.mpd",
                                "https://video.cdn.hotstar.com/file.mp4",
                                "https://evil.invalid/",
                                "http://www.hotstar.com/in/mypage"
                            }) check(!SignInActivity.resource(bad));
                    check(SignInActivity.page(AccountClient.ORIGIN + "/in/mypage"));
                    check(
                            SignInActivity.resource(
                                    AccountClient.ORIGIN + "/assets-x/web/example.js"));
                    check(
                            SignInActivity.deviceCookie("other=x; deviceId=fixture-device")
                                    .equals("deviceId=fixture-device"));
                    check(SignInActivity.deviceCookie("deviceId=bad\r\nInjected: value").isEmpty());
                });
        Bundle result = new Bundle();
        result.putInt("passed", passed);
        result.putInt("failed", failed);
        result.putString("failures", failures.toString());
        finish(failed == 0 ? -1 : 0, result);
    }
}
