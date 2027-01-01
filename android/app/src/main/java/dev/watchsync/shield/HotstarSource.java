package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recover missing Cast identity from local metadata. Never fetch or retain a stream URI. */
final class HotstarSource {
    interface LocalSessions {
        JSONArray read() throws Exception;
    }

    final Context context;
    final HotstarIdentity identity;
    final LocalPlayback localPlayback;
    final HotstarAccountBridge account;
    JSONObject programme;
    boolean held;

    HotstarSource(Context c) {
        this(c, (HotstarIdentity) null);
    }

    HotstarSource(Context c, HotstarIdentity i) {
        context = c;
        identity = i;
        localPlayback = new LocalPlayback(c);
        account = c == null || i == null ? null : new HotstarAccountBridge(c, i.store, i);
    }

    void catalogUnresolved(JSONObject point) {
        if (account != null) account.unresolved(point);
    }

    JSONObject accountFallback(JSONObject point) throws Exception {
        if (account == null || !HotstarAccountBridge.eligible(point, account.failedAsset))
            return null;
        JSONObject raw = localPlayback.read("in.startv.hotstar");
        if (raw == null
                || !raw.optString("hold_reason").isEmpty()
                || raw.optBoolean("ad_break")
                || raw.optInt("state_code", -1) != PlaybackState.STATE_PLAYING) return null;
        try {
            return account.recover(raw, point) ? local(raw) : null;
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception unavailable) {
            return null;
        }
    }

    JSONObject pollLocal() throws Exception {
        JSONObject local = localPlayback.read("in.startv.hotstar");
        if (local == null) {
            if (localPlayback.otherOwns) return null;
            if (programme == null
                    || held
                    || !("native_hotstar_verified_local_mediasession"
                                    .equals(programme.optString("source"))
                            || HotstarAssetCatalog.SOURCE.equals(programme.optString("source")))
                    || Store.now() < programme.optDouble("time")
                    || Store.now() - programme.optDouble("time") > 30) return null;
            return new JSONObject(programme.toString())
                    .put("time", Store.now())
                    .put("state", "IDLE")
                    .put("idle_reason", "LOCAL_HOTSTAR_SESSION_REMOVED");
        }
        return local(local);
    }

    JSONObject standby(JSONObject active, JSONObject saved, double now) throws Exception {
        JSONObject known = LocalPlayback.checkpoint(active, saved, now);
        if (known == null || !"JioHotstar".equals(known.optString("app"))) return null;
        JSONObject raw = localPlayback.read("in.startv.hotstar");
        int code = raw == null ? -1 : raw.optInt("state_code", -1);
        if ((code == PlaybackState.STATE_STOPPED || code == PlaybackState.STATE_NONE)
                && HotstarAssetCatalog.matchesLocal(known, raw))
            return LocalPlayback.terminal(known, raw, known, localPlayback.otherOwns, now);
        return LocalPlayback.terminal(
                known, raw, raw == null ? null : local(raw), localPlayback.otherOwns, now);
    }

    JSONObject local(JSONObject local) throws Exception {
        JSONObject point =
                new JSONObject()
                        .put("app", "JioHotstar")
                        .put("time", local.optDouble("time", Store.now()));
        if (!local.optString("hold_reason").isEmpty())
            return hold(point, local.getString("hold_reason"));
        int code = local.optInt("state_code", -1);
        if (!held
                && programme != null
                && (code == PlaybackState.STATE_STOPPED || code == PlaybackState.STATE_NONE)
                && programme.optString("session_id").equals(local.optString("session_id"))
                && local.optDouble("time") >= programme.optDouble("time")
                && local.optDouble("time") - programme.optDouble("time") <= 30
                && HotstarAssetCatalog.matchesLocal(programme, local))
            return new JSONObject(programme.toString())
                    .put("state", "IDLE")
                    .put("time", local.getDouble("time"))
                    .put("idle_reason", "LOCAL_HOTSTAR_SESSION_STOPPED");
        double duration = local.optDouble("duration"), position = local.optDouble("raw_position");
        if (local.optBoolean("ad_break")
                || !local.optBoolean("seek_available")
                || local.optString("session_id").isEmpty()
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || !Double.isFinite(position)
                || position < 0
                || position > duration + 3) return hold(point, "hotstar_local_clock_or_ad_hold");
        point.put("state", LocalPlayback.state(local))
                .put("duration", duration)
                .put("position", position)
                .put("session_id", local.getString("session_id"))
                .put("seek_available", true);
        JSONObject prior = programme;
        boolean priorHeld = held;
        JSONObject result = poll(point, () -> new JSONArray().put(local));
        if (identity != null
                && "hotstar_asset_binding_required".equals(result.optString("hold_reason"))
                && (local.optInt("state_code", -1) == PlaybackState.STATE_PLAYING
                        || local.optInt("state_code", -1) == PlaybackState.STATE_PAUSED)) {
            String asset;
            try {
                asset = HotstarIdentity.asset(local.optString("uri"));
            } catch (java.net.URISyntaxException invalid) {
                asset = "";
            }
            if (!asset.isEmpty() && identity.store.get(HotstarIdentity.key(asset)) == null)
                result.put("source", "native_hotstar_unresolved_local_asset")
                        .put("reported_state", LocalPlayback.state(local))
                        .put(
                                "hotstar_asset_hash",
                                CastAuth.hash(asset.getBytes(StandardCharsets.UTF_8)));
        }
        if ("PLAYING".equals(result.optString("state"))
                || "PAUSED".equals(result.optString("state"))) {
            result.put("source", "native_hotstar_verified_local_mediasession");
            programme = new JSONObject(result.toString());
        } else {
            programme = prior;
            if (!priorHeld
                    && prior != null
                    && (code == PlaybackState.STATE_STOPPED || code == PlaybackState.STATE_NONE)
                    && "native_hotstar_verified_local_mediasession"
                            .equals(prior.optString("source"))
                    && prior.optString("provider_id").equals(result.optString("provider_id"))
                    && prior.optString("session_id").equals(local.optString("session_id"))
                    && local.optDouble("time") >= prior.optDouble("time")
                    && local.optDouble("time") - prior.optDouble("time") <= 30)
                return new JSONObject(prior.toString())
                        .put("time", local.getDouble("time"))
                        .put("state", "IDLE")
                        .put("idle_reason", "LOCAL_HOTSTAR_SESSION_STOPPED");
        }
        return result;
    }

    /** A different playable asset can end the known item without identifying its successor. */
    static String assetBoundary(JSONObject active, JSONObject point) throws Exception {
        if (active == null
                || active.optBoolean("ended")
                || !("native_hotstar_verified_local_mediasession".equals(active.optString("source"))
                        || HotstarAssetCatalog.SOURCE.equals(active.optString("source")))
                || !"JioHotstar".equals(point.optString("app"))
                || !"IDENTITY_HOLD".equals(point.optString("state"))
                || !"native_hotstar_unresolved_local_asset".equals(point.optString("source"))
                || !"hotstar_asset_binding_required".equals(point.optString("hold_reason"))
                || !"PLAYING".equals(point.optString("reported_state"))
                || point.optBoolean("ad_break")
                || !point.optBoolean("seek_available")
                || point.optString("session_id").isEmpty()
                || !point.optString("hotstar_asset_hash").matches("[0-9a-f]{64}")
                || !PlaybackApplicationBoundary.fresh(point.optDouble("time"), Store.now())
                || point.optDouble("time") < active.optDouble("last_seen")) return "";
        JSONObject mapping = active.optJSONObject("mapping");
        if (mapping != null
                && "hotstar_trakt".equals(mapping.optString("provider"))
                && point.optString("hotstar_asset_hash")
                        .equals(
                                mapping.getJSONObject("hotstar_asset_metadata")
                                        .optString("asset_hash"))) return "";
        double duration = active.optDouble("duration"),
                position = active.optDouble("position"),
                nextDuration = point.optDouble("duration"),
                nextPosition = point.optDouble("position");
        if (mapping == null
                || !"JioHotstar".equals(CatalogBoundary.app(mapping))
                || !Double.isFinite(duration)
                || duration <= 0
                || !Double.isFinite(position)
                || position < duration * Engine.WATCHED_FRACTION
                || position > duration
                || !Double.isFinite(nextDuration)
                || nextDuration <= 0
                || nextDuration > 86400
                || !Double.isFinite(nextPosition)
                || nextPosition < 0
                || nextPosition > nextDuration + 3
                || Math.abs(duration - nextDuration) <= 1) return "";
        JSONObject before, after;
        try {
            before = HotstarIdentity.label(mapping.optString("cast_title"));
            after = HotstarIdentity.label(point.optString("unverified_title"));
        } catch (IllegalArgumentException invalid) {
            return "";
        }
        if (before.optInt("season") == after.optInt("season")
                && before.optInt("episode") == after.optInt("episode")) return "";
        return active.getString("viewing")
                + "|JioHotstar|asset:"
                + point.getString("hotstar_asset_hash")
                + "|"
                + point.getString("session_id");
    }

    HotstarSource(Context c, Store store, HotstarCatalog catalog) {
        this(c, new HotstarIdentity(store, catalog));
    }

    private static String canonicalPath(String value) throws Exception {
        URI uri = new URI(value == null ? "" : value);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(uri.getScheme())
                || !(host.endsWith(".cdn.hotstar.com")
                        || host.matches("hses[0-9]{1,2}\\.hotstar\\.com"))
                || uri.getUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != 443
                || uri.getFragment() != null)
            throw new IllegalArgumentException("Unrecognized Hotstar media origin");
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        // This CDN storage root preserves the canonical /videos/... identity slots.
        String storageRoot = "/gsvod1/movies-prod-origin1";
        if (path.startsWith(storageRoot + "/videos/")) path = path.substring(storageRoot.length());
        return path;
    }

    static String movieId(String value) throws Exception {
        String path = canonicalPath(value);
        Matcher movie =
                Pattern.compile("^/videos/(?:hotstar|world)/[A-Za-z0-9_-]{1,128}/([0-9]{8,12})/v3/")
                        .matcher(path);
        if (movie.find()) return movie.group(1);
        // A single content ID precedes the packaging timestamp, not another episode ID.
        movie =
                Pattern.compile("^/videos/hotstarint/v3/([0-9]{8,12})/[0-9]{13}/")
                        .matcher(path);
        if (!movie.find())
            throw new IllegalArgumentException("Hotstar canonical movie path unavailable");
        return movie.group(1);
    }

    static JSONObject ids(String value) throws Exception {
        String path = canonicalPath(value);
        Matcher m =
                Pattern.compile("^/(?:videos/)?hotstarint/v3/([0-9]{8,12})/([0-9]{8,12})/")
                        .matcher(path);
        // The alternate CDN layouts keep the same public show/episode pair
        // before its version marker. Ignore the asset suffix and signed query.
        if (!m.find())
            m =
                    Pattern.compile(
                                    "^/videos/(?:hotstarint|(?:hotstar|world|disney)/[A-Za-z0-9_-]{1,128})/([0-9]{8,12})/([0-9]{8,12})/v3/")
                            .matcher(path);
        else return pair(m);
        if (!m.find())
            throw new IllegalArgumentException("Hotstar canonical episode path unavailable");
        return pair(m);
    }

    private static JSONObject pair(Matcher m) throws Exception {
        if (m.group(1).equals(m.group(2)))
            throw new IllegalArgumentException("Hotstar series reused as episode");
        return new JSONObject().put("show_id", m.group(1)).put("episode_id", m.group(2));
    }

    static boolean labelsAgree(String castId, String castTitle, String localId, String localTitle) {
        return (castId.isEmpty() || castId.equals(localId))
                && (castTitle.isEmpty()
                        || MediaNames.normalized(castTitle)
                                .equals(MediaNames.normalized(localTitle)));
    }

    static boolean confirmedFinished(JSONObject p) {
        if (p == null
                || !"JioHotstar".equals(p.optString("app"))
                || !"IDLE".equals(p.optString("state"))
                || !"FINISHED".equals(p.optString("idle_reason"))
                || !"native_hotstar_bound_cast_terminal".equals(p.optString("source"))
                || p.optBoolean("ad_break")
                || p.optString("session_id").isEmpty()
                || !p.optString("provider_id").matches("[0-9]{8,12}")) return false;
        double duration = p.optDouble("duration"),
                position = p.optDouble("position"),
                time = p.optDouble("time");
        return Double.isFinite(duration)
                && duration > 0
                && duration <= 86400
                && Double.isFinite(position)
                && position >= 0
                && position <= duration + 3
                && Double.isFinite(time)
                && time > 0;
    }

    JSONObject hold(JSONObject cast, String reason) throws Exception {
        held = true;
        return new JSONObject(cast.toString())
                .put("state", "IDENTITY_HOLD")
                .put("hold_reason", reason);
    }

    JSONArray localSessions() throws Exception {
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        JSONArray result = new JSONArray();
        for (MediaController c :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"in.startv.hotstar".equals(c.getPackageName())) continue;
            MediaMetadata meta = c.getMetadata();
            PlaybackState state = c.getPlaybackState();
            if (meta == null || state == null) continue;
            double raw = state.getPosition() / 1000.0,
                    projected =
                            PlaybackClocks.project(
                                    raw,
                                    state.getState(),
                                    state.getPlaybackSpeed(),
                                    android.os.SystemClock.elapsedRealtime()
                                            - state.getLastPositionUpdateTime());
            result.put(
                    new JSONObject()
                            .put("package", c.getPackageName())
                            .put("uri", meta.getString(MediaMetadata.METADATA_KEY_MEDIA_URI))
                            .put("title", meta.getString(MediaMetadata.METADATA_KEY_TITLE))
                            .put(
                                    "duration",
                                    meta.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0)
                            .put("state_code", state.getState())
                            .put("raw_position", raw)
                            .put("projected_position", projected)
                            .put(
                                    "ad_break",
                                    meta.getLong("android.media.metadata.ADVERTISEMENT") == 1));
        }
        return result;
    }

    JSONObject poll(JSONObject cast) throws Exception {
        return poll(cast, () -> localSessions());
    }

    void remember(JSONObject point, JSONObject mapping) throws Exception {
        if (HotstarAssetCatalog.SOURCE.equals(point.optString("source"))) {
            programme = new JSONObject(point.toString());
            held = false;
            return;
        }
        if (identity == null
                || "movie".equals(mapping.optString("media_type"))
                || !"native_hotstar_pinned_cast".equals(point.optString("source"))) return;
        try {
            remember(point, mapping, () -> localSessions());
        } catch (SecurityException unavailable) {
            // Rich Cast identity remains usable without optional local metadata access.
        }
    }

    void remember(JSONObject point, JSONObject mapping, LocalSessions sessions) throws Exception {
        if (identity == null
                || "movie".equals(mapping.optString("media_type"))
                || !"native_hotstar_pinned_cast".equals(point.optString("source"))) return;
        point.remove("hotstar_asset_binding_verified");
        point.remove("hotstar_asset_hash");
        JSONArray locals = sessions.read();
        JSONObject match = null;
        for (int i = 0; i < locals.length(); i++) {
            JSONObject local = locals.getJSONObject(i);
            if (!"in.startv.hotstar".equals(local.optString("package"))) continue;
            if (match != null
                    || local.optBoolean("ad_break")
                    || !point.optString("title").equals(local.optString("title"))
                    || !Double.isFinite(
                            PlaybackClocks.matchedCast(
                                    point.optDouble("position"),
                                    local.optDouble("raw_position"),
                                    local.optDouble("projected_position")))
                    || !Double.isFinite(local.optDouble("duration"))
                    || Math.abs(point.optDouble("duration") - local.optDouble("duration")) > 1
                    || !PlaybackClocks.stateAgrees(
                            point.optString("state"), local.optInt("state_code"))) return;
            match = local;
        }
        if (match != null
                && identity.bind(
                        match.optString("uri"),
                        point.optString("title"),
                        point,
                        mapping.optJSONObject("public_catalog_metadata")))
            point.put("hotstar_asset_binding_verified", true)
                    .put(
                            "hotstar_asset_hash",
                            CastAuth.hash(
                                    HotstarIdentity.asset(match.optString("uri"))
                                            .getBytes(StandardCharsets.UTF_8)));
    }

    JSONObject poll(JSONObject cast, LocalSessions sessions) throws Exception {
        if ("IDLE".equals(cast.optString("state"))) {
            if (!held
                    && !cast.optBoolean("ad_break")
                    && programme != null
                    && cast.optDouble("time") >= programme.optDouble("time")
                    && cast.optDouble("time") - programme.optDouble("time") <= 30
                    && programme.optString("session_id").equals(cast.optString("session_id"))
                    && Math.abs(programme.optDouble("duration") - cast.optDouble("duration")) <= 1
                    && Double.isFinite(cast.optDouble("position", programme.optDouble("position")))
                    && cast.optDouble("position", programme.optDouble("position")) >= 0
                    && cast.optDouble("position", programme.optDouble("position"))
                            <= programme.optDouble("duration") + 3
                    && labelsAgree(
                            cast.optString("provider_id"),
                            cast.optString("title"),
                            programme.optString("provider_id"),
                            programme.optString("title")))
                return new JSONObject(programme.toString())
                        .put("time", cast.getDouble("time"))
                        .put(
                                "position",
                                cast.optDouble("position", programme.optDouble("position")))
                        .put("state", "IDLE")
                        .put("idle_reason", cast.optString("idle_reason"))
                        .put("source", "native_hotstar_bound_cast_terminal");
            return hold(cast, "hotstar_unverified_terminal_identity");
        }
        if (cast.optBoolean("ad_break") || !cast.optBoolean("seek_available"))
            return hold(cast, "hotstar_ad_or_nonseekable");
        if (!cast.optString("provider_id").isEmpty() && !cast.optString("title").isEmpty()) {
            held = false;
            cast.put("source", "native_hotstar_pinned_cast");
            programme = new JSONObject(cast.toString());
            return cast;
        }
        JSONObject result = null;
        JSONArray locals = sessions.read();
        for (int i = 0; i < locals.length(); i++) {
            JSONObject local = locals.getJSONObject(i);
            if (!"in.startv.hotstar".equals(local.optString("package"))) continue;
            if (local.optBoolean("ad_break")) return hold(cast, "hotstar_local_advertisement");
            String title = local.optString("title");
            if (!(local.opt("title") instanceof String)
                    || title.trim().isEmpty()
                    || title.length() > 500
                    || !cast.optString("title").isEmpty()
                            && !MediaNames.normalized(cast.optString("title"))
                                    .equals(MediaNames.normalized(title)))
                return hold(cast, "hotstar_local_identity_conflict");
            if (!Double.isFinite(
                            PlaybackClocks.matchedCast(
                                    cast.optDouble("position"),
                                    local.optDouble("raw_position"),
                                    local.optDouble("projected_position")))
                    || !Double.isFinite(local.optDouble("duration"))
                    || Math.abs(local.optDouble("duration") - cast.optDouble("duration")) > 1
                    || !PlaybackClocks.stateAgrees(
                            cast.optString("state"), local.optInt("state_code")))
                return hold(cast, "hotstar_local_clock_or_state_conflict");
            JSONObject ids;
            boolean recovered = false, movie = !title.matches("S[1-9][0-9]*\\s+E[1-9][0-9]*\\s+.+");
            try {
                ids =
                        movie
                                ? new JSONObject().put("movie_id", movieId(local.optString("uri")))
                                : ids(local.optString("uri"));
            } catch (Exception e) {
                if (movie)
                    return hold(cast, "hotstar_local_movie_id_unavailable")
                            .put("unverified_title", title);
                ids =
                        identity == null
                                ? null
                                : identity.recover(local.optString("uri"), title, cast);
                if (ids == null)
                    return hold(
                                    cast,
                                    identity == null
                                            ? "hotstar_local_episode_id_unavailable"
                                            : identity.reason)
                            .put("unverified_title", title);
                recovered = true;
            }
            String id = ids.getString(movie ? "movie_id" : "episode_id");
            if (!labelsAgree(cast.optString("provider_id"), cast.optString("title"), id, title))
                return hold(cast, "hotstar_local_identity_conflict");
            if (result != null) return hold(cast, "hotstar_ambiguous_local_sessions");
            result =
                    new JSONObject(cast.toString())
                            .put("provider_id", id)
                            .put("title", title)
                            .put(
                                    "source",
                                    recovered
                                            ? "native_hotstar_bound_asset_and_mediasession_and_cast"
                                            : "native_hotstar_matching_mediasession_and_cast");
            if (movie) result.put("media_type", "movie");
            else result.put("hotstar_show_id", ids.getString("show_id"));
        }
        if (result == null) return hold(cast, "hotstar_local_metadata_unavailable");
        held = false;
        programme = result;
        return result;
    }
}
