package dev.watchsync.shield;

import org.json.JSONObject;

/** Same-ID seek recovery requires three fresh snapshots whose bookmarks follow the local clock. */
final class NetflixSeekProof {
    double readAt, bookmark, position, lastSampleAt, anchorBookmark, anchorPosition;
    String token = "", identity = "";
    int agreements;

    void clear() {
        readAt = 0;
        lastSampleAt = 0;
        agreements = 0;
        token = "";
        identity = "";
    }

    JSONObject status() throws org.json.JSONException {
        return new JSONObject()
                .put("advancing_intervals", agreements)
                .put("last_advancing_read_at", readAt)
                .put("last_sample_at", lastSampleAt)
                .put("bookmark", bookmark)
                .put("local_position_at_bookmark", position)
                .put("anchor_bookmark", anchorBookmark)
                .put("anchor_local_position", anchorPosition);
    }

    boolean observe(
            JSONObject meta,
            double local,
            double now,
            double sampled,
            double reset,
            String oldId,
            String currentToken) {
        if (reset <= 0
                || oldId.isEmpty()
                || !oldId.equals("" + meta.optLong("netflix_id"))
                || sampled < reset) {
            clear();
            return false;
        }
        String key = NetflixSource.identityKey(meta);
        if (key.isEmpty()) {
            clear();
            return false;
        }
        if (readAt > 0 && !identity.equals(key)) clear();
        // Re-reading one snapshot while waiting for the next HTTP result is
        // not new evidence. Its aging bookmark must not erase prior proof.
        // Every distinct HTTP snapshot still has to pass coherence below.
        if (sampled <= lastSampleAt) {
            if (!token.equals(currentToken) || now - sampled > 180) clear();
            return false;
        }
        if (!NetflixSource.coherent(meta, local, now, sampled, 0, "")) {
            clear();
            return false;
        }
        lastSampleAt = sampled;
        double mark = meta.optDouble("metadata_bookmark_raw"),
                elapsed = sampled - readAt,
                movement = local - position,
                advance = mark - bookmark;
        // Netflix commonly publishes bookmarks once per minute. Fresh HTTP
        // snapshots between those updates must neither count as new proof nor
        // erase the last correlated update. The existing 90-second coherence
        // bound still rejects a genuinely frozen or unrelated account clock.
        if (readAt > 0
                && token.equals(currentToken)
                && advance == 0
                && elapsed <= 180
                && movement >= 0
                && Math.abs(movement - elapsed) <= 12) return false;
        // A publication can be sampled early in one interval and late in the
        // next. Correlate the complete three-bookmark window rather than
        // requiring every individual HTTP interval to match a minute tick.
        if (readAt > 0
                && token.equals(currentToken)
                && elapsed >= 10
                && elapsed <= 180
                && movement >= 5
                && advance >= 5
                && Math.abs(movement - advance) <= 75) agreements++;
        else {
            agreements = 0;
            anchorBookmark = mark;
            anchorPosition = local;
        }
        readAt = sampled;
        bookmark = mark;
        position = local;
        token = currentToken;
        identity = key;
        if (agreements < 2) return false;
        double advanced = mark - anchorBookmark, moved = local - anchorPosition;
        // Publication is quantized to minutes and the reader/poll can add
        // delay. A long window uses the existing 90s bookmark/clock bound;
        // short windows still require the tighter correlation.
        double tolerance = advanced >= 90 && moved >= 90 ? 90 : 25;
        if (Math.abs(advanced - moved) <= tolerance) return true;
        agreements = 0;
        anchorBookmark = mark;
        anchorPosition = local;
        return false;
    }
}
