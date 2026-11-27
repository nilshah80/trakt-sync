package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Unique exact Trakt episode plus a matching Plex GUID when Trakt publishes it. */
final class PlexCatalog {
    final Store store;
    final Http http;

    PlexCatalog(Store s, Http h) {
        store = s;
        http = h;
    }

    static String traktGuid(JSONObject episode) {
        JSONObject ids = episode.optJSONObject("ids"),
                plex = ids == null ? null : ids.optJSONObject("plex");
        return plex == null || plex.isNull("guid") ? "" : plex.optString("guid");
    }

    static boolean guidAgrees(String local, JSONObject episode) {
        String published = traktGuid(episode);
        if (!PlexSource.publicGuid(local)) return false;
        String id = local.substring(local.lastIndexOf('/') + 1);
        return published.isEmpty()
                || published.matches("[0-9a-f]{24}") && id.equals(published)
                || PlexSource.publicGuid(published) && local.equals(published);
    }

    /** All overlapping published IDs must agree; one match can repair a stale Plex GUID. */
    static int externalAgreement(JSONObject metadata, JSONObject media) {
        JSONObject local = metadata.optJSONObject("external_ids"),
                remote = media.optJSONObject("ids");
        if (local == null || remote == null) return 0;
        int matches = 0;
        for (String provider : new String[] {"tmdb", "tvdb", "imdb"}) {
            String a = local.optString(provider),
                    b = remote.isNull(provider) ? "" : remote.optString(provider);
            if (a.isEmpty() || b.isEmpty()) continue;
            if (!a.equals(b)) return -1;
            matches++;
        }
        return matches > 0 ? 1 : 0;
    }

    static boolean identityAgrees(JSONObject metadata, JSONObject media) {
        int external = externalAgreement(metadata, media);
        return external >= 0
                && (guidAgrees(metadata.optString("plex_guid"), media) || external > 0);
    }

    static String matchMethod(JSONObject metadata, JSONObject episode, boolean uniqueShow) {
        if (!PlexSource.episodeGuid(metadata.optString("plex_guid"))
                || !identityAgrees(metadata, episode)) return "";
        boolean external = externalAgreement(metadata, episode) > 0;
        String method =
                EpisodeMatch.method(
                        metadata,
                        episode,
                        uniqueShow,
                        true,
                        external || !traktGuid(episode).isEmpty());
        return external && !method.isEmpty() ? "shared_external_episode_id" : method;
    }

    static JSONObject qualifiedSeries(String label) throws Exception {
        Matcher m =
                Pattern.compile("^(.+?)\\s+\\(([0-9]{4})\\)\\s*$")
                        .matcher(label == null ? "" : label.trim());
        if (!m.matches()) return null;
        String name = m.group(1).trim();
        int year = Integer.parseInt(m.group(2));
        if (name.isEmpty() || year < 1888 || year > 2100) return null;
        return new JSONObject().put("title", name).put("year", year);
    }

    static String seriesQuery(String label) throws Exception {
        JSONObject q = qualifiedSeries(label);
        return q == null ? label : q.getString("title");
    }

    static ArrayList<JSONObject> seriesCandidates(JSONArray hits, String label) throws Exception {
        ArrayList<JSONObject> exact = EpisodeMatch.shows(hits, label, 0);
        if (!exact.isEmpty()) return exact;
        JSONObject q = qualifiedSeries(label);
        return q == null ? exact : EpisodeMatch.shows(hits, q.getString("title"), q.getInt("year"));
    }

    static boolean seriesAgrees(JSONObject metadata, JSONObject mapping) throws Exception {
        String label = MovieMatch.text(metadata, "series_name"),
                canonical = MovieMatch.text(mapping, "show");
        String labelKey = MediaNames.normalized(label),
                canonicalKey = MediaNames.normalized(canonical);
        if (labelKey.isEmpty() || canonicalKey.isEmpty()) return false;
        if (labelKey.equals(canonicalKey)) return true;
        JSONObject q = qualifiedSeries(label);
        return q != null
                && "terminal_year_qualified_label".equals(mapping.optString("series_match_method"))
                && q.getInt("year") == mapping.optInt("show_year")
                && MediaNames.normalized(q.getString("title"))
                        .equals(MediaNames.normalized(canonical));
    }

    static JSONObject verify(JSONObject mapping) throws Exception {
        if ("movie".equals(mapping.optString("media_type")))
            return PlexMovieCatalog.verify(mapping);
        JSONObject p = mapping.getJSONObject("plex_metadata");
        if (!PlexSource.episodeGuid(p.optString("plex_guid"))
                || !p.getString("plex_guid").equals(mapping.optString("plex_guid"))
                || p.getInt("season") != mapping.getInt("season")
                || p.getInt("episode") != mapping.getInt("episode")
                || !seriesAgrees(p, mapping)
                || !MediaNames.normalized(p.getString("episode_name"))
                        .equals(MediaNames.normalized(mapping.getString("episode_name")))
                || Math.abs(p.getDouble("duration") - mapping.getDouble("duration")) > 1)
            throw new IllegalArgumentException("Plex saved identity conflict");
        return p;
    }

    JSONObject resolve(JSONObject point) throws Exception {
        if ("movie".equals(point.optString("media_type")))
            return new PlexMovieCatalog(store, http).resolve(point);
        JSONObject meta = point.getJSONObject("plex_metadata");
        String guid = meta.getString("plex_guid"), id = point.getString("provider_id");
        if (!PlexSource.episodeGuid(guid)
                || !id.equals("plex:" + guid.substring("plex://episode/".length())))
            throw new IllegalArgumentException("Plex local GUID conflict");
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            if (PlexSource.identityAgrees(meta, verify(cached))
                    && externalAgreement(
                                    meta,
                                    new JSONObject()
                                            .put("ids", cached.optJSONObject("trakt_episode_ids")))
                            >= 0
                    && point.optString("title").equals(cached.optString("cast_title")))
                return cached;
            store.review(point, "Plex cached identity conflict");
            return null;
        }
        String name = meta.getString("series_name");
        int season = meta.getInt("season"), number = meta.getInt("episode");
        Http.Reply search =
                http.trakt(
                        "/search/show?query="
                                + URLEncoder.encode(seriesQuery(name), "UTF-8")
                                + "&fields=title&limit=100",
                        null,
                        false);
        if (search.code != 200)
            throw new IllegalStateException("Trakt Plex search HTTP " + search.code);
        JSONArray hits = new JSONArray(search.body);
        if (hits.length() >= 100) throw new IllegalArgumentException("Trakt Plex search truncated");
        ArrayList<JSONObject> candidates = seriesCandidates(hits, name), exact = new ArrayList<>();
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
            if (r.code != 200) throw new IllegalStateException("Trakt Plex episode HTTP " + r.code);
            JSONObject ep = r.object();
            String method = matchMethod(meta, ep, candidates.size() == 1);
            if (!method.isEmpty()) {
                exact.add(ep);
                selected = show;
                matchMethod = method;
            }
        }
        if (exact.size() != 1) {
            store.review(point, "Plex exact Trakt episode missing, ambiguous or GUID conflict");
            return null;
        }
        JSONObject m =
                new JSONObject()
                        .put("provider", "plex")
                        .put("provider_id", id)
                        .put("plex_guid", guid)
                        .put("show", selected.getString("title"))
                        .put("show_year", selected.optInt("year"))
                        .put(
                                "series_match_method",
                                MediaNames.normalized(name)
                                                .equals(
                                                        MediaNames.normalized(
                                                                selected.getString("title")))
                                        ? "exact_title"
                                        : "terminal_year_qualified_label")
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", exact.get(0).getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_ids", exact.get(0).getJSONObject("ids"))
                        .put("season", season)
                        .put("episode", number)
                        .put("episode_name", meta.getString("episode_name"))
                        .put("cast_title", point.getString("title"))
                        .put("duration", point.getDouble("duration"))
                        .put("plex_metadata", meta)
                        .put("trakt_plex_guid_verified", !traktGuid(exact.get(0)).isEmpty())
                        .put(
                                "provenance",
                                "Matching local Plex playback metadata, exact series title or"
                                    + " explicit terminal-year label, unique numbered Trakt episode"
                                    + " and published Plex GUID check")
                        .put("resolved_at", Store.now());
        EpisodeMatch.annotate(store, m, exact.get(0), matchMethod);
        store.mapping(m);
        store.event("identity_resolved", m);
        return m;
    }
}
