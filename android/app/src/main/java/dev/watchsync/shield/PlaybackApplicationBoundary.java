package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONObject;

/** A different verified local player can end the old viewing without identifying the new title. */
final class PlaybackApplicationBoundary {
    final Context context;
    android.media.session.MediaSession.Token retained;
    String owner = "", session = "";

    PlaybackApplicationBoundary(Context context) {
        this.context = context;
    }

    static String packageFor(String app) {
        for (String[] pair :
                new String[][] {
                    {"JioHotstar", "in.startv.hotstar"},
                    {"Prime Video", "com.amazon.amazonvideo.livingroom"},
                    {"Sony LIV", "com.sonyliv"},
                    {"Plex", "com.plexapp.android"},
                    {"Apple TV", AppleTVSource.PACKAGE},
                    {"Netflix", "com.netflix.ninja"}
                }) if (pair[0].equals(app)) return pair[1];
        return "";
    }

    static boolean fresh(double at, double now) {
        return Double.isFinite(at) && at > 0 && now - at >= -5 && now - at <= 30;
    }

    static boolean eligible(JSONObject active, JSONObject point) throws Exception {
        if (active == null
                || active.optBoolean("ended")
                || point == null
                || !"IDENTITY_HOLD".equals(point.optString("state"))
                || point.optBoolean("ad_break")) return false;
        String prior = CatalogBoundary.app(active.getJSONObject("mapping")),
                next = point.optString("app");
        return !prior.isEmpty()
                && !prior.equals(next)
                && !packageFor(next).isEmpty()
                && fresh(point.optDouble("time"), Store.now())
                && point.optDouble("time") >= active.optDouble("last_seen");
    }

    static JSONObject attest(JSONObject point, JSONObject local, boolean otherPlaying)
            throws Exception {
        if (point == null
                || local == null
                || otherPlaying
                || !"IDENTITY_HOLD".equals(point.optString("state"))
                || point.optBoolean("ad_break")
                || point.has("seek_available") && !point.optBoolean("seek_available")
                || !packageFor(point.optString("app")).equals(local.optString("package"))
                || local.optString("package").isEmpty()
                || !"PLAYING".equals(local.optString("state"))
                || local.optBoolean("advertisement")
                || local.optString("session_id").isEmpty()) return point;
        double now = Store.now(),
                raw = local.optDouble("position"),
                duration = local.optDouble("duration"),
                speed = local.optDouble("speed");
        if (!fresh(point.optDouble("time"), now)
                || !fresh(local.optDouble("time"), now)
                || !Double.isFinite(raw)
                || raw < 0
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || raw > duration + 5
                || !Double.isFinite(speed)
                || speed <= 0
                || point.has("speed") && !(point.optDouble("speed") > 0)) return point;
        if (point.has("duration") || point.has("position")) {
            if (!Double.isFinite(point.optDouble("duration"))
                    || Math.abs(point.optDouble("duration") - duration) > 1
                    || !Double.isFinite(
                            PlaybackClocks.matchedCast(
                                    point.optDouble("position"),
                                    raw,
                                    local.optDouble("projected_position")))) return point;
        }
        return new JSONObject(point.toString())
                .put("application_playback_verified", true)
                .put("application_package", local.getString("package"))
                .put("application_session_id", local.getString("session_id"))
                .put("application_playback_at", local.getDouble("time"));
    }

    JSONObject poll(JSONObject active, JSONObject point) throws Exception {
        // Netflix already publishes its own local-player proof. Avoid another
        // session scan there, and do no work during ordinary verified playback.
        if (!eligible(active, point) || "Netflix".equals(point.optString("app"))) {
            retained = null;
            owner = session = "";
            return point;
        }
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        MediaController selected = null;
        boolean other = false;
        String expected = packageFor(point.optString("app"));
        java.util.List<MediaController> controllers;
        try {
            controllers =
                    manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class));
        } catch (SecurityException e) {
            return point;
        }
        for (MediaController c : controllers) {
            PlaybackState s = c.getPlaybackState();
            if (s == null || s.getState() != PlaybackState.STATE_PLAYING) continue;
            if (expected.equals(c.getPackageName())) {
                if (selected != null) return point;
                selected = c;
            } else other = true;
        }
        if (selected == null || other) return point;
        MediaMetadata meta = selected.getMetadata();
        PlaybackState state = selected.getPlaybackState();
        if (meta == null || state == null || state.getState() != PlaybackState.STATE_PLAYING)
            return point;
        if (retained == null
                || !owner.equals(expected)
                || !retained.equals(selected.getSessionToken())) {
            retained = selected.getSessionToken();
            owner = expected;
            session = java.util.UUID.randomUUID().toString();
        }
        double raw = state.getPosition() / 1000.0,
                projected =
                        PlaybackClocks.project(
                                raw,
                                state.getState(),
                                state.getPlaybackSpeed(),
                                android.os.SystemClock.elapsedRealtime()
                                        - state.getLastPositionUpdateTime());
        JSONObject local =
                new JSONObject()
                        .put("package", expected)
                        .put("state", "PLAYING")
                        .put("time", Store.now())
                        .put("position", raw)
                        .put("projected_position", projected)
                        .put("duration", meta.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0)
                        .put("speed", state.getPlaybackSpeed())
                        .put(
                                "advertisement",
                                meta.getLong("android.media.metadata.ADVERTISEMENT") == 1)
                        .put("session_id", session);
        return attest(point, local, false);
    }

    static String change(JSONObject active, JSONObject point) throws Exception {
        if (!eligible(active, point)
                || !point.optBoolean("application_playback_verified")
                || point.has("seek_available") && !point.optBoolean("seek_available")
                || point.has("speed") && !(point.optDouble("speed") > 0)
                || !packageFor(point.optString("app"))
                        .equals(point.optString("application_package"))
                || point.optString("application_session_id").isEmpty()
                || !fresh(point.optDouble("application_playback_at"), Store.now())
                || point.optDouble("application_playback_at") < active.optDouble("last_seen"))
            return "";
        return active.getString("viewing")
                + "|"
                + point.getString("app")
                + "|"
                + point.getString("application_session_id");
    }
}
