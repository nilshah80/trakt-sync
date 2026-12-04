package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONObject;

/** Matching published GTI from two local feeds; no Prime credentials or controls. */
final class PrimeSource {
    final Context context;
    final LocalPlayback localPlayback;
    JSONObject programme;
    boolean held;

    PrimeSource(Context c) {
        context = c;
        localPlayback = new LocalPlayback(c);
    }

    JSONObject pollLocal() throws Exception {
        JSONObject local =
                localPlayback.read(
                        "com.amazon.amazonvideo.livingroom",
                        "com.amazon.amazonvideo.livingroom.nvidia");
        if (local == null) {
            if (localPlayback.otherOwns) return null;
            return programme != null
                            && "native_prime_exact_local_mediasession"
                                    .equals(programme.optString("source"))
                            && Store.now() >= programme.optDouble("time")
                            && Store.now() - programme.optDouble("time") <= 30
                    ? whenCastMissing()
                    : null;
        }
        return local(local);
    }

    JSONObject standby(JSONObject active, JSONObject saved, double now) throws Exception {
        JSONObject known = LocalPlayback.checkpoint(active, saved, now);
        if (known == null || !"Prime Video".equals(known.optString("app"))) return null;
        JSONObject raw =
                localPlayback.read(
                        "com.amazon.amazonvideo.livingroom",
                        "com.amazon.amazonvideo.livingroom.nvidia");
        return LocalPlayback.terminal(
                known, raw, raw == null ? null : local(raw), localPlayback.otherOwns, now);
    }

    JSONObject local(JSONObject local) throws Exception {
        JSONObject point =
                new JSONObject()
                        .put("app", "Prime Video")
                        .put("time", local.optDouble("time", Store.now()));
        if (!local.optString("hold_reason").isEmpty())
            return hold(point, local.getString("hold_reason"));
        String id = local.optString("media_id"), alexa = local.optString("alexa_id");
        if (id.isEmpty()) id = alexa;
        if (!PrimeCatalog.validGti(id) || !alexa.isEmpty() && !id.equals(alexa))
            return hold(point, "prime_local_gti_missing_or_conflicting");
        if (local.optBoolean("ad_break")) return hold(point, "prime_local_advertisement");
        int state = local.optInt("state_code", -1);
        if (programme != null
                && !held
                && localEnd(programme.optString("prime_gti"), id, state, false)
                && programme.optString("session_id").equals(local.optString("session_id"))
                && local.optDouble("time") >= programme.optDouble("time")
                && local.optDouble("time") - programme.optDouble("time") <= 30)
            return new JSONObject(programme.toString())
                    .put("time", local.getDouble("time"))
                    .put("state", "IDLE")
                    .put("idle_reason", "LOCAL_PRIME_SESSION_STOPPED");
        double position = local.optDouble("raw_position"), duration = local.optDouble("duration");
        if (!local.optBoolean("seek_available")
                || local.optString("session_id").isEmpty()
                || !Double.isFinite(position)
                || position < 0
                || !Double.isFinite(duration)
                || duration > 86400) return hold(point, "prime_local_clock_or_seek_unavailable");
        held = false;
        return point.put("state", LocalPlayback.state(local))
                .put("provider_id", "prime:" + id)
                .put("prime_gti", id)
                .put("session_id", local.getString("session_id"))
                .put("position", position)
                .put("duration", Math.max(0, duration))
                .put("reported_duration", Math.max(0, duration))
                .put("seek_available", true)
                .put("source", "native_prime_exact_local_mediasession");
    }

    static boolean coherent(
            String castId, String localId, double castPosition, double localPosition) {
        return PrimeCatalog.validGti(castId)
                && castId.equals(localId)
                && Double.isFinite(castPosition)
                && Double.isFinite(localPosition)
                && castPosition >= 0
                && localPosition >= 0
                && Math.abs(castPosition - localPosition) <= 5;
    }

    static boolean adHold(JSONObject p) {
        return p.optBoolean("ad_break") || !p.optBoolean("seek_available");
    }

    static boolean localEnd(String prior, String current, int state, boolean held) {
        return !held
                && PrimeCatalog.validGti(prior)
                && prior.equals(current)
                && (state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE);
    }

    // poll() binds this terminal point to the accepted GTI and Cast session.
    // Prime can publish FINISHED once, then erase its local metadata entirely.
    static boolean confirmedFinished(JSONObject p) {
        if (p == null
                || !"Prime Video".equals(p.optString("app"))
                || !"IDLE".equals(p.optString("state"))
                || !"FINISHED".equals(p.optString("idle_reason"))
                || !"native_prime_matching_mediasession_and_pinned_cast"
                        .equals(p.optString("source"))
                || p.optBoolean("ad_break")
                || p.optString("session_id").isEmpty()) return false;
        String id = p.optString("prime_gti");
        double duration = p.optDouble("duration"),
                position = p.optDouble("position"),
                time = p.optDouble("time");
        return PrimeCatalog.validGti(id)
                && ("prime:" + id).equals(p.optString("provider_id"))
                && Double.isFinite(duration)
                && duration > 0
                && Double.isFinite(position)
                && position >= 0
                && position <= duration + 3
                && Double.isFinite(time)
                && time > 0;
    }

    JSONObject hold(JSONObject p, String reason) throws Exception {
        held = true;
        return new JSONObject(p.toString()).put("state", "AD_HOLD").put("hold_reason", reason);
    }

    void remember(JSONObject p) throws Exception {
        programme = new JSONObject(p.toString());
    }

    JSONObject whenCastMissing() throws Exception {
        if (programme == null || held) return null;
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"com.amazon.amazonvideo.livingroom".equals(controller.getPackageName())
                    && !"com.amazon.amazonvideo.livingroom.nvidia"
                            .equals(controller.getPackageName())) continue;
            MediaMetadata m = controller.getMetadata();
            PlaybackState s = controller.getPlaybackState();
            if (m == null || s == null) return null;
            if (m.getLong("android.media.metadata.ADVERTISEMENT") == 1)
                return hold(programme, "prime_local_advertisement");
            String id = m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                    alexa =
                            m.getString(
                                    "com.amazon.alexa.externalmediaplayer.metadata.PLAYBACK_SOURCE_ID");
            if (id == null) id = alexa;
            if (alexa != null && !alexa.equals(id)) return null;
            if (localEnd(programme.optString("prime_gti"), id, s.getState(), held))
                return new JSONObject(programme.toString())
                        .put("state", "IDLE")
                        .put("time", Store.now())
                        .put("idle_reason", "LOCAL_PRIME_SESSION_STOPPED");
            return null;
        }
        return new JSONObject(programme.toString())
                .put("state", "IDLE")
                .put("time", Store.now())
                .put("idle_reason", "LOCAL_PRIME_SESSION_REMOVED");
    }

    JSONObject poll(JSONObject cast) throws Exception {
        String id = cast.optString("provider_id");
        if (!PrimeCatalog.validGti(id)) return hold(cast, "prime_exact_gti_unavailable");
        if (cast.optBoolean("ad_break")) return hold(cast, "prime_advertisement");
        boolean idle = "IDLE".equals(cast.optString("state"));
        if (!idle && adHold(cast)) return hold(cast, "prime_ad_or_nonseekable");
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"com.amazon.amazonvideo.livingroom".equals(controller.getPackageName())
                    && !"com.amazon.amazonvideo.livingroom.nvidia"
                            .equals(controller.getPackageName())) continue;
            MediaMetadata metadata = controller.getMetadata();
            PlaybackState state = controller.getPlaybackState();
            if (metadata == null || state == null) continue;
            return bind(cast, metadata, state);
        }
        if (idle) return terminal(cast);
        return hold(cast, "prime_local_session_unavailable");
    }

    JSONObject terminal(JSONObject cast) throws Exception {
        String id = cast.optString("provider_id");
        if (!cast.optBoolean("ad_break")
                && "IDLE".equals(cast.optString("state"))
                && PrimeCatalog.validGti(id)
                && programme != null
                && !held
                && ("prime:" + id).equals(programme.optString("provider_id"))
                && cast.optString("session_id").equals(programme.optString("session_id")))
            return new JSONObject(programme.toString())
                    .put("time", cast.getDouble("time"))
                    .put("state", "IDLE")
                    .put("idle_reason", cast.optString("idle_reason"));
        return hold(cast, "prime_terminal_identity_unverified");
    }

    JSONObject bind(JSONObject cast, MediaMetadata metadata, PlaybackState state) throws Exception {
        String id = cast.optString("provider_id");
        if (metadata.getLong("android.media.metadata.ADVERTISEMENT") == 1)
            return hold(cast, "prime_local_advertisement");
        if ("IDLE".equals(cast.optString("state"))) return terminal(cast);
        String local = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                alexa =
                        metadata.getString(
                                "com.amazon.alexa.externalmediaplayer.metadata.PLAYBACK_SOURCE_ID");
        if (local == null) local = alexa;
        if (alexa != null && !id.equals(alexa)) return hold(cast, "prime_local_gti_conflict");
        double position =
                PlaybackClocks.project(
                        state.getPosition() / 1000.0,
                        state.getState(),
                        state.getPlaybackSpeed(),
                        android.os.SystemClock.elapsedRealtime()
                                - state.getLastPositionUpdateTime());
        if (!coherent(id, local, cast.optDouble("position"), position))
            return hold(cast, "prime_identity_or_clock_disagreement");
        String player = cast.optString("state");
        if ("PLAYING".equals(player) && state.getState() != PlaybackState.STATE_PLAYING
                || "PAUSED".equals(player) && state.getState() != PlaybackState.STATE_PAUSED)
            return hold(cast, "prime_state_disagreement");
        double localDuration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0,
                reported = cast.optDouble("duration", -1);
        if (reported <= 0) reported = localDuration;
        held = false;
        return new JSONObject(cast.toString())
                .put("provider_id", "prime:" + id)
                .put("prime_gti", id)
                .put("reported_duration", reported)
                .put("local_position", position)
                .put("source", "native_prime_matching_mediasession_and_pinned_cast");
    }
}
