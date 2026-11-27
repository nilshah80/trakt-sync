package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Published Plex metadata only. No Plex account, server token, stream URI or playback controls. */
final class PlexSource {
    static JSONObject externalIds(JSONObject raw) throws Exception {
        org.json.JSONArray guids = raw.optJSONArray("Guid");
        JSONObject ids = new JSONObject();
        if (guids == null || guids.length() > 32) return ids;
        for (int i = 0; i < guids.length(); i++) {
            JSONObject row = guids.optJSONObject(i);
            String value = row == null ? "" : row.optString("id");
            if (!value.matches("(?:tmdb|tvdb)://[1-9][0-9]{0,14}|imdb://tt[0-9]{7,10}")) continue;
            String[] parts = value.split("://", 2);
            if (ids.has(parts[0]) && !parts[1].equals(ids.optString(parts[0])))
                throw new IllegalArgumentException("Conflicting Plex external IDs");
            ids.put(parts[0], parts[1]);
        }
        return ids;
    }

    final Context context;
    JSONObject programme;
    boolean held;

    PlexSource(Context c) {
        context = c;
    }

    static boolean publicGuid(String value) {
        return value != null && value.matches("plex://(?:episode|movie)/[0-9a-f]{24}");
    }

    static boolean episodeGuid(String value) {
        return publicGuid(value) && value.startsWith("plex://episode/");
    }

    static boolean movieGuid(String value) {
        return publicGuid(value) && value.startsWith("plex://movie/");
    }

    static String providerId(String guid) {
        if (episodeGuid(guid)) return "plex:" + guid.substring("plex://episode/".length());
        if (movieGuid(guid)) return "plex:movie:" + guid.substring("plex://movie/".length());
        throw new IllegalArgumentException("Invalid Plex content GUID");
    }

    static JSONObject parseMovie(String guid, String title, int year, double duration)
            throws Exception {
        if (!movieGuid(guid)
                || title == null
                || title.trim().isEmpty()
                || year < 1888
                || year > 2100
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 43200)
            throw new IllegalArgumentException("Plex movie identity unavailable");
        return new JSONObject()
                .put("media_type", "movie")
                .put("plex_guid", guid)
                .put("title", title.trim())
                .put("year", year)
                .put("duration", duration)
                .put(
                        "provenance",
                        "Canonical movie GUID, title, year and runtime from the authenticated"
                            + " Shield-bound Plex server session");
    }

    static JSONObject parse(String guid, String title, String subtitle, double duration)
            throws Exception {
        if (!episodeGuid(guid)
                || title == null
                || title.trim().isEmpty()
                || !Double.isFinite(duration)
                || duration <= 0)
            throw new IllegalArgumentException("Plex TV episode identity unavailable");
        Matcher m =
                Pattern.compile(
                                "^S([0-9]+)\\s*[•·]\\s*E([0-9]+)\\s*[•·]\\s*(.+?)\\s*[•·]\\s*([0-9]+)m$",
                                Pattern.CASE_INSENSITIVE)
                        .matcher(subtitle == null ? "" : subtitle.trim());
        if (!m.matches()) throw new IllegalArgumentException("Plex episode numbering unavailable");
        int season = Integer.parseInt(m.group(1)),
                episode = Integer.parseInt(m.group(2)),
                minutes = Integer.parseInt(m.group(4));
        String show = m.group(3).trim();
        if (season < 1
                || episode < 1
                || show.isEmpty()
                || minutes < 1
                || Math.abs(duration / 60 - minutes) > 1.1)
            throw new IllegalArgumentException("Plex episode fields conflict");
        return new JSONObject()
                .put("plex_guid", guid)
                .put("series_name", show)
                .put("season", season)
                .put("episode", episode)
                .put("episode_name", title.trim())
                .put("duration", duration)
                .put("subtitle", subtitle)
                .put(
                        "provenance",
                        "Published Plex episode GUID and locally supplied"
                            + " show/season/episode/title/runtime");
    }

    static boolean identityAgrees(JSONObject a, JSONObject b) {
        return a.optString("plex_guid").equals(b.optString("plex_guid"))
                && a.optInt("season") == b.optInt("season")
                && a.optInt("episode") == b.optInt("episode")
                && MediaNames.normalized(a.optString("series_name"))
                        .equals(MediaNames.normalized(b.optString("series_name")))
                && MediaNames.normalized(a.optString("episode_name"))
                        .equals(MediaNames.normalized(b.optString("episode_name")))
                && Math.abs(a.optDouble("duration") - b.optDouble("duration")) <= 1;
    }

    JSONObject hold(JSONObject p, String reason) throws Exception {
        held = true;
        return new JSONObject()
                .put("app", "Plex")
                .put("time", p.optDouble("time", Store.now()))
                .put("state", "IDENTITY_HOLD")
                .put("hold_reason", reason);
    }

    void remember(JSONObject p) throws Exception {
        programme = new JSONObject(p.toString());
    }

    JSONObject ended(double at, String reason) throws Exception {
        return new JSONObject(programme.toString())
                .put("time", at)
                .put("state", "IDLE")
                .put("idle_reason", reason);
    }

    JSONObject poll(JSONObject cast) throws Exception {
        String guid = cast.optString("provider_id"), custom = cast.optString("plex_guid");
        if (!episodeGuid(guid)) return hold(cast, "plex_tv_episode_guid_required");
        if (!custom.isEmpty() && !guid.equals(custom)) return hold(cast, "plex_guid_conflict");
        if ("IDLE".equals(cast.optString("state"))) {
            if (programme != null
                    && !held
                    && guid.equals(programme.optString("plex_guid"))
                    && cast.optString("session_id").equals(programme.optString("session_id")))
                return ended(cast.getDouble("time"), cast.optString("idle_reason"));
            return hold(cast, "plex_terminal_identity_unverified");
        }
        if (cast.optBoolean("ad_break") || !cast.optBoolean("seek_available"))
            return hold(cast, "plex_ad_or_nonseekable");
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"com.plexapp.android".equals(controller.getPackageName())) continue;
            MediaMetadata m = controller.getMetadata();
            PlaybackState s = controller.getPlaybackState();
            if (m == null || s == null) continue;
            String localTitle = m.getString(MediaMetadata.METADATA_KEY_TITLE),
                    localSubtitle = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            double localDuration = m.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0;
            JSONObject local, remote;
            try {
                local = parse(guid, localTitle, localSubtitle, localDuration);
                String subtitle = cast.optString("subtitle");
                remote =
                        parse(
                                guid,
                                cast.optString("title"),
                                subtitle.isEmpty() ? localSubtitle : subtitle,
                                cast.optDouble("duration"));
            } catch (Exception e) {
                return hold(cast, "plex_episode_metadata_unavailable");
            }
            if (!identityAgrees(local, remote)) return hold(cast, "plex_metadata_disagreement");
            double position =
                    PlaybackClocks.project(
                            s.getPosition() / 1000.0,
                            s.getState(),
                            s.getPlaybackSpeed(),
                            android.os.SystemClock.elapsedRealtime()
                                    - s.getLastPositionUpdateTime());
            if (!PlaybackClocks.clocksAgree(cast.optDouble("position"), position)
                    || !PlaybackClocks.stateAgrees(cast.optString("state"), s.getState()))
                return hold(cast, "plex_clock_or_state_disagreement");
            held = false;
            return new JSONObject(cast.toString())
                    .put("provider_id", "plex:" + guid.substring("plex://episode/".length()))
                    .put("plex_guid", guid)
                    .put("plex_metadata", remote)
                    .put(
                            "title",
                            "S"
                                    + remote.getInt("season")
                                    + " E"
                                    + remote.getInt("episode")
                                    + " "
                                    + remote.getString("episode_name"))
                    .put("local_position", position)
                    .put("source", "native_plex_matching_mediasession_and_pinned_cast");
        }
        return hold(cast, "plex_local_session_unavailable");
    }

    JSONObject whenCastMissing() throws Exception {
        if (programme == null || held) return null;
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController controller :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            if (!"com.plexapp.android".equals(controller.getPackageName())) continue;
            MediaMetadata m = controller.getMetadata();
            PlaybackState s = controller.getPlaybackState();
            if (m == null || s == null) return null;
            if (s.getState() != PlaybackState.STATE_STOPPED
                    && s.getState() != PlaybackState.STATE_NONE) return null;
            try {
                JSONObject local =
                        parse(
                                programme.getString("plex_guid"),
                                m.getString(MediaMetadata.METADATA_KEY_TITLE),
                                m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                                m.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0);
                if (identityAgrees(local, programme.getJSONObject("plex_metadata")))
                    return ended(Store.now(), "LOCAL_PLEX_SESSION_STOPPED");
            } catch (Exception ignored) {
            }
            return null;
        }
        return ended(Store.now(), "LOCAL_PLEX_SESSION_REMOVED");
    }
}
