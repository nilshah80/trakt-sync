package dev.watchsync.hotstar;

import android.content.Context;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/** Fixed Continue Watching read. Never requests playback, progress writes or DRM. */
final class AccountClient {
    static final String ORIGIN = "https://www.hotstar.com";
    static final String FEED = "/in/browse/continue-watching/continue-watching/p13n-cw";
    static final String METADATA = "/api/internal/bff/v2/slugs" + FEED;
    static final String BOOTSTRAP = "/api/internal/bff/v2/start";
    static final String BOOTSTRAP_BODY = "{\"deeplink_url\":\"" + FEED + "\"}";
    static final String AGENT =
            "Mozilla/5.0 (X11; Linux aarch64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36";
    static final int LIMIT = 2_000_000;
    static final String[] HEADERS = {
        "x-hs-usertoken",
        "x-hs-device-id",
        "x-hs-hid",
        "x-hs-pid",
        "x-hs-proxystate",
        "x-hs-proxystate-ud",
        "x-hs-client",
        "x-hs-app",
        "x-hs-platform",
        "x-country-code",
        "x-hs-accept-language"
    };
    final SessionStore store;
    int bytes, requests;

    static final class Failure extends Exception {
        final String phase;
        final double retryAt;
        JSONObject diagnostic;

        Failure(String p) {
            this(p, 0);
        }

        Failure(String p, double retry) {
            super(p);
            phase = p;
            retryAt = retry;
        }
    }

    AccountClient(Context c) {
        store = new SessionStore(c);
    }

    static boolean allowed(String address, String method, String body) {
        return (ORIGIN + METADATA).equals(address) && "GET".equals(method) && "".equals(body)
                || (ORIGIN + BOOTSTRAP).equals(address)
                        && "POST".equals(method)
                        && BOOTSTRAP_BODY.equals(body);
    }

    static JSONObject headers(Map<String, String> supplied) throws Exception {
        JSONObject result = new JSONObject();
        for (Map.Entry<String, String> entry : supplied.entrySet()) {
            String name = entry.getKey().toLowerCase(Locale.ROOT);
            for (String allowed : HEADERS)
                if (allowed.equals(name)) {
                    String value = entry.getValue();
                    if (value != null
                            && value.length() <= 16384
                            && !value.contains("\r")
                            && !value.contains("\n")) result.put(name, value);
                }
        }
        return result;
    }

    static JSONObject requestHeaders(JSONObject session) throws Exception {
        JSONObject captured = session.getJSONObject("headers");
        HashMap<String, String> supplied = new HashMap<>();
        for (String name : HEADERS)
            if (captured.has(name)) supplied.put(name, captured.getString(name));
        JSONObject result = headers(supplied);
        // The web client's server wrapper copies these selected-profile cookies to headers.
        String[] cookies = {"userHID", "userPID"}, names = {"x-hs-hid", "x-hs-pid"};
        for (int i = 0; i < cookies.length; i++) {
            if (!result.optString(names[i]).isEmpty()) continue;
            String selected = "";
            for (String pair : session.optString("cookies").split(";")) {
                String value = pair.trim();
                if (!value.startsWith(cookies[i] + "=")) continue;
                value = value.substring(cookies[i].length() + 1);
                if (!value.matches("[A-Za-z0-9_-]{1,256}")
                        || !selected.isEmpty() && !selected.equals(value))
                    throw new Failure("profile_required");
                selected = value;
            }
            if (!selected.isEmpty()) result.put(names[i], selected);
        }
        return result;
    }

    static String cookieToken(JSONObject session) throws Exception {
        String selected = "";
        for (String pair : session.optString("cookies").split(";")) {
            String value = pair.trim();
            if (!value.startsWith("userUP=")) continue;
            value = value.substring(7);
            if (value.length() < 32
                    || value.length() > 16384
                    || value.contains("\r")
                    || value.contains("\n")
                    || !selected.isEmpty() && !selected.equals(value))
                throw new Failure("sign_in_required");
            selected = value;
        }
        return selected;
    }

    static JSONObject rotatedSession(JSONObject session, String token) throws Exception {
        JSONObject updated = new JSONObject(session.toString());
        updated.getJSONObject("headers").put("x-hs-usertoken", token);
        StringBuilder cookies = new StringBuilder();
        for (String pair : session.optString("cookies").split(";")) {
            String value = pair.trim();
            if (value.isEmpty() || value.startsWith("userUP=")) continue;
            if (cookies.length() > 0) cookies.append("; ");
            cookies.append(value);
        }
        if (cookies.length() > 0) cookies.append("; ");
        cookies.append("userUP=").append(token);
        updated.put("cookies", cookies.toString());
        if (!AccountSessionStore.validSession("hotstar", updated))
            throw new Failure("invalid_session_update");
        return updated;
    }

    static JSONObject ids(String value) throws Exception {
        URI u = new URI(value);
        if (u.isAbsolute()
                && !("https".equals(u.getScheme())
                        && "www.hotstar.com".equals(u.getHost())
                        && u.getUserInfo() == null
                        && (u.getPort() == -1 || u.getPort() == 443))) return null;
        if (u.getRawAuthority() != null && !u.isAbsolute() || u.getFragment() != null) return null;
        Matcher m =
                Pattern.compile("^/in/shows/[^/]+/([0-9]{8,12})/[^/]+/([0-9]{8,12})/watch/?$")
                        .matcher(u.getRawPath() == null ? "" : u.getRawPath());
        if (!m.matches() || m.group(1).equals(m.group(2))) return null;
        String q = u.getRawQuery();
        if (q != null && !q.equals("ulp_id=" + m.group(1))) return null;
        return new JSONObject().put("show_id", m.group(1)).put("episode_id", m.group(2));
    }

    static final class Card {
        final HashMap<String, JSONObject> targets = new HashMap<>();
        final JSONArray clocks = new JSONArray();
        int nodes;

        void visit(Object value, int depth) throws Exception {
            if (++nodes > 2000 || depth > 14) throw new Failure("invalid_feed");
            if (value instanceof JSONObject) {
                JSONObject o = (JSONObject) value;
                java.util.Iterator<String> keys = o.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    Object v = o.get(k);
                    if ("page_slug".equals(k) && v instanceof String) {
                        JSONObject id = ids((String) v);
                        if (id != null) targets.put(id.getString("episode_id"), id);
                    } else if ("cw_info".equals(k) && v instanceof JSONObject) clocks.put(v);
                    else if (v instanceof JSONObject || v instanceof JSONArray) visit(v, depth + 1);
                }
            } else if (value instanceof JSONArray) {
                JSONArray a = (JSONArray) value;
                if (a.length() > 100) throw new Failure("invalid_feed");
                for (int i = 0; i < a.length(); i++) visit(a.get(i), depth + 1);
            }
        }

        JSONObject result(double at) throws Exception {
            if (targets.size() != 1 || clocks.length() != 1) return null;
            JSONObject id = targets.values().iterator().next(), clock = clocks.getJSONObject(0);
            double d = clock.optDouble("duration") / 1000,
                    p = clock.optDouble("resume_at") / 1000,
                    event = clock.optDouble("timestamp") / 1000;
            if (!id.getString("episode_id").equals(clock.optString("content_id"))
                    || !Double.isFinite(d)
                    || d <= 0
                    || d > 86400
                    || !Double.isFinite(p)
                    || p < 0
                    || p > d + 3
                    || !Double.isFinite(event)
                    || event <= 0
                    || event > at + 5) return null;
            return new JSONObject(id.toString())
                    .put("duration", d)
                    .put("position", p)
                    .put("event_at", event)
                    .put("account_read_at", at);
        }
    }

    static final class Feed {
        final JSONArray rows = new JSONArray();
        final HashSet<String> seen = new HashSet<>(), templates = new HashSet<>();
        int nodes, cards;
        final double now;

        Feed(double at) {
            now = at;
        }

        void card(JSONObject value) throws Exception {
            cards++;
            Card decoded = new Card();
            decoded.visit(value, 0);
            JSONObject row = decoded.result(now);
            if (row == null) return;
            if (!seen.add(row.getString("episode_id"))) throw new Failure("conflicting_feed");
            rows.put(row);
        }

        void visit(Object value, boolean cw, int depth) throws Exception {
            if (++nodes > 25000 || depth > 24) throw new Failure("invalid_feed");
            if (value instanceof JSONObject) {
                JSONObject o = (JSONObject) value;
                String template = o.optString("template");
                if (!template.isEmpty() && templates.size() < 40) templates.add(template);
                boolean inside =
                        cw || "CWTrayWidget".equals(template) || "CWCardWidget".equals(template);
                if (!inside && o.optJSONObject("widget") != null && !"GridWidget".equals(template))
                    return;
                if (inside && o.optJSONObject("cw_info") != null) {
                    card(o);
                    return;
                }
                java.util.Iterator<String> keys = o.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    Object child = o.get(key);
                    if ("cw_card".equals(key) && child instanceof JSONObject)
                        card((JSONObject) child);
                    else if (child instanceof JSONObject || child instanceof JSONArray)
                        visit(child, inside, depth + 1);
                }
            } else if (value instanceof JSONArray) {
                JSONArray a = (JSONArray) value;
                if (a.length() > 200) throw new Failure("invalid_feed");
                for (int i = 0; i < a.length(); i++) visit(a.get(i), cw, depth + 1);
            }
        }
    }

    static JSONArray parse(String text, double now) throws Exception {
        if (text.length() > LIMIT) throw new Failure("invalid_feed");
        JSONObject root = new JSONObject(text),
                success = root.optJSONObject("success"),
                page = success == null ? null : success.optJSONObject("page");
        if (page != null && "onboarding_profile".equals(page.optString("id"))) {
            Failure failure = new Failure("profile_required");
            failure.diagnostic = new JSONObject().put("page_id", "onboarding_profile");
            throw failure;
        }
        if (page == null
                || !("tray_details".equals(page.optString("id"))
                        || "home".equals(page.optString("id")))) {
            Failure failure = new Failure("unexpected_feed");
            failure.diagnostic =
                    new JSONObject()
                            .put("root_keys", root.names())
                            .put("page_id", page == null ? "" : page.optString("id"));
            if (success != null) failure.diagnostic.put("success_keys", success.names());
            throw failure;
        }
        Feed decoded = new Feed(now);
        decoded.visit(page.getJSONObject("spaces"), false, 0);
        if (decoded.rows.length() == 0 && decoded.cards == 0) {
            Failure failure = new Failure("empty_feed");
            failure.diagnostic =
                    new JSONObject()
                            .put("page_id", page.getString("id"))
                            .put("templates", new JSONArray(decoded.templates));
            throw failure;
        }
        return decoded.rows;
    }

    static JSONObject shape(String text) {
        JSONObject shape = new JSONObject();
        try {
            JSONObject root = new JSONObject(text),
                    success = root.optJSONObject("success"),
                    page = success == null ? null : success.optJSONObject("page");
            shape.put("root_keys", root.names());
            if (success != null) shape.put("success_keys", success.names());
            if (page != null)
                shape.put("page_id", page.optString("id"))
                        .put("page_keys", page.names())
                        .put(
                                "spaces_type",
                                page.opt("spaces") == null
                                        ? "missing"
                                        : page.opt("spaces").getClass().getSimpleName());
        } catch (Exception ignored) {
        }
        return shape;
    }

    static JSONObject responseSession(JSONObject session, JSONObject response) throws Exception {
        String token =
                response.optString("x-hs-updatedusertoken", response.optString("x-hs-usertoken"));
        JSONObject updated =
                token.isEmpty()
                        ? new JSONObject(session.toString())
                        : rotatedSession(session, token);
        JSONObject selected = requestHeaders(session);
        for (String name : new String[] {"x-hs-hid", "x-hs-pid"})
            if (!response.optString(name).isEmpty()
                    && !selected.optString(name).isEmpty()
                    && !response.getString(name).equals(selected.getString(name)))
                throw new Failure("profile_changed");
        for (String name : new String[] {"x-hs-proxystate", "x-hs-proxystate-ud"}) {
            String value = response.optString(name.replace("-proxystate", "-setproxystate"));
            if (!value.isEmpty()) {
                if (value.length() > 16384 || value.contains("\r") || value.contains("\n"))
                    throw new Failure("invalid_session_update");
                updated.getJSONObject("headers").put(name, value);
            }
        }
        return updated;
    }

    static final class Reply {
        final String text;
        final JSONObject session;

        Reply(String t, JSONObject s) {
            text = t;
            session = s;
        }
    }

    Reply request(JSONObject session, boolean bootstrap, long deadline) throws Exception {
        String address = ORIGIN + (bootstrap ? BOOTSTRAP : METADATA),
                method = bootstrap ? "POST" : "GET",
                body = bootstrap ? BOOTSTRAP_BODY : "";
        if (!allowed(address, method, body) || ++requests > 2)
            throw new SecurityException("Read refused");
        if (android.os.SystemClock.elapsedRealtime() >= deadline) throw new Failure("read_timeout");
        HttpsURLConnection c = (HttpsURLConnection) new URL(address).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", AGENT);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setRequestProperty("Origin", ORIGIN);
        c.setRequestProperty("Referer", ORIGIN + FEED);
        JSONObject h = requestHeaders(session);
        // Migrate sessions saved before cookie/header rotation was kept together.
        c.setRequestProperty(
                "Cookie",
                rotatedSession(session, h.getString("x-hs-usertoken")).getString("cookies"));
        for (String name : HEADERS) if (h.has(name)) c.setRequestProperty(name, h.getString(name));
        try {
            if (bootstrap) {
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                try (java.io.OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code;
            try {
                code = c.getResponseCode();
            } catch (java.io.IOException unavailable) {
                // Android may throw for 401 responses without a WWW-Authenticate challenge.
                String status = c.getHeaderField(null);
                if (status != null && status.matches("HTTP/[^ ]+ (401|403)(?: .*)?"))
                    throw new Failure("sign_in_required");
                throw unavailable;
            }
            if (code == 401 || code == 403) throw new Failure("sign_in_required");
            if (code == 429) {
                double now = System.currentTimeMillis() / 1000.0, retry = 60;
                try {
                    retry = Math.max(retry, Double.parseDouble(c.getHeaderField("Retry-After")));
                } catch (Exception ignored) {
                    retry = Math.max(retry, c.getHeaderFieldDate("Retry-After", 0) / 1000.0 - now);
                }
                if (!Double.isFinite(retry)) retry = 900;
                throw new Failure("rate_limited", now + retry);
            }
            if (code != 200) throw new Failure("http_" + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (android.os.SystemClock.elapsedRealtime() >= deadline)
                        throw new Failure("read_timeout");
                    if (out.size() + n > LIMIT) throw new Failure("response_too_large");
                    out.write(buffer, 0, n);
                }
            }
            bytes += out.size();
            JSONObject response = new JSONObject();
            for (String name :
                    new String[] {
                        "x-hs-updatedusertoken",
                        "x-hs-usertoken",
                        "x-hs-hid",
                        "x-hs-pid",
                        "x-hs-setproxystate",
                        "x-hs-setproxystate-ud"
                    }) {
                String value = c.getHeaderField(name);
                if (value != null) response.put(name, value);
            }
            JSONObject updated = responseSession(session, response);
            if (!updated.toString().equals(session.toString())) store.update(session, updated);
            return new Reply(new String(out.toByteArray(), StandardCharsets.UTF_8), updated);
        } finally {
            c.disconnect();
        }
    }

    JSONObject read(JSONObject session) throws Exception {
        if (!AccountSessionStore.validSession("hotstar", session))
            throw new Failure("sign_in_required");
        long deadline = android.os.SystemClock.elapsedRealtime() + 25000;
        if (session.getJSONObject("headers").optString("x-hs-proxystate").isEmpty()) {
            session = request(session, true, deadline).session;
            if (session.getJSONObject("headers").optString("x-hs-proxystate").isEmpty())
                throw new Failure("metadata_context_missing");
        }
        Reply reply = request(session, false, deadline);
        JSONArray rows;
        try {
            rows = parse(reply.text, System.currentTimeMillis() / 1000.0);
        } catch (Exception invalid) {
            Failure failure =
                    invalid instanceof Failure ? (Failure) invalid : new Failure("invalid_feed");
            failure.diagnostic =
                    shape(reply.text)
                            .put("http_status", 200)
                            .put("response_bytes", bytes)
                            .put(
                                    "profile_header_present",
                                    !requestHeaders(reply.session).optString("x-hs-pid").isEmpty())
                            .put("metadata_context_present", true);
            throw failure;
        }
        return new JSONObject()
                .put("phase", "account_metadata")
                .put("rows", rows)
                .put("session_generation", reply.session.getString("session_generation"))
                .put("requests", requests)
                .put("response_bytes", bytes);
    }
}
