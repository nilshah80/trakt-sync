package dev.watchsync.shield;

import org.json.JSONObject;

/** Provider display numbering may differ from the verified Trakt coordinates. */
final class EpisodeCoordinates {
    static int season(JSONObject m) {
        return m.optInt("trakt_season", m.optInt("season"));
    }

    static int number(JSONObject m) {
        return m.optInt("trakt_episode", m.optInt("episode"));
    }

    static String path(JSONObject m) throws Exception {
        long show = m.optLong("show_trakt_id");
        int season = season(m), number = number(m);
        if (show <= 0 || season < 1 || number < 1)
            throw new IllegalArgumentException("Canonical episode coordinates unavailable");
        return "/shows/" + show + "/seasons/" + season + "/episodes/" + number;
    }

    static boolean matches(JSONObject m, JSONObject ep) {
        return ep.optInt("season") == season(m) && ep.optInt("number") == number(m);
    }
}
