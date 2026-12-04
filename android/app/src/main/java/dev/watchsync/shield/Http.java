package dev.watchsync.shield;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

final class Http {
    static long requests, responseBytes, payloadBytes;
    static final java.util.LinkedHashMap<String, Long> hosts = new java.util.LinkedHashMap<>();

    static final class Budget {
        int remaining;
        int retryAfter;
        long deadline;

        Budget(int n, long ms) {
            remaining = n;
            deadline = android.os.SystemClock.elapsedRealtime() + ms;
        }
    }

    static final ThreadLocal<Budget> budget = new ThreadLocal<>();

    static void beginCatalog() {
        budget.set(new Budget(16, 30000));
    }

    static void beginCatalog(int requests, long milliseconds) {
        budget.set(new Budget(requests, milliseconds));
    }

    static void endCatalog() {
        budget.remove();
    }

    static int catalogRetryAfter() {
        Budget b = budget.get();
        return b == null ? 0 : b.retryAfter;
    }

    static synchronized void requested(String host, int bytes) {
        requests++;
        payloadBytes += bytes;
        hosts.put(host, hosts.containsKey(host) ? hosts.get(host) + 1 : 1);
    }

    static synchronized void received(int bytes) {
        responseBytes += bytes;
    }

    static synchronized JSONObject metrics() throws Exception {
        return new JSONObject()
                .put("requests_since_process_start", requests)
                .put("response_body_bytes", responseBytes)
                .put("request_payload_bytes", payloadBytes)
                .put("requests_by_host", new JSONObject(hosts))
                .put("excludes_local_cast_and_netflix_reader", true);
    }

    static void checkBudget() {
        Budget b = budget.get();
        if (b != null && android.os.SystemClock.elapsedRealtime() >= b.deadline)
            throw new IllegalStateException("Catalog time budget exhausted");
    }

    static final class Reply {
        final int code;
        final String body;
        final int retryAfter;
        final int pageCount;
        final int itemCount;

        Reply(int c, String b, int retry) {
            this(c, b, retry, -1, -1);
        }

        Reply(int c, String b, int retry, int pages, int items) {
            code = c;
            body = b;
            retryAfter = retry;
            pageCount = pages;
            itemCount = items;
        }

        JSONObject object() throws Exception {
            return new JSONObject(body);
        }
    }

    final Vault vault;
    boolean authenticationFailed, refreshRequested;
    double authenticationRetryAt;

    static final class AuthorizationUnavailable extends Exception {
        AuthorizationUnavailable(Exception cause) {
            super("Trakt authorization unavailable", cause);
        }
    }

    Http(Vault vault) {
        this.vault = vault;
    }

    static int retrySeconds(String value, double now) {
        try {
            return (int) Math.min(Integer.MAX_VALUE, Math.max(60, Long.parseLong(value)));
        } catch (Exception ignored) {
            try {
                java.text.SimpleDateFormat parser =
                        new java.text.SimpleDateFormat(
                                "EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US);
                parser.setLenient(false);
                java.text.ParsePosition cursor = new java.text.ParsePosition(0);
                java.util.Date date = parser.parse(value, cursor);
                if (date != null && cursor.getIndex() == value.length())
                    return (int)
                            Math.min(
                                    Integer.MAX_VALUE,
                                    Math.max(60, Math.ceil(date.getTime() / 1000.0 - now)));
            } catch (Exception invalid) {
            }
            return 60;
        }
    }

    static Reply call(String url, JSONObject headers, JSONObject payload, int limit)
            throws Exception {
        return call(url, headers, payload, limit, 0);
    }

    static boolean allowedRedirect(URL from, URL to) {
        return to.getProtocol().equals("https")
                && to.getHost().equals(from.getHost())
                && (to.getPort() == -1 || to.getPort() == 443)
                && to.getUserInfo() == null;
    }

    private static Reply call(
            String url, JSONObject headers, JSONObject payload, int limit, int redirects)
            throws Exception {
        URL target = new URL(url);
        if (!target.getProtocol().equals("https") || target.getUserInfo() != null)
            throw new SecurityException("HTTPS required");
        checkBudget();
        Budget b = budget.get();
        if (b != null && b.remaining-- <= 0)
            throw new IllegalStateException("Catalog request budget exhausted");
        requested(
                target.getHost(),
                payload == null ? 0 : payload.toString().getBytes(StandardCharsets.UTF_8).length);
        HttpsURLConnection c = (HttpsURLConnection) target.openConnection();
        c.setInstanceFollowRedirects(false);
        int remaining =
                b == null
                        ? 10000
                        : (int)
                                Math.max(
                                        1,
                                        Math.min(
                                                10000,
                                                b.deadline
                                                        - android.os.SystemClock
                                                                .elapsedRealtime()));
        c.setConnectTimeout(Math.min(7000, remaining));
        c.setReadTimeout(remaining);
        c.setRequestMethod(payload == null ? "GET" : "POST");
        try {
            if (headers != null) {
                java.util.Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    c.setRequestProperty(k, headers.getString(k));
                }
            }
            if (payload != null) {
                c.setDoOutput(true);
                byte[] data = payload.toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(data.length);
                try (java.io.OutputStream out = c.getOutputStream()) {
                    out.write(data);
                }
            }
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                URL next = new URL(target, c.getHeaderField("Location"));
                if (payload != null || redirects >= 3 || !allowedRedirect(target, next))
                    throw new SecurityException("Redirect blocked");
                c.disconnect();
                return call(next.toString(), headers, null, limit, redirects + 1);
            }
            int retrySeconds = retrySeconds(c.getHeaderField("Retry-After"), Store.now());
            if (code == 429 && b != null) b.retryAfter = Math.max(b.retryAfter, retrySeconds);
            if (code == 204) return new Reply(code, "", retrySeconds);
            InputStream raw = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (raw != null)
                try (InputStream in = raw) {
                    byte[] chunk = new byte[8192];
                    int n;
                    while ((n = in.read(chunk)) >= 0) {
                        received(n);
                        checkBudget();
                        bytes.write(chunk, 0, n);
                        if (bytes.size() > limit)
                            throw new IllegalStateException("Response too large");
                    }
                }
            int pages = -1;
            int items = -1;
            try {
                pages = Integer.parseInt(c.getHeaderField("X-Pagination-Page-Count"));
            } catch (NumberFormatException absent) {
            }
            try {
                items = Integer.parseInt(c.getHeaderField("X-Pagination-Item-Count"));
            } catch (NumberFormatException absent) {
            }
            return new Reply(
                    code,
                    new String(bytes.toByteArray(), StandardCharsets.UTF_8),
                    retrySeconds,
                    pages,
                    items);
        } finally {
            c.disconnect();
        }
    }

    Reply trakt(String endpoint, JSONObject payload, boolean authenticated) throws Exception {
        if (!endpoint.startsWith("/") || endpoint.contains("://"))
            throw new SecurityException("Invalid API path");
        if (authenticated && Store.now() < authenticationRetryAt) {
            authenticationFailed = true;
            throw new AuthorizationUnavailable(
                    new IllegalStateException("OAuth retry deadline pending"));
        }
        JSONObject config = vault.get();
        if (authenticated
                && (refreshRequested
                        || config.optDouble("created_at") + config.optDouble("expires_in") - 300
                                <= Store.now())) {
            try {
                if (!vault.execute())
                    throw new IllegalStateException("Shadow observer cannot refresh OAuth tokens");
                JSONObject p =
                        new JSONObject()
                                .put("client_id", config.getString("client_id"))
                                .put("refresh_token", config.getString("refresh_token"))
                                .put(
                                        "redirect_uri",
                                        config.optString(
                                                "redirect_uri", "http://localhost:8765/callback"))
                                .put("grant_type", "refresh_token");
                Reply refreshed =
                        call(
                                "https://auth.trakt.tv/oauth/token",
                                new JSONObject().put("Content-Type", "application/json"),
                                p,
                                262144);
                if (refreshed.code != 200) {
                    if (refreshed.code == 429)
                        authenticationRetryAt = Store.now() + refreshed.retryAfter;
                    throw new IllegalStateException("OAuth refresh HTTP " + refreshed.code);
                }
                JSONObject tokens = refreshed.object();
                config.put("access_token", tokens.getString("access_token"))
                        .put("refresh_token", tokens.getString("refresh_token"))
                        .put("created_at", tokens.getDouble("created_at"))
                        .put("expires_in", tokens.getDouble("expires_in"));
                vault.save(config);
                refreshRequested = false;
                authenticationRetryAt = 0;
            } catch (Exception failure) {
                authenticationFailed = true;
                throw new AuthorizationUnavailable(failure);
            }
        }
        JSONObject headers =
                new JSONObject()
                        .put("Content-Type", "application/json")
                        .put("User-Agent", "ShieldWatchSync-Android/" + BuildConfig.VERSION_NAME)
                        .put("trakt-api-version", "2")
                        .put("trakt-api-key", config.getString("client_id"));
        if (authenticated)
            headers.put("Authorization", "Bearer " + config.getString("access_token"));
        Reply reply = call("https://api.trakt.tv" + endpoint, headers, payload, 2_000_000);
        if (authenticated) {
            if (reply.code == 401) {
                authenticationFailed = true;
                refreshRequested = true;
            } else if (reply.code >= 200 && reply.code < 300) authenticationFailed = false;
        }
        return reply;
    }
}
