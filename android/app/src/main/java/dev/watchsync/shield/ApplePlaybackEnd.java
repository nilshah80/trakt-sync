package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** A known movie or episode can end on a fresh signed reset bound to its paused player. */
final class ApplePlaybackEnd {
    static boolean qualifiedProgramme(JSONObject programme) {
        if (programme == null
                || !"Apple TV".equals(programme.optString("app"))
                || !("native_apple_tv_signed_account_and_mediasession"
                                .equals(programme.optString("source"))
                        || "native_apple_tv_watch_next_and_mediasession"
                                .equals(programme.optString("source")))
                || programme.optString("session_id").isEmpty()
                || programme.optBoolean("ad_break")) return false;
        JSONObject meta = programme.optJSONObject("apple_tv_metadata");
        String type = programme.optString("media_type");
        if (!AppleTVSource.canonical(meta)
                || AppleTVSource.movie(meta) && !meta.optBoolean("account_event_bound")
                || (AppleTVSource.movie(meta)
                        ? !"movie".equals(type)
                        : !type.isEmpty() && !"episode".equals(type))) return false;
        double position = programme.optDouble("position"),
                duration = programme.optDouble("duration");
        return Double.isFinite(position)
                && Double.isFinite(duration)
                && duration > 0
                && position >= duration * Engine.WATCHED_FRACTION
                && position <= duration;
    }

    static boolean qualifiedPause(JSONObject programme, JSONObject local) {
        return qualifiedProgramme(programme)
                && "Apple TV".equals(local.optString("app"))
                && !local.optBoolean("ad_break")
                && "PAUSED".equals(local.optString("state"))
                && programme.optString("session_id").equals(local.optString("session_id"))
                && AppleTVSource.durationAgrees(
                        programme.optJSONObject("apple_tv_metadata"), local);
    }

    static boolean recentTerminalCheckpoint(JSONObject programme, JSONObject previous, double now)
            throws Exception {
        if (!qualifiedProgramme(programme) || previous == null || previous.optBoolean("ad_break"))
            return false;
        JSONObject meta = programme.getJSONObject("apple_tv_metadata");
        double age = now - programme.optDouble("time");
        String id = programme.optString("provider_id");
        return Double.isFinite(age)
                && age >= 0
                && age <= 120
                && programme.optString("session_id").equals(previous.optString("session_id"))
                && AppleTVSource.durationAgrees(meta, previous)
                && meta.optBoolean("account_event_bound")
                && "dev.watchsync.shield".equals(meta.optString("reader_package"))
                && (id.equals(AppleTVSource.providerId(meta))
                        || !AppleTVSource.movie(meta) && id.equals(AppleTVSource.key(meta)));
    }

    static boolean mayProbeStandby(JSONObject active, double screenOffAt, double now) {
        if (active == null
                || active.optBoolean("ended")
                || active.optBoolean("apple_seek_identity_pending")) return false;
        JSONObject mapping = active.optJSONObject("mapping");
        double age = now - screenOffAt,
                seen = now - active.optDouble("last_seen"),
                position = active.optDouble("position"),
                duration = active.optDouble("duration");
        return mapping != null
                && "apple_tv".equals(mapping.optString("provider"))
                && ("native_apple_tv_signed_account_and_mediasession"
                                .equals(active.optString("source"))
                        || "native_apple_tv_watch_next_and_mediasession"
                                .equals(active.optString("source")))
                && screenOffAt > 0
                && Double.isFinite(age)
                && age >= 0
                && age < 60
                && Double.isFinite(seen)
                && seen >= -2
                && seen <= 120
                && Double.isFinite(position)
                && Double.isFinite(duration)
                && duration > 0
                && position >= duration * Engine.WATCHED_FRACTION
                && position <= duration;
    }

    static boolean ownedTerminal(JSONObject active, JSONObject point) {
        if (active == null
                || active.optBoolean("ended")
                || point == null
                || !"Apple TV".equals(point.optString("app"))
                || !"IDLE".equals(point.optString("state"))
                || point.optBoolean("ad_break")) return false;
        JSONObject mapping = active.optJSONObject("mapping");
        return mapping != null
                && "apple_tv".equals(mapping.optString("provider"))
                && !mapping.optString("provider_id").isEmpty()
                && mapping.optString("provider_id").equals(point.optString("provider_id"));
    }

    static JSONObject select(
            JSONObject programme,
            JSONArray events,
            JSONObject local,
            JSONObject anchor,
            boolean seekPending)
            throws Exception {
        if (seekPending
                || !qualifiedPause(programme, local)
                || !AppleResumeAnchor.live(anchor, local)) return null;
        JSONObject accepted = programme.getJSONObject("apple_tv_metadata");
        boolean watchNext =
                "native_apple_tv_watch_next_and_mediasession".equals(programme.optString("source"))
                        && !AppleTVSource.movie(accepted);
        double now = local.optDouble("time"),
                raw = local.optDouble("position"),
                oldRaw = programme.optDouble(watchNext ? "position" : "asset_position"),
                origin = anchor.optDouble("anchor_at"),
                acceptedAsset =
                        watchNext
                                ? accepted.optDouble("duration") + 900
                                : accepted.optDouble("asset_duration"),
                pointAge = now - programme.optDouble("time");
        boolean movie = AppleTVSource.movie(accepted);
        String provider = programme.optString("provider_id");
        if (!watchNext
                        && (!accepted.optBoolean("account_event_bound")
                                || !"dev.watchsync.shield"
                                        .equals(accepted.optString("reader_package")))
                || !Double.isFinite(acceptedAsset)
                || !Double.isFinite(pointAge)
                || pointAge < -2
                || pointAge > 1800
                || !Double.isFinite(oldRaw)
                || oldRaw < 0
                || oldRaw > acceptedAsset + 2
                || !Double.isFinite(origin)
                || !Double.isFinite(raw)
                || raw < 0
                || raw > acceptedAsset + 2
                || Math.abs(raw - anchor.optDouble("position")) > 3
                || !provider.equals(AppleTVSource.providerId(accepted))
                        && (movie || !provider.equals(AppleTVSource.key(accepted)))) return null;
        // TV end cards can publish the asset endpoint beyond the content cap,
        // or reset the paused clock. A matching signed done event is still required;
        // neither this jump nor a pause changes the last verified content progress.
        if (movie ? Math.abs(raw - oldRaw) > 5 : raw < oldRaw - 3 && raw > 1) return null;
        if (!local.optString("cast_session_id").isEmpty()
                && !programme.optString("cast_session_id").isEmpty()
                && !local.optString("cast_session_id")
                        .equals(programme.optString("cast_session_id"))) return null;
        JSONObject found = null;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            double at = event.optDouble("engaged_at"),
                    asset = event.optDouble("asset_duration"),
                    duration = event.optDouble("duration");
            if (!event.optBoolean("account_completed")
                    || event.optBoolean("content_cursor_pending")
                    || !AppleAccountBridge.fresh(event, now)
                    || !AppleTVSource.identityAgrees(accepted, event)
                    || !Double.isFinite(at)
                    || now - at < -2
                    || now - at > 1800
                    || Math.abs(at - origin) > 5
                    || event.optDouble("bookmark") != 0
                    || event.optDouble("content_bookmark") != 0
                    || event.optDouble("clock_offset") != 0
                    || !Double.isFinite(asset)
                    || asset < duration - 1
                    || asset > duration + 900
                    || raw > asset + 2
                    || oldRaw > asset + 2
                    || !watchNext && Math.abs(asset - acceptedAsset) > 1) continue;
            if (found != null && Math.abs(found.optDouble("engaged_at") - at) > .001) return null;
            found = event;
        }
        return found;
    }
}
