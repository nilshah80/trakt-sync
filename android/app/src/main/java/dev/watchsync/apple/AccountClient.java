package dev.watchsync.apple;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Account identity and playback-event reads. Shield must independently verify its live clock. */
final class AccountClient {
    interface Gateway {
        String get(String path, boolean authenticated) throws Exception;
    }

    static final String ORIGIN = "https://tv.apple.com",
            CONFIG = "/api/uts/v3/configurations",
            SHELF = "/api/uts/v3/shelves/uts.col.UpNext";
    static final String AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)"
                    + " Chrome/120.0.0.0 Safari/537.36";
    final SessionStore store;
    final Gateway gateway;
    String cookies, developerToken = "", stage = "session";
    JSONObject parameters;
    long configuredAt, requests, bytes, readDeadline;
    int readRequests;
    double serverClockOffset = Double.NaN, serverClockAt;
    JSONObject discovery;
    final LinkedHashMap<String, JSONObject> identities = new LinkedHashMap<>();
    static AccountClient shared;

    static final class ValidationFailure extends SecurityException {
        final String code;
        final JSONObject checks;

        ValidationFailure(String code, JSONObject checks) {
            super(code);
            this.code = code;
            this.checks = checks;
        }
    }

    static JSONObject failure(Exception error, String stage) throws Exception {
        boolean auth = "sign_in_required".equals(error.getMessage());
        JSONObject result =
                new JSONObject()
                        .put("phase", auth ? "sign_in_required" : "read_failed")
                        .put(
                                "message",
                                auth
                                        ? "Sign in to Apple and save the session first."
                                        : "Apple metadata read failed; only validation codes are"
                                                + " logged.")
                        .put("failure_stage", stage);
        if (error instanceof ValidationFailure) {
            ValidationFailure f = (ValidationFailure) error;
            result.put("failure_reason", f.code).put("validation", f.checks);
        } else {
            String message = error.getMessage(),
                    reason =
                            auth
                                    ? "sign_in_required"
                                    : error instanceof SecurityException
                                            ? "security_validation_failed"
                                            : error instanceof org.json.JSONException
                                                    ? "response_schema_unavailable"
                                                    : error instanceof java.io.IOException
                                                            ? "network_read_failed"
                                                            : "reader_unavailable";
            if ("Invalid account parameter".equals(message))
                reason = "configuration_parameter_type";
            else if ("Read destination refused".equals(message))
                reason = "read_destination_refused";
            else if ("Duplicate Apple shelf identity".equals(message))
                reason = "duplicate_shelf_identity";
            else if ("Apple acquisition candidates exceed bounded budget".equals(message))
                reason = "acquisition_candidate_overflow";
            else if ("Invalid account vault".equals(message)) reason = "account_vault_invalid";
            result.put("failure_reason", reason);
        }
        return result;
    }

    AccountClient(Context c) throws Exception {
        this(c, null);
    }

    AccountClient(Context c, Gateway g) throws Exception {
        store = new SessionStore(c);
        cookies = store.load().optString("cookies");
        gateway = g;
    }

    static synchronized AccountClient shared(Context c) throws Exception {
        String current = new SessionStore(c).load().optString("cookies");
        if (shared == null || !shared.cookies.equals(current)) shared = new AccountClient(c);
        return shared;
    }

    static boolean allowed(String address, String method) {
        try {
            URI u = new URI(address);
            return "GET".equals(method)
                    && "https".equals(u.getScheme())
                    && "tv.apple.com".equals(u.getHost())
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && u.getUserInfo() == null
                    && u.getFragment() == null
                    && (u.getPath().equals("/in")
                            || u.getPath().equals(CONFIG)
                            || u.getPath().equals(SHELF)
                            || u.getPath()
                                    .matches(
                                            "/api/uts/v3/(?:episodes|movies)/umc\\.cmc\\.[a-z0-9]{10,64}")
                            || u.getPath()
                                    .matches(
                                            "/api/uts/v3/shows/umc\\.cmc\\.[a-z0-9]{10,64}/episodes")
                            || u.getPath()
                                    .matches(
                                            "/api/uts/v3/contents/umc\\.cmc\\.[a-z0-9]{10,64}/personalized-flags"));
        } catch (Exception e) {
            return false;
        }
    }

    static String cookie(String header, String key) {
        if (header != null)
            for (String pair : header.split(";")) {
                int equal = pair.indexOf('=');
                if (equal > 0 && pair.substring(0, equal).trim().equals(key))
                    return pair.substring(equal + 1).trim();
            }
        return "";
    }

    static boolean signedIn(JSONObject data) {
        JSONObject user = data.optJSONObject("userProps");
        return user != null && Boolean.TRUE.equals(user.opt("activeUser"));
    }

    static String mergeCookies(String original, List<String> updates) {
        Map<String, String> map = new LinkedHashMap<>();
        if (original != null)
            for (String p : original.split(";")) {
                int i = p.indexOf('=');
                if (i > 0) map.put(p.substring(0, i).trim(), p.substring(i + 1).trim());
            }
        if (updates != null)
            for (String update : updates) {
                String[] parts = update.split(";");
                boolean safe = true, expired = false;
                for (int i = 1; i < parts.length; i++) {
                    String attr = parts[i].trim().toLowerCase(java.util.Locale.US);
                    if (attr.startsWith("domain=")) {
                        String host = attr.substring(7).replaceFirst("^\\.", "");
                        safe &= host.equals("apple.com") || host.equals("tv.apple.com");
                    }
                    expired |= attr.equals("max-age=0");
                }
                int i = parts[0].indexOf('=');
                if (safe && i > 0) {
                    String k = parts[0].substring(0, i).trim(),
                            v = parts[0].substring(i + 1).trim();
                    if (k.matches("[A-Za-z0-9_.-]{1,128}")
                            && !v.contains("\r")
                            && !v.contains("\n")) {
                        if (expired || v.isEmpty()) map.remove(k);
                        else map.put(k, v);
                    }
                }
            }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (result.length() > 0) result.append("; ");
            result.append(e.getKey()).append('=').append(e.getValue());
        }
        return result.toString();
    }

    String get(String path, boolean authenticated) throws Exception {
        String address = ORIGIN + path;
        if (!allowed(address, "GET")) throw new SecurityException("Read destination refused");
        if (authenticated && cookie(cookies, "media-user-token").isEmpty())
            throw new IllegalStateException("sign_in_required");
        if (readDeadline > 0
                && (android.os.SystemClock.elapsedRealtime() >= readDeadline
                        || ++readRequests > 12))
            throw new java.io.IOException("Apple metadata read budget exhausted");
        boolean eventRead =
                authenticated && new URI(address).getPath().endsWith("/personalized-flags");
        if (eventRead) serverClockOffset = Double.NaN;
        if (gateway != null) {
            requests++;
            String value = gateway.get(path, authenticated);
            bytes += value.getBytes(StandardCharsets.UTF_8).length;
            return value;
        }
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("GET");
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setRequestProperty("User-Agent", AGENT);
        c.setRequestProperty("Accept", path.equals("/in") ? "text/html" : "application/json");
        if (authenticated) {
            if (cookie(cookies, "media-user-token").isEmpty())
                throw new IllegalStateException("sign_in_required");
            c.setRequestProperty("Cookie", cookies);
            c.setRequestProperty("media-user-token", cookie(cookies, "media-user-token"));
            c.setRequestProperty("Authorization", "Bearer " + developerToken);
            c.setRequestProperty("Origin", ORIGIN);
            c.setRequestProperty("Referer", ORIGIN + "/");
        }
        double sent = System.currentTimeMillis() / 1000.0;
        long began = android.os.SystemClock.elapsedRealtime();
        requests++;
        try {
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new IllegalStateException("sign_in_required");
            if (code != 200) throw new IllegalStateException("Account GET HTTP " + code);
            if (eventRead) {
                serverClockAt = System.currentTimeMillis() / 1000.0;
                serverClockOffset =
                        clockSample(
                                c.getHeaderFieldDate("Date", 0) / 1000.0,
                                c.getHeaderField("Age") == null
                                        ? 0
                                        : c.getHeaderFieldLong("Age", -1),
                                sent,
                                serverClockAt,
                                (android.os.SystemClock.elapsedRealtime() - began) / 1000.0);
            }
            if (authenticated) {
                java.util.ArrayList<String> values = new java.util.ArrayList<>();
                for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet())
                    if ("Set-Cookie".equalsIgnoreCase(h.getKey())) values.addAll(h.getValue());
                String merged = mergeCookies(cookies, values);
                if (!merged.equals(cookies)) {
                    store.rotateCookies(cookies, merged);
                    cookies = merged;
                }
            }
            try (InputStream in = c.getInputStream();
                    ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (readDeadline > 0
                            && android.os.SystemClock.elapsedRealtime() >= readDeadline)
                        throw new java.io.IOException("Apple metadata read budget exhausted");
                    bytes += n;
                    if (out.size() + n > 4 * 1024 * 1024)
                        throw new IllegalStateException("Response exceeded bounded read");
                    out.write(chunk, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    static String query(JSONObject parameters) throws Exception {
        StringBuilder b = new StringBuilder("?");
        java.util.Iterator<String> keys = parameters.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            Object value = parameters.get(k);
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)
                    || k.length() > 80) throw new SecurityException("Invalid account parameter");
            if (b.length() > 1) b.append('&');
            b.append(URLEncoder.encode(k, "UTF-8"))
                    .append('=')
                    .append(URLEncoder.encode(String.valueOf(value), "UTF-8"));
        }
        return b.toString();
    }

    void configure() throws Exception {
        if (cookie(cookies, "media-user-token").isEmpty())
            throw new IllegalStateException("sign_in_required");
        if (parameters == null || System.currentTimeMillis() - configuredAt > 3600000) {
            String page = get("/in", false);
            Matcher token =
                    Pattern.compile(
                                    "eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}")
                            .matcher(page);
            if (!token.find())
                throw new IllegalStateException("Apple web configuration unavailable");
            developerToken = token.group();
            JSONObject defaults =
                    new JSONObject()
                            .put("caller", "web")
                            .put("locale", "en-US")
                            .put("pfm", "web")
                            .put("sf", "143467")
                            .put("v", "90");
            JSONObject conf =
                    new JSONObject(get(CONFIG + query(defaults), true)).getJSONObject("data");
            if (!signedIn(conf)) throw new IllegalStateException("sign_in_required");
            JSONObject required =
                    conf.getJSONObject("applicationProps")
                            .getJSONObject("requiredParamsMap")
                            .getJSONObject("Default");
            java.util.Iterator<String> keys = required.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                defaults.put(key, required.get(key));
            }
            parameters = defaults;
            configuredAt = System.currentTimeMillis();
        }
    }

    static boolean publicId(String id) {
        return id != null && id.matches("umc\\.cmc\\.[a-z0-9]{10,64}");
    }

    static String contentId(JSONObject meta) {
        return meta.optString("movie_id", meta.optString("episode_id"));
    }

    static boolean durationHint(JSONObject meta, double hint) {
        double duration = meta.optDouble("duration");
        return hint <= 0
                || Double.isFinite(duration)
                        && (Math.abs(duration - hint) <= 1
                                || "movie".equals(meta.optString("media_type"))
                                        && hint >= duration - 1
                                        && hint <= duration + 900);
    }

    static JSONObject movieIdentity(JSONObject item, JSONObject detail) throws Exception {
        JSONObject content = detail.getJSONObject("data").getJSONObject("content"),
                playable = item.getJSONObject("playable");
        String id = item.optString("id");
        double duration = playable.optDouble("duration"),
                released = content.optDouble("releaseDate");
        JSONObject checks =
                new JSONObject()
                        .put("movie_id_valid", publicId(id))
                        .put("detail_id_matches", id.equals(content.optString("id")))
                        .put("playable_id_matches", id.equals(playable.optString("canonicalId")));
        if (!publicId(id)
                || !id.equals(content.optString("id"))
                || !id.equals(playable.optString("canonicalId"))
                || !"Movie".equals(item.optString("type"))
                || !"Movie".equals(content.optString("type")))
            throw new ValidationFailure("canonical_movie_conflict", checks);
        Object title = content.opt("title");
        if (!(title instanceof String)
                || ((String) title).trim().isEmpty()
                || !((String) title).trim().equals(item.optString("title").trim())
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || !Double.isFinite(released))
            throw new ValidationFailure("movie_metadata_invalid", checks);
        java.util.Calendar calendar =
                java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis((long) released);
        int year = calendar.get(java.util.Calendar.YEAR);
        if (year < 1888 || year > 2100) throw new ValidationFailure("movie_year_invalid", checks);
        return new JSONObject()
                .put("media_type", "movie")
                .put("movie_id", id)
                .put("title", ((String) title).trim())
                .put("year", year)
                .put("duration", duration)
                .put("expected_external_id", playable.optString("externalId"));
    }

    static JSONObject identity(JSONObject item, JSONObject detail) throws Exception {
        if ("Movie".equals(item.optString("type"))) return movieIdentity(item, detail);
        JSONObject content = detail.getJSONObject("data").getJSONObject("content"),
                playable = item.getJSONObject("playable");
        String id = item.optString("id"), series = content.optString("showId");
        int season = content.optInt("seasonNumber"), episode = content.optInt("episodeNumber");
        double duration = playable.optDouble("duration");
        JSONObject checks =
                new JSONObject()
                        .put("episode_id_valid", publicId(id))
                        .put("detail_id_matches", id.equals(content.optString("id")))
                        .put("playable_id_matches", id.equals(playable.optString("canonicalId")))
                        .put("series_id_valid", publicId(series))
                        .put(
                                "episode_types_match",
                                "Episode".equals(item.optString("type"))
                                        && "Episode".equals(content.optString("type")))
                        .put("shelf_season", item.optInt("seasonNumber"))
                        .put("shelf_episode", item.optInt("episodeNumber"))
                        .put("detail_season", season)
                        .put("detail_episode", episode);
        if (!publicId(id)
                || !id.equals(content.optString("id"))
                || !id.equals(playable.optString("canonicalId"))
                || !publicId(series)
                || !"Episode".equals(item.optString("type"))
                || !"Episode".equals(content.optString("type")))
            throw new ValidationFailure("canonical_episode_conflict", checks);
        if (season < 1
                || episode < 1
                || season != item.optInt("seasonNumber")
                || episode != item.optInt("episodeNumber")
                || content.optDouble("fractionalEpisodeNumber", episode) != episode) {
            double fractional = content.optDouble("fractionalEpisodeNumber", episode);
            if (Double.isFinite(fractional)) checks.put("detail_fractional_episode", fractional);
            throw new ValidationFailure("episode_numbering_conflict", checks);
        }
        if (!Double.isFinite(duration) || duration <= 0 || duration > 86400)
            throw new ValidationFailure("episode_runtime_invalid", checks);
        if (item.optString("showTitle").trim().isEmpty()
                || content.optString("title").trim().isEmpty())
            throw new ValidationFailure("episode_title_missing", checks);
        return new JSONObject()
                .put("episode_id", id)
                .put("series_id", series)
                .put("series_name", item.getString("showTitle"))
                .put("episode_name", content.getString("title"))
                .put("season", season)
                .put("episode", episode)
                .put("duration", duration)
                .put("expected_external_id", playable.optString("externalId"));
    }

    static JSONObject event(JSONObject identity, JSONObject response, double at) throws Exception {
        JSONObject event =
                response.getJSONObject("data")
                        .getJSONObject("contentPersonalizedInfo")
                        .getJSONObject("lastPlayEvent");
        String expected = identity.optString("expected_external_id"),
                actual = event.optString("externalPlayableId");
        double duration = event.optDouble("contentMediaLengthInSeconds"),
                assetDuration = event.optDouble("mediaLengthInSeconds"),
                asset = event.optDouble("playCursorInSeconds"),
                content = event.optDouble("contentPlayCursorInSeconds"),
                occurred = event.optDouble("occurredAt") / 1000;
        JSONObject checks =
                new JSONObject()
                        .put("expected_asset_present", !expected.isEmpty())
                        .put("event_asset_present", !actual.isEmpty())
                        .put("asset_id_matches", expected.equals(actual))
                        .put(
                                "content_duration_matches",
                                Double.isFinite(duration)
                                        && Math.abs(duration - identity.optDouble("duration"))
                                                <= 1);
        for (String key :
                new String[] {
                    "duration",
                    "asset_duration",
                    "asset_position",
                    "content_position",
                    "expected_duration",
                    "event_age_seconds"
                }) {
            double value =
                    key.equals("duration")
                            ? duration
                            : key.equals("asset_duration")
                                    ? assetDuration
                                    : key.equals("asset_position")
                                            ? asset
                                            : key.equals("content_position")
                                                    ? content
                                                    : key.equals("expected_duration")
                                                            ? identity.optDouble("duration")
                                                            : at - occurred;
            if (Double.isFinite(value)) checks.put(key, value);
        }
        if (expected.isEmpty() || !expected.equals(actual))
            throw new ValidationFailure("event_asset_conflict", checks);
        if (!Double.isFinite(duration)
                || Math.abs(duration - identity.optDouble("duration")) > 1
                || duration <= 0)
            throw new ValidationFailure("event_content_runtime_conflict", checks);
        if (!Double.isFinite(assetDuration)
                || assetDuration < duration - 1
                || assetDuration > duration + 900)
            throw new ValidationFailure("event_asset_runtime_conflict", checks);
        if (!Double.isFinite(occurred) || occurred <= 0 || occurred > at + 2)
            throw new ValidationFailure("event_timestamp_conflict", checks);
        // A bound zero-start event identifies an asset, but cannot establish an
        // offset before promos have played. Never manufacture a content cursor.
        boolean missingContent =
                !event.has("contentPlayCursorInSeconds")
                        || event.isNull("contentPlayCursorInSeconds");
        if (asset == 0 && (missingContent || content == 0) && !event.optBoolean("isDone")) {
            JSONObject result = new JSONObject(identity.toString());
            result.remove("expected_external_id");
            if ("movie".equals(identity.optString("media_type"))) result.put("duration", duration);
            return result.put("bookmark", 0)
                    .put("asset_duration", assetDuration)
                    .put("content_cursor_pending", true)
                    .put("engaged_at", occurred)
                    .put("account_read_at", at)
                    .put("account_event_bound", true)
                    .put("reader_package", "dev.watchsync.shield")
                    .put("account_completed", false);
        }
        if (!Double.isFinite(asset)
                || !Double.isFinite(content)
                || asset < 0
                || content < 0
                || asset > assetDuration + 1
                || content > duration + 1
                || asset - content < -1
                || asset - content > 900)
            throw new ValidationFailure("event_cursor_conflict", checks);
        JSONObject result = new JSONObject(identity.toString());
        result.remove("expected_external_id");
        if ("movie".equals(identity.optString("media_type"))) result.put("duration", duration);
        return result.put("bookmark", asset)
                .put("content_bookmark", content)
                .put("asset_duration", assetDuration)
                .put("clock_offset", asset - content)
                .put("engaged_at", occurred)
                .put("account_read_at", at)
                .put("account_event_bound", true)
                .put("reader_package", "dev.watchsync.shield")
                .put("account_completed", event.optBoolean("isDone"));
    }

    static JSONArray candidates(JSONArray items, String known, double duration) throws Exception {
        LinkedHashMap<String, JSONObject> found = new LinkedHashMap<>();
        if (items != null)
            for (int i = 0; i < Math.min(items.length(), 40); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null
                        || !("Episode".equals(item.optString("type"))
                                || "Movie".equals(item.optString("type"))
                                        && !item.has("seasonNumber")
                                        && !item.has("episodeNumber"))
                        || !("Continue".equals(item.optString("context"))
                                || "NextEpisode".equals(item.optString("context"))
                                || "Episode".equals(item.optString("type"))
                                        && ("NewSeason".equals(item.optString("context"))
                                                || "NextSeason".equals(item.optString("context"))
                                                || "NewEpisode".equals(item.optString("context"))))
                        || !publicId(item.optString("id"))
                        || "Episode".equals(item.optString("type"))
                                && (item.optInt("seasonNumber") < 1
                                        || item.optInt("episodeNumber") < 1)) continue;
                JSONObject playable = item.optJSONObject("playable");
                if (playable == null
                        || !item.optString("id").equals(playable.optString("canonicalId"))
                        || !Double.isFinite(playable.optDouble("duration"))
                        || playable.optDouble("duration") <= 0) continue;
                if (publicId(known) && !known.equals(item.optString("id"))) continue;
                if (!durationHint(
                        new JSONObject()
                                .put("duration", playable.optDouble("duration"))
                                .put(
                                        "media_type",
                                        "Movie".equals(item.optString("type"))
                                                ? "movie"
                                                : "episode"),
                        duration)) continue;
                String id = item.getString("id");
                JSONObject prior = found.get(id);
                if (prior != null) {
                    JSONObject old = prior.getJSONObject("playable");
                    if (!prior.optString("type").equals(item.optString("type"))
                            || !prior.optString("title").equals(item.optString("title"))
                            || prior.optInt("seasonNumber") != item.optInt("seasonNumber")
                            || prior.optInt("episodeNumber") != item.optInt("episodeNumber")
                            || !prior.optString("showTitle").equals(item.optString("showTitle"))
                            || Math.abs(old.optDouble("duration") - playable.optDouble("duration"))
                                    > .001
                            || !old.optString("externalId")
                                    .equals(playable.optString("externalId")))
                        throw new SecurityException("Duplicate Apple shelf identity");
                    if (prior.optLong("timestamp") >= item.optLong("timestamp")) continue;
                }
                found.put(id, item);
            }
        if (found.size() > 3)
            throw new SecurityException("Apple acquisition candidates exceed bounded budget");
        java.util.ArrayList<JSONObject> sorted = new java.util.ArrayList<>(found.values());
        java.util.Collections.sort(
                sorted, (a, b) -> Long.compare(b.optLong("timestamp"), a.optLong("timestamp")));
        return new JSONArray(sorted);
    }

    static double clockSample(double date, long age, double sent, double received, double elapsed) {
        double offset = date + .5 - (sent + received) / 2;
        return Double.isFinite(date)
                        && date > 0
                        && age == 0
                        && Double.isFinite(sent)
                        && Double.isFinite(received)
                        && Double.isFinite(elapsed)
                        && elapsed >= 0
                        && elapsed <= 2
                        && received >= sent
                        && Math.abs(received - sent - elapsed) <= .2
                        && Math.abs(offset) <= 300
                ? offset
                : Double.NaN;
    }

    static JSONObject clockedEvent(JSONObject identity, JSONObject response, double at)
            throws Exception {
        JSONObject sample = response.optJSONObject("_watchsync_clock");
        double offset = sample == null ? Double.NaN : sample.optDouble("offset"),
                measured = sample == null ? Double.NaN : sample.optDouble("at");
        if (!Double.isFinite(offset)
                || Math.abs(offset) > 300
                || !Double.isFinite(measured)
                || at - measured < -2
                || at - measured > 30) return event(identity, response, at);
        JSONObject normalized = new JSONObject(response.toString()),
                e =
                        normalized
                                .getJSONObject("data")
                                .getJSONObject("contentPersonalizedInfo")
                                .getJSONObject("lastPlayEvent");
        double raw = e.optDouble("occurredAt") / 1000;
        if (!Double.isFinite(raw) || raw <= 0)
            throw new ValidationFailure("event_timestamp_conflict", new JSONObject());
        e.put("occurredAt", (raw - offset) * 1000);
        return event(identity, normalized, at)
                .put("source_event_at", raw)
                .put("server_clock_offset_seconds", offset)
                .put("server_clock_measured_at", measured)
                .put("event_time_basis", "https_response_date");
    }

    JSONObject flags(String id) throws Exception {
        stage = "event";
        JSONObject flags =
                new JSONObject(
                        get(
                                "/api/uts/v3/contents/"
                                        + id
                                        + "/personalized-flags"
                                        + query(parameters),
                                true));
        flags.remove("_watchsync_clock");
        if (Double.isFinite(serverClockOffset))
            flags.put(
                    "_watchsync_clock",
                    new JSONObject().put("offset", serverClockOffset).put("at", serverClockAt));
        return flags;
    }

    JSONObject freshIdentity(JSONObject item) throws Exception {
        stage = "content";
        return identity(
                item,
                new JSONObject(
                        get(
                                "/api/uts/v3/"
                                        + ("Movie".equals(item.optString("type"))
                                                ? "movies/"
                                                : "episodes/")
                                        + item.getString("id")
                                        + query(parameters),
                                true)));
    }

    void remember(JSONObject meta) {
        if (identities.size() >= 32 && !identities.containsKey(contentId(meta)))
            identities.remove(identities.keySet().iterator().next());
        identities.put(contentId(meta), meta);
    }

    static JSONObject uniquePlayable(JSONObject playables, String id) {
        if (playables == null) return null;
        JSONObject found = null;
        java.util.Iterator<String> keys = playables.keys();
        while (keys.hasNext()) {
            JSONObject value = playables.optJSONObject(keys.next());
            if (value == null || !id.equals(value.optString("canonicalId"))) continue;
            if (found != null
                    || !"Vod".equals(value.optString("type"))
                    || value.optString("externalId").isEmpty()) return null;
            found = value;
        }
        return found;
    }

    JSONObject freshKnown(String id, String type, double duration) throws Exception {
        stage = "known_content";
        JSONObject detail =
                new JSONObject(
                        get(
                                "/api/uts/v3/"
                                        + ("movie".equals(type) ? "movies/" : "episodes/")
                                        + id
                                        + query(parameters),
                                true));
        JSONObject data = detail.getJSONObject("data"),
                content = data.getJSONObject("content"),
                playable = uniquePlayable(data.optJSONObject("playables"), id);
        if (playable == null
                || !durationHint(
                        new JSONObject()
                                .put("duration", playable.optDouble("duration"))
                                .put("media_type", type),
                        duration))
            throw new ValidationFailure("known_playable_conflict", new JSONObject());
        JSONObject item =
                new JSONObject(content.toString())
                        .put("id", id)
                        .put("type", "movie".equals(type) ? "Movie" : "Episode")
                        .put("playable", playable);
        return identity(item, detail);
    }

    /** A prior local identity nominates one numbered successor; its event is still required. */
    JSONObject successor(JSONArray shelf, String known, double duration) throws Exception {
        JSONArray priors = candidates(shelf, known, 0);
        if (!publicId(known)
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || priors.length() != 1) return null;
        JSONObject prior = priors.getJSONObject(0);
        if (!"Episode".equals(prior.optString("type"))
                || durationHint(prior.getJSONObject("playable"), duration)) return null;
        JSONObject before = freshIdentity(prior);
        stage = "successor_catalog";
        JSONObject data =
                new JSONObject(
                                get(
                                        "/api/uts/v3/shows/"
                                                + before.getString("series_id")
                                                + "/episodes"
                                                + query(parameters),
                                        true))
                        .getJSONObject("data");
        return numberedSuccessor(before, data, duration);
    }

    static JSONObject numberedSuccessor(JSONObject before, JSONObject data, double duration)
            throws Exception {
        JSONArray episodes = data.optJSONArray("episodes");
        JSONObject playables = data.optJSONObject("playables"), found = null;
        if (episodes == null || episodes.length() > 40 || playables == null) return null;
        java.util.HashSet<String> ids = new java.util.HashSet<>(),
                numbers = new java.util.HashSet<>();
        boolean priorListed = false;
        int season = before.optInt("season"), priorNumber = before.optInt("episode");
        for (int i = 0; i < episodes.length(); i++) {
            JSONObject row = episodes.getJSONObject(i);
            String id = row.optString("id"),
                    number = row.optInt("seasonNumber") + ":" + row.optInt("episodeNumber");
            if (!publicId(id)
                    || !"Episode".equals(row.optString("type"))
                    || !before.optString("series_id").equals(row.optString("showId"))
                    || row.optInt("seasonNumber") < 1
                    || row.optInt("episodeNumber") < 1
                    || row.optDouble("fractionalEpisodeNumber", row.optInt("episodeNumber"))
                            != row.optInt("episodeNumber")
                    || !ids.add(id)
                    || !numbers.add(number)) return null;
            if (id.equals(before.optString("episode_id"))) {
                if (row.optInt("seasonNumber") != season
                        || row.optInt("episodeNumber") != priorNumber) return null;
                priorListed = true;
            }
            if (row.optInt("seasonNumber") == season
                    && row.optInt("episodeNumber") == priorNumber + 1) found = row;
        }
        if (!priorListed || found == null) return null;
        JSONObject playable = uniquePlayable(playables, found.getString("id"));
        if (playable == null || !durationHint(playable, duration)) return null;
        return new JSONObject(found.toString())
                .put("context", "NextEpisode")
                .put("playable", playable);
    }

    static boolean cachedAgrees(JSONObject meta, JSONObject item) {
        JSONObject p = item.optJSONObject("playable");
        return p != null
                && contentId(meta).equals(item.optString("id"))
                && ("movie".equals(meta.optString("media_type"))
                        ? "Movie".equals(item.optString("type"))
                                && meta.optString("title").equals(item.optString("title"))
                        : "Episode".equals(item.optString("type"))
                                && meta.optInt("season") == item.optInt("seasonNumber")
                                && meta.optInt("episode") == item.optInt("episodeNumber")
                                && meta.optString("series_name")
                                        .equals(item.optString("showTitle")))
                && Math.abs(meta.optDouble("duration") - p.optDouble("duration")) <= 1
                && meta.optString("expected_external_id").equals(p.optString("externalId"));
    }

    static boolean hasEvent(JSONObject flags) {
        JSONObject data = flags.optJSONObject("data"),
                personal = data == null ? null : data.optJSONObject("contentPersonalizedInfo");
        return personal != null && personal.optJSONObject("lastPlayEvent") != null;
    }

    static JSONObject rejection(Exception error, String stage) throws Exception {
        JSONObject f = failure(error, stage);
        JSONObject r =
                new JSONObject().put("stage", stage).put("reason", f.optString("failure_reason"));
        if (f.has("validation")) r.put("validation", f.getJSONObject("validation"));
        return r;
    }

    JSONObject result(JSONArray rows, JSONArray rejected, int revalidations) throws Exception {
        boolean failed = rows.length() == 0 && rejected.length() > 0;
        JSONObject out =
                new JSONObject()
                        .put("phase", failed ? "read_failed" : "account_metadata")
                        .put(
                                "message",
                                failed
                                        ? "Apple candidate validation failed; only validation codes"
                                                + " are logged."
                                        : "Apple playback metadata read; Shield must verify the"
                                                + " live clock before tracking.")
                        .put("native_metadata", rows)
                        .put("candidate_rejections", rejected)
                        .put("cache_revalidations", revalidations)
                        .put("http_requests_this_process", requests)
                        .put("response_body_bytes_this_process", bytes)
                        .put("device_current_playback_verified", false);
        if (rows.length() == 0 && discovery != null) out.put("discovery", discovery);
        if (failed)
            out.put(
                    "failure_reason",
                    rejected.getJSONObject(rejected.length() - 1).getString("reason"));
        return out;
    }

    synchronized JSONObject readTracking(
            String known, double duration, String predecessor, String knownType) throws Exception {
        readDeadline = android.os.SystemClock.elapsedRealtime() + 25000;
        readRequests = 0;
        try {
            return readCandidates(known, duration, predecessor, knownType);
        } catch (SecurityException e) {
            parameters = null;
            configuredAt = 0;
            throw e;
        } finally {
            readDeadline = 0;
        }
    }

    JSONObject readCandidates(String known, double duration, String predecessor, String knownType)
            throws Exception {
        discovery = null;
        stage = "configuration";
        configure();
        JSONArray rows = new JSONArray(), rejected = new JSONArray();
        int revalidations = 0;
        JSONObject cached = publicId(known) ? identities.get(known) : null, retryFlags = null;
        boolean typedKnown =
                publicId(known) && ("episode".equals(knownType) || "movie".equals(knownType));
        boolean reused = cached != null;
        double retryAt = 0;
        if (typedKnown
                && (cached == null
                        || !durationHint(cached, duration)
                        || !knownType.equals(cached.optString("media_type", "episode")))) {
            try {
                cached = freshKnown(known, knownType, duration);
                reused = false;
            } catch (ValidationFailure | org.json.JSONException e) {
                identities.remove(known);
                rejected.put(rejection(e, stage));
                return result(rows, rejected, 0);
            }
        }
        if (cached != null && durationHint(cached, duration)) {
            stage = "known_event";
            retryFlags = flags(known);
            retryAt = System.currentTimeMillis() / 1000.0;
            try {
                rows.put(clockedEvent(cached, retryFlags, retryAt));
                remember(cached);
                return result(rows, rejected, 0);
            } catch (ValidationFailure | org.json.JSONException e) {
                identities.remove(known);
                rejected.put(rejection(e, stage));
                revalidations = 1;
                if (typedKnown) {
                    if (reused)
                        try {
                            JSONObject refreshed = freshKnown(known, knownType, duration);
                            rows.put(clockedEvent(refreshed, retryFlags, retryAt));
                            remember(refreshed);
                        } catch (ValidationFailure | org.json.JSONException invalid) {
                            rejected.put(rejection(invalid, stage));
                        }
                    return result(rows, rejected, reused ? 1 : 0);
                }
            }
        }
        stage = "shelf";
        JSONObject shelf = new JSONObject(get(SHELF + query(parameters), true)),
                data = shelf.optJSONObject("data"),
                s = data == null ? null : data.optJSONObject("shelf");
        JSONArray shelfItems = s == null ? null : s.optJSONArray("items");
        discovery = discoverySummary(shelfItems, known, duration);
        discovery.put("predecessor_hint_supplied", publicId(predecessor));
        JSONArray items = candidates(shelfItems, known, duration);
        if (items.length() == 0 && !publicId(known) && publicId(predecessor)) {
            JSONObject next = successor(shelfItems, predecessor, duration);
            if (next != null) items.put(next);
        }
        discovery.put("selected_candidates", items.length());
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            String id = item.getString("id");
            JSONObject meta = identities.get(id);
            if (meta != null && !cachedAgrees(meta, item)) {
                identities.remove(id);
                meta = null;
                revalidations++;
            }
            boolean reusedItem = meta != null;
            try {
                if (meta == null) meta = freshIdentity(item);
                JSONObject personal =
                        id.equals(known) && retryFlags != null ? retryFlags : flags(id);
                double at =
                        id.equals(known) && retryFlags != null
                                ? retryAt
                                : System.currentTimeMillis() / 1000.0;
                if (!hasEvent(personal)) continue;
                JSONObject row;
                stage = "event";
                try {
                    row = clockedEvent(meta, personal, at);
                } catch (ValidationFailure e) {
                    if (!reusedItem || revalidations >= 1) throw e;
                    identities.remove(id);
                    rejected.put(rejection(e, stage));
                    revalidations++;
                    meta = freshIdentity(item);
                    stage = "event";
                    row = clockedEvent(meta, personal, at);
                }
                // A rejected first event must never poison the long-lived identity cache.
                remember(meta);
                rows.put(row);
            } catch (ValidationFailure | org.json.JSONException e) {
                identities.remove(id);
                rejected.put(rejection(e, stage));
            }
        }
        return result(rows, rejected, revalidations);
    }

    /** Bounded private diagnostics for empty discovery; never supplies playback identity. */
    static JSONObject discoverySummary(JSONArray items, String known, double duration)
            throws Exception {
        JSONArray summary = new JSONArray();
        for (int i = 0; items != null && i < Math.min(items.length(), 40); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || !publicId(item.optString("id"))) continue;
            JSONObject row = new JSONObject();
            for (String key :
                    new String[] {
                        "id",
                        "type",
                        "context",
                        "title",
                        "showTitle",
                        "seasonNumber",
                        "episodeNumber"
                    }) {
                Object value = item.opt(key);
                if (value instanceof Number
                        || value instanceof String && ((String) value).length() <= 200)
                    row.put(key, value);
            }
            JSONObject playable = item.optJSONObject("playable");
            if (playable != null && Double.isFinite(playable.optDouble("duration")))
                row.put("duration", playable.optDouble("duration"));
            summary.put(row);
        }
        return new JSONObject()
                .put("expected_duration", duration)
                .put("known_id_supplied", publicId(known))
                .put("shelf_items", items == null ? 0 : items.length())
                .put("items", summary);
    }
}
