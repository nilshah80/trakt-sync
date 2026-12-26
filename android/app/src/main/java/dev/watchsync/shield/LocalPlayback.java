package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONObject;

import java.net.URI;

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

    static boolean ownedTerminal(JSONObject point, String owner) {
        return point != null
                && !owner.isEmpty()
                && owner.equals(point.optString("app"))
                && "IDLE".equals(point.optString("state"));
    }

    static boolean maySelect(JSONObject local, String owner, JSONObject current) {
        if (local == null) return false;
        String state = local.optString("state");
        // Preserve the owner's terminal when another adapter only reports a hold.
        if (ownedTerminal(current, owner)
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
                                        .equals(saved.optString("idle_reason"))
                                || "STANDBY_LOCAL_SESSION_PAUSED"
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

    /** A paused Prime session may confirm a stopped viewing only inside the standby probe. */
    static boolean pausedStandby(JSONObject saved, JSONObject raw, JSONObject decoded, double now) {
        if (!"Prime Video".equals(saved.optString("app"))
                || !"native_prime_exact_local_mediasession".equals(saved.optString("source"))
                || !("PAUSED".equals(saved.optString("state"))
                        || "IDLE".equals(saved.optString("state"))
                                && "STANDBY_LOCAL_SESSION_PAUSED"
                                        .equals(saved.optString("idle_reason")))
                || !"PAUSED".equals(decoded.optString("state"))
                || !raw.optBoolean("seek_available")
                || raw.optString("session_id").isEmpty()
                || !raw.optString("session_id").equals(saved.optString("session_id"))) return false;
        double at = raw.optDouble("time"),
                position = raw.optDouble("raw_position"),
                duration = decoded.optDouble("duration");
        return Double.isFinite(at)
                && at > 0
                && now - at >= -2
                && now - at <= 15
                && at >= saved.optDouble("time") - 2
                && Double.isFinite(position)
                && position >= 0
                && position >= saved.optDouble("duration") * Engine.WATCHED_FRACTION
                && Math.abs(position - saved.optDouble("position")) <= 3
                && (duration <= 0 || Math.abs(duration - saved.optDouble("duration")) <= 3);
    }

    static JSONObject terminal(
            JSONObject saved, JSONObject raw, JSONObject decoded, boolean otherOwns, double now)
            throws Exception {
        if (saved == null || otherOwns) return null;
        boolean removed = raw == null;
        int state = removed ? -1 : raw.optInt("state_code", -1);
        boolean paused =
                !removed
                        && state == PlaybackState.STATE_PAUSED
                        && decoded != null
                        && pausedStandby(saved, raw, decoded, now);
        if (!removed
                && (raw.optBoolean("ad_break")
                        || !raw.optString("hold_reason").isEmpty()
                        || !(state == PlaybackState.STATE_STOPPED
                                || state == PlaybackState.STATE_NONE
                                || paused)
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
                                : paused
                                        ? "STANDBY_LOCAL_SESSION_PAUSED"
                                        : "STANDBY_LOCAL_SESSION_STOPPED");
    }

    /** Media3 can retain two synchronized controllers for the same Hotstar player. */
    static boolean mirroredHotstar(JSONObject a, JSONObject b, long elapsed) {
        if (a == null || b == null) return false;
        try {
            for (JSONObject row : new JSONObject[] {a, b}) {
                int state = row.optInt("state_code", -1);
                double duration = row.optDouble("duration"),
                        position = row.optDouble("raw_position"),
                        speed = row.optDouble("speed");
                long updated = row.optLong("updated_elapsed_ms");
                if (!"in.startv.hotstar".equals(row.optString("package"))
                        || row.optString("title").isEmpty()
                        || row.optBoolean("ad_break")
                        || !row.optBoolean("seek_available")
                        || !(state == PlaybackState.STATE_PLAYING
                                || state == PlaybackState.STATE_PAUSED
                                || state == PlaybackState.STATE_STOPPED
                                || state == PlaybackState.STATE_NONE)
                        || !Double.isFinite(duration)
                        || duration <= 0
                        || duration > 86400
                        || !Double.isFinite(position)
                        || position < 0
                        || position > duration + 3
                        || !Double.isFinite(speed)
                        || speed < 0
                        || updated <= 0
                        || updated > elapsed
                        || state == PlaybackState.STATE_PLAYING
                                && (speed <= 0 || elapsed - updated > 15000)) return false;
                try {
                    HotstarSource.ids(row.optString("uri"));
                } catch (Exception episodeUnavailable) {
                    HotstarSource.movieId(row.optString("uri"));
                }
            }
            URI first = new URI(a.getString("uri")), second = new URI(b.getString("uri"));
            return first.getScheme().equals(second.getScheme())
                    && first.getRawAuthority().equals(second.getRawAuthority())
                    && first.getRawPath().equals(second.getRawPath())
                    && a.getString("title").equals(b.getString("title"))
                    && a.optString("media_id").equals(b.optString("media_id"))
                    && a.getDouble("duration") == b.getDouble("duration")
                    && a.getInt("state_code") == b.getInt("state_code")
                    && a.getDouble("speed") == b.getDouble("speed")
                    && a.getLong("actions") == b.getLong("actions")
                    && Math.abs(a.getDouble("raw_position") - b.getDouble("raw_position")) <= .25
                    && Math.abs(a.getLong("updated_elapsed_ms") - b.getLong("updated_elapsed_ms"))
                            <= 250;
        } catch (Exception unavailable) {
            return false;
        }
    }

    /** Controller index (0/1), or -1 when live ownership remains ambiguous. */
    static int hotstarSelection(
            JSONObject a, JSONObject b, boolean retainedA, boolean retainedB, long elapsed) {
        if (a == null
                || b == null
                || !"in.startv.hotstar".equals(a.optString("package"))
                || !"in.startv.hotstar".equals(b.optString("package"))) return -1;
        int first = a.optInt("state_code", -1), second = b.optInt("state_code", -1);
        boolean
                stoppedA =
                        first == PlaybackState.STATE_NONE || first == PlaybackState.STATE_STOPPED,
                stoppedB =
                        second == PlaybackState.STATE_NONE || second == PlaybackState.STATE_STOPPED;
        if (stoppedA
                && (PlaybackClocks.activeState(second) || second == PlaybackState.STATE_PAUSED))
            return 1;
        if (stoppedB && (PlaybackClocks.activeState(first) || first == PlaybackState.STATE_PAUSED))
            return 0;
        if (stoppedA && stoppedB && (retainedA || retainedB)) return retainedB ? 1 : 0;
        return mirroredHotstar(a, b, elapsed) ? retainedB ? 1 : 0 : -1;
    }

    JSONObject read(String... packages) throws Exception {
        otherOwns = false;
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        MediaController selected = null;
        JSONObject sample = null;
        boolean competing = false;
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            boolean target = false;
            for (String name : packages)
                if (name.equals(controller.getPackageName())) target = true;
            PlaybackState state = controller.getPlaybackState();
            if (target) {
                JSONObject next = sample(controller);
                if (selected == null) {
                    selected = controller;
                    sample = next;
                } else if (!selected.getSessionToken().equals(controller.getSessionToken())) {
                    int choice =
                            hotstarSelection(
                                    sample,
                                    next,
                                    selected.getSessionToken().equals(retained),
                                    controller.getSessionToken().equals(retained),
                                    android.os.SystemClock.elapsedRealtime());
                    if (choice < 0)
                        return new JSONObject().put("hold_reason", "multiple_local_sessions");
                    // Prefer live playback, keeping an accepted mirror stable across list reorder.
                    if (choice == 1) {
                        selected = controller;
                        sample = next;
                    }
                }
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
        if (sample == null)
            return new JSONObject().put("hold_reason", "local_metadata_unavailable");
        if (!selected.getSessionToken().equals(retained)) {
            retained = selected.getSessionToken();
            session = java.util.UUID.randomUUID().toString();
        }
        return sample.put("time", Store.now()).put("session_id", session);
    }

    private static JSONObject sample(MediaController selected) throws Exception {
        MediaMetadata metadata = selected.getMetadata();
        PlaybackState state = selected.getPlaybackState();
        if (metadata == null || state == null) return null;
        // Use the actual published clock. Some players advance it while keeping
        // an older update timestamp; projecting again would invent progress.
        double position = state.getPosition() / 1000.0;
        return new JSONObject()
                .put("package", selected.getPackageName())
                .put("state_code", state.getState())
                .put("updated_elapsed_ms", state.getLastPositionUpdateTime())
                .put("actions", state.getActions())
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
