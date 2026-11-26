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

    static void endCatalog() {
        budget.remove();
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

        Reply(int c, String b, int retry) {
            code = c;
            body = b;
            retryAfter = retry;
        }

        JSONObject object() throws Exception {
            return new JSONObject(body);
        }
    }

    final Vault vault;

    Http(Vault vault) {
        this.vault = vault;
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
        c.setConnectTimeout(7000);
        c.setReadTimeout(10000);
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
            String retry = c.getHeaderField("Retry-After");
            int retrySeconds = 60;
            try {
                retrySeconds = Math.max(60, Integer.parseInt(retry));
            } catch (Exception ignored) {
            }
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
            return new Reply(
                    code, new String(bytes.toByteArray(), StandardCharsets.UTF_8), retrySeconds);
        } finally {
            c.disconnect();
        }
    }

    Reply trakt(String endpoint, JSONObject payload, boolean authenticated) throws Exception {
        if (!endpoint.startsWith("/") || endpoint.contains("://"))
            throw new SecurityException("Invalid API path");
        JSONObject config = vault.get();
        if (authenticated
                && config.optDouble("created_at") + config.optDouble("expires_in") - 300
                        <= Store.now()) {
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
            if (refreshed.code != 200)
                throw new IllegalStateException("OAuth refresh HTTP " + refreshed.code);
            JSONObject tokens = refreshed.object();
            config.put("access_token", tokens.getString("access_token"))
                    .put("refresh_token", tokens.getString("refresh_token"))
                    .put("created_at", tokens.getDouble("created_at"))
                    .put("expires_in", tokens.getDouble("expires_in"));
            vault.save(config);
        }
        JSONObject headers =
                new JSONObject()
                        .put("Content-Type", "application/json")
                        .put("User-Agent", "ShieldWatchSync-Android/" + BuildConfig.VERSION_NAME)
                        .put("trakt-api-version", "2")
                        .put("trakt-api-key", config.getString("client_id"));
        if (authenticated)
            headers.put("Authorization", "Bearer " + config.getString("access_token"));
        return call("https://api.trakt.tv" + endpoint, headers, payload, 2_000_000);
    }
}
