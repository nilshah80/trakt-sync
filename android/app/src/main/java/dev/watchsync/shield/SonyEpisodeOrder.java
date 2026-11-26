package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Proves a bounded absolute order from public episode ranges and exact title anchors. */
final class SonyEpisodeOrder {
    static final int MAX_RANGE = 150, NEIGHBOUR_DISTANCE = 10, MIN_ANCHORS = 3;

    static int number(String stem) {
        try {
            Matcher m = Pattern.compile("_Ep([0-9]+)$", Pattern.CASE_INSENSITIVE).matcher(stem);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    static JSONObject entry(JSONObject raw) throws Exception {
        JSONObject emf = raw.optJSONObject("emfAttributes");
        String stem = "";
        if (emf != null) {
            Matcher m =
                    Pattern.compile("/(Show_[A-Za-z0-9_]+_Ep[0-9]+)_", Pattern.CASE_INSENSITIVE)
                            .matcher(emf.optString("tv_sprite_image_url"));
            if (m.find()) {
                stem = m.group(1);
                if (m.find()) stem = "";
            }
        }
        return new JSONObject()
                .put("content_id", raw.optLong("contentId"))
                .put("series_name", raw.optString("title"))
                .put("episode", raw.optInt("episodeNumber"))
                .put("absolute_number", emf == null ? 0 : emf.optInt("episode_series_sequence"))
                .put("episode_name", raw.optString("episodeTitle"))
                .put("asset_stem", stem)
                .put("duration", raw.optDouble("duration", 0))
                .put("year", raw.optInt("year"));
    }

    static boolean validEntry(JSONObject e, String series, int low, int high) {
        int n = e.optInt("episode");
        double duration = e.optDouble("duration");
        return e.optLong("content_id") > 0
                && n >= low
                && n <= high
                && e.optInt("absolute_number") == n
                && number(e.optString("asset_stem")) == n
                && MediaNames.normalized(series)
                        .equals(MediaNames.normalized(e.optString("series_name")))
                && !SonyCatalog.titleKey(e.optString("episode_name")).isEmpty()
                && Double.isFinite(duration)
                && duration > 0
                && duration <= 86400;
    }

    static JSONObject prove(JSONObject target, JSONObject show, JSONArray episodes)
            throws Exception {
        JSONObject range = target.optJSONObject("order_range");
        String series = target.optString("series_name");
        int n = target.optInt("episode"), year = target.optInt("year");
        if (range == null
                || !range.optBoolean("complete")
                || !"EPISODE_RANGE".equals(range.optString("type"))
                || range.optLong("id") <= 0
                || target.optLong("provider_show_id") <= 0
                || range.optLong("provider_show_id") != target.optLong("provider_show_id")
                || !MediaNames.normalized(series)
                        .equals(MediaNames.normalized(show.optString("title")))
                || year <= 0
                || year != show.optInt("year")
                || show.optJSONObject("ids") == null
                || show.optJSONObject("ids").optLong("trakt") <= 0
                || target.optInt("absolute_number") != n
                || number(target.optString("asset_stem")) != n) return null;
        Matcher bounds =
                Pattern.compile("([0-9]+)\\s*[-–]\\s*([0-9]+)").matcher(range.optString("title"));
        if (!bounds.matches()) return null;
        int low, high;
        try {
            low = Integer.parseInt(bounds.group(1));
            high = Integer.parseInt(bounds.group(2));
        } catch (Exception e) {
            return null;
        }
        JSONArray source = range.optJSONArray("episodes");
        if (low < 1
                || high < low
                || high - low >= MAX_RANGE
                || n < low
                || n > high
                || source == null
                || source.length() != high - low + 1) return null;
        HashSet<Integer> numbers = new HashSet<>();
        HashSet<Long> ids = new HashSet<>();
        JSONObject providerTarget = null;
        for (int i = 0; i < source.length(); i++) {
            JSONObject e = source.optJSONObject(i);
            if (e == null
                    || !validEntry(e, series, low, high)
                    || !numbers.add(e.optInt("episode"))
                    || !ids.add(e.optLong("content_id"))) return null;
            if (e.optInt("episode") == n) providerTarget = e;
        }
        if (providerTarget == null
                || providerTarget.optLong("content_id") != target.optLong("content_id")
                || !providerTarget.optString("asset_stem").equals(target.optString("asset_stem"))
                || !providerTarget
                        .optString("episode_name")
                        .equals(target.optString("episode_name"))
                || Math.abs(providerTarget.optDouble("duration") - target.optDouble("duration"))
                        > 1) return null;
        JSONObject matched = null;
        int count = 0;
        for (int i = 0; i < episodes.length(); i++) {
            JSONObject e = episodes.getJSONObject(i);
            if (e.optInt("number_abs") == n) {
                matched = e;
                count++;
            }
        }
        if (count != 1
                || matched.optInt("season") < 1
                || matched.optInt("number") != n
                || matched.optJSONObject("ids") == null
                || matched.optJSONObject("ids").optLong("trakt") <= 0) return null;
        if (target.optInt("season") > 0 && target.optInt("season") != matched.optInt("season"))
            return null;
        int season = matched.optInt("season");
        JSONArray anchors = new JSONArray();
        boolean before = false, after = false;
        HashMap<String, Integer> sourceCounts = new HashMap<>(), catalogCounts = new HashMap<>();
        HashMap<String, JSONObject> catalogTitles = new HashMap<>();
        HashSet<Long> catalogIds = new HashSet<>();
        for (int i = 0; i < source.length(); i++) {
            String key = SonyCatalog.titleKey(source.getJSONObject(i).optString("episode_name"));
            sourceCounts.put(key, sourceCounts.containsKey(key) ? sourceCounts.get(key) + 1 : 1);
        }
        for (int i = 0; i < episodes.length(); i++) {
            JSONObject e = episodes.getJSONObject(i);
            long id = e.optJSONObject("ids") == null ? 0 : e.optJSONObject("ids").optLong("trakt");
            if (id <= 0 || e.optInt("season") != season || !catalogIds.add(id)) return null;
            String key = SonyCatalog.titleKey(e.optString("title"));
            catalogCounts.put(key, catalogCounts.containsKey(key) ? catalogCounts.get(key) + 1 : 1);
            catalogTitles.put(key, e);
        }
        for (int i = 0; i < source.length(); i++) {
            JSONObject e = source.getJSONObject(i);
            int number = e.optInt("episode");
            if (number == n || Math.abs(number - n) > NEIGHBOUR_DISTANCE) continue;
            String key = SonyCatalog.titleKey(e.optString("episode_name"));
            int sourceCount = sourceCounts.get(key),
                    hits = catalogCounts.containsKey(key) ? catalogCounts.get(key) : 0;
            JSONObject anchor = catalogTitles.get(key);
            if (sourceCount != 1 || hits != 1) continue;
            // Any unique nearby title contradicting this order defeats the proof.
            if (anchor.optInt("number_abs") != number
                    || anchor.optInt("number") != number
                    || anchor.optInt("season") != season
                    || anchor.optJSONObject("ids") == null
                    || anchor.optJSONObject("ids").optLong("trakt") <= 0
                    || e.optInt("year") != year) return null;
            before |= number < n;
            after |= number > n;
            anchors.put(
                    new JSONObject()
                            .put("provider_content_id", e.optLong("content_id"))
                            .put("number", number)
                            .put("provider_title", e.optString("episode_name"))
                            .put("trakt_title", anchor.optString("title"))
                            .put("trakt_episode_id", anchor.getJSONObject("ids").getLong("trakt")));
        }
        if (anchors.length() < MIN_ANCHORS || !before || !after) return null;
        return new JSONObject()
                .put("method", "verified_absolute_order")
                .put("provider_show_id", target.optLong("provider_show_id"))
                .put("trakt_show_id", show.getJSONObject("ids").getLong("trakt"))
                .put("provider_content_id", target.optLong("content_id"))
                .put("trakt_episode_id", matched.getJSONObject("ids").getLong("trakt"))
                .put("season", season)
                .put("episode", n)
                .put("absolute_number", n)
                .put("range_id", range.optLong("id"))
                .put("range_start", low)
                .put("range_end", high)
                .put("anchors", anchors)
                .put("verified_at", Store.now());
    }
}
