package dev.watchsync.shield;

import org.json.JSONObject;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A legacy asset needs its own verified binding; prior-show context is never identity. */
final class HotstarIdentity {
    interface PublicTitle {
        JSONObject get(String id) throws Exception;
    }

    final Store store;
    final PublicTitle catalog;
    String reason = "hotstar_asset_binding_required", checked = "";
    double retryAt, reportedAt, acceptedDuration;
    JSONObject accepted;

    HotstarIdentity(Store store, HotstarCatalog catalog) {
        this(store, id -> catalog.gateway.title(id));
    }

    HotstarIdentity(Store store, PublicTitle catalog) {
        this.store = store;
        this.catalog = catalog;
    }

    static String asset(String value) throws Exception {
        URI u = new URI(value == null ? "" : value);
        String host = u.getHost();
        if (!"https".equals(u.getScheme())
                || host == null
                || !(host.toLowerCase(Locale.ROOT).endsWith(".cdn.hotstar.com")
                        || "ak-mediavod.hotstar.com".equalsIgnoreCase(host))
                || u.getUserInfo() != null
                || u.getPort() != -1 && u.getPort() != 443
                || u.getFragment() != null) return "";
        Matcher m =
                Pattern.compile(
                                "^/hvvod/vod/([0-9]{6,12}_[1-9][0-9]?)/bpkvod/vod/widevine/([a-f0-9]{24}_v[1-9][0-9]?)/\\2/index_[A-Za-z0-9_-]{1,96}\\.mpd$")
                        .matcher(u.getRawPath() == null ? "" : u.getRawPath());
        return m.matches() ? m.group(1) + ":" + m.group(2) : "";
    }

    static JSONObject label(String title) throws Exception {
        Matcher m =
                Pattern.compile("S([1-9][0-9]{0,3})\\s+E([1-9][0-9]{0,4})\\s+(.+)").matcher(title);
        if (!m.matches()) throw new IllegalArgumentException("Regular episode label unavailable");
        return new JSONObject()
                .put("season", Integer.parseInt(m.group(1)))
                .put("episode", Integer.parseInt(m.group(2)))
                .put("name", m.group(3));
    }

    static boolean matches(JSONObject p, String id, String root, JSONObject l, double duration) {
        return p != null
                && !"movie".equals(p.optString("media_type"))
                && id.matches("[0-9]{8,12}")
                && id.equals(p.optString("canonical_episode_id"))
                && p.optString("provider_show_id").matches("[0-9]{8,12}")
                && (root.isEmpty() || root.equals(p.optString("provider_show_id")))
                && !p.optString("series_name").isEmpty()
                && p.optInt("season") == l.optInt("season")
                && p.optInt("episode") == l.optInt("episode")
                && MediaNames.normalized(p.optString("episode_name"))
                        .equals(MediaNames.normalized(l.optString("name")))
                && Double.isFinite(p.optDouble("duration"))
                && Math.abs(p.optDouble("duration") - duration) <= 3;
    }

    static String key(String asset) throws Exception {
        return "hotstar_asset:" + CastAuth.hash(asset.getBytes(StandardCharsets.UTF_8));
    }

    void report(String phase, String error, double now) throws Exception {
        boolean changed = !reason.equals(phase);
        reason = phase;
        if (!changed && now - reportedAt < 60) return;
        reportedAt = now;
        store.put(
                "hotstar_identity_status",
                new JSONObject()
                        .put("at", now)
                        .put("phase", phase)
                        .put("stage", "verified_asset_binding")
                        .put("error_type", error)
                        .put("retry_at", retryAt));
    }

    boolean bind(String uri, String title, JSONObject cast, JSONObject metadata) throws Exception {
        return bind(uri, title, cast, metadata, "canonical_cast_id_and_matching_local_playback");
    }

    boolean bindAccount(String uri, String title, JSONObject point, JSONObject metadata)
            throws Exception {
        return bind(
                uri, title, point, metadata, "canonical_account_id_and_matching_local_playback");
    }

    private boolean bind(
            String uri, String title, JSONObject cast, JSONObject metadata, String evidence)
            throws Exception {
        String asset;
        try {
            asset = asset(uri);
        } catch (java.net.URISyntaxException invalid) {
            return false;
        }
        String id = cast.optString("provider_id");
        if (asset.isEmpty() || !matches(metadata, id, "", label(title), cast.optDouble("duration")))
            return false;
        JSONObject prior = store.get(key(asset));
        if (prior != null
                && prior.optInt("version") == 1
                && id.equals(prior.optString("episode_id"))
                && title.equals(prior.optString("title"))
                && Math.abs(cast.optDouble("duration") - prior.optDouble("duration")) <= 1)
            return true;
        store.put(
                key(asset),
                new JSONObject()
                        .put("version", 1)
                        .put("episode_id", id)
                        .put("show_id", metadata.getString("provider_show_id"))
                        .put("title", title)
                        .put("duration", cast.getDouble("duration"))
                        .put("metadata", metadata)
                        .put("verified_at", cast.getDouble("time"))
                        .put("evidence", evidence));
        return true;
    }

    JSONObject recover(String uri, String title, JSONObject cast) throws Exception {
        String asset;
        JSONObject label;
        try {
            asset = asset(uri);
            label = label(title);
        } catch (Exception invalid) {
            return null;
        }
        double now = cast.optDouble("time"),
                duration = cast.optDouble("duration"),
                position = cast.optDouble("position");
        String state = cast.optString("state"), supplied = cast.optString("provider_id");
        if (asset.isEmpty()
                || !supplied.isEmpty() && !supplied.matches("[0-9]{8,12}")
                || cast.optBoolean("ad_break")
                || !cast.optBoolean("seek_available")
                || cast.optString("session_id").isEmpty()
                || !("PLAYING".equals(state) || "PAUSED".equals(state) || "BUFFERING".equals(state))
                || "BUFFERING".equals(state) && !supplied.isEmpty()
                || !Double.isFinite(now)
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || !Double.isFinite(position)
                || position < 0
                || position > duration + 3) {
            reason = "hotstar_public_identity_unavailable";
            return null;
        }
        String request = asset + "|" + title + "|" + cast.getString("session_id") + "|" + supplied;
        if (request.equals(checked) && accepted != null) {
            if (Math.abs(duration - acceptedDuration) <= 1)
                return new JSONObject(accepted.toString());
            report("hotstar_asset_identity_conflict", "", now);
            return null;
        }
        if (request.equals(checked) && now < retryAt) return null;
        checked = request;
        accepted = null;
        retryAt = 0;
        JSONObject metadata;
        String id, root;
        if (!supplied.isEmpty()) {
            retryAt = now + 60;
            Http.beginCatalog();
            try {
                metadata = catalog.get(supplied);
            } catch (Exception unavailable) {
                report(
                        "hotstar_public_episode_unavailable",
                        unavailable.getClass().getSimpleName(),
                        now);
                return null;
            } finally {
                Http.endCatalog();
            }
            id = supplied;
            root = "";
        } else {
            JSONObject binding = store.get(key(asset));
            if (binding == null
                    || binding.optInt("version") != 1
                    || !("canonical_cast_id_and_matching_local_playback"
                                    .equals(binding.optString("evidence"))
                            || "canonical_account_id_and_matching_local_playback"
                                    .equals(binding.optString("evidence")))
                    || !binding.optString("show_id").matches("[0-9]{8,12}")
                    || !title.equals(binding.optString("title"))
                    || !Double.isFinite(binding.optDouble("duration"))
                    || Math.abs(duration - binding.optDouble("duration")) > 1) {
                report("hotstar_asset_binding_required", "", now);
                return null;
            }
            id = binding.optString("episode_id");
            root = binding.optString("show_id");
            metadata = binding.optJSONObject("metadata");
        }
        if (!matches(metadata, id, root, label, duration)) {
            report("hotstar_asset_identity_conflict", "", now);
            return null;
        }
        if (!supplied.isEmpty()) bind(uri, title, cast, metadata);
        acceptedDuration = duration;
        accepted =
                new JSONObject()
                        .put("show_id", metadata.getString("provider_show_id"))
                        .put("episode_id", id);
        retryAt = 0;
        report("hotstar_asset_binding_verified", "", now);
        return new JSONObject(accepted.toString());
    }
}
