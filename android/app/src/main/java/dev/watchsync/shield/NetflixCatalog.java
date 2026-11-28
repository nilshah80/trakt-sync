package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;

/** Netflix exact-ID member metadata -> unique exact Trakt series/season/episode/title. */
final class NetflixCatalog {
    final Store store;
    final Http http;

    NetflixCatalog(Store store, Http http) {
        this.store = store;
        this.http = http;
    }

    static String matchMethod(
            JSONObject meta, double duration, JSONObject episode, boolean uniqueShow)
            throws Exception {
        JSONObject evidence =
                new JSONObject()
                        .put("series_name", meta.optString("show"))
                        .put("episode_name", meta.optString("episode_title"))
                        .put("season", meta.optInt("season"))
                        .put("episode", meta.optInt("episode"))
                        .put("duration", duration)
                        .put(
                                "release_date",
                                EpisodeMatch.isoDate(meta.optString("original_air_date")));
        return EpisodeMatch.method(
                evidence,
                episode,
                uniqueShow,
                meta.optBoolean("metadata_exact_episode_id")
                        && !meta.optBoolean("hidden_episode_numbers")
                        && meta.optLong("netflix_id") > 0,
                false);
    }

    JSONObject resolve(JSONObject p) throws Exception {
        String id = p.getString("provider_id");
        JSONObject meta = p.getJSONObject("netflix_metadata");
        if ("movie".equals(p.optString("media_type")))
            return new NetflixMovieCatalog(store, http).resolve(p);
        if (!NetflixSource.episodeIdentity(meta)
                || !id.equals("netflix:" + meta.optLong("netflix_id"))) {
            store.review(p, "Netflix exact episode identity unavailable");
            return null;
        }
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            if (cached.optString("cast_title").equals(p.optString("title"))
                    && Math.abs(cached.optDouble("duration") - p.optDouble("duration")) <= 1
                    && cached.optInt("season") == meta.optInt("season")
                    && cached.optInt("episode") == meta.optInt("episode")
                    && MediaNames.normalized(cached.optString("show"))
                            .equals(MediaNames.normalized(meta.optString("show")))) return cached;
            store.review(p, "Netflix cached identity conflict");
            return null;
        }
        String showTitle = meta.getString("show"), episodeTitle = meta.getString("episode_title");
        int season = meta.getInt("season"), number = meta.getInt("episode");
        Http.Reply search =
                http.trakt(
                        "/search/show?query="
                                + URLEncoder.encode(showTitle, "UTF-8")
                                + "&fields=title&limit=100",
                        null,
                        false);
        if (search.code != 200)
            throw new IllegalStateException("Trakt Netflix search HTTP " + search.code);
        JSONArray hits = new JSONArray(search.body);
        if (hits.length() >= 100) throw new IllegalArgumentException("Trakt search truncated");
        ArrayList<JSONObject> candidates = EpisodeMatch.shows(hits, showTitle, meta.optInt("year")),
                exact = new ArrayList<>();
        JSONObject selected = null;
        String matchMethod = "";
        for (JSONObject show : candidates) {
            Http.Reply r =
                    http.trakt(
                            "/shows/"
                                    + show.getJSONObject("ids").getLong("trakt")
                                    + "/seasons/"
                                    + season
                                    + "/episodes/"
                                    + number
                                    + "?extended=full",
                            null,
                            false);
            if (r.code == 404) continue;
            if (r.code != 200)
                throw new IllegalStateException("Trakt Netflix episode HTTP " + r.code);
            JSONObject ep = r.object();
            String method = matchMethod(meta, p.getDouble("duration"), ep, candidates.size() == 1);
            if (!method.isEmpty()) {
                exact.add(ep);
                selected = show;
                matchMethod = method;
            }
        }
        if (exact.size() != 1) {
            store.review(p, "Netflix exact Trakt series/season/episode/title missing or ambiguous");
            return null;
        }
        JSONObject m =
                new JSONObject()
                        .put("provider", "netflix")
                        .put("provider_id", id)
                        .put("show", selected.getString("title"))
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", exact.get(0).getJSONObject("ids").getLong("trakt"))
                        .put("season", season)
                        .put("episode", number)
                        .put("episode_name", episodeTitle)
                        .put("cast_title", p.getString("title"))
                        .put("duration", p.getDouble("duration"))
                        .put("netflix_metadata", meta)
                        .put(
                                "provenance",
                                "Fresh signed Netflix account metadata, exact episode ID and unique"
                                        + " exact Trakt match")
                        .put("resolved_at", Store.now());
        EpisodeMatch.annotate(store, m, exact.get(0), matchMethod);
        store.mapping(m);
        store.event("identity_resolved", m);
        return m;
    }
}
