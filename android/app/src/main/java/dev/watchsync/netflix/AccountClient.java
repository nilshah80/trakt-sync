package dev.watchsync.netflix;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/**
 * Fixed Netflix account-read operations only. No playback, ratings, history writes or Trakt API.
 */
final class AccountClient {
    static final String ORIGIN = "https://www.netflix.com", VIEWED = "/settings/viewed";
    static final String AGENT =
            "Mozilla/5.0 (X11; Linux aarch64) AppleWebKit/537.36 (KHTML, like Gecko)"
                    + " Chrome/156.0.0.0 Safari/537.36";
    static final int RESPONSE_LIMIT = 4_000_000;
    final Context context;
    final SessionStore store;
    JSONObject session;
    String expectedCookies;
    int requests;
    long bytes;
    final long deadline = android.os.SystemClock.elapsedRealtime() + 35000;

    static final class Failure extends Exception {
        final String phase;

        Failure(String phase, String safeMessage) {
            super(safeMessage);
            this.phase = phase;
        }
    }

    static final class Reply {
        final int code;
        final String body, path;

        Reply(int code, String body, String path) {
            this.code = code;
            this.body = body;
            this.path = path;
        }
    }

    AccountClient(Context c) throws Exception {
        context = c;
        store = new SessionStore(c);
        session = store.load();
        expectedCookies = session.optString("cookies");
    }

    void persist() throws Exception {
        store.update(expectedCookies, session);
        expectedCookies = session.optString("cookies");
    }

    static String encode(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8");
    }

    static boolean allowed(String url, String method, String body) {
        try {
            URI u = new URI(url);
            if (!"https".equals(u.getScheme())
                    || !"www.netflix.com".equals(u.getHost())
                    || u.getUserInfo() != null
                    || (u.getPort() != -1 && u.getPort() != 443)
                    || u.getFragment() != null) return false;
            String p = u.getPath();
            if ("GET".equals(method) && body == null) {
                return (p.equals(VIEWED) || p.equals("/settings/viewed")) && u.getRawQuery() == null
                        || p.matches("/(nq/website/memberapi|api/shakti)/[A-Za-z0-9_.-]+/metadata")
                                && u.getRawQuery() != null
                                && u.getRawQuery().matches("languages=en-US&movieid=[0-9]+");
            }
            if (!"POST".equals(method)
                    || !p.equals("/api/aui/pathEvaluator/web/^2.0.0")
                    || body == null) return false;
            String q = u.getRawQuery();
            if (q == null
                    || !q.equals(
                            "method=call&callPath="
                                    + encode("[\"aui\",\"viewingActivity\",0,50]")
                                    + "&falcor_server=0.1.0")
                    || !body.startsWith("param=")) return false;
            JSONObject parameters =
                    new JSONObject(java.net.URLDecoder.decode(body.substring(6), "UTF-8"));
            return parameters.length() == 1
                    && parameters.opt("guid") instanceof String
                    && !parameters.getString("guid").isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    static String mergeCookies(String existing, List<String> updates) throws Exception {
        LinkedHashMap<String, String> jar = new LinkedHashMap<>();
        for (String pair : existing.split(";")) {
            int i = pair.indexOf('=');
            if (i > 0) jar.put(pair.substring(0, i).trim(), pair.substring(i + 1).trim());
        }
        if (updates != null)
            for (String raw : updates)
                for (HttpCookie c : HttpCookie.parse(raw)) {
                    String domain = c.getDomain();
                    if (domain != null
                            && !domain.equals("netflix.com")
                            && !domain.equals(".netflix.com")
                            && !domain.equals("www.netflix.com")) continue;
                    if (c.getPath() != null && !c.getPath().equals("/")) continue;
                    if (c.getMaxAge() == 0) jar.remove(c.getName());
                    else jar.put(c.getName(), c.getValue());
                }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (!e.getKey().matches("[A-Za-z0-9_!#$%&'*+.^`|~-]+")
                    || e.getValue().contains("\r")
                    || e.getValue().contains("\n")) continue;
            if (out.length() > 0) out.append("; ");
            out.append(e.getKey()).append('=').append(e.getValue());
        }
        return out.toString();
    }

    Reply request(String path, String body) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        long remaining = deadline - android.os.SystemClock.elapsedRealtime();
        if (remaining < 1000)
            throw new Failure(
                    "time_limit",
                    "This account read reached its time limit. No retry was scheduled.");
        String url = ORIGIN + path, method = body == null ? "GET" : "POST";
        if (!allowed(url, method, body))
            throw new SecurityException("Operation outside read-only allowlist");
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setRequestProperty("Pragma", "no-cache");
        c.setConnectTimeout((int) Math.min(6000, remaining));
        c.setReadTimeout((int) Math.min(9000, remaining));
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", session.optString("user_agent", AGENT));
        c.setRequestProperty("Accept", "application/json,text/html;q=0.9");
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
        c.setRequestProperty("Cookie", session.optString("cookies"));
        c.setRequestProperty("Origin", ORIGIN);
        c.setRequestProperty("Referer", ORIGIN + VIEWED);
        requests++;
        try {
            if (body != null) {
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setRequestProperty(
                        "x-netflix.request.routing",
                        "{\"path\":\"/nq/aui/endpoint/%5E1.0.0-web/pathEvaluator\",\"control_tag\":\"auinqweb\"}");
                c.setDoOutput(true);
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(b.length);
                try (java.io.OutputStream out = c.getOutputStream()) {
                    out.write(b);
                }
            }
            int code = c.getResponseCode();
            List<String> updates = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet())
                if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie"))
                    updates.addAll(e.getValue());
            if (!updates.isEmpty()) {
                session.put("cookies", mergeCookies(session.optString("cookies"), updates));
                persist();
            }
            if (code >= 300 && code < 400) {
                String location = c.getHeaderField("Location");
                if (location != null && location.contains("login"))
                    throw new Failure("sign_in_required", "Netflix asks you to sign in again.");
                throw new Failure(
                        "account_page_changed",
                        "Netflix redirected this account read. Open the sign-in screen to select"
                                + " your profile.");
            }
            if (code == 401 || code == 403)
                throw new Failure(
                        "sign_in_required",
                        "Netflix rejected the account session (HTTP "
                                + code
                                + "). Open sign-in to check it.");
            if (code == 429)
                throw new Failure(
                        "rate_limited",
                        "Netflix asked us to wait. No automatic retry is scheduled.");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream raw = code < 400 ? c.getInputStream() : c.getErrorStream();
            if (raw != null)
                try (InputStream in = raw) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (Thread.currentThread().isInterrupted())
                            throw new InterruptedException();
                        if (android.os.SystemClock.elapsedRealtime() >= deadline)
                            throw new Failure(
                                    "time_limit", "Netflix metadata read time limit reached.");
                        if (out.size() + n > RESPONSE_LIMIT)
                            throw new Failure(
                                    "response_limit",
                                    "Netflix response exceeded the diagnostic limit.");
                        out.write(buf, 0, n);
                    }
                }
            bytes += out.size();
            return new Reply(code, new String(out.toByteArray(), StandardCharsets.UTF_8), path);
        } finally {
            c.disconnect();
        }
    }

    static String field(String html, String key) throws Exception {
        Matcher m =
                Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                        .matcher(html);
        if (!m.find()) return "";
        String value = m.group(1);
        Matcher hex = Pattern.compile("\\\\x([0-9A-Fa-f]{2})").matcher(value);
        StringBuffer decoded = new StringBuffer();
        while (hex.find())
            hex.appendReplacement(decoded, Matcher.quoteReplacement("\\u00" + hex.group(1)));
        hex.appendTail(decoded);
        return new JSONArray("[\"" + decoded + "\"]").getString(0);
    }

    static JSONObject parseSession(String html) throws Exception {
        JSONObject out = new JSONObject();
        String auth = field(html, "authURL"), build = field(html, "BUILD_IDENTIFIER");
        Matcher user =
                Pattern.compile("\"userInfo\"\\s*:\\s*\\{\\s*\"data\"\\s*:\\s*\\{").matcher(html);
        String data =
                user.find()
                        ? html.substring(user.end(), Math.min(html.length(), user.end() + 10000))
                        : "";
        String guid = field(data, "userGuid"), name = field(data, "name");
        if (!auth.isEmpty()) out.put("authUrl", auth);
        if (!build.isEmpty()) out.put("buildIdentifier", build);
        if (!guid.isEmpty()) out.put("userGuid", guid);
        if (!name.isEmpty()) out.put("profileName", name);
        return out;
    }

    JSONObject metadata(long id) throws Exception {
        ArrayList<String> bases = new ArrayList<>();
        bases.add("/nq/website/memberapi/release");
        String build = session.optString("buildIdentifier");
        if (build.matches("[A-Za-z0-9_.-]{1,160}")) {
            bases.add("/nq/website/memberapi/" + build);
            bases.add("/api/shakti/" + build);
        }
        bases.add("/api/shakti/mre");
        for (String base : bases) {
            Reply r = request(base + "/metadata?languages=en-US&movieid=" + id, null);
            if (r.code == 200) {
                try {
                    JSONObject video = new JSONObject(r.body).optJSONObject("video");
                    if (video != null && video.optLong("id") == id) return video;
                } catch (Exception ignored) {
                }
            }
            if (r.code == 412) break;
        }
        return null;
    }

    // A complete numbered season in this canonical response establishes its finale.
    // Missing/duplicate IDs or sequence gaps cannot supply a cross-season edge.
    static long seasonFinale(JSONArray episodes) {
        if (episodes == null || episodes.length() == 0 || episodes.length() > 1000) return 0;
        java.util.HashSet<Integer> numbers = new java.util.HashSet<>();
        java.util.HashSet<Long> ids = new java.util.HashSet<>();
        long finale = 0;
        for (int i = 0; i < episodes.length(); i++) {
            JSONObject episode = episodes.optJSONObject(i);
            if (episode == null) return 0;
            int number = episode.optInt("seq");
            long id = episode.optLong("id");
            if (number <= 0
                    || number > episodes.length()
                    || id <= 0
                    || !numbers.add(number)
                    || !ids.add(id)) return 0;
            if (number == episodes.length()) finale = id;
        }
        return finale;
    }

    static void episodeLink(JSONObject out, JSONObject video, int season, JSONObject episode)
            throws Exception {
        long series = video.optLong("id");
        if (series <= 0) return;
        out.put("metadata_series_id", series);
        if (video.optBoolean("hiddenEpisodeNumbers")) return;
        JSONArray seasons = video.optJSONArray("seasons");
        if (seasons == null || seasons.length() > 100) return;
        JSONObject previous = null, current = null;
        for (int i = 0; i < seasons.length(); i++) {
            JSONObject row = seasons.optJSONObject(i);
            if (row == null) return;
            if (row.optInt("seq") == season - 1) {
                if (previous != null) return;
                previous = row;
            }
            if (row.optInt("seq") == season) {
                if (current != null) return;
                current = row;
            }
        }
        if (current == null) return;
        JSONArray episodes = current.optJSONArray("episodes");
        if (seasonFinale(episodes) <= 0) return;
        long predecessor = 0;
        if (episode.optInt("seq") > 1) {
            for (int i = 0; i < episodes.length(); i++) {
                JSONObject row = episodes.getJSONObject(i);
                if (row.optInt("seq") == episode.optInt("seq") - 1) predecessor = row.optLong("id");
            }
        } else if (season > 1 && previous != null) {
            predecessor = seasonFinale(previous.optJSONArray("episodes"));
        }
        if (predecessor > 0 && predecessor != episode.optLong("id"))
            out.put("metadata_previous_episode_id", predecessor);
    }

    static JSONObject identify(JSONObject item, JSONObject video) throws Exception {
        long id = item.optLong("movieID");
        JSONObject out =
                new JSONObject()
                        .put("netflix_id", id)
                        .put("show", item.optString("seriesTitle"))
                        .put("episode_title", item.optString("episodeTitle"))
                        .put("title", item.optString("title"))
                        .put("account_activity_at", item.opt("date"))
                        .put("identity_source", "Netflix profile viewing activity")
                        .put("device_current_playback_verified", false);
        double bookmark = item.optDouble("bookmark", -1), duration = item.optDouble("duration", -1);
        out.put("history_bookmark_raw", bookmark).put("history_duration_raw", duration);
        if (video != null && "show".equals(video.optString("type"))) {
            JSONArray seasons = video.optJSONArray("seasons");
            JSONObject match = null;
            int season = 0, count = 0;
            if (seasons != null)
                for (int i = 0; i < seasons.length(); i++) {
                    JSONObject s = seasons.getJSONObject(i);
                    JSONArray eps = s.optJSONArray("episodes");
                    if (eps != null)
                        for (int k = 0; k < eps.length(); k++) {
                            JSONObject ep = eps.getJSONObject(k);
                            if (ep.optLong("id") == id) {
                                match = ep;
                                season = s.optInt("seq");
                                count++;
                            }
                        }
                }
            if (count == 1) {
                out.put("show", video.optString("title"))
                        .put("year", video.optInt("year"))
                        .put("season", season)
                        .put("episode", match.optInt("seq"))
                        .put("episode_title", match.optString("title"))
                        .put("hidden_episode_numbers", video.optBoolean("hiddenEpisodeNumbers"))
                        .put("metadata_exact_episode_id", true);
                episodeLink(out, video, season, match);
                double runtime = match.optDouble("runtime", -1);
                JSONObject mark = match.optJSONObject("bookmark");
                double offset = mark == null ? -1 : mark.optDouble("offset", -1);
                out.put("metadata_bookmark_raw", offset).put("metadata_duration_raw", runtime);
                if (offset >= 0 && runtime > 0) {
                    bookmark = offset;
                    duration = runtime;
                    out.put("progress_source", "metadata bookmark/runtime");
                }
            }
        } else if (video != null
                && "movie".equals(video.optString("type"))
                && video.optLong("id") == id) {
            out.put("title", video.optString("title"))
                    .put("year", video.optInt("year"))
                    .put("content_type", "movie")
                    .put("metadata_exact_movie_id", true);
            double runtime = video.optDouble("runtime", -1);
            JSONObject mark = video.optJSONObject("bookmark");
            double offset = mark == null ? -1 : mark.optDouble("offset", -1);
            out.put("metadata_bookmark_raw", offset).put("metadata_duration_raw", runtime);
            if (offset >= 0 && runtime > 0) {
                bookmark = offset;
                duration = runtime;
                out.put("progress_source", "metadata bookmark/runtime");
            }
        }
        if (Double.isFinite(bookmark) && Double.isFinite(duration) && bookmark >= 0 && duration > 0)
            out.put(
                    "account_progress_percent",
                    Math.floor(Math.min(100, 100 * bookmark / duration) * 100) / 100.0);
        return out;
    }

    static JSONObject knownCandidate(JSONObject meta, long id) throws Exception {
        if (meta == null || id <= 0) return null;
        JSONObject candidate =
                identify(
                        new JSONObject()
                                .put("movieID", id)
                                .put("seriesTitle", meta.optString("title"))
                                .put("title", meta.optString("title")),
                        meta);
        return candidate.optBoolean("metadata_exact_episode_id")
                        || candidate.optBoolean("metadata_exact_movie_id")
                ? candidate.put(
                        "identity_source",
                        "Netflix exact known title from the same fetched metadata")
                : null;
    }

    JSONObject read() throws Exception {
        return read(0);
    }

    JSONObject read(long knownId) throws Exception {
        if (session.optString("cookies").isEmpty())
            throw new Failure("sign_in_required", "Choose Sign in to Netflix first.");
        Reply page = request(VIEWED, null);
        if (page.code != 200)
            throw new Failure(
                    "account_unavailable", "Netflix account page returned HTTP " + page.code + ".");
        JSONObject parsed = parseSession(page.body);
        java.util.Iterator<String> keys = parsed.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            session.put(k, parsed.get(k));
        }
        if (session.optString("userGuid").isEmpty())
            throw new Failure(
                    "profile_required",
                    "Select your Netflix profile in the sign-in screen, then save the session.");
        persist();
        JSONArray rows = embeddedActivity(page.body);
        String historySource = "Netflix Viewing Activity page";
        if (rows == null) {
            String query =
                    "method=call&callPath="
                            + encode("[\"aui\",\"viewingActivity\",0,50]")
                            + "&falcor_server=0.1.0";
            String body =
                    "param="
                            + encode(
                                    new JSONObject()
                                            .put("guid", session.getString("userGuid"))
                                            .toString());
            Reply r = request("/api/aui/pathEvaluator/web/%5E2.0.0?" + query, body);
            if (r.code != 200)
                throw new Failure(
                        "history_unavailable",
                        "Netflix activity read returned HTTP " + r.code + ".");
            JSONObject response = new JSONObject(r.body),
                    graph = response.optJSONObject("jsonGraph"),
                    aui = graph == null ? null : graph.optJSONObject("aui"),
                    activity = aui == null ? null : aui.optJSONObject("viewingActivity"),
                    value = activity == null ? null : activity.optJSONObject("value");
            rows =
                    value == null
                            ? response.optJSONArray("viewedItems")
                            : value.optJSONArray("viewedItems");
            historySource = "Netflix legacy activity endpoint; freshness unverified";
        }
        if (rows == null)
            throw new Failure(
                    "history_format_changed",
                    "Netflix returned a different activity format. No identity was inferred.");
        java.util.ArrayList<JSONObject> ordered = new java.util.ArrayList<>();
        for (int i = 0; i < rows.length(); i++) ordered.add(rows.getJSONObject(i));
        java.util.Collections.sort(
                ordered, (a, b) -> Double.compare(b.optDouble("date"), a.optDouble("date")));
        rows = new JSONArray(ordered);
        JSONArray candidates = new JSONArray();
        JSONObject meta = null;
        if (rows.length() > 0) {
            JSONObject first = rows.getJSONObject(0);
            long series = first.optLong("series", first.optLong("movieID"));
            if (series > 0) meta = metadata(series);
        }
        for (int i = 0; i < Math.min(3, rows.length()); i++) {
            JSONObject item = rows.getJSONObject(i);
            long root = item.optLong("series", item.optLong("movieID"));
            candidates.put(
                    identify(item, meta != null && meta.optLong("id") == root ? meta : null));
        }
        JSONObject hint = new JSONObject();
        if (meta != null) {
            Object current = meta.opt("currentEpisode");
            long currentId =
                    current instanceof JSONObject
                            ? ((JSONObject) current).optLong("id")
                            : meta.optLong("currentEpisode");
            hint.put("current_episode_id", currentId);
            if (currentId > 0) {
                JSONObject synthetic =
                        new JSONObject()
                                .put("movieID", currentId)
                                .put("seriesTitle", meta.optString("title"))
                                .put("title", meta.optString("title"));
                hint.put(
                        "candidate",
                        identify(synthetic, meta)
                                .put(
                                        "identity_source",
                                        "Netflix series metadata currentEpisode; requires local"
                                                + " boundary verification"));
            }
        }
        return new JSONObject()
                .put("metadata_hint", hint)
                .put("known_episode_candidate", knownCandidate(meta, knownId))
                .put(
                        "phase",
                        candidates.length() == 0 ? "no_recent_activity" : "account_candidates")
                .put("profile", session.optString("profileName"))
                .put("history_source", historySource)
                .put("candidates", candidates)
                .put(
                        "note",
                        "Account activity is not proof of what this Shield is playing. Verify"
                                + " identity and freshness before scrobbling.")
                .put("request_count", requests)
                .put("response_bytes", bytes);
    }

    static String decodeJsJson(String value) {
        Matcher hex = Pattern.compile("\\\\x([0-9A-Fa-f]{2})").matcher(value);
        StringBuffer out = new StringBuffer();
        while (hex.find())
            hex.appendReplacement(out, Matcher.quoteReplacement("\\u00" + hex.group(1)));
        hex.appendTail(out);
        return out.toString();
    }

    static JSONArray embeddedActivity(String html) throws Exception {
        Matcher m = Pattern.compile("\"viewedItems\"\\s*:\\s*(\\[)").matcher(html);
        if (!m.find()) return null;
        Object value =
                new org.json.JSONTokener(decodeJsJson(html.substring(m.start(1)))).nextValue();
        return value instanceof JSONArray ? (JSONArray) value : null;
    }
}
