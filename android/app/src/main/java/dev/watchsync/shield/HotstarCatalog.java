package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HotstarCatalog {
    static final int ORDER_POLICY = 3;
    interface Gateway {
        JSONObject title(String id) throws Exception;

        Http.Reply trakt(String path) throws Exception;
    }

    final Store store;
    final Gateway gateway;
    final HashMap<String, Double> failedUntil = new HashMap<>();
    final HashSet<String> orderValidated = new HashSet<>();

    HotstarCatalog(Store store, Http http) {
        this.store = store;
        gateway =
                new Gateway() {
                    public JSONObject title(String id) throws Exception {
                        return publicTitle(id);
                    }

                    public Http.Reply trakt(String path) throws Exception {
                        return http.trakt(path, null, false);
                    }
                };
    }

    HotstarCatalog(Store store, Gateway gateway) {
        this.store = store;
        this.gateway = gateway;
    }

    static JSONArray array(Object value) {
        if (value instanceof JSONArray) return (JSONArray) value;
        JSONArray a = new JSONArray();
        if (value instanceof JSONObject) a.put(value);
        return a;
    }

    static JSONObject parsePublic(String page, String id) throws Exception {
        ArrayList<JSONObject> data = new ArrayList<>();
        Matcher scripts =
                Pattern.compile(
                                "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
                                Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                        .matcher(page);
        while (scripts.find()) {
            try {
                Object parsed = PublicJsonLd.parse(scripts.group(1));
                JSONArray list =
                        parsed instanceof JSONArray
                                ? (JSONArray) parsed
                                : new JSONArray().put(parsed);
                for (int i = 0; i < list.length(); i++)
                    if (list.optJSONObject(i) != null) data.add(list.getJSONObject(i));
            } catch (Exception ignored) {
            }
        }
        HashSet<String> roots = new HashSet<>();
        for (JSONObject d : data)
            if ("WebSite".equals(d.optString("@type"))) {
                URI url = new URI(d.optString("url"));
                Matcher path =
                        Pattern.compile("/in/shows/[^/]+/(\\d+)/[^/]+/(\\d+)/watch/?")
                                .matcher(url.getRawPath() == null ? "" : url.getRawPath());
                if ("https".equals(url.getScheme())
                        && "www.hotstar.com".equals(url.getHost())
                        && url.getUserInfo() == null
                        && (url.getPort() == -1 || url.getPort() == 443)
                        && url.getFragment() == null
                        && path.matches()
                        && id.equals(path.group(2))) roots.add(path.group(1));
            }
        if (roots.size() != 1)
            throw new IllegalArgumentException("Canonical episode ID missing or mismatched");
        ArrayList<JSONObject> episodes = new ArrayList<>();
        for (JSONObject d : data)
            if ("TVSeries".equals(d.optString("@type")) && !d.optString("name").isEmpty()) {
                JSONArray seasons = array(d.opt("containsSeason"));
                for (int s = 0; s < seasons.length(); s++) {
                    JSONObject season = seasons.getJSONObject(s);
                    if (!"TVSeason".equals(season.optString("@type"))) continue;
                    JSONArray items = array(season.opt("episode"));
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject ep = items.getJSONObject(i);
                        if ("TVEpisode".equals(ep.optString("@type")))
                            episodes.add(
                                    new JSONObject()
                                            .put("provider_show_id", roots.iterator().next())
                                            .put("series_name", d.getString("name"))
                                            .put("season", season.getInt("seasonNumber"))
                                            .put("episode", ep.getInt("episodeNumber"))
                                            .put("episode_name", ep.getString("name"))
                                            .put(
                                                    "release_date",
                                                    EpisodeMatch.isoDate(
                                                            ep.optString("datePublished"))));
                    }
                }
            }
        if (episodes.size() != 1)
            throw new IllegalArgumentException("Structured TV episode missing or ambiguous");
        JSONObject result = episodes.get(0);
        ArrayList<JSONObject> videos = new ArrayList<>();
        for (JSONObject d : data)
            if ("VideoObject".equals(d.optString("@type"))
                    && MediaNames.normalized(d.optString("name"))
                            .equals(MediaNames.normalized(result.getString("episode_name"))))
                videos.add(d);
        if (videos.size() != 1) throw new IllegalArgumentException("Public video title conflict");
        Matcher duration =
                Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?")
                        .matcher(videos.get(0).optString("duration"));
        if (!duration.matches()) throw new IllegalArgumentException("Public duration unavailable");
        double seconds = 0;
        int[] scale = {3600, 60, 1};
        for (int i = 0; i < 3; i++)
            if (duration.group(i + 1) != null)
                seconds += Double.parseDouble(duration.group(i + 1)) * scale[i];
        if (seconds <= 0) throw new IllegalArgumentException("Invalid duration");
        return result.put("duration", seconds)
                .put("canonical_episode_id", id)
                .put("catalog_url", "https://www.hotstar.com/in/" + id);
    }

    String publicPage(String id) throws Exception {
        if (!id.matches("[0-9]{8,12}")) throw new IllegalArgumentException("Invalid provider ID");
        JSONObject headers =
                new JSONObject()
                        .put(
                                "User-Agent",
                                "ShieldWatchSyncMetadataBot/0.1 (Googlebot-compatible; public"
                                        + " metadata only)")
                        .put("Accept", "text/html");
        Http.Reply reply = Http.call("https://www.hotstar.com/in/" + id, headers, null, 4_000_000);
        if (reply.code != 200) throw new IllegalStateException("Public catalog HTTP " + reply.code);
        return reply.body;
    }

    JSONObject publicTitle(String id) throws Exception {
        String page = publicPage(id);
        return HotstarMovieCatalog.declared(page)
                ? HotstarMovieCatalog.parsePublic(page, id)
                : parsePublic(page, id);
    }

    JSONObject publicEpisode(String id) throws Exception {
        return parsePublic(publicPage(id), id);
    }

    JSONObject verify(JSONObject mapping) throws Exception {
        if ("hotstar_trakt".equals(mapping.optString("provider")))
            return HotstarAssetCatalog.verify(mapping);
        if ("movie".equals(mapping.optString("media_type")))
            return HotstarMovieCatalog.verify(
                    publicTitle(mapping.getString("provider_id")), mapping);
        JSONObject p = publicEpisode(mapping.getString("provider_id"));
        if (p.getInt("season") != mapping.getInt("season")
                || p.getInt("episode") != mapping.getInt("episode")
                || !MediaNames.normalized(p.getString("episode_name"))
                        .equals(MediaNames.normalized(mapping.getString("episode_name")))
                || Math.abs(p.getDouble("duration") - mapping.getDouble("duration")) > 3)
            throw new IllegalStateException("Native catalog preflight identity conflict");
        return p;
    }

    static String matchMethod(JSONObject metadata, JSONObject episode, boolean uniqueShow) {
        return EpisodeMatch.method(
                metadata,
                episode,
                uniqueShow,
                metadata.optString("canonical_episode_id").matches("[0-9]+")
                        && metadata.optString("provider_show_id").matches("[0-9]+"),
                false);
    }

    static String articleTitle(String title) {
        return MediaNames.normalized(
                Normalizer.normalize(title, Normalizer.Form.NFC)
                        .trim()
                        .replaceFirst("(?iu)^the[\\s\\p{Z}]+", ""));
    }

    static JSONObject seasonTitle(JSONObject metadata, JSONArray episodes) throws Exception {
        if (episodes.length() == 0 || episodes.length() > 2000)
            throw new IllegalArgumentException("Hotstar season list unavailable or unbounded");
        String raw = metadata.optString("episode_name"),
                title = MediaNames.normalized(raw),
                article = articleTitle(raw);
        int season = metadata.optInt("season");
        JSONObject selected = null, variant = null;
        int variants = 0;
        HashSet<Long> ids = new HashSet<>();
        HashSet<Integer> numbers = new HashSet<>();
        for (int i = 0; i < episodes.length(); i++) {
            JSONObject e = episodes.getJSONObject(i);
            long id = e.optJSONObject("ids") == null ? 0 : e.getJSONObject("ids").optLong("trakt");
            if (e.optInt("season") != season
                    || e.optInt("number") < 1
                    || id <= 0
                    || !ids.add(id)
                    || !numbers.add(e.optInt("number")))
                throw new IllegalArgumentException("Hotstar season list identity conflict");
            if (!title.isEmpty() && title.equals(MediaNames.normalized(e.optString("title")))) {
                if (selected != null)
                    throw new IllegalArgumentException("Hotstar season title ambiguous");
                selected = e;
            }
            if (!article.isEmpty() && article.equals(articleTitle(e.optString("title")))) {
                variant = e;
                variants++;
            }
        }
        if (selected != null) return selected;
        if (variants > 1)
            throw new IllegalArgumentException("Hotstar article-normalized season title ambiguous");
        return variant;
    }

    static boolean orderRecheck(JSONObject m) {
        return "exact_numbering_unique_show".equals(m.optString("episode_match_method"))
                && m.optInt("episode_order_policy") < ORDER_POLICY;
    }

    boolean verifiedAlias(JSONObject show, String name) throws Exception {
        long id = show.getJSONObject("ids").getLong("trakt");
        if (id <= 0 || MediaNames.normalized(name).isEmpty()) return false;
        Http.Reply reply = gateway.trakt("/shows/" + id + "/aliases");
        if (reply.code != 200)
            throw new IllegalStateException("Trakt show aliases HTTP " + reply.code);
        JSONArray aliases = new JSONArray(reply.body);
        for (int i = 0; i < aliases.length(); i++)
            if (MediaNames.normalized(name)
                    .equals(MediaNames.normalized(aliases.getJSONObject(i).optString("title"))))
                return true;
        return false;
    }

    JSONObject resolve(JSONObject point) throws Exception {
        if (HotstarAssetCatalog.eligible(point))
            return HotstarAssetCatalog.resolve(store, gateway, point);
        String id = point.optString("provider_id"), label = point.optString("title");
        double duration = point.optDouble("duration");
        Matcher match = Pattern.compile("S(\\d+)\\s+E(\\d+)\\s+(.+)").matcher(label);
        boolean numbered = match.matches();
        JSONObject cached = store.mapping(id);
        if (cached != null) {
            if ("movie".equals(cached.optString("media_type"))) {
                HotstarMovieCatalog.enrich(point, cached);
                return cached;
            }
            if (numbered
                    && label.equals(cached.optString("cast_title"))
                    && Math.abs(duration - cached.optDouble("duration")) <= 1
                    && (!point.has("hotstar_show_id")
                            || point.optString("hotstar_show_id")
                                    .equals(cached.optString("provider_show_id")))) {
                if (!orderRecheck(cached)
                        && (!"exact_numbering_unique_show"
                                        .equals(cached.optString("episode_match_method"))
                                || orderValidated.contains(id))) return cached;
            } else {
                store.review(point, "Cached identity conflicts with title or duration");
                return null;
            }
        }
        if (failedUntil.containsKey(id) && failedUntil.get(id) > Store.now()) return null;
        failedUntil.put(id, Store.now() + 60);
        JSONObject provider;
        try {
            provider = gateway.title(id);
        } catch (Exception e) {
            store.review(
                    point,
                    "Public metadata unavailable: "
                            + e.getClass().getSimpleName()
                            + ": "
                            + e.getMessage());
            return null;
        }
        if ("movie".equals(provider.optString("media_type")))
            return new HotstarMovieCatalog(store, path -> gateway.trakt(path))
                    .resolve(point, provider);
        if (!numbered) {
            store.review(point, "Regular TV episode label unavailable");
            return null;
        }
        int season = Integer.parseInt(match.group(1)), number = Integer.parseInt(match.group(2));
        String title = match.group(3);
        if (point.has("hotstar_show_id")
                && !point.getString("hotstar_show_id")
                        .equals(provider.getString("provider_show_id"))) {
            store.review(point, "Hotstar local/public series ID conflict");
            return null;
        }
        if (season != provider.getInt("season")
                || number != provider.getInt("episode")
                || !MediaNames.normalized(title)
                        .equals(MediaNames.normalized(provider.getString("episode_name")))
                || Math.abs(duration - provider.getDouble("duration")) > 3) {
            store.review(point, "Live and public episode metadata disagree");
            return null;
        }
        String name = provider.getString("series_name"),
                root = provider.getString("provider_show_id");
        JSONObject previous = store.get("series:" + root);
        JSONArray candidates = new JSONArray();
        if (previous != null
                && (MediaNames.normalized(name)
                                .equals(MediaNames.normalized(previous.optString("title")))
                        || name.equals(previous.optString("verified_hotstar_alias"))))
            candidates.put(previous);
        else {
            Http.Reply search =
                    gateway.trakt(
                            "/search/show?query="
                                    + URLEncoder.encode(name, "UTF-8")
                                    + "&fields=title&limit=100");
            if (search.code != 200)
                throw new IllegalStateException("Trakt catalog search HTTP " + search.code);
            JSONArray hits = new JSONArray(search.body);
            if (hits.length() >= 100) {
                store.review(point, "Trakt search requires pagination to establish uniqueness");
                return null;
            }
            for (int i = 0; i < hits.length(); i++) {
                JSONObject show = hits.getJSONObject(i).optJSONObject("show");
                if (show != null
                        && MediaNames.normalized(name)
                                .equals(MediaNames.normalized(show.optString("title"))))
                    candidates.put(show);
            }
            if (candidates.length() == 0 && hits.length() == 1 && search.pageCount <= 1
                    && search.itemCount <= 1) {
                JSONObject show = hits.getJSONObject(0).optJSONObject("show");
                if (show != null && verifiedAlias(show, name))
                    candidates.put(show.put("verified_hotstar_alias", name));
            }
        }
        ArrayList<JSONObject> exact = new ArrayList<>();
        JSONObject selected = null;
        String matchMethod = "";
        JSONArray selectedAnchors = null;
        for (int i = 0; i < candidates.length(); i++) {
            JSONObject show = candidates.getJSONObject(i);
            String seasonPath =
                    "/shows/" + show.getJSONObject("ids").getLong("trakt") + "/seasons/" + season;
            Http.Reply reply = gateway.trakt(seasonPath + "/episodes/" + number + "?extended=full");
            if (reply.code != 200 && reply.code != 404)
                throw new IllegalStateException("Trakt episode HTTP " + reply.code);
            JSONObject ep = reply.code == 200 ? reply.object() : null;
            boolean alias = show.has("verified_hotstar_alias");
            String method = ep == null ? "" : matchMethod(provider, ep, !alias && candidates.length() == 1);
            if (alias && method.isEmpty()) continue;
            if (reply.code == 404 || "exact_numbering_unique_show".equals(method)) {
                Http.Reply all = gateway.trakt(seasonPath + "?extended=full");
                if (all.code != 200)
                    throw new IllegalStateException("Trakt season order HTTP " + all.code);
                JSONArray seasonEpisodes = new JSONArray(all.body);
                JSONObject byTitle = seasonTitle(provider, seasonEpisodes);
                if (byTitle != null) {
                    ep = byTitle;
                    method =
                            MediaNames.normalized(provider.optString("episode_name"))
                                            .equals(MediaNames.normalized(ep.optString("title")))
                                    ? "exact_title_season_order"
                                    : "article_normalized_title_season_order";
                } else {
                    JSONArray saved = store.rows("SELECT value FROM mappings LIMIT 2000"),
                            anchors = new JSONArray();
                    for (int a = 0; a < saved.length(); a++)
                        anchors.put(new JSONObject(saved.getJSONObject(a).getString("value")));
                    HotstarSeasonOrder.Proof order =
                            HotstarSeasonOrder.bracket(
                                    provider,
                                    show.getJSONObject("ids").getLong("trakt"),
                                    seasonEpisodes,
                                    anchors);
                    if (order.episode != null) {
                        ep = order.episode;
                        method = "exact_numbering_verified_season_order";
                        selectedAnchors = order.anchors;
                    } else if (order.shifted) {
                        store.review(
                                point,
                                "Known season numbering differs; title variant needs two exact"
                                        + " adjacent anchors");
                        continue;
                    }
                }
            }
            if (!method.isEmpty()) {
                exact.add(ep);
                selected = show;
                matchMethod = method;
            }
        }
        if (exact.size() != 1) {
            store.review(point, "Exact Trakt series/season/episode/title missing or ambiguous");
            return null;
        }
        JSONObject m =
                new JSONObject()
                        .put("provider_id", id)
                        .put("provider_show_id", root)
                        .put("show", selected.getString("title"))
                        .put("year", selected.optInt("year"))
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", exact.get(0).getJSONObject("ids").getLong("trakt"))
                        .put("season", season)
                        .put("episode", number)
                        .put("episode_name", title)
                        .put("cast_title", label)
                        .put("duration", duration)
                        .put("catalog_url", provider.getString("catalog_url"))
                        .put("public_catalog_metadata", provider)
                        .put(
                                "provenance",
                                "Native automatic public canonical episode + structured TV metadata"
                                        + " + unique exact Trakt match")
                        .put("resolved_at", Store.now());
        m.put("episode_order_policy", ORDER_POLICY)
                .put("trakt_season", exact.get(0).getInt("season"))
                .put("trakt_episode", exact.get(0).getInt("number"));
        EpisodeMatch.annotate(store, m, exact.get(0), matchMethod);
        if (selectedAnchors != null) m.put("season_order_anchors", selectedAnchors);
        store.mapping(m);
        if ("exact_numbering_unique_show".equals(matchMethod)) orderValidated.add(id);
        else if (number != exact.get(0).getInt("number")) orderValidated.clear();
        store.put("series:" + root, selected);
        store.event("identity_resolved", m);
        return m;
    }
}
