package dev.watchsync.shield;

import android.media.session.PlaybackState;

/** Some players publish an already-advancing position with a coarse update timestamp. */
final class PlaybackClocks {
    static boolean activeState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_BUFFERING
                || state == PlaybackState.STATE_CONNECTING
                || state == PlaybackState.STATE_FAST_FORWARDING
                || state == PlaybackState.STATE_REWINDING
                || state == PlaybackState.STATE_SKIPPING_TO_NEXT
                || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS
                || state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM;
    }

    static double project(double position, int state, double speed, long age) {
        return state == PlaybackState.STATE_PLAYING && age >= 0 && age <= 28_800_000 && speed > 0
                ? position + age / 1000.0 * speed
                : position;
    }

    static boolean clocksAgree(double castPosition, double localPosition) {
        return Double.isFinite(castPosition)
                && Double.isFinite(localPosition)
                && castPosition >= 0
                && localPosition >= 0
                && Math.abs(castPosition - localPosition) <= 5;
    }

    static boolean stateAgrees(String cast, int local) {
        return "PLAYING".equals(cast)
                ? local == PlaybackState.STATE_PLAYING
                : "PAUSED".equals(cast)
                        ? local == PlaybackState.STATE_PAUSED
                        : "BUFFERING".equals(cast);
    }

    static double matchedCast(double cast, double raw, double projected) {
        if (!Double.isFinite(cast) || cast < 0 || !Double.isFinite(raw) || raw < 0)
            return Double.NaN;
        return clocksAgree(cast, raw) || clocksAgree(cast, projected) ? cast : Double.NaN;
    }

    /** Return an Android clock observed now; a Cast packet only corroborates it. */
    static double matchedLocal(double cast, double raw, double projected) {
        if (!Double.isFinite(cast) || cast < 0 || !Double.isFinite(raw) || raw < 0)
            return Double.NaN;
        boolean r = clocksAgree(cast, raw), p = clocksAgree(cast, projected);
        if (p && (!r || Math.abs(projected - cast) < Math.abs(raw - cast))) return projected;
        return r ? raw : Double.NaN;
    }
}
