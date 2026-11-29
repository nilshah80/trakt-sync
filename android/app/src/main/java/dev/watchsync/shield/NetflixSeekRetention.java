package dev.watchsync.shield;

import org.json.JSONObject;

/** Keeps only the already-published title during a bounded local seek check. */
final class NetflixSeekRetention {
    static boolean sameEpisodeSeek(JSONObject checkpoint, String id, String session, double reset) {
        if (checkpoint == null
                || reset <= 0
                || !"PLAYING".equals(checkpoint.optString("state"))
                || !id.equals(checkpoint.optString("provider_id"))
                || !session.equals(checkpoint.optString("session_id"))) return false;
        double age = reset - checkpoint.optDouble("time");
        return age >= 0 && age <= 30;
    }

    static boolean episodeBoundary(JSONObject checkpoint, double position) {
        double duration = checkpoint == null ? 0 : checkpoint.optDouble("duration");
        return duration > 0
                && checkpoint.optDouble("position") / duration >= Engine.WATCHED_FRACTION
                && position <= Math.min(180, duration * .1);
    }

    static boolean mayRetain(
            boolean seek, boolean playing, boolean transientPause, double reset, double now) {
        return seek && (playing || transientPause) && now >= reset && now - reset <= 300;
    }

    static boolean continuesSeek(
            JSONObject checkpoint,
            String id,
            String session,
            boolean pending,
            double started,
            double now) {
        return pending
                && checkpoint != null
                && id.equals(checkpoint.optString("provider_id"))
                && session.equals(checkpoint.optString("session_id"))
                && now >= started
                && now - started <= 300;
    }

    static boolean restartContinuous(
            JSONObject checkpoint, double position, double now, boolean playing) {
        if (checkpoint == null || !playing || !"PLAYING".equals(checkpoint.optString("state")))
            return false;
        double age = now - checkpoint.optDouble("time");
        return age >= 0
                && age <= 30
                && Math.abs(
                                position
                                        - checkpoint.optDouble("position")
                                        - age * Math.max(0, checkpoint.optDouble("speed", 1)))
                        <= 10;
    }

    static boolean transientPause(double since, double now, JSONObject checkpoint) {
        return since > 0
                && now >= since
                && now - since < 7
                && checkpoint != null
                && now - checkpoint.optDouble("time") >= 0
                && now - checkpoint.optDouble("time") <= 20;
    }
}
