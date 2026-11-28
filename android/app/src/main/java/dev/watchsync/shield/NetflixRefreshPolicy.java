package dev.watchsync.shield;

import org.json.JSONObject;

/** Bounded acquisition budget; this never grants episode identity or completion. */
final class NetflixRefreshPolicy {
    static boolean nextHint(JSONObject hint, String oldId, double readAt, double now) {
        double age = now - readAt;
        if (hint == null || oldId.isEmpty() || !(age >= 0 && age <= 95)) return false;
        long id = hint.optLong("netflix_id");
        return id > 0
                && !oldId.equals("" + id)
                && hint.optBoolean("metadata_exact_episode_id")
                && !hint.optBoolean("hidden_episode_numbers")
                && hint.optInt("season") > 0
                && hint.optInt("episode") > 0
                && hint.optDouble("metadata_duration_raw") > 0;
    }

    static double interval(
            boolean known,
            boolean playing,
            double waiting,
            double transitionAt,
            double now,
            boolean nextHint,
            double proofReadAt) {
        if (known) return 60;
        if (!playing) return waiting >= 900 ? 300 : 60;
        if (nextHint && transitionAt > 0 && now >= transitionAt && now - transitionAt < 300)
            return 20;
        double interval = waiting < 120 ? 20 : waiting < 300 ? 60 : waiting < 900 ? 120 : 300;
        // A fresh correlated bookmark needs another read before its proof
        // expires. Unknown/stale clocks retain the ordinary acquisition backoff.
        return proofReadAt > 0 && now >= proofReadAt && now - proofReadAt <= 95
                ? Math.min(interval, 60)
                : interval;
    }
}
