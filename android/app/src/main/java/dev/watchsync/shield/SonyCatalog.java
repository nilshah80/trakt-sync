package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public, credential-free discovery. No per-show or per-episode mapping constants. */
class SonyCatalog {
    static final String BASE = "https://apiv2.sonyliv.com/AGL/4.8/A/ENG/WEB/IN/MH/";
    final Store store;
    final Http http;
    final java.util.LinkedHashMap<String, JSONObject> pages = new java.util.LinkedHashMap<>();
    int pageCharacters;

    SonyCatalog(Store store, Http http) {
        this.store = store;
        this.http = http;
    }

    JSONObject get(String path) throws Exception {
        Http.Reply r =
                Http.call(
                        BASE + path,
                        new JSONObject().put("Accept", "application/json"),
                        null,
                        5_000_000);
        if (r.code != 200) throw new IllegalStateException("Sony catalog HTTP " + r.code);
        return r.object().getJSONObject("resultObj");
    }

    /** Reuse bounded public pages across catalog-budget retries, never signed media URLs. */
    JSONObject page(String path) throws Exception {
        JSONObject cached = pages.get(path);
        double now = Store.now();
        if (cached != null && now >= cached.optDouble("at") && now - cached.optDouble("at") < 86400)
            return cached.getJSONObject("result");
        JSONObject raw = get(path);
        ArrayList<JSONObject> records = new ArrayList<>();
        metadata(raw, records);
        JSONArray compact = new JSONArray();
        for (JSONObject record : records) {
            JSONObject m = new JSONObject();
            for (String key :
                    new String[] {
                        "objectSubtype",
                        "contentId",
                        "episodeNumber",
                        "title",
                        "duration",
                        "episodeTitle",
                        "seasonNumber",
                        "season",
                        "year",
                        "originalAirDate",
                        "advertisingInfoList"
                    }) if (record.has(key)) m.put(key, record.get(key));
            JSONObject emf = record.optJSONObject("emfAttributes");
            if (emf != null)
                m.put(
                        "emfAttributes",
                        new JSONObject()
                                .put("tv_sprite_image_url", emf.optString("tv_sprite_image_url"))
                                .put(
                                        "episode_series_sequence",
                                        emf.optInt("episode_series_sequence")));
            compact.put(new JSONObject().put("metadata", m));
        }
        JSONObject result =
                new JSONObject().put("total", raw.optInt("total", -1)).put("records", compact);
        int size = result.toString().length();
        JSONObject prior = pages.remove(path);
        if (prior != null) pageCharacters -= prior.optInt("characters");
        if (size <= 1_000_000) {
            pages.put(
                    path,
                    new JSONObject().put("at", now).put("result", result).put("characters", size));
            pageCharacters += size;
        }
        while (pages.size() > 128 || pageCharacters > 1_000_000)
            pageCharacters -= pages.remove(pages.keySet().iterator().next()).optInt("characters");
        return result;
    }

    static void metadata(Object value, ArrayList<JSONObject> out) throws Exception {
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            JSONObject m = o.optJSONObject("metadata");
            if (m != null) out.add(m);
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!k.equals("metadata")) metadata(o.opt(k), out);
            }
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) metadata(a.opt(i), out);
        }
    }

    static String titleKey(String s) {
        return MediaNames.normalized(
                s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\b(the|a|an|in|on|at)\\b", ""));
    }

    static boolean assetMatches(JSONObject metadata, String stem) {
        return metadata.optJSONObject("emfAttributes") != null
                && metadata.optJSONObject("emfAttributes")
                        .optString("tv_sprite_image_url")
                        .contains("/" + stem + "_");
    }

    /** Public metadata and packaged playback can differ by a few seconds for the same asset. */
    static boolean durationMatches(double catalog, double player) {
        return Double.isFinite(catalog)
                && Double.isFinite(player)
                && catalog > 0
                && player > 0
                && catalog <= 86400
                && player <= 86400
                && Math.abs(catalog - player) <= 5;
    }

    JSONObject verify(JSONObject mapping) throws Exception {
        JSONObject old = mapping.getJSONObject("public_catalog_metadata");
        ArrayList<JSONObject> values = new ArrayList<>();
        metadata(get("CONTENT/DETAIL/VOD/" + old.getLong("content_id")), values);
        int matches = 0;
        for (JSONObject m : values)
            if (m.optLong("contentId") == old.getLong("content_id")
                    && m.optInt("episodeNumber") == old.getInt("episode")
                    && MediaNames.normalized(m.optString("title"))
                            .equals(MediaNames.normalized(old.getString("series_name")))
                    && m.optString("episodeTitle").equals(old.getString("episode_name"))
                    && Math.abs(m.optDouble("duration") - old.getDouble("duration")) <= 1
                    && assetMatches(m, old.getString("asset_stem"))) matches++;
        if (matches != 1)
            throw new IllegalArgumentException("Sony restart catalog identity conflict");
        return old;
    }

    JSONObject provider(JSONObject p) throws Exception {
        String series = p.getString("series_title"), stem = p.getString("asset_stem");
        Matcher n = Pattern.compile("_Ep([0-9]+)$", Pattern.CASE_INSENSITIVE).matcher(stem);
        if (!n.find()) throw new IllegalArgumentException("No episode number");
        int number = Integer.parseInt(n.group(1));
        JSONObject cached = store.get("sony-series:" + MediaNames.normalized(series));
        long showId;
        if (cached != null) showId = cached.getLong("id");
        else {
            ArrayList<JSONObject> hits = new ArrayList<>();
            metadata(get("TRAY/SEARCH?query=" + URLEncoder.encode(series, "UTF-8")), hits);
            java.util.HashSet<Long> ids = new java.util.HashSet<>();
            for (JSONObject m : hits)
                if ("SHOW".equals(m.optString("objectSubtype"))
                        && MediaNames.normalized(series)
                                .equals(MediaNames.normalized(m.optString("title"))))
                    ids.add(m.getLong("contentId"));
            if (ids.size() != 1)
                throw new IllegalArgumentException("Sony series missing or ambiguous");
            showId = ids.iterator().next();
            store.put(
                    "sony-series:" + MediaNames.normalized(series),
                    new JSONObject().put("id", showId));
        }
        ArrayList<JSONObject> bundles = new ArrayList<>();
        metadata(
                get(
                        "TRAY/SEARCH/VOD?filter_parentId="
                                + showId
                                + "&filter_contentType=BUNDLE&from=0&to=49"),
                bundles);
        ArrayList<JSONObject> exact = new ArrayList<>();
        JSONObject selectedRange = null;
        String bundle = p.optString("sony_bundle");
        for (JSONObject b : bundles) {
            if (!bundle.isEmpty() && !bundle.equals(String.valueOf(b.optInt("season")))) continue;
            long id = b.optLong("contentId");
            if (id == 0) continue;
            JSONArray order = new JSONArray();
            JSONObject range =
                    new JSONObject()
                            .put("id", id)
                            .put("provider_show_id", showId)
                            .put("type", b.optString("objectSubtype"))
                            .put("title", b.optString("title"))
                            .put("episodes", order)
                            .put("complete", false);
            for (int from = 0; from < 1000; from += 15) {
                JSONObject result =
                        page(
                                "TRAY/SEARCH/VOD?filter_parentId="
                                        + id
                                        + "&filter_contentType=VOD&from="
                                        + from
                                        + "&to="
                                        + (from + 14));
                ArrayList<JSONObject> eps = new ArrayList<>();
                metadata(result, eps);
                for (JSONObject m : eps)
                    if ("EPISODE".equals(m.optString("objectSubtype"))) {
                        order.put(SonyEpisodeOrder.entry(m));
                        if (m.optInt("episodeNumber") == number
                                && MediaNames.normalized(series)
                                        .equals(MediaNames.normalized(m.optString("title")))
                                && durationMatches(
                                        m.optDouble("duration"), p.getDouble("duration"))
                                && assetMatches(m, stem)) {
                            exact.add(m);
                            selectedRange = range;
                        }
                    }
                if (from + 15 >= result.optInt("total") || eps.isEmpty()) {
                    range.put("complete", result.optInt("total", -1) == order.length());
                    break;
                }
            }
        }
        if (exact.size() != 1)
            throw new IllegalArgumentException(
                    "Sony asset/episode/title/duration missing or ambiguous");
        JSONObject m = exact.get(0);
        JSONArray cues = new JSONArray();
        JSONArray ads = m.optJSONArray("advertisingInfoList");
        if (ads != null)
            for (int i = 0; i < ads.length(); i++) {
                JSONArray a = ads.getJSONObject(i).optJSONArray("cuePointList");
                if (a != null)
                    for (int k = 0; k < a.length(); k++)
                        cues.put(a.getJSONObject(k).optDouble("contentTimePosition"));
            }
        return new JSONObject()
                .put("provider_show_id", showId)
                .put("content_id", m.getLong("contentId"))
                .put("series_name", series)
                .put("episode", number)
                .put("episode_name", m.getString("episodeTitle"))
                .put("season", m.optInt("seasonNumber"))
                .put("year", m.optInt("year"))
                .put(
                        "absolute_number",
                        m.optJSONObject("emfAttributes") == null
                                ? 0
                                : m.optJSONObject("emfAttributes")
                                        .optInt("episode_series_sequence"))
                .put("order_range", selectedRange)
                .put("release_date", EpisodeMatch.isoDate(m.optString("originalAirDate")))
                .put("duration", m.getDouble("duration"))
                .put("ad_cues", cues)
                .put("asset_stem", stem)
                .put("sony_bundle", m.optInt("season"))
                .put("catalog_url", BASE + "CONTENT/DETAIL/VOD/" + m.getLong("contentId"));
    }

    static String matchMethod(JSONObject metadata, JSONObject episode, boolean uniqueShow)
            throws Exception {
        int season = metadata.optInt("season"), number = metadata.optInt("episode");
        double duration = metadata.optDouble("duration");
        boolean canonical =
                metadata.optLong("content_id") > 0 && !metadata.optString("asset_stem").isEmpty();
        if (!canonical
                || number < 1
                || episode.optInt("number") != number
                || episode.optInt("season") < 1
                || season > 0 && season != episode.optInt("season")
                || episode.optJSONObject("ids") == null
                || episode.optJSONObject("ids").optLong("trakt") <= 0
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400) return "";
        // Soft article/preposition variants are only order anchors, where
        // multiple unique neighbours must independently prove the sequence.
        String title = MediaNames.normalized(metadata.optString("episode_name"));
        if (!title.isEmpty() && title.equals(MediaNames.normalized(episode.optString("title"))))
            return "exact_title_across_seasons";
        // A bundle/year or an iterated Trakt season is not canonical provider numbering.
        if (season < 1) return "";
        return EpisodeMatch.method(metadata, episode, uniqueShow, true, false);
    }

    JSONObject resolve(JSONObject p) throws Exception {
        String id = p.getString("provider_id");
        JSONObject old = store.mapping(id);
        if (old != null) {
            if (Math.abs(old.optDouble("duration") - p.optDouble("duration")) <= 1
                    && MediaNames.normalized(old.optString("show"))
                            .equals(MediaNames.normalized(p.optString("series_title")))) return old;
            store.review(p, "Sony cached identity conflict");
            return null;
        }
        JSONObject meta = provider(p);
        String series = meta.getString("series_name");
        Http.Reply search =
                http.trakt(
                        "/search/show?query="
                                + URLEncoder.encode(series, "UTF-8")
                                + "&fields=title&limit=100",
                        null,
                        false);
        if (search.code != 200) throw new IllegalStateException("Trakt search HTTP " + search.code);
        JSONArray hits = new JSONArray(search.body);
        if (hits.length() >= 100) throw new IllegalArgumentException("Trakt search truncated");
        ArrayList<JSONObject> candidates = EpisodeMatch.shows(hits, series, 0),
                matches = new ArrayList<>(),
                numbered = new ArrayList<>();
        JSONObject selected = null;
        String matchMethod = "";
        int number = meta.getInt("episode");
        for (JSONObject show : candidates) {
            long showId = show.getJSONObject("ids").getLong("trakt");
            Http.Reply seasons = http.trakt("/shows/" + showId + "/seasons", null, false);
            if (seasons.code != 200)
                throw new IllegalStateException("Trakt seasons HTTP " + seasons.code);
            JSONArray ss = new JSONArray(seasons.body);
            for (int k = 0; k < ss.length(); k++) {
                int season = ss.getJSONObject(k).optInt("number");
                if (season <= 0) continue;
                Http.Reply ep =
                        http.trakt(
                                "/shows/"
                                        + showId
                                        + "/seasons/"
                                        + season
                                        + "/episodes/"
                                        + number
                                        + "?extended=full",
                                null,
                                false);
                if (ep.code == 404) continue;
                if (ep.code != 200)
                    throw new IllegalStateException("Trakt episode HTTP " + ep.code);
                JSONObject e = ep.object();
                if (candidates.size() == 1) numbered.add(e);
                String method = matchMethod(meta, e, candidates.size() == 1);
                if (!method.isEmpty()) {
                    matches.add(e);
                    selected = show;
                    matchMethod = method;
                }
            }
        }
        if (matches.isEmpty() && candidates.size() == 1) {
            JSONObject numberedTarget = null;
            int absoluteMatches = 0;
            for (JSONObject e : numbered)
                if (e.optInt("number_abs") == meta.optInt("absolute_number")
                        && meta.optInt("absolute_number") > 0) {
                    numberedTarget = e;
                    absoluteMatches++;
                }
            if (absoluteMatches == 1) {
                JSONObject show = candidates.get(0);
                Http.Reply all =
                        http.trakt(
                                "/shows/"
                                        + show.getJSONObject("ids").getLong("trakt")
                                        + "/seasons/"
                                        + numberedTarget.getInt("season")
                                        + "/episodes?extended=full",
                                null,
                                false);
                if (all.code != 200)
                    throw new IllegalStateException("Trakt order HTTP " + all.code);
                JSONArray seasonEpisodes = new JSONArray(all.body);
                JSONObject proof = SonyEpisodeOrder.prove(meta, show, seasonEpisodes);
                if (proof != null
                        && proof.optLong("trakt_episode_id")
                                == numberedTarget.getJSONObject("ids").getLong("trakt")) {
                    for (int i = 0; i < seasonEpisodes.length(); i++) {
                        JSONObject e = seasonEpisodes.getJSONObject(i);
                        if (e.getJSONObject("ids").getLong("trakt")
                                == proof.getLong("trakt_episode_id")) {
                            matches.add(e);
                            selected = show;
                            matchMethod = "verified_absolute_order";
                            meta.put("absolute_order_proof", proof);
                            break;
                        }
                    }
                }
            }
        }
        meta.remove("order_range");
        if (matches.size() != 1) {
            store.review(p, "Sony verified episode match missing or ambiguous");
            return null;
        }
        JSONObject e = matches.get(0);
        JSONObject mapping =
                new JSONObject()
                        .put("provider", "sonyliv")
                        .put("provider_id", id)
                        .put("provider_show_id", meta.getLong("provider_show_id"))
                        .put("show", selected.getString("title"))
                        .put("year", selected.optInt("year"))
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", e.getJSONObject("ids").getLong("trakt"))
                        .put("season", e.getInt("season"))
                        .put("episode", number)
                        .put("episode_name", meta.getString("episode_name"))
                        .put("cast_title", p.getString("title"))
                        .put("duration", p.getDouble("duration"))
                        .put("public_catalog_metadata", meta)
                        .put("catalog_url", meta.getString("catalog_url"))
                        .put(
                                "provenance",
                                "Native Sony session asset matched to public"
                                        + " sprite/episode/title/duration; verified Trakt episode"
                                        + " matching with informational runtime")
                        .put("resolved_at", Store.now());
        EpisodeMatch.annotate(store, mapping, e, matchMethod);
        store.mapping(mapping);
        store.event("identity_resolved", mapping);
        return mapping;
    }
}
