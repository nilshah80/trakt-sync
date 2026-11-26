package dev.watchsync.shield;

import org.json.JSONObject;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Prime's canonical numbering can survive stale or alternate Trakt episode titles. */
final class PrimeEpisodeMatch {
    static String releaseDate(String raw) {
        if (raw == null) return "";
        raw = raw.trim();
        SimpleDateFormat parser = new SimpleDateFormat("MMM d, yyyy", Locale.US);
        parser.setLenient(false);
        parser.setTimeZone(TimeZone.getTimeZone("UTC"));
        ParsePosition cursor = new ParsePosition(0);
        Date date = parser.parse(raw, cursor);
        if (date == null || cursor.getIndex() != raw.length()) return "";
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        return iso.format(date);
    }

    static String method(JSONObject prime, JSONObject episode, boolean uniqueShow) {
        return EpisodeMatch.method(prime, episode, uniqueShow, true, false);
    }
}
