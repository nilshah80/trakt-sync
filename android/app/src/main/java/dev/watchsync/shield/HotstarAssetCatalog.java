package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

/** Owner-approved exact global episode matching for otherwise unidentified local assets. */
final class HotstarAssetCatalog {
    static final String SOURCE = "native_hotstar_asset_and_unique_trakt_episode";
    static final String METHOD = "complete_global_exact_episode_title_and_coordinates";

    static String asset(JSONObject p) {
        String hash = p.optString("hotstar_asset_hash");
        return hash.matches("[0-9a-f]{64}") ? hash : "";
    }

    static boolean eligible(JSONObject p) {
        if (p == null
                || !"JioHotstar".equals(p.optString("app"))
                || !"IDENTITY_HOLD".equals(p.optString("state"))
                || !"native_hotstar_unresolved_local_asset".equals(p.optString("source"))
                || !"hotstar_asset_binding_required".equals(p.optString("hold_reason"))
                || !("PLAYING".equals(p.optString("reported_state"))
                        || "PAUSED".equals(p.optString("reported_state")))
                || asset(p).isEmpty()
                || p.optString("session_id").isEmpty()
                || p.optBoolean("ad_break")
                || !p.optBoolean("seek_available")
                || !PlaybackApplicationBoundary.fresh(p.optDouble("time"), Store.now()))
            return false;
        double d = p.optDouble("duration"), pos = p.optDouble("position");
        return Double.isFinite(d)
                && d > 0
                && d <= 86400
                && Double.isFinite(pos)
                && pos >= 0
                && pos <= d + 3;
    }

    static boolean matchesLocal(JSONObject known, JSONObject raw) throws Exception {
        if (known == null
                || raw == null
                || !SOURCE.equals(known.optString("source"))
                || raw.optBoolean("ad_break")
                || !raw.optString("hold_reason").isEmpty()
                || !"in.startv.hotstar".equals(raw.optString("package"))
                || !known.optString("title").equals(raw.optString("title"))
                || !Double.isFinite(raw.optDouble("duration"))
                || Math.abs(known.optDouble("duration") - raw.optDouble("duration")) > 1)
            return false;
        String value;
        try {
            value = HotstarIdentity.asset(raw.optString("uri"));
        } catch (java.net.URISyntaxException invalid) {
            return false;
        }
        return !value.isEmpty()
                && asset(known).equals(CastAuth.hash(value.getBytes(StandardCharsets.UTF_8)));
    }

    static boolean sameViewing(JSONObject active, JSONObject point, JSONObject mapping)
            throws Exception {
        if (active == null || mapping == null || !"JioHotstar".equals(point.optString("app")))
            return false;
        JSONObject old = active.getJSONObject("mapping");
        if (!("hotstar_trakt".equals(old.optString("provider"))
                        || "hotstar_trakt".equals(mapping.optString("provider")))
                || !"JioHotstar".equals(CatalogBoundary.app(old))
                || !"JioHotstar".equals(CatalogBoundary.app(mapping))
                || old.optLong("trakt_episode_id") <= 0
                || old.optLong("trakt_episode_id") != mapping.optLong("trakt_episode_id")
                || !old.optString("cast_title").equals(point.optString("title"))
                || Math.abs(active.optDouble("duration") - point.optDouble("duration")) > 1
                || point.optDouble("time") < active.optDouble("last_seen")) return false;
        return true;
    }

    static JSONObject verify(JSONObject m) throws Exception {
        JSONObject meta = m.getJSONObject("hotstar_asset_metadata");
        JSONObject label = HotstarIdentity.label(m.getString("cast_title"));
        if (!METHOD.equals(meta.optString("method"))
                || !meta.optString("asset_hash").matches("[0-9a-f]{64}")
                || !"hotstar_trakt".equals(m.optString("provider"))
                || !"episode".equals(m.optString("media_type"))
                || m.optLong("trakt_episode_id") <= 0
                || m.optLong("show_trakt_id") <= 0
                || !m.optString("provider_id")
                        .equals("hotstar_trakt:" + m.optLong("trakt_episode_id"))
                || meta.optLong("episode_id") != m.optLong("trakt_episode_id")
                || meta.optLong("show_id") != m.optLong("show_trakt_id")
                || label.optInt("season") != m.optInt("season")
                || label.optInt("episode") != m.optInt("episode")
                || !MediaNames.normalized(label.optString("name"))
                        .equals(MediaNames.normalized(meta.optString("episode_title")))
                || !MediaNames.normalized(m.optString("episode_name"))
                        .equals(MediaNames.normalized(meta.optString("episode_title")))
                || !MediaNames.normalized(m.optString("show"))
                        .equals(MediaNames.normalized(meta.optString("show_title")))
                || m.optString("show").isEmpty()
                || !Double.isFinite(m.optDouble("duration"))
                || m.optDouble("duration") <= 0
                || m.optDouble("duration") > 86400)
            throw new IllegalArgumentException("Invalid unique Hotstar episode mapping");
        return meta;
    }

    static void enrich(JSONObject p, JSONObject m) throws Exception {
        JSONObject meta = verify(m);
        if (!asset(p).equals(meta.optString("asset_hash"))
                || !p.optString("unverified_title").equals(m.optString("cast_title"))
                || Math.abs(p.optDouble("duration") - m.optDouble("duration")) > 1)
            throw new IllegalArgumentException("Cached Hotstar asset metadata conflicts");
        p.put("provider_id", m.getString("provider_id"))
                .put("title", m.getString("cast_title"))
                .put("state", p.getString("reported_state"))
                .put("source", SOURCE)
                .put("media_type", "episode")
                .put("hotstar_asset_metadata", new JSONObject(meta.toString()));
        p.remove("hold_reason");
        p.remove("unverified_title");
    }

    static JSONObject resolve(Store store, HotstarCatalog.Gateway gateway, JSONObject p)
            throws Exception {
        if (!eligible(p)) return null;
        String hash = asset(p), key = "hotstar_trakt_asset:" + hash;
        JSONObject cached = store.get(key);
        if (cached != null) {
            enrich(p, cached);
            return cached;
        }
        JSONObject label = HotstarIdentity.label(p.getString("unverified_title"));
        Http.Reply reply =
                gateway.trakt(
                        "/search/episode?query="
                                + URLEncoder.encode(label.getString("name"), "UTF-8")
                                + "&extended=full&limit=100&page=1");
        if (reply.code != 200
                || reply.pageCount != 1
                || reply.itemCount < 0
                || reply.itemCount > 100) return null;
        JSONArray rows = new JSONArray(reply.body);
        if (rows.length() != reply.itemCount) return null;
        HashMap<Long, JSONObject> candidates = new HashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i), ep = row.optJSONObject("episode");
            if (ep == null
                    || ep.optInt("season") != label.getInt("season")
                    || ep.optInt("number") != label.getInt("episode")
                    || !MediaNames.normalized(ep.optString("title"))
                            .equals(MediaNames.normalized(label.getString("name")))) continue;
            JSONObject show = row.optJSONObject("show"), ids = ep.optJSONObject("ids");
            if (!"episode".equals(row.optString("type"))
                    || ids == null
                    || ids.optLong("trakt") <= 0
                    || show == null
                    || show.optJSONObject("ids") == null
                    || show.getJSONObject("ids").optLong("trakt") <= 0
                    || show.optString("title").isEmpty()) return null;
            long id = ids.getLong("trakt");
            JSONObject old = candidates.get(id);
            if (old != null
                    && old.getJSONObject("show").getJSONObject("ids").getLong("trakt")
                            != show.getJSONObject("ids").getLong("trakt")) return null;
            candidates.put(id, row);
        }
        if (candidates.size() != 1) return null;
        JSONObject row = candidates.values().iterator().next(),
                ep = row.getJSONObject("episode"),
                show = row.getJSONObject("show");
        long id = ep.getJSONObject("ids").getLong("trakt"),
                showId = show.getJSONObject("ids").getLong("trakt");
        Http.Reply canonical =
                gateway.trakt(
                        "/shows/"
                                + showId
                                + "/seasons/"
                                + label.getInt("season")
                                + "/episodes/"
                                + label.getInt("episode")
                                + "?extended=full");
        if (canonical.code != 200) return null;
        JSONObject exact = canonical.object();
        if (exact.optJSONObject("ids") == null
                || exact.getJSONObject("ids").optLong("trakt") != id
                || exact.optInt("season") != label.getInt("season")
                || exact.optInt("number") != label.getInt("episode")
                || !MediaNames.normalized(exact.optString("title"))
                        .equals(MediaNames.normalized(label.getString("name")))) return null;
        JSONObject meta =
                new JSONObject()
                        .put("method", METHOD)
                        .put("asset_hash", hash)
                        .put("episode_id", id)
                        .put("show_id", showId)
                        .put("show_title", show.getString("title"))
                        .put("episode_title", exact.getString("title"));
        JSONObject m =
                new JSONObject()
                        .put("provider_id", "hotstar_trakt:" + id)
                        .put("provider", "hotstar_trakt")
                        .put("media_type", "episode")
                        .put("trakt_episode_id", id)
                        .put("show_trakt_id", showId)
                        .put("show", show.getString("title"))
                        .put("season", label.getInt("season"))
                        .put("episode", label.getInt("episode"))
                        .put("episode_name", exact.getString("title"))
                        .put("cast_title", p.getString("unverified_title"))
                        .put("duration", p.getDouble("duration"))
                        .put("hotstar_asset_metadata", meta)
                        .put("resolved_at", Store.now());
        enrich(p, m);
        store.mapping(m);
        store.put(key, m);
        return m;
    }
}
