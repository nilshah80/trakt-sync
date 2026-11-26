package dev.watchsync.shield;

import android.database.Cursor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;

/** Local canonical movie bookmarks corroborate only a signed, known unfinished movie. */
final class AppleMovieRecord {
    static JSONObject read(Cursor c) throws Exception {
        HashSet<String> intent = AppleTVSource.ids(AppleTVSource.text(c, "intent_uri")),
                content = AppleTVSource.ids(AppleTVSource.text(c, "content_id"));
        String title = AppleTVSource.text(c, "title");
        double duration = AppleTVSource.number(c, "duration_millis") / 1000.0,
                position = AppleTVSource.number(c, "last_playback_position_millis") / 1000.0,
                at = AppleTVSource.number(c, "last_engagement_time_utc_millis") / 1000.0;
        if (intent.size() != 1
                || !intent.equals(content)
                || title == null
                || title.trim().isEmpty()
                || duration <= 0
                || duration > 86400
                || position < 0
                || position > duration + 900
                || at <= 0)
            throw new IllegalArgumentException("Apple local movie identity unavailable");
        return new JSONObject()
                .put("movie_id", content.iterator().next())
                .put("title", title.trim())
                .put("duration", duration)
                .put("bookmark", position)
                .put("engaged_at", at);
    }

    static JSONArray corroborate(
            JSONArray episodes,
            JSONArray movies,
            JSONObject viewing,
            JSONObject event,
            JSONObject local)
            throws Exception {
        if (!AppleTVSource.movie(event) || !AppleResumeAnchor.known(viewing, event))
            return episodes;
        JSONObject meta =
                AppleTVSource.inheritMovieClock(event, AppleResumeAnchor.prior(viewing), local);
        JSONArray result = new JSONArray(episodes.toString());
        if (!meta.optBoolean("movie_clock_verified") || !AppleTVSource.durationAgrees(meta, local))
            return result;
        for (int i = 0; i < movies.length(); i++) {
            JSONObject record = movies.getJSONObject(i);
            if (!AppleTVSource.contentId(meta).equals(record.optString("movie_id"))
                    || !MovieMatch.name(meta.optString("title"), record.optString("title"))
                    || !Double.isFinite(record.optDouble("duration"))
                    || Math.abs(meta.optDouble("duration") - record.optDouble("duration")) > 1)
                continue;
            // A local record supplies neither an asset offset nor a Trakt identity.
            // Both remain bound to the previously verified signed movie metadata.
            result.put(
                    new JSONObject()
                            .put("media_type", "movie")
                            .put("movie_id", meta.getString("movie_id"))
                            .put("title", meta.getString("title"))
                            .put("year", meta.getInt("year"))
                            .put("duration", meta.getDouble("duration"))
                            .put("player_duration", meta.getDouble("player_duration"))
                            .put("bookmark", record.getDouble("bookmark"))
                            .put("engaged_at", record.getDouble("engaged_at")));
        }
        return result;
    }
}
