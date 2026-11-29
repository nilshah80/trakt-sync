package dev.watchsync.shield;

import org.json.JSONObject;

import java.net.URL;

/**
 * Bounded, cancellable device authorization. No history writes, secrets in intents or saved codes.
 */
final class TraktDeviceAuth {
    interface Gateway {
        Http.Reply call(String url, JSONObject headers, JSONObject payload) throws Exception;
    }

    interface Clock {
        long millis();
    }

    static final String AUTH = "https://auth.trakt.tv", API = "https://api.trakt.tv";
    final String clientId;
    final Gateway gateway;
    final Clock clock;
    volatile boolean cancelled;
    String userCode = "", verificationUrl = "", phase = "not_started";
    private String deviceCode = "";
    private long deadline, nextPoll, interval;
    private JSONObject tokens;
    private boolean started, completed;

    static final class Failure extends Exception {
        Failure(String code) {
            super(code);
        }
    }

    static final class Grant {
        final String clientId, username;
        final JSONObject tokens;

        Grant(String id, String name, JSONObject value) throws Exception {
            clientId = id;
            username = name;
            tokens = new JSONObject(value.toString());
        }
    }

    TraktDeviceAuth(String id) throws Exception {
        this(
                id,
                (url, headers, payload) -> Http.call(url, headers, payload, 262144),
                () -> android.os.SystemClock.elapsedRealtime());
    }

    TraktDeviceAuth(String id, Gateway transport, Clock time) throws Exception {
        validateClientId(id);
        clientId = id;
        gateway = transport;
        clock = time;
    }

    static void validateClientId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{20,128}"))
            throw new IllegalArgumentException("Enter your Trakt Client ID");
    }

    static void validateTokens(JSONObject value) throws Exception {
        for (String name : new String[] {"access_token", "refresh_token"}) {
            String token = value.getString(name);
            if (token.length() < 16 || token.length() > 4096 || token.matches(".*\\s.*"))
                throw new Failure("invalid_token_response");
        }
        double created = value.getDouble("created_at"), expires = value.getDouble("expires_in");
        if (!Double.isFinite(created)
                || !Double.isFinite(expires)
                || created <= 0
                || expires <= 0
                || expires > 366 * 86400) throw new Failure("invalid_token_response");
        if (!"bearer".equalsIgnoreCase(value.optString("token_type", "bearer")))
            throw new Failure("invalid_token_response");
    }

    static boolean configured(JSONObject value) {
        return !value.optString("client_id").isEmpty()
                && !value.optString("username").isEmpty()
                && !value.optString("access_token").isEmpty()
                && !value.optString("refresh_token").isEmpty();
    }

    static boolean verificationUrlAllowed(String value) {
        try {
            URL url = new URL(value);
            return "https".equals(url.getProtocol())
                    && url.getUserInfo() == null
                    && (url.getPort() == -1 || url.getPort() == 443)
                    && ("trakt.tv".equals(url.getHost())
                            || "auth.trakt.tv".equals(url.getHost())
                            || "app.trakt.tv".equals(url.getHost()));
        } catch (Exception invalid) {
            return false;
        }
    }

    JSONObject headers() throws Exception {
        return new JSONObject()
                .put("Content-Type", "application/json")
                .put("User-Agent", "ShieldWatchSync-Android/" + BuildConfig.VERSION_NAME)
                .put("trakt-api-version", "2")
                .put("trakt-api-key", clientId);
    }

    void start() throws Exception {
        if (started || cancelled) throw new Failure("authorization_not_active");
        started = true;
        Http.Reply reply =
                gateway.call(
                        AUTH + "/oauth/device/code",
                        headers(),
                        new JSONObject().put("client_id", clientId));
        checkCancelled();
        if (reply.code != 200) throw new Failure("device_code_http_" + reply.code);
        JSONObject body = reply.object();
        String code = body.getString("device_code"),
                user = body.getString("user_code"),
                url = body.getString("verification_url");
        long seconds = body.getLong("expires_in"), poll = body.getLong("interval");
        if (code.length() < 16
                || code.length() > 512
                || !user.matches("[A-Za-z0-9-]{4,32}")
                || !verificationUrlAllowed(url)
                || seconds < 1
                || seconds > 3600
                || poll < 1
                || poll > 60) throw new Failure("invalid_device_code_response");
        deviceCode = code;
        userCode = user;
        verificationUrl = url;
        deadline = clock.millis() + seconds * 1000;
        interval = poll * 1000;
        nextPoll = clock.millis() + interval;
        phase = "awaiting_approval";
    }

    void checkCancelled() throws Failure {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new Failure("authorization_cancelled");
    }

    Grant poll() throws Exception {
        checkCancelled();
        if (!started || completed || deviceCode.isEmpty())
            throw new Failure("authorization_not_active");
        long now = clock.millis();
        if (now >= deadline) throw new Failure("authorization_expired");
        if (now < nextPoll) return null;
        nextPoll = now + interval;
        try {
            if (tokens == null) {
                Http.Reply reply =
                        gateway.call(
                                AUTH + "/oauth/device/token",
                                headers(),
                                new JSONObject()
                                        .put("client_id", clientId)
                                        .put("code", deviceCode));
                checkCancelled();
                if (reply.code == 400) return null;
                if (reply.code == 429) {
                    interval = Math.max(interval + 5000, reply.retryAfter * 1000L);
                    nextPoll = clock.millis() + interval;
                    return null;
                }
                if (reply.code >= 500) return null;
                if (reply.code != 200)
                    throw new Failure(
                            reply.code == 418
                                    ? "authorization_denied"
                                    : reply.code == 410
                                            ? "authorization_expired"
                                            : reply.code == 409
                                                    ? "authorization_already_used"
                                                    : "device_token_http_" + reply.code);
                JSONObject received = reply.object();
                validateTokens(received);
                if (received.getDouble("created_at") + received.getDouble("expires_in")
                        <= Store.now()) throw new Failure("authorization_expired");
                tokens = received;
                phase = "verifying_account";
                deadline = clock.millis() + 120000;
            }
            Http.Reply account =
                    gateway.call(
                            API + "/users/settings",
                            headers()
                                    .put(
                                            "Authorization",
                                            "Bearer " + tokens.getString("access_token")),
                            null);
            checkCancelled();
            if (account.code == 429 || account.code >= 500) {
                nextPoll = clock.millis() + Math.max(interval, account.retryAfter * 1000L);
                return null;
            }
            if (account.code != 200) throw new Failure("account_verification_http_" + account.code);
            String username = account.object().getJSONObject("user").getString("username");
            if (username.trim().isEmpty() || username.length() > 80)
                throw new Failure("invalid_account_response");
            completed = true;
            phase = "authorized";
            Grant grant = new Grant(clientId, username, tokens);
            tokens = null;
            deviceCode = "";
            return grant;
        } catch (Failure terminal) {
            completed = true;
            tokens = null;
            deviceCode = "";
            phase = terminal.getMessage();
            throw terminal;
        } catch (java.io.IOException unavailable) {
            // Retain an already-issued token while retrying only the account GET.
            return null;
        }
    }

    void cancel() {
        cancelled = true;
    }
}
