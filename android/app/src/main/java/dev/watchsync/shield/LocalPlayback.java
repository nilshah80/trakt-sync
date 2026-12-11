package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONObject;

/** Read one local player when Cast has no playback; never retain a media URI. */
final class LocalPlayback {
    final Context context;
    MediaSession.Token retained;
    String session = "";
    boolean otherOwns;

    LocalPlayback(Context context) {
        this.context = context;
    }

    interface Reader {
        JSONObject read() throws Exception;
    }

    static JSONObject prefer(
            JSONObject point,
            String receiver,
            String owner,
            Reader prime,
            Reader hotstar,
            Reader sony)
            throws Exception {
        if (eligible(point, receiver, "Prime Video")) {
            JSONObject local = prime.read();
            if (maySelect(local, owner, point)) point = local;
        }
        if (eligible(point, receiver, "JioHotstar")) {
            JSONObject local = hotstar.read();
            if (maySelect(local, owner, point)) point = local;
        }
        if (eligible(point, receiver, "Sony LIV")) {
            JSONObject local = sony.read();
            if (maySelect(local, owner, point)) point = local;
        }
        return point;
    }

    static boolean maySelect(JSONObject local, String owner, JSONObject current) {
        if (local == null) return false;
        String state = local.optString("state");
        // Preserve the owner's terminal when another adapter only reports a hold.
        if (current != null
                && !owner.isEmpty()
                && owner.equals(current.optString("app"))
                && "IDLE".equals(current.optString("state"))
                && !owner.equals(local.optString("app"))
                && ("AD_HOLD".equals(state) || "IDENTITY_HOLD".equals(state))) return false;
        return owner.isEmpty()
                || owner.equals(local.optString("app"))
                || !("PAUSED".equals(state) || "IDLE".equals(state));
    }

    /** Handle an active Android player reported by the Plex ownership probe. */
    static JSONObject reportedPlayer(
            JSONObject point, String owner, Reader prime, Reader hotstar, Reader sony)
            throws Exception {
        if (point == null
                || point.optString("app").isEmpty()
                || Engine.supported(point.optString("app"))
                || !point.optString("state").isEmpty()
                || !PlaybackApplicationBoundary.fresh(point.optDouble("time"), Store.now()))
            return point;
        // The caller has a fresh package from the local Plex ownership probe.
        // Only the normal exact local adapter may turn it into playback evidence.
        return prefer(point, "", owner, prime, hotstar, sony);
    }

    static boolean displaced(int state, boolean competing) {
        return competing && !PlaybackClocks.activeState(state);
    }

    static boolean eligible(JSONObject point, String receiver, String app) {
        if (!receiver.isEmpty() && !receiver.equals(app)) return false;
        String owner = point == null ? "" : point.optString("app");
        return owner.isEmpty()
                // An ended account sample is not a live owner. The local reader
                // must still prove an exclusive session and the exact content ID.
                || receiver.isEmpty()
                        && Engine.supported(owner)
                        && "IDLE".equals(point.optString("state"))
                || PlaybackApplicationBoundary.packageFor(app).equals(owner)
                || "Prime Video".equals(app)
                        && "com.amazon.amazonvideo.livingroom.nvidia".equals(owner);
    }

    /** Restore only the last accepted local identity, never progress from a stale clock. */
    static JSONObject checkpoint(JSONObject active, JSONObject saved, double now) throws Exception {
        if (active == null
                || active.optBoolean("ended")
                || saved == null
                || active.optBoolean("apple_seek_identity_pending")
                || active.optBoolean("netflix_seek_identity_pending")) return null;
        JSONObject mapping = active.optJSONObject("mapping");
        String app = saved.optString("app"), state = saved.optString("state");
        boolean terminal =
                "IDLE".equals(state)
                        && ("STANDBY_LOCAL_SESSION_REMOVED".equals(saved.optString("idle_reason"))
                                || "STANDBY_LOCAL_SESSION_STOPPED"
                                        .equals(saved.optString("idle_reason")));
        if (mapping == null
                || !("Prime Video".equals(app) || "JioHotstar".equals(app))
                || !("PLAYING".equals(state) || "PAUSED".equals(state) || terminal)
                || !app.equals(CatalogBoundary.app(mapping))
                || !mapping.optString("provider_id").equals(saved.optString("provider_id"))
                || !active.optString("source").equals(saved.optString("source"))) return null;
        double age = now - saved.optDouble("time"),
                seen = now - active.optDouble("last_seen"),
                position = active.optDouble("position"),
                duration = active.optDouble("duration");
        if (!Double.isFinite(age)
                || age < -2
                || age > 120
                || !Double.isFinite(seen)
                || seen < -2
                || seen > 120
                || !Double.isFinite(position)
                || !Double.isFinite(duration)
                || duration <= 0
                || position < duration * Engine.WATCHED_FRACTION
                || position > duration
                || Math.abs(saved.optDouble("position") - position) > 3
                || Math.abs(saved.optDouble("duration") - duration) > 3) return null;
        JSONObject identity =
                new JSONObject(saved.toString()).put("time", now).put("state", "PLAYING");
        identity.remove("reported_state");
        return CatalogBoundary.identity(identity).equals(mapping.optString("provider_id"))
                ? saved
                : null;
    }

    static boolean mayProbeStandby(
            JSONObject active, JSONObject saved, double screenOffAt, double now) throws Exception {
        if (checkpoint(active, saved, now) == null) return false;
        double age = now - (screenOffAt > 0 ? screenOffAt : saved.optDouble("time"));
        return Double.isFinite(age) && age >= -2 && age < 60;
    }

    static JSONObject terminal(
            JSONObject saved, JSONObject raw, JSONObject decoded, boolean otherOwns, double now)
            throws Exception {
        if (saved == null || otherOwns) return null;
        boolean removed = raw == null;
        int state = removed ? -1 : raw.optInt("state_code", -1);
        if (!removed
                && (raw.optBoolean("ad_break")
                        || !raw.optString("hold_reason").isEmpty()
                        || !(state == PlaybackState.STATE_STOPPED
                                || state == PlaybackState.STATE_NONE)
                        || decoded == null
                        || !decoded.optString("hold_reason").isEmpty()
                        || !saved.optString("provider_id")
                                .equals(decoded.optString("provider_id")))) return null;
        return new JSONObject(saved.toString())
                .put("time", now)
                .put("state", "IDLE")
                .put(
                        "idle_reason",
                        removed
                                ? "STANDBY_LOCAL_SESSION_REMOVED"
                                : "STANDBY_LOCAL_SESSION_STOPPED");
    }

    JSONObject read(String... packages) throws Exception {
        otherOwns = false;
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        MediaController selected = null;
        boolean competing = false;
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            boolean target = false;
            for (String name : packages)
                if (name.equals(controller.getPackageName())) target = true;
            PlaybackState state = controller.getPlaybackState();
            if (target) {
                if (selected != null)
                    return new JSONObject().put("hold_reason", "multiple_local_sessions");
                selected = controller;
            } else if (state != null && PlaybackClocks.activeState(state.getState()))
                competing = true;
        }
        if (selected == null) {
            otherOwns = competing;
            return null;
        }
        PlaybackState state = selected.getPlaybackState();
        if (displaced(state == null ? PlaybackState.STATE_NONE : state.getState(), competing)) {
            otherOwns = true;
            return null;
        }
        if (competing) return new JSONObject().put("hold_reason", "competing_local_playback");
        MediaMetadata metadata = selected.getMetadata();
        if (metadata == null || state == null)
            return new JSONObject().put("hold_reason", "local_metadata_unavailable");
        if (!selected.getSessionToken().equals(retained)) {
            retained = selected.getSessionToken();
            session = java.util.UUID.randomUUID().toString();
        }
        // Use the actual published clock. Some players advance it while keeping
        // an older update timestamp; projecting again would invent progress.
        double position = state.getPosition() / 1000.0;
        return new JSONObject()
                .put("package", selected.getPackageName())
                .put("time", Store.now())
                .put("session_id", session)
                .put("state_code", state.getState())
                .put("raw_position", position)
                .put("projected_position", position)
                .put("speed", state.getPlaybackSpeed())
                .put("seek_available", (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0)
                .put("ad_break", metadata.getLong("android.media.metadata.ADVERTISEMENT") == 1)
                .put("duration", metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0)
                .put("title", metadata.getString(MediaMetadata.METADATA_KEY_TITLE))
                .put(
                        "display_subtitle",
                        metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
                .put("uri", metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI))
                .put("media_id", metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
                .put(
                        "alexa_id",
                        metadata.getString(
                                "com.amazon.alexa.externalmediaplayer.metadata.PLAYBACK_SOURCE_ID"));
    }

    static String state(JSONObject local) {
        int code = local.optInt("state_code", -1);
        if (code == PlaybackState.STATE_PLAYING) return "PLAYING";
        if (code == PlaybackState.STATE_PAUSED) return "PAUSED";
        return "BUFFERING";
    }
}
