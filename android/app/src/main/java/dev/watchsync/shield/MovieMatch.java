package dev.watchsync.shield;

import org.json.JSONObject;

/** Movie identity uses a published name and exact year; provider runtime drives progress. */
final class MovieMatch {
    static String text(JSONObject value, String field) {
        Object item = value.opt(field);
        return item instanceof String ? ((String) item).trim() : "";
    }

    static boolean name(String title, String other) {
        String key = MediaNames.normalized(title);
        return !key.isEmpty() && key.equals(MediaNames.normalized(other));
    }

    static boolean slug(String title, String value, int year) {
        return name(title, value)
                || value.endsWith("-" + year)
                        && name(title, value.substring(0, value.length() - 5));
    }

    static String method(JSONObject metadata, JSONObject movie) {
        int year = metadata.optInt("year");
        JSONObject ids = movie.optJSONObject("ids");
        if (!"movie".equals(metadata.optString("media_type"))
                || year < 1888
                || year > 2100
                || year != movie.optInt("year")
                || ids == null
                || ids.optLong("trakt") <= 0) return "";
        String title = text(metadata, "title");
        if (name(title, text(movie, "title"))) return "exact_title_year";
        if (name(title, text(movie, "original_title"))) return "original_title_year";
        if (slug(title, text(ids, "slug"), year)) return "published_slug_year";
        JSONObject plex = ids.optJSONObject("plex");
        if (plex != null && slug(title, text(plex, "slug"), year))
            return "published_plex_slug_year";
        return "";
    }

    static boolean matches(JSONObject metadata, JSONObject movie) {
        return !method(metadata, movie).isEmpty();
    }

    static boolean mappingMatches(JSONObject metadata, JSONObject mapping) throws Exception {
        JSONObject ids = mapping.optJSONObject("movie_ids");
        long target = mapping.optLong("trakt_movie_id");
        if (target <= 0 || ids != null && ids.optLong("trakt") != target) return false;
        if (ids == null) ids = new JSONObject().put("trakt", mapping.optLong("trakt_movie_id"));
        return matches(
                metadata,
                new JSONObject()
                        .put("title", mapping.optString("title"))
                        .put("year", mapping.optInt("year"))
                        .put("ids", ids));
    }
}
