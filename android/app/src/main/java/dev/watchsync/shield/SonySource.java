package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;

import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Published Sony identity/clock, corroborated by Cast when present; no media URL is retained. */
final class SonySource {
    static final String LOCAL_SOURCE = "native_sony_exact_local_mediasession";
    final Context context;
    final LocalPlayback localPlayback;
    JSONObject programme;
    boolean held;

    SonySource(Context context) {
        this.context = context;
        localPlayback = new LocalPlayback(context);
    }

    static String asset(String uri) {
        Uri parsed = Uri.parse(uri);
        String host = parsed.getHost(), path = parsed.getEncodedPath();
        if (host != null) host = host.toLowerCase(java.util.Locale.ROOT);
        if (!"https".equals(parsed.getScheme())
                || host == null
                || !(host.endsWith(".sonyliv.com") || host.equals("sonynondrmvod.akamaized.net"))
                || parsed.getUserInfo() != null
                || parsed.getPort() != -1 && parsed.getPort() != 443
                || path == null
                || path.contains("%")) return "";
        Matcher m =
                Pattern.compile(
                                "/(Show_[A-Za-z0-9_-]{1,180}_Ep[0-9]{1,6})(?:_[A-Za-z0-9_-]+)?\\.mpd$",
                                Pattern.CASE_INSENSITIVE)
                        .matcher(path);
        return m.find() ? m.group(1) : "";
    }

    JSONObject pollLocal() throws Exception {
        JSONObject raw = localPlayback.read("com.sonyliv");
        if (raw != null) return local(raw);
        if (localPlayback.otherOwns || programme == null) return null;
        // A missing Sony session alone cannot distinguish an ad from a real end.
        held = true;
        return hold(
                new JSONObject().put("app", "Sony LIV").put("time", Store.now()),
                "sony_local_session_unavailable");
    }

    JSONObject local(JSONObject raw) throws Exception {
        JSONObject p =
                new JSONObject()
                        .put("app", "Sony LIV")
                        .put("time", raw.optDouble("time", Store.now()));
        if (!raw.optString("hold_reason").isEmpty())
            return localHold(p, raw.getString("hold_reason"));
        if (raw.optBoolean("ad_break")) return localHold(p, "local_advertisement");
        if (!raw.optBoolean("seek_available")) return localHold(p, "ad_or_nonseekable");
        String stem = asset(raw.optString("uri")), title = raw.optString("title");
        if (stem.isEmpty() || MediaNames.normalized(title).isEmpty())
            return localHold(p, "identity_unavailable");
        double position = raw.optDouble("raw_position"), duration = raw.optDouble("duration");
        int code = raw.optInt("state_code", -1);
        if (raw.optString("session_id").isEmpty()
                || !Double.isFinite(position)
                || position < 0
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || position > duration + 5
                || code == PlaybackState.STATE_PLAYING
                        && (!Double.isFinite(raw.optDouble("speed"))
                                || raw.optDouble("speed") <= 0))
            return localHold(p, "sony_local_clock_unavailable");
        p.put("provider_id", "sony:" + stem)
                .put("asset_stem", stem)
                .put("series_title", title)
                .put("sony_bundle", raw.optString("display_subtitle"))
                .put("title", stem)
                .put("duration", duration)
                .put("position", position)
                .put("session_id", raw.getString("session_id"))
                .put("speed", raw.optDouble("speed", 0))
                .put("seek_available", true)
                .put("ad_break", false)
                .put("source", LOCAL_SOURCE)
                .put("state", LocalPlayback.state(raw));
        if (programme != null
                && !held
                && LOCAL_SOURCE.equals(programme.optString("source"))
                && programme.optString("provider_id").equals(p.optString("provider_id"))
                && programme.optString("session_id").equals(p.optString("session_id"))
                && programme.optString("series_title").equals(title)
                && Math.abs(programme.optDouble("duration") - duration) <= 1
                && p.optDouble("time") >= programme.optDouble("time")
                && p.optDouble("time") - programme.optDouble("time") <= 30
                && (code == PlaybackState.STATE_STOPPED || code == PlaybackState.STATE_NONE))
            return new JSONObject(programme.toString())
                    .put("time", p.getDouble("time"))
                    .put("state", "IDLE")
                    .put("idle_reason", "LOCAL_SONY_SESSION_STOPPED");
        held = !("PLAYING".equals(p.optString("state")) || "PAUSED".equals(p.optString("state")));
        if (!held) programme = new JSONObject(p.toString());
        return p;
    }

    JSONObject localHold(JSONObject p, String reason) throws Exception {
        held = true;
        return hold(p, reason);
    }

    JSONObject poll(JSONObject cast) throws Exception {
        if (cast == null || !"Sony LIV".equals(cast.optString("app"))) return null;
        JSONObject terminal = terminal(cast);
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"com.sonyliv".equals(controller.getPackageName())) continue;
            MediaMetadata m = controller.getMetadata();
            PlaybackState s = controller.getPlaybackState();
            if (m == null || s == null) continue;
            return bind(cast, m, s);
        }

        if (terminal != null) return terminal;
        held = true;
        return hold(cast, "session_unavailable");
    }

    JSONObject bind(JSONObject cast, MediaMetadata m, PlaybackState s) throws Exception {
        if (m.getLong("android.media.metadata.ADVERTISEMENT") == 1) {
            held = true;
            return hold(cast, "local_advertisement");
        }
        JSONObject terminal = terminal(cast);
        if (terminal != null) return terminal;
        String stem =
                asset(
                        m.getString(MediaMetadata.METADATA_KEY_MEDIA_URI) == null
                                ? ""
                                : m.getString(MediaMetadata.METADATA_KEY_MEDIA_URI));
        String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        double duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0;
        if (stem.isEmpty()
                || title == null
                || !MediaNames.normalized(title)
                        .equals(MediaNames.normalized(cast.optString("title")))
                || Math.abs(duration - cast.optDouble("duration")) > 1) {
            held = true;
            return hold(cast, "identity_unavailable");
        }
        JSONObject p =
                new JSONObject(cast.toString())
                        .put("provider_id", "sony:" + stem)
                        .put("asset_stem", stem)
                        .put("series_title", title)
                        .put(
                                "sony_bundle",
                                m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
                        .put("title", stem)
                        .put("duration", duration);
        // Observed Sony ads retain the episode URI and duration but reset the clock
        // and remove SEEK (Cast command bit 2). Missing proof is held conservatively.
        if (cast.optBoolean("ad_break") || !cast.optBoolean("seek_available")) {
            held = true;
            return hold(p, "ad_or_nonseekable");
        }
        if (!PlaybackClocks.stateAgrees(cast.optString("state"), s.getState())) {
            held = true;
            return hold(p, "state_disagreement");
        }
        double raw = s.getPosition() / 1000.0;
        double projected =
                PlaybackClocks.project(
                        raw,
                        s.getState(),
                        s.getPlaybackSpeed(),
                        android.os.SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime());
        double clock = p.optDouble("position");
        if (!Double.isFinite(clock)
                || !Double.isFinite(raw)
                || raw < 0
                || Math.min(Math.abs(raw - clock), Math.abs(projected - clock)) > 4) {
            held = true;
            return hold(p, "clock_disagreement");
        }
        held = false;
        programme = new JSONObject(p.toString());
        return p.put("source", "native_media_session_and_cast");
    }

    JSONObject terminal(JSONObject cast) throws Exception {
        if (programme == null
                || held
                || cast.optBoolean("ad_break")
                || !"IDLE".equals(cast.optString("state"))
                || !programme.optString("session_id").equals(cast.optString("session_id"))
                || !programme.optString("series_title").equals(cast.optString("title"))
                || Math.abs(programme.optDouble("duration") - cast.optDouble("duration")) > 1
                || cast.optDouble("position") < programme.optDouble("duration") - 5
                || programme.optDouble("position") < programme.optDouble("duration") * .98)
            return null;
        return new JSONObject(programme.toString())
                .put("time", cast.getDouble("time"))
                .put("position", cast.getDouble("position"))
                .put("state", "IDLE")
                .put("idle_reason", cast.optString("idle_reason"));
    }

    static JSONObject hold(JSONObject p, String reason) throws Exception {
        return new JSONObject(p.toString()).put("state", "AD_HOLD").put("hold_reason", reason);
    }
}
