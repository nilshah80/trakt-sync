package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.HashSet;

/** Bound PMS movie metadata, a unique Trakt match and checked published Plex GUID. */
final class PlexMovieCatalog {
    interface Gateway {
        Http.Reply get(String path) throws Exception;
    }

    final Store store;
    final Gateway api;

    PlexMovieCatalog(Store store, Http http) {
        this(store, path -> http.trakt(path, null, false));
    }

    PlexMovieCatalog(Store store, Gateway api) {
        this.store = store;
        this.api = api;
    }

    static String method(JSONObject meta, JSONObject movie) {
        if (!"movie".equals(meta.optString("media_type"))
                || !PlexSource.movieGuid(meta.optString("plex_guid"))
                || !PlexCatalog.identityAgrees(meta, movie)) return "";
        JSONObject ids = movie.optJSONObject("ids");
        if (ids == null || ids.optLong("trakt") <= 0 || meta.optInt("year") != movie.optInt("year"))
            return "";
        if (PlexCatalog.externalAgreement(meta, movie) > 0) return "shared_external_movie_id_year";
        if (!PlexCatalog.traktGuid(movie).isEmpty()) return "exact_published_plex_guid_year";
        return MovieMatch.method(meta, movie);
    }

    static JSONObject verify(JSONObject mapping) throws Exception {
        JSONObject meta = mapping.getJSONObject("plex_metadata"),
                movie = mapping.getJSONObject("trakt_movie_metadata");
        String guid = meta.optString("plex_guid");
        PlexSource.parseMovie(
                guid,
                MovieMatch.text(meta, "title"),
                meta.optInt("year"),
                meta.optDouble("duration"));
        if (!"plex".equals(mapping.optString("provider"))
                || !"movie".equals(mapping.optString("media_type"))
                || !guid.equals(mapping.optString("plex_guid"))
                || !PlexSource.providerId(guid).equals(mapping.optString("provider_id"))
                || !MovieMatch.name(meta.optString("title"), mapping.optString("cast_title"))
                || !Double.isFinite(mapping.optDouble("duration"))
                || Math.abs(meta.getDouble("duration") - mapping.getDouble("duration")) > 1
                || method(meta, movie).isEmpty()
                || mapping.optLong("trakt_movie_id") != movie.getJSONObject("ids").optLong("trakt")
                || mapping.getJSONObject("movie_ids").optLong("trakt")
                        != mapping.optLong("trakt_movie_id")
                || mapping.optInt("year") != movie.optInt("year")
                || !mapping.optString("title").equals(movie.optString("title")))
            throw new IllegalArgumentException("Plex saved movie identity conflict");
        return meta;
    }

    static void live(JSONObject point, JSONObject meta) throws Exception {
        String guid = meta.optString("plex_guid");
        PlexSource.parseMovie(
                guid,
                MovieMatch.text(meta, "title"),
                meta.optInt("year"),
                meta.optDouble("duration"));
        if (!"Plex".equals(point.optString("app"))
                || !"movie".equals(point.optString("media_type"))
                || !"movie".equals(meta.optString("media_type"))
                || !"native_plex_bound_server_session".equals(point.optString("source"))
                || !guid.equals(point.optString("plex_guid"))
                || !PlexSource.providerId(guid).equals(point.optString("provider_id"))
                || !MovieMatch.name(point.optString("title"), meta.optString("title"))
                || !Double.isFinite(point.optDouble("duration"))
                || Math.abs(point.getDouble("duration") - meta.getDouble("duration")) > 1
                || point.optBoolean("ad_break"))
            throw new IllegalArgumentException("Plex live movie identity conflict");
    }

    JSONObject resolve(JSONObject point) throws Exception {
        JSONObject meta = point.getJSONObject("plex_metadata");
        live(point, meta);
        String id = point.getString("provider_id");
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            JSONObject previous = verify(cached);
            if (previous.getInt("year") != meta.getInt("year")
                    || PlexCatalog.externalAgreement(
                                    meta, cached.getJSONObject("trakt_movie_metadata"))
                            < 0
                    || !previous.getString("plex_guid").equals(meta.getString("plex_guid"))
                    || !MovieMatch.name(previous.getString("title"), meta.getString("title"))
                    || Math.abs(previous.getDouble("duration") - meta.getDouble("duration")) > 1)
                throw new IllegalArgumentException("Plex cached movie changed");
            return cached;
        }
        Http.Reply reply =
                api.get(
                        "/search/movie?query="
                                + URLEncoder.encode(meta.getString("title"), "UTF-8")
                                + "&years="
                                + meta.getInt("year")
                                + "&limit=100");
        if (reply.code != 200)
            throw new IllegalStateException("Trakt Plex movie search HTTP " + reply.code);
        JSONArray hits = new JSONArray(reply.body);
        if (hits.length() >= 100)
            throw new IllegalArgumentException("Trakt Plex movie search truncated");
        HashSet<Long> matches = new HashSet<>();
        long selected = 0;
        for (int i = 0; i < hits.length(); i++) {
            JSONObject movie = hits.getJSONObject(i).optJSONObject("movie");
            if (movie != null && !method(meta, movie).isEmpty()) {
                selected = movie.getJSONObject("ids").getLong("trakt");
                matches.add(selected);
            }
        }
        if (matches.size() != 1) {
            store.review(
                    point, "Plex movie name/year missing, ambiguous or published GUID conflict");
            return null;
        }
        Http.Reply detail = api.get("/movies/" + selected + "?extended=full");
        if (detail.code != 200)
            throw new IllegalStateException("Trakt Plex movie detail HTTP " + detail.code);
        JSONObject movie = detail.object();
        if (method(meta, movie).isEmpty()
                || movie.getJSONObject("ids").optLong("trakt") != selected
                || MovieMatch.text(movie, "title").isEmpty())
            throw new IllegalArgumentException("Trakt Plex movie detail conflict");
        JSONObject saved =
                new JSONObject()
                        .put("title", movie.getString("title"))
                        .put("year", movie.getInt("year"))
                        .put("ids", movie.getJSONObject("ids"));
        if (movie.opt("original_title") instanceof String)
            saved.put("original_title", movie.getString("original_title"));
        JSONObject mapping =
                new JSONObject()
                        .put("provider", "plex")
                        .put("media_type", "movie")
                        .put("provider_id", id)
                        .put("plex_guid", meta.getString("plex_guid"))
                        .put("title", movie.getString("title"))
                        .put("year", movie.getInt("year"))
                        .put("trakt_movie_id", selected)
                        .put("movie_ids", movie.getJSONObject("ids"))
                        .put("trakt_movie_metadata", saved)
                        .put("plex_metadata", new JSONObject(meta.toString()))
                        .put("cast_title", point.getString("title"))
                        .put("duration", point.getDouble("duration"))
                        .put("movie_match_method", method(meta, movie))
                        .put(
                                "provenance",
                                "Authenticated Shield-bound PMS movie, unique Trakt name/year or"
                                    + " published Plex GUID; actual PMS runtime drives progress")
                        .put("resolved_at", Store.now());
        verify(mapping);
        store.mapping(mapping);
        double runtime = movie.optDouble("runtime", 0) * 60;
        if (Double.isFinite(runtime) && runtime > 0 && runtime <= 86400)
            store.put(
                    "trakt_runtime:movie:" + selected,
                    new JSONObject().put("at", Store.now()).put("seconds", runtime));
        store.event("identity_resolved", mapping);
        return mapping;
    }
}
