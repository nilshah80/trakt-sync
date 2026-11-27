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

/** Local session identity plus fresh Cast clock/capabilities; no signed URL is retained. */
final class SonySource {
    final Context context;
    JSONObject programme;
    boolean held;

    SonySource(Context context) {
        this.context = context;
    }

    static String asset(String uri) {
        Uri parsed = Uri.parse(uri);
        String host = parsed.getHost(), path = parsed.getPath();
        if (!"https".equals(parsed.getScheme())
                || host == null
                || !host.endsWith(".sonyliv.com")
                || path == null) return "";
        Matcher m =
                Pattern.compile("/(Show_[^/]+_Ep[0-9]+)[^/]*\\.mpd", Pattern.CASE_INSENSITIVE)
                        .matcher(path);
        return m.find() ? m.group(1) : "";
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
