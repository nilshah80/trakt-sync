package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Explicit player headings only; a bare series title or recommendation is insufficient. */
final class ApplePlayerLabel {
    /** Short-lived player headings tied to the actual Android token, never to a shelf item. */
    static final class Buffer {
        Object token;
        JSONObject label;
        double first, last, duration;
        int samples;

        synchronized void clear() {
            token = null;
            label = null;
            samples = 0;
        }

        synchronized void offer(JSONObject value, Object session, double runtime, double now)
                throws Exception {
            if (session == null || value == null || !Double.isFinite(now)) {
                clear();
                return;
            }
            if (label == null
                    || !session.equals(token)
                    || !value.optString("player_heading").equals(label.optString("player_heading"))
                    || now - last > 8
                    || now - first > 8
                    || now < last
                    || duration > 0 && runtime > 0 && Math.abs(duration - runtime) > 1) {
                first = now;
                samples = 0;
                duration = 0;
            }
            token = session;
            label = new JSONObject(value.toString());
            if (Double.isFinite(runtime) && runtime > 0) duration = runtime;
            last = now;
            samples++;
        }

        synchronized JSONObject bind(Object session, JSONObject local) throws Exception {
            double now = local.optDouble("time");
            if (token == null
                    || !token.equals(session)
                    || samples < 2
                    || last - first < 1
                    || !Double.isFinite(now)
                    || !Double.isFinite(local.optDouble("duration"))
                    || local.optDouble("duration") <= 0
                    || now - last < -2
                    || now - last > 20
                    || duration > 0 && Math.abs(duration - local.optDouble("duration")) > 1)
                return null;
            JSONObject meta =
                    new JSONObject(label.toString())
                            .put("player_label_verified", true)
                            .put("origin_package", AppleTVSource.PACKAGE)
                            .put("label_observations", samples);
            return new JSONObject()
                    .put("at", last)
                    .put("first_at", first)
                    .put("session_id", local.getString("session_id"))
                    .put("duration", local.getDouble("duration"))
                    .put("metadata", meta);
        }
    }

    static JSONObject parse(String label) throws Exception {
        if (label == null || label.length() > 512) return null;
        Matcher m =
                Pattern.compile("^S([1-9][0-9]{0,3})\\s*,\\s*E([1-9][0-9]{0,4})\\s*[·•]\\s*(.+)$")
                        .matcher(label.trim());
        if (!m.matches()) return null;
        String tail = m.group(3);
        int split = tail.lastIndexOf(", ");
        if (split <= 0 || split + 2 >= tail.length()) return null;
        return new JSONObject()
                .put("season", Integer.parseInt(m.group(1)))
                .put("episode", Integer.parseInt(m.group(2)))
                .put("episode_name", tail.substring(0, split).trim())
                .put("series_name", tail.substring(split + 2).trim())
                .put("player_heading", label.trim());
    }

    static boolean labelsAgree(JSONObject a, JSONObject b) {
        return a != null
                && b != null
                && a.optInt("season") == b.optInt("season")
                && a.optInt("episode") == b.optInt("episode")
                && MediaNames.normalized(a.optString("series_name"))
                        .equals(MediaNames.normalized(b.optString("series_name")))
                && MediaNames.normalized(a.optString("episode_name"))
                        .equals(MediaNames.normalized(b.optString("episode_name")));
    }

    static String heading(JSONObject m) {
        return "S"
                + m.optInt("season")
                + ", E"
                + m.optInt("episode")
                + " · "
                + m.optString("episode_name")
                + ", "
                + m.optString("series_name");
    }

    static boolean verifiedMetadata(JSONObject m) {
        try {
            JSONObject label = parse(m.optString("player_heading"));
            return label != null
                    && label.optInt("season") == m.optInt("season")
                    && label.optInt("episode") == m.optInt("episode")
                    && MediaNames.normalized(heading(m))
                            .equals(MediaNames.normalized(m.optString("player_heading")))
                    && m.optBoolean("player_label_verified")
                    && AppleTVSource.PACKAGE.equals(m.optString("origin_package"))
                    && m.optInt("label_observations") >= 2;
        } catch (Exception e) {
            return false;
        }
    }

    static String key(JSONObject m) throws Exception {
        byte[] digest =
                MessageDigest.getInstance("SHA-256")
                        .digest(MediaNames.normalized(heading(m)).getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format(java.util.Locale.US, "%02x", b & 255));
        return "apple_tv:label:" + hex;
    }

    static JSONArray variants(JSONObject meta) throws Exception {
        JSONArray result = new JSONArray();
        if (AppleTVSource.publicId(meta.optString("episode_id")) || !verifiedMetadata(meta))
            return result.put(meta);
        String label = meta.getString("player_heading"),
                tail =
                        label.substring(
                                        label.indexOf('·') >= 0
                                                ? label.indexOf('·') + 1
                                                : label.indexOf('•') + 1)
                                .trim();
        int commas = 0;
        for (int i = tail.indexOf(", "); i >= 0; i = tail.indexOf(", ", i + 2)) commas++;
        if (commas > 4) return result;
        for (int i = tail.indexOf(", "); i >= 0; i = tail.indexOf(", ", i + 2)) {
            JSONObject candidate =
                    new JSONObject(meta.toString())
                            .put("episode_name", tail.substring(0, i).trim())
                            .put("series_name", tail.substring(i + 2).trim());
            if (!candidate.optString("episode_name").isEmpty()
                    && !candidate.optString("series_name").isEmpty()) result.put(candidate);
        }
        return result;
    }

    static boolean fresh(JSONObject observation, JSONObject local, double boundary) {
        if (observation == null
                || local == null
                || !verifiedMetadata(
                        observation.optJSONObject("metadata") == null
                                ? new JSONObject()
                                : observation.optJSONObject("metadata"))) return false;
        double at = observation.optDouble("at"),
                first = observation.optDouble("first_at"),
                now = local.optDouble("time");
        String state = local.optString("state");
        return ("PLAYING".equals(state) || "PAUSED".equals(state))
                && at - first >= 1
                && now - at >= -2
                && now - at <= 20
                && first >= boundary - .5
                && observation.optString("session_id").equals(local.optString("session_id"))
                && Math.abs(observation.optDouble("duration") - local.optDouble("duration")) <= 1;
    }

    static JSONObject metadata(JSONObject observation, JSONArray rows, double duration)
            throws Exception {
        JSONObject label = observation.getJSONObject("metadata"), chosen = null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String expected =
                    "S"
                            + row.optInt("season")
                            + ", E"
                            + row.optInt("episode")
                            + " · "
                            + row.optString("episode_name")
                            + ", "
                            + row.optString("series_name");
            if (MediaNames.normalized(expected)
                            .equals(MediaNames.normalized(label.optString("player_heading")))
                    && Math.abs(row.optDouble("duration") - duration) <= 1) {
                if (chosen != null && !AppleTVSource.identityAgrees(chosen, row)) return null;
                chosen = row;
            }
        }
        JSONObject result =
                chosen == null
                        ? new JSONObject(label.toString())
                        : new JSONObject(chosen.toString());
        result.put("duration", duration)
                .put("player_label_verified", true)
                .put("origin_package", AppleTVSource.PACKAGE)
                .put("player_heading", label.getString("player_heading"))
                .put("label_observations", label.getInt("label_observations"));
        return result;
    }
}
