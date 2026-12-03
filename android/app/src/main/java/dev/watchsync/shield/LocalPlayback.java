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
            JSONObject point, String receiver, String owner, Reader prime, Reader hotstar)
            throws Exception {
        if (eligible(point, receiver, "Prime Video")) {
            JSONObject local = prime.read();
            if (maySelect(local, owner)) point = local;
        }
        if (eligible(point, receiver, "JioHotstar")) {
            JSONObject local = hotstar.read();
            if (maySelect(local, owner)) point = local;
        }
        return point;
    }

    static boolean maySelect(JSONObject local, String owner) {
        if (local == null) return false;
        String state = local.optString("state");
        return owner.isEmpty()
                || owner.equals(local.optString("app"))
                || !("PAUSED".equals(state) || "IDLE".equals(state));
    }

    static boolean displaced(int state, boolean competing) {
        return competing && !PlaybackClocks.activeState(state);
    }

    static boolean eligible(JSONObject point, String receiver, String app) {
        if (!receiver.isEmpty() && !receiver.equals(app)) return false;
        String owner = point == null ? "" : point.optString("app");
        return owner.isEmpty()
                || PlaybackApplicationBoundary.packageFor(app).equals(owner)
                || "Prime Video".equals(app)
                        && "com.amazon.amazonvideo.livingroom.nvidia".equals(owner);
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
