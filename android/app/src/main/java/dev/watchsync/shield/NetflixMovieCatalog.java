package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.HashSet;
import java.util.LinkedHashMap;

/** Exact signed Netflix movie identity, local clock proof and a unique Trakt title/year. */
final class NetflixMovieCatalog {
    interface Gateway {
        Http.Reply get(String path) throws Exception;

        default JSONObject publicMovie(long id) throws Exception {
            return null;
        }
    }

    final Store store;
    final Gateway api;

    NetflixMovieCatalog(Store store, Http http) {
        this(store, new Gateway() {
            public Http.Reply get(String path) throws Exception {
                return http.trakt(path, null, false);
            }

            public JSONObject publicMovie(long id) throws Exception {
                return NetflixMovieCredits.read(id);
            }
        });
    }

    NetflixMovieCatalog(Store store, Gateway api) {
        this.store = store;
        this.api = api;
    }

    static String method(JSONObject meta, JSONObject movie) throws Exception {
        if (!NetflixSource.movieIdentity(meta)) return "";
        return MovieMatch.method(
                new JSONObject()
                        .put("media_type", "movie")
                        .put("title", meta.getString("title"))
                        .put("year", meta.getInt("year")),
                movie);
    }

    static void live(JSONObject point, JSONObject meta) throws Exception {
        if (!NetflixSource.movieIdentity(meta)
                || !meta.optBoolean("legacy_progress_correlated")
                || !"Netflix".equals(point.optString("app"))
                || !"movie".equals(point.optString("media_type"))
                || !"native_netflix_mediasession_and_signed_account_metadata"
                        .equals(point.optString("source"))
                || !point.optString("provider_id").equals("netflix:" + meta.optLong("netflix_id"))
                || !MovieMatch.name(point.optString("title"), meta.optString("title"))
                || point.optInt("year") != meta.optInt("year")
                || !Double.isFinite(point.optDouble("duration"))
                || Math.abs(point.optDouble("duration") - meta.optDouble("metadata_duration_raw"))
                        > 1
                || point.optBoolean("ad_break"))
            throw new IllegalArgumentException("Netflix live movie identity conflict");
    }

    static JSONObject verify(JSONObject mapping) throws Exception {
        JSONObject meta = mapping.getJSONObject("netflix_metadata"),
                movie = mapping.getJSONObject("trakt_movie_metadata"),
                evidence = mapping.optJSONObject("movie_identity_evidence");
        boolean credits = NetflixMovieCredits.matches(meta, movie, evidence);
        if (!NetflixSource.movieIdentity(meta)
                || !meta.optBoolean("legacy_progress_correlated")
                || !"netflix".equals(mapping.optString("provider"))
                || !"movie".equals(mapping.optString("media_type"))
                || !mapping.optString("provider_id").equals("netflix:" + meta.optLong("netflix_id"))
                || !MovieMatch.name(mapping.optString("cast_title"), meta.optString("title"))
                || !Double.isFinite(mapping.optDouble("duration"))
                || Math.abs(mapping.optDouble("duration") - meta.optDouble("metadata_duration_raw"))
                        > 1
                || method(meta, movie).isEmpty() && !credits
                || evidence != null && !credits
                || !"movie".equals(MediaTarget.mapping(mapping).type)
                || mapping.optLong("trakt_movie_id") != movie.getJSONObject("ids").optLong("trakt")
                || mapping.getJSONObject("movie_ids").optLong("trakt")
                        != mapping.optLong("trakt_movie_id")
                || mapping.optInt("year") != movie.optInt("year")
                || !mapping.optString("title").equals(movie.optString("title")))
            throw new IllegalArgumentException("Netflix saved movie identity conflict");
        return meta;
    }

    JSONObject alternateCandidate(JSONObject meta) throws Exception {
        Http.Reply reply = api.get("/search/movie?query="
                + URLEncoder.encode(NetflixMovieCredits.prefix(meta.getString("title")), "UTF-8")
                + "&years=" + meta.getInt("year") + "&fields=title&limit=100");
        if (reply.code != 200)
            throw new IllegalStateException("Trakt Netflix movie prefix search HTTP " + reply.code);
        JSONArray hits = new JSONArray(reply.body);
        if (reply.pageCount != 1 || reply.itemCount != hits.length() || hits.length() >= 100)
            return null;
        LinkedHashMap<Long, JSONObject> candidates = new LinkedHashMap<>();
        for (int i = 0; i < hits.length(); i++) {
            JSONObject movie = hits.getJSONObject(i).optJSONObject("movie");
            if (movie != null && NetflixMovieCredits.candidate(meta, movie))
                candidates.put(movie.getJSONObject("ids").getLong("trakt"), movie);
        }
        return candidates.size() == 1 ? candidates.values().iterator().next() : null;
    }

    JSONObject resolve(JSONObject point) throws Exception {
        JSONObject meta = point.getJSONObject("netflix_metadata");
        live(point, meta);
        String id = point.getString("provider_id");
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            JSONObject previous = verify(cached);
            if (!NetflixSource.identityAgrees(meta, previous)
                    || Math.abs(
                                    meta.optDouble("metadata_duration_raw")
                                            - previous.optDouble("metadata_duration_raw"))
                            > 1)
                throw new IllegalArgumentException("Netflix cached movie identity changed");
            return cached;
        }
        Http.Reply search =
                api.get(
                        "/search/movie?query="
                                + URLEncoder.encode(meta.getString("title"), "UTF-8")
                                + "&years="
                                + meta.getInt("year")
                                + "&limit=100");
        if (search.code != 200)
            throw new IllegalStateException("Trakt Netflix movie search HTTP " + search.code);
        JSONArray hits = new JSONArray(search.body);
        if (hits.length() >= 100)
            throw new IllegalArgumentException("Trakt movie search truncated");
        HashSet<Long> matches = new HashSet<>();
        long selected = 0;
        for (int i = 0; i < hits.length(); i++) {
            JSONObject movie = hits.getJSONObject(i).optJSONObject("movie");
            if (movie != null && !method(meta, movie).isEmpty()) {
                selected = movie.getJSONObject("ids").getLong("trakt");
                matches.add(selected);
            }
        }
        boolean alternate = matches.isEmpty();
        if (matches.size() > 1) {
            store.review(point, "Netflix movie title/year missing or ambiguous");
            return null;
        }
        if (alternate) {
            JSONObject candidate = alternateCandidate(meta);
            if (candidate == null) {
                store.review(point, "Netflix movie prefix/year missing, ambiguous or incomplete");
                return null;
            }
            selected = candidate.getJSONObject("ids").getLong("trakt");
        }
        Http.Reply detail = api.get("/movies/" + selected + "?extended=full");
        if (detail.code != 200)
            throw new IllegalStateException("Trakt Netflix movie detail HTTP " + detail.code);
        JSONObject movie = detail.object();
        if (movie.getJSONObject("ids").optLong("trakt") != selected
                || MovieMatch.text(movie, "title").isEmpty())
            throw new IllegalArgumentException("Trakt Netflix movie detail conflict");
        String matched = method(meta, movie);
        JSONObject evidence = null;
        if (matched.isEmpty()) {
            if (!alternate || !NetflixMovieCredits.candidate(meta, movie))
                throw new IllegalArgumentException("Trakt Netflix movie detail conflict");
            JSONObject published = api.publicMovie(meta.getLong("netflix_id"));
            if (published == null) {
                store.review(point, "Netflix public movie credits unavailable");
                return null;
            }
            Http.Reply people = api.get("/movies/" + selected + "/people");
            if (people.code != 200)
                throw new IllegalStateException("Trakt Netflix movie credits HTTP " + people.code);
            evidence = NetflixMovieCredits.evidence(meta, movie, published, people.object());
            if (evidence == null) {
                store.review(point, "Netflix movie published credits do not agree");
                return null;
            }
            matched = "published_credits_title_year";
        }
        JSONObject saved =
                new JSONObject()
                        .put("title", movie.getString("title"))
                        .put("year", movie.getInt("year"))
                        .put("ids", movie.getJSONObject("ids"));
        if (movie.opt("original_title") instanceof String)
            saved.put("original_title", movie.getString("original_title"));
        JSONObject mapping =
                new JSONObject()
                        .put("provider", "netflix")
                        .put("media_type", "movie")
                        .put("provider_id", id)
                        .put("title", movie.getString("title"))
                        .put("year", movie.getInt("year"))
                        .put("trakt_movie_id", selected)
                        .put("movie_ids", movie.getJSONObject("ids"))
                        .put("trakt_movie_metadata", saved)
                        .put("netflix_metadata", new JSONObject(meta.toString()))
                        .put("cast_title", point.getString("title"))
                        .put("duration", point.getDouble("duration"))
                        .put("movie_match_method", matched)
                        .put(
                                "provenance",
                                "Exact signed Netflix movie and three advancing"
                                    + " local-clock-correlated bookmarks; unique canonical movie"
                                    + " validated by " + matched + ";"
                                    + " Netflix runtime drives progress")
                        .put("resolved_at", Store.now());
        if (evidence != null) mapping.put("movie_identity_evidence", evidence);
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
