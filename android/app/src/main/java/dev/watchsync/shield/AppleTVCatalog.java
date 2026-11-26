package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;

/** Automatic unique exact Trakt match from correlated, local Apple TV episode metadata. */
final class AppleTVCatalog {
    final Store store;
    final Http http;

    AppleTVCatalog(Store s, Http h) {
        store = s;
        http = h;
    }

    static String matchMethod(JSONObject meta, JSONObject episode, boolean uniqueShow) {
        return EpisodeMatch.method(
                meta,
                episode,
                uniqueShow,
                (AppleTVSource.publicId(meta.optString("episode_id"))
                                && AppleTVSource.publicId(meta.optString("series_id")))
                        || ApplePlayerLabel.verifiedMetadata(meta),
                false);
    }

    static JSONObject verify(JSONObject mapping) throws Exception {
        JSONObject m = mapping.getJSONObject("apple_tv_metadata");
        if (AppleTVSource.movie(m)) return AppleMovieCatalog.verify(mapping);
        boolean canonical =
                AppleTVSource.publicId(m.optString("episode_id"))
                        && AppleTVSource.publicId(m.optString("series_id"));
        boolean idMatches =
                canonical
                                && ("apple_tv:" + m.optString("episode_id"))
                                        .equals(mapping.optString("provider_id"))
                        || ApplePlayerLabel.key(m).equals(mapping.optString("provider_id"));
        if ((!canonical && !ApplePlayerLabel.verifiedMetadata(m))
                || !idMatches
                || m.optInt("season") != mapping.optInt("season")
                || m.optInt("episode") != mapping.optInt("episode")
                || !MediaNames.normalized(m.optString("series_name"))
                        .equals(MediaNames.normalized(mapping.optString("show")))
                || !MediaNames.normalized(m.optString("episode_name"))
                        .equals(MediaNames.normalized(mapping.optString("episode_name")))
                || Math.abs(m.optDouble("duration") - mapping.optDouble("duration")) > 1)
            throw new IllegalArgumentException("Apple saved episode identity conflict");
        return m;
    }

    static void enrichLabelPoint(JSONObject point, JSONObject mapping) throws Exception {
        JSONObject current = point.getJSONObject("apple_tv_metadata");
        if (current.optBoolean("account_event_bound")) {
            point.put("title", mapping.getString("cast_title"));
            return;
        }
        if (ApplePlayerLabel.verifiedMetadata(current)
                || ApplePlayerLabel.verifiedMetadata(mapping.getJSONObject("apple_tv_metadata"))) {
            JSONObject enriched = new JSONObject(current.toString()),
                    saved = mapping.getJSONObject("apple_tv_metadata");
            for (String key : new String[] {"series_name", "episode_name", "season", "episode"})
                enriched.put(key, saved.get(key));
            point.put("title", mapping.getString("cast_title")).put("apple_tv_metadata", enriched);
        }
    }

    JSONObject resolve(JSONObject point) throws Exception {
        JSONObject meta = point.getJSONObject("apple_tv_metadata");
        if (AppleTVSource.movie(meta)) return new AppleMovieCatalog(store, http).resolve(point);
        String id = point.getString("provider_id");
        if (!((AppleTVSource.publicId(meta.optString("episode_id"))
                        && (("apple_tv:" + meta.optString("episode_id")).equals(id)
                                || ApplePlayerLabel.key(meta).equals(id)))
                || (ApplePlayerLabel.verifiedMetadata(meta)
                        && ApplePlayerLabel.key(meta).equals(id))))
            throw new IllegalArgumentException("Apple episode identity unavailable");
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            if (AppleTVSource.identityAgrees(meta, verify(cached))) {
                enrichLabelPoint(point, cached);
                if (point.optString("title").equals(cached.optString("cast_title"))) return cached;
            }
            store.review(point, "Apple cached identity conflict");
            return null;
        }
        JSONArray variants = ApplePlayerLabel.variants(meta);
        ArrayList<JSONObject> exact = new ArrayList<>();
        java.util.HashSet<Long> episodeIds = new java.util.HashSet<>();
        JSONObject selected = null, selectedMeta = null;
        String matchMethod = "";
        int season = meta.getInt("season"), number = meta.getInt("episode");
        for (int v = 0; v < variants.length(); v++) {
            JSONObject variant = variants.getJSONObject(v);
            String name = variant.getString("series_name");
            Http.Reply search =
                    http.trakt(
                            "/search/show?query="
                                    + URLEncoder.encode(name, "UTF-8")
                                    + "&fields=title&limit=100",
                            null,
                            false);
            if (search.code != 200)
                throw new IllegalStateException("Trakt Apple search HTTP " + search.code);
            JSONArray hits = new JSONArray(search.body);
            if (hits.length() >= 100)
                throw new IllegalArgumentException("Trakt Apple search truncated");
            ArrayList<JSONObject> candidates = EpisodeMatch.shows(hits, name, 0);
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
                    throw new IllegalStateException("Trakt Apple episode HTTP " + r.code);
                JSONObject ep = r.object();
                String method = matchMethod(variant, ep, candidates.size() == 1);
                if (!method.isEmpty() && episodeIds.add(ep.getJSONObject("ids").getLong("trakt"))) {
                    exact.add(ep);
                    selected = show;
                    selectedMeta = variant;
                    matchMethod = method;
                }
            }
        }
        if (exact.size() != 1) {
            store.review(point, "Apple exact Trakt episode missing or ambiguous");
            return null;
        }
        meta = selectedMeta;
        String title = "S" + season + " E" + number + " " + meta.getString("episode_name");
        JSONObject mapping =
                new JSONObject()
                        .put("provider", "apple_tv")
                        .put("provider_id", id)
                        .put("show", selected.getString("title"))
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", exact.get(0).getJSONObject("ids").getLong("trakt"))
                        .put("season", season)
                        .put("episode", number)
                        .put("episode_name", meta.getString("episode_name"))
                        .put("cast_title", title)
                        .put("duration", point.getDouble("duration"))
                        .put("apple_tv_metadata", meta)
                        .put(
                                "provenance",
                                "Local Apple episode identity from clock-correlated records or confirmed player heading; unique verified Trakt match")
                        .put("resolved_at", Store.now());
        EpisodeMatch.annotate(store, mapping, exact.get(0), matchMethod);
        store.mapping(mapping);
        store.event("identity_resolved", mapping);
        enrichLabelPoint(point, mapping);
        return mapping;
    }
}
