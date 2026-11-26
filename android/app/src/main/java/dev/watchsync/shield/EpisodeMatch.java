package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Locale;
import java.util.TimeZone;

/** Shared TV policy: verified external ID, exact title, then unique-show canonical numbering. */
final class EpisodeMatch {
    static boolean validDate(String raw) {
        if (raw == null || !raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
        SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        parser.setLenient(false);
        parser.setTimeZone(TimeZone.getTimeZone("UTC"));
        ParsePosition cursor = new ParsePosition(0);
        return parser.parse(raw, cursor) != null && cursor.getIndex() == raw.length();
    }

    static String isoDate(String raw) {
        if (raw == null) return "";
        if (validDate(raw)) return raw;
        if (raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z")
                && validDate(raw.substring(0, 10))) return raw.substring(0, 10);
        return "";
    }

    static ArrayList<JSONObject> shows(JSONArray hits, String name, int year) throws Exception {
        ArrayList<JSONObject> result = new ArrayList<>();
        if (MediaNames.normalized(name).isEmpty()) return result;
        for (int i = 0; i < hits.length(); i++) {
            JSONObject show = hits.getJSONObject(i).optJSONObject("show");
            if (show != null
                    && MediaNames.normalized(name)
                            .equals(MediaNames.normalized(show.optString("title")))
                    && (year <= 0 || show.optInt("year") == year)
                    && show.optJSONObject("ids") != null
                    && show.optJSONObject("ids").optLong("trakt") > 0) result.add(show);
        }
        return result;
    }

    static String method(
            JSONObject source,
            JSONObject episode,
            boolean uniqueShow,
            boolean canonicalVerified,
            boolean sharedEpisodeId) {
        double duration = source.optDouble("duration");
        if (!canonicalVerified
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || source.optInt("season") < 1
                || source.optInt("episode") < 1
                || source.optInt("season") != episode.optInt("season")
                || source.optInt("episode") != episode.optInt("number")
                || episode.optJSONObject("ids") == null
                || episode.optJSONObject("ids").optLong("trakt") <= 0) return "";
        if (sharedEpisodeId) return "shared_episode_id";
        String title = MediaNames.normalized(source.optString("episode_name")),
                other = MediaNames.normalized(episode.optString("title"));
        if (!title.isEmpty() && title.equals(other)) return "exact_title";
        if (!uniqueShow || title.isEmpty() || other.isEmpty()) return "";
        // Trakt runtime is informational. Provider duration still drives progress.
        return "exact_numbering_unique_show";
    }

    static JSONObject annotate(Store store, JSONObject mapping, JSONObject episode, String method)
            throws Exception {
        if (method.isEmpty()) throw new IllegalArgumentException("Unverified episode match");
        mapping.put("episode_match_method", method)
                .put("trakt_episode_name", episode.optString("title"));
        double seconds = episode.optDouble("runtime", 0) * 60;
        if (Double.isFinite(seconds) && seconds > 0 && seconds <= 86400) {
            mapping.put("trakt_runtime_seconds", seconds);
            store.put(
                    "trakt_runtime:" + episode.getJSONObject("ids").getLong("trakt"),
                    new JSONObject().put("at", Store.now()).put("seconds", seconds));
        }
        return mapping;
    }
}
