package dev.watchsync.shield;

import org.json.JSONObject;

/** Legacy episode/movie activity needs three advancing bookmarks bound to this local player. */
public final class NetflixHistoryProof {
    public static final String PAGE = "Netflix Viewing Activity page",
            LEGACY = "Netflix legacy activity endpoint; freshness unverified";

    public static boolean supported(String source) {
        return PAGE.equals(source) || LEGACY.equals(source);
    }

    public static boolean legacy(String source) {
        return LEGACY.equals(source);
    }

    final NetflixSeekProof clock = new NetflixSeekProof();
    String candidate = "", token = "";
    double began, reset;

    void clear() {
        clock.clear();
        candidate = token = "";
        began = reset = 0;
    }

    boolean observe(
            JSONObject meta,
            JSONObject accepted,
            boolean playing,
            double position,
            double now,
            double readAt,
            double resetAt,
            String known,
            String session) {
        if (meta == null) {
            clear();
            return false;
        }
        String id = "" + meta.optLong("netflix_id");
        boolean sameKnown = !known.isEmpty() && known.equals(id);
        double activity = meta.optDouble("account_activity_at") / 1000.0, origin = now - position;
        // A saved-position resume can publish its activity after the projected
        // zero-position origin. Activity before that timeline remains unrelated.
        boolean coldTimeline =
                resetAt == 0 && activity > 0 && activity <= now + 30 && activity >= origin - 120;
        if (!NetflixSource.activityEligible(meta, known, sameKnown ? 0 : resetAt, now)
                && !coldTimeline) {
            clear();
            return false;
        }
        if (accepted != null
                && accepted.optLong("netflix_id") == meta.optLong("netflix_id")
                && resetAt == 0) {
            if (NetflixSource.identityAgrees(meta, accepted)) return true;
            clear();
            return false;
        }
        return correlate(meta, playing, position, now, readAt, resetAt, session);
    }

    // Callers must establish a verified prior identity before using metadata
    // without an activity event. Clock proof still requires three publications.
    boolean correlate(
            JSONObject meta,
            boolean playing,
            double position,
            double now,
            double readAt,
            double resetAt,
            String session) {
        if (!playing || session.isEmpty() || !NetflixSource.mediaIdentity(meta)) {
            clear();
            return false;
        }
        String id = "" + meta.optLong("netflix_id");
        if (!candidate.equals(id) || !token.equals(session) || reset != resetAt) {
            clock.clear();
            candidate = id;
            token = session;
            reset = resetAt;
            began = resetAt > 0 ? resetAt : readAt;
        }
        // The clock validates each distinct HTTP snapshot. Re-reading its aging
        // bookmark must not erase already collected proof between publications.
        return clock.observe(meta, position, now, readAt, began, id, session);
    }

    JSONObject status() throws Exception {
        return clock.status()
                .put("candidate_id", candidate)
                .put("began_at", began)
                .put("requires_advancing_bookmarks", true);
    }
}
