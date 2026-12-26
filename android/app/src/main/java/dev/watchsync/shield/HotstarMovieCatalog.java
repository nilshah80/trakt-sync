package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Exact public Hotstar Movie classification plus unique published Trakt name/year. */
final class HotstarMovieCatalog {
    interface Gateway {
        Http.Reply get(String path) throws Exception;
    }

    final Store store;
    final Gateway api;

    HotstarMovieCatalog(Store store, Http http) {
        this(store, path -> http.trakt(path, null, false));
    }

    HotstarMovieCatalog(Store store, Gateway api) {
        this.store = store;
        this.api = api;
    }

    static ArrayList<JSONObject> objects(String page) throws Exception {
        ArrayList<JSONObject> result = new ArrayList<>();
        Matcher scripts =
                Pattern.compile(
                                "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
                                Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                        .matcher(page);
        while (scripts.find())
            try {
                Object parsed = PublicJsonLd.parse(scripts.group(1));
                JSONArray list =
                        parsed instanceof JSONArray
                                ? (JSONArray) parsed
                                : new JSONArray().put(parsed);
                for (int i = 0; i < list.length(); i++)
                    if (list.optJSONObject(i) != null) result.add(list.getJSONObject(i));
            } catch (Exception ignored) {
            }
        return result;
    }

    static boolean declared(String page) throws Exception {
        for (JSONObject value : objects(page))
            if ("Movie".equals(value.optString("@type"))) return true;
        return false;
    }

    static boolean canonical(String url, String id) {
        try {
            if (!id.matches("[0-9]{8,12}")) return false;
            URI u = new URI(url);
            return "https".equals(u.getScheme())
                    && "www.hotstar.com".equals(u.getHost())
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && u.getUserInfo() == null
                    && u.getQuery() == null
                    && u.getFragment() == null
                    && u.getPath().matches("/in/movies/[^/]+/" + id + "/?");
        } catch (Exception e) {
            return false;
        }
    }

    static JSONObject parsePublic(String page, String id) throws Exception {
        if (!id.matches("[0-9]{8,12}"))
            throw new IllegalArgumentException("Invalid Hotstar movie ID");
        JSONObject movie = null;
        HashSet<String> roots = new HashSet<>();
        for (JSONObject value : objects(page)) {
            if ("Movie".equals(value.optString("@type"))) {
                if (movie != null)
                    throw new IllegalArgumentException("Ambiguous public Movie records");
                movie = value;
            }
            if ("WebSite".equals(value.optString("@type"))) {
                if (!canonical(value.optString("url"), id))
                    throw new IllegalArgumentException("Hotstar canonical page conflict");
                roots.add(id);
            }
        }
        if (movie == null
                || roots.size() != 1
                || !"MOVIE".equals(movie.optString("contentType"))
                || !canonical(movie.optString("url"), id))
            throw new IllegalArgumentException("Explicit canonical Hotstar Movie unavailable");
        String title = movie.optString("name").trim();
        int year = movie.optInt("releaseYear");
        Matcher duration =
                Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?")
                        .matcher(movie.optString("duration"));
        if (!(movie.opt("name") instanceof String)
                || title.isEmpty()
                || !movie.optString("releaseYear").matches("[0-9]{4}")
                || year < 1888
                || year > 2100
                || !duration.matches())
            throw new IllegalArgumentException("Hotstar movie identity fields unavailable");
        double seconds = 0;
        int[] scale = {3600, 60, 1};
        for (int i = 0; i < 3; i++)
            if (duration.group(i + 1) != null)
                seconds += Double.parseDouble(duration.group(i + 1)) * scale[i];
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 86400)
            throw new IllegalArgumentException("Invalid Hotstar movie runtime");
        return new JSONObject()
                .put("media_type", "movie")
                .put("canonical_movie_id", id)
                .put("title", title)
                .put("year", year)
                .put("duration", seconds)
                .put("audio_language", movie.optString("inLanguage"))
                .put("catalog_url", movie.getString("url"))
                .put(
                        "provenance",
                        "Exact Hotstar Movie and WebSite canonical IDs; explicit MOVIE type and"
                            + " release year");
    }

    static JSONObject verify(JSONObject metadata, JSONObject mapping) throws Exception {
        MediaTarget target = MediaTarget.mapping(mapping);
        double publicDuration = metadata.optDouble("duration"),
                duration = mapping.optDouble("duration");
        if (!Double.isFinite(publicDuration)
                || publicDuration <= 0
                || publicDuration > 86400
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || !mapping.optString("provider_id").matches("[0-9]{8,12}")
                || !"movie".equals(target.type)
                || !"hotstar".equals(mapping.optString("provider"))
                || !"movie".equals(metadata.optString("media_type"))
                || !metadata.optString("canonical_movie_id")
                        .equals(mapping.optString("provider_id"))
                || !MovieMatch.mappingMatches(metadata, mapping)
                || !MovieMatch.name(metadata.optString("title"), mapping.optString("cast_title"))
                || Math.abs(metadata.getDouble("duration") - mapping.getDouble("duration")) > 3)
            throw new IllegalArgumentException("Hotstar saved movie identity conflict");
        return metadata;
    }

    static void enrich(JSONObject point, JSONObject mapping) throws Exception {
        JSONObject meta = mapping.getJSONObject("public_catalog_metadata");
        verify(meta, mapping);
        if (point.optBoolean("ad_break")
                || !point.optBoolean("seek_available")
                || !mapping.optString("provider_id").equals(point.optString("provider_id"))
                || !MovieMatch.name(point.optString("title"), mapping.optString("cast_title"))
                || !Double.isFinite(point.optDouble("duration"))
                || Math.abs(point.optDouble("duration") - mapping.getDouble("duration")) > 1)
            throw new IllegalArgumentException("Hotstar live movie identity conflict");
        point.put("media_type", "movie")
                .put("title", mapping.getString("cast_title"))
                .put(
                        "duration_source",
                        "native_hotstar_verified_local_mediasession"
                                        .equals(point.optString("source"))
                                ? "verified_hotstar_local_mediasession"
                                : "verified_hotstar_cast");
    }

    JSONObject resolve(JSONObject point, JSONObject metadata) throws Exception {
        String id = point.optString("provider_id");
        double duration = point.optDouble("duration");
        if (point.optBoolean("ad_break")
                || !point.optBoolean("seek_available")
                || !"JioHotstar".equals(point.optString("app"))
                || !id.equals(metadata.optString("canonical_movie_id"))
                || !MovieMatch.name(point.optString("title"), metadata.optString("title"))
                || !Double.isFinite(duration)
                || duration <= 0
                || Math.abs(duration - metadata.getDouble("duration")) > 3)
            throw new IllegalArgumentException("Hotstar live/public Movie conflict");
        Http.Reply reply =
                api.get(
                        "/search/movie?query="
                                + URLEncoder.encode(metadata.getString("title"), "UTF-8")
                                + "&years="
                                + metadata.getInt("year")
                                + "&limit=100");
        if (reply.code != 200)
            throw new IllegalStateException("Trakt Hotstar movie search HTTP " + reply.code);
        JSONArray hits = new JSONArray(reply.body);
        if (hits.length() >= 100) throw new IllegalArgumentException("Movie search truncated");
        JSONObject selected = null;
        int count = 0;
        HashSet<Long> ids = new HashSet<>();
        for (int i = 0; i < hits.length(); i++) {
            JSONObject movie = hits.getJSONObject(i).optJSONObject("movie");
            if (movie != null && MovieMatch.matches(metadata, movie)) {
                long trakt = movie.getJSONObject("ids").getLong("trakt");
                if (ids.add(trakt)) {
                    selected = movie;
                    count++;
                }
            }
        }
        if (count != 1) {
            store.review(
                    point, "Hotstar exact published Trakt movie name/year missing or ambiguous");
            return null;
        }
        long trakt = selected.getJSONObject("ids").getLong("trakt");
        Http.Reply full = api.get("/movies/" + trakt + "?extended=full");
        if (full.code != 200
                || !MovieMatch.matches(metadata, full.object())
                || full.object().getJSONObject("ids").getLong("trakt") != trakt)
            throw new IllegalArgumentException("Trakt Hotstar movie detail conflict");
        JSONObject movie = full.object();
        JSONObject mapping =
                new JSONObject()
                        .put("provider", "hotstar")
                        .put("media_type", "movie")
                        .put("provider_id", id)
                        .put("title", movie.getString("title"))
                        .put("year", movie.getInt("year"))
                        .put("movie_ids", movie.getJSONObject("ids"))
                        .put("trakt_movie_id", trakt)
                        .put("cast_title", point.getString("title"))
                        .put("duration", duration)
                        .put("catalog_url", metadata.getString("catalog_url"))
                        .put("public_catalog_metadata", metadata)
                        .put("movie_match_method", MovieMatch.method(metadata, movie))
                        .put(
                                "provenance",
                                "Local or pinned Cast ID/title/runtime, explicit canonical Hotstar"
                                    + " Movie, unique published Trakt name/year")
                        .put("resolved_at", Store.now());
        enrich(point, mapping);
        store.mapping(mapping);
        double runtime = movie.optDouble("runtime", 0) * 60;
        if (Double.isFinite(runtime) && runtime > 0 && runtime <= 86400)
            store.put(
                    "trakt_runtime:movie:" + trakt,
                    new JSONObject().put("at", Store.now()).put("seconds", runtime));
        store.event("identity_resolved", mapping);
        return mapping;
    }
}
