package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONObject;

/** A Trakt ID is namespaced by type; movie and episode numeric IDs can overlap. */
final class MediaTarget {
    final String type, title;
    final long id;
    final int year;

    MediaTarget(String type, long id) {
        this(type, id, "", 0);
    }

    MediaTarget(String type, long id, String title, int year) {
        if ((!"episode".equals(type) && !"movie".equals(type)) || id <= 0)
            throw new IllegalArgumentException("Invalid media target");
        this.type = type;
        this.id = id;
        this.title = title;
        this.year = year;
    }

    static MediaTarget checked(String type, long id, String title, int year) {
        if ("movie".equals(type) && (title.trim().isEmpty() || year < 1888 || year > 2100))
            throw new IllegalArgumentException("Movie title/year unavailable");
        return new MediaTarget(type, id, title, year);
    }

    static MediaTarget mapping(JSONObject m) throws Exception {
        String type = m.optString("media_type", "episode");
        if ("movie".equals(type) && m.optLong("trakt_episode_id") > 0
                || "episode".equals(type) && m.optLong("trakt_movie_id") > 0)
            throw new IllegalArgumentException("Conflicting media target types");
        return checked(
                type,
                m.getLong("movie".equals(type) ? "trakt_movie_id" : "trakt_episode_id"),
                m.optString("title"),
                m.optInt("year"));
    }

    static boolean available(JSONObject mapping) {
        try {
            mapping(mapping);
            return true;
        } catch (Exception unresolved) {
            return false;
        }
    }

    static MediaTarget item(JSONObject item) throws Exception {
        String type = item.optString("media_type", "episode");
        return checked(
                type,
                item.has("media_id") && !item.isNull("media_id")
                        ? item.getLong("media_id")
                        : "episode".equals(type) ? item.getLong("episode_id") : 0,
                item.optString("media_title"),
                item.optInt("media_year"));
    }

    String plural() {
        return type.equals("movie") ? "movies" : "episodes";
    }

    String historyPath() {
        return "/users/me/history/" + plural() + "/" + id + "?limit=100";
    }

    String idField() {
        return type + "_id";
    }

    JSONObject reference() throws Exception {
        JSONObject ref = new JSONObject().put("ids", new JSONObject().put("trakt", id));
        if (type.equals("movie") && !title.isEmpty() && year > 0)
            ref.put("title", title).put("year", year);
        return ref;
    }

    JSONObject payload(double progress) throws Exception {
        return new JSONObject().put(type, reference()).put("progress", progress);
    }

    boolean matches(JSONObject response) throws Exception {
        JSONObject media = response.optJSONObject(type);
        String other = type.equals("movie") ? "episode" : "movie";
        return response.optJSONObject(other) == null
                && media != null
                && media.optJSONObject("ids") != null
                && media.getJSONObject("ids").optLong("trakt") == id;
    }

    static boolean known(JSONObject response) {
        JSONObject ep = response.optJSONObject("episode"), movie = response.optJSONObject("movie");
        if ((ep == null) == (movie == null)) return false;
        JSONObject media = ep == null ? movie : ep;
        return media.optJSONObject("ids") != null
                && media.optJSONObject("ids").optLong("trakt") > 0;
    }

    void values(ContentValues v) {
        v.put("media_type", type);
        v.put("media_id", id);
        if (type.equals("episode")) v.put("episode_id", id);
        else {
            v.putNull("episode_id");
            v.put("media_title", title);
            v.put("media_year", year);
        }
    }

    JSONObject proof(JSONObject p) throws Exception {
        return p.put("media_type", type).put("media_id", id).put(idField(), id);
    }
}
