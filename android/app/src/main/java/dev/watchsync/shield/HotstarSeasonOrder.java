package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** A spelling/title variant may use only the slot bracketed by exact adjacent anchors. */
final class HotstarSeasonOrder {
    static final class Proof {
        boolean shifted;
        JSONObject episode;
        JSONArray anchors = new JSONArray();
    }

    static boolean exactMethod(String method) {
        return "exact_title".equals(method) || "exact_title_season_order".equals(method);
    }

    static boolean correctionMethod(JSONObject m) {
        return "exact_title_season_order".equals(m.optString("episode_match_method"))
                        && m.optInt("episode_order_policy") >= 1
                || ("exact_numbering_verified_season_order"
                                        .equals(m.optString("episode_match_method"))
                                || "article_normalized_title_season_order"
                                        .equals(m.optString("episode_match_method")))
                        && m.optInt("episode_order_policy") >= 2;
    }

    static Proof bracket(JSONObject provider, long show, JSONArray season, JSONArray cached)
            throws Exception {
        Proof proof = new Proof();
        int number = provider.getInt("episode"), wantedSeason = provider.getInt("season");
        JSONObject lower = null, upper = null;
        for (int i = 0; i < cached.length(); i++) {
            JSONObject m = cached.getJSONObject(i), p = m.optJSONObject("public_catalog_metadata");
            if (!exactMethod(m.optString("episode_match_method"))
                    || p == null
                    || !m.optString("provider_id").matches("[0-9]{8,12}")
                    || !m.optString("provider_id").equals(p.optString("canonical_episode_id"))
                    || !provider.optString("provider_show_id")
                            .equals(m.optString("provider_show_id"))
                    || !provider.optString("provider_show_id")
                            .equals(p.optString("provider_show_id"))
                    || m.optLong("show_trakt_id") != show
                    || m.optInt("season") != wantedSeason
                    || p.optInt("season") != wantedSeason
                    || m.optInt("episode") != p.optInt("episode")
                    || !MovieMatch.name(provider.optString("series_name"), m.optString("show")))
                continue;
            JSONObject found = null;
            for (int n = 0; n < season.length(); n++) {
                JSONObject e = season.getJSONObject(n);
                if (e.getJSONObject("ids").optLong("trakt") == m.optLong("trakt_episode_id"))
                    found = e;
            }
            if (found == null
                    || !EpisodeCoordinates.matches(m, found)
                    || !MovieMatch.name(p.optString("episode_name"), found.optString("title"))
                    || !MovieMatch.name(m.optString("episode_name"), found.optString("title")))
                continue;
            if (m.getInt("episode") != found.getInt("number")) proof.shifted = true;
            int source = m.getInt("episode");
            if (source == number - 1) {
                if (lower != null)
                    throw new IllegalArgumentException("Conflicting lower season anchor");
                lower = found;
                proof.anchors.put(
                        new JSONObject()
                                .put("provider_id", m.getString("provider_id"))
                                .put("provider_episode", source)
                                .put("trakt_episode", found.getInt("number"))
                                .put("trakt_id", found.getJSONObject("ids").getLong("trakt")));
            }
            if (source == number + 1) {
                if (upper != null)
                    throw new IllegalArgumentException("Conflicting upper season anchor");
                upper = found;
                proof.anchors.put(
                        new JSONObject()
                                .put("provider_id", m.getString("provider_id"))
                                .put("provider_episode", source)
                                .put("trakt_episode", found.getInt("number"))
                                .put("trakt_id", found.getJSONObject("ids").getLong("trakt")));
            }
        }
        if (lower != null
                && upper != null
                && upper.getInt("number") == lower.getInt("number") + 2) {
            int middle = lower.getInt("number") + 1;
            for (int i = 0; i < season.length(); i++)
                if (season.getJSONObject(i).getInt("number") == middle)
                    proof.episode = season.getJSONObject(i);
        }
        return proof;
    }
}
