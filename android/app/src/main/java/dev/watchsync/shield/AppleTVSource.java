package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Apple TV identity requires local ownership; the clock never comes from Watch Next. */
final class AppleTVSource implements java.io.Closeable {
    interface RecordRead {
        void run() throws Exception;
    }

    static final String PACKAGE = "com.apple.atve.androidtv.appletv";
    static final Uri PROGRAMS = Uri.parse("content://android.media.tv/watch_next_program");
    static final String PERMISSION = "android.permission.READ_TV_LISTINGS";
    static final String[] COLUMNS = {
        "package_name",
        "title",
        "episode_title",
        "season_display_number",
        "episode_display_number",
        "duration_millis",
        "last_playback_position_millis",
        "last_engagement_time_utc_millis",
        "watch_next_type",
        "type",
        "intent_uri",
        "content_id"
    };
    final Context context;
    final Store store;
    final ContentObserver observer;
    final AppleAccountBridge account;
    final AppleResumeAnchor resumeAnchor;
    volatile boolean dirty = true;
    boolean registered;
    double readAt;
    long queries;
    JSONArray rows = new JSONArray(),
            movieRows = new JSONArray(),
            recordSummaries = new JSONArray();
    int appleRecordCount;
    JSONObject programme, previous, terminal, seekProgramme, boundaryProgramme, handoffProgramme;
    String candidate = "", boundaryReason = "none";
    double candidateAt, lastBoundaryAt, zeroBoundaryAt, seekAt;
    int confirmations;
    boolean acquisitionStarted;
    android.media.session.MediaSession.Token retainedSession;
    String localSessionId = "";
    int sessionChanges;
    String recordsPhase = "not_read", recordsError = "";

    AppleTVSource(Context c, Store s, Runnable wake) {
        context = c;
        store = s;
        account = new AppleAccountBridge(c, s);
        resumeAnchor = new AppleResumeAnchor(c);
        observer =
                new ContentObserver(null) {
                    public void onChange(boolean self) {
                        dirty = true;
                        wake.run();
                    }
                };
    }

    String sessionId(android.media.session.MediaSession.Token token) {
        if (retainedSession == null || !retainedSession.equals(token)) {
            retainedSession = token;
            localSessionId = "apple:" + java.util.UUID.randomUUID().toString();
            sessionChanges++;
        }
        return localSessionId;
    }

    static boolean localStateAllowed(int state, boolean retained) {
        return state == PlaybackState.STATE_PLAYING
                || retained
                        && (state == PlaybackState.STATE_PAUSED
                                || PlaybackClocks.activeState(state));
    }

    boolean updateLocalOwnership(
            int appleSessions, int state, boolean retained, boolean competing) {
        if (competing) releaseOwnership();
        return appleSessions == 1 && !competing && localStateAllowed(state, retained);
    }

    boolean ownsLocalPlayback() {
        try {
            MediaSessionManager manager =
                    (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            int count = 0, state = PlaybackState.STATE_NONE;
            boolean retained = false, competing = false;
            for (MediaController controller :
                    manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
                PlaybackState playback = controller.getPlaybackState();
                if (PACKAGE.equals(controller.getPackageName())) {
                    count++;
                    state = playback == null ? PlaybackState.STATE_NONE : playback.getState();
                    retained =
                            retainedSession != null
                                    && retainedSession.equals(controller.getSessionToken());
                } else if (playback != null && PlaybackClocks.activeState(playback.getState()))
                    competing = true;
            }
            return updateLocalOwnership(count, state, retained, competing);
        } catch (SecurityException unavailable) {
            return false;
        }
    }

    void releaseOwnership() {
        programme =
                previous = terminal = seekProgramme = boundaryProgramme = handoffProgramme = null;
        retainedSession = null;
        localSessionId = "";
        lastBoundaryAt = zeroBoundaryAt = 0;
        boundaryReason = "none";
        acquisitionStarted = false;
        candidate = "";
        confirmations = 0;
        account.recovered();
    }

    static boolean publicId(String id) {
        return id != null && id.matches("umc\\.cmc\\.[a-z0-9]{10,64}");
    }

    static boolean movie(JSONObject m) {
        return m != null && "movie".equals(m.optString("media_type"));
    }

    static String contentId(JSONObject m) {
        return m == null ? "" : movie(m) ? m.optString("movie_id") : m.optString("episode_id");
    }

    static JSONObject accountMetadata(
            JSONObject programme, JSONObject selected, JSONObject retained) {
        return programme != null
                ? programme.optJSONObject("apple_tv_metadata")
                : selected != null
                        ? selected
                        : retained == null ? null : retained.optJSONObject("apple_tv_metadata");
    }

    static String successorPrior(JSONObject prior, JSONObject local, double boundaryAt) {
        if (prior == null
                || local == null
                || !"Apple TV".equals(prior.optString("app"))
                || !"Apple TV".equals(local.optString("app"))
                || prior.optBoolean("ad_break")
                || local.optBoolean("ad_break")) return "";
        JSONObject meta = prior.optJSONObject("apple_tv_metadata");
        double age = local.optDouble("time") - boundaryAt,
                duration = prior.optDouble("duration"),
                position = prior.optDouble("position"),
                nextDuration = local.optDouble("duration"),
                nextPosition = local.optDouble("position");
        return canonical(meta)
                        && !movie(meta)
                        && ("native_apple_tv_signed_account_and_mediasession"
                                        .equals(prior.optString("source"))
                                || "native_apple_tv_watch_next_and_mediasession"
                                        .equals(prior.optString("source")))
                        && "PLAYING".equals(local.optString("state"))
                        && Double.isFinite(age)
                        && age >= 0
                        && age <= 1800
                        && Double.isFinite(duration)
                        && duration > 0
                        && Double.isFinite(position)
                        && position >= 0
                        && position <= duration
                        && Double.isFinite(nextDuration)
                        && nextDuration > 0
                        && nextDuration <= 86400
                        && Math.abs(playerDuration(prior) - nextDuration) > 1
                        && Double.isFinite(nextPosition)
                        && nextPosition >= 0
                        && nextPosition <= Math.min(1800, nextDuration)
                ? contentId(meta)
                : "";
    }

    static JSONObject successorCheckpoint(JSONObject active) throws Exception {
        // A lookup reference cannot accept progress or authorize completion.
        if (active == null || active.optBoolean("ended")) return null;
        JSONObject mapping = active.optJSONObject("mapping");
        if (mapping == null || !"apple_tv".equals(mapping.optString("provider"))) return null;
        JSONObject meta;
        try {
            meta = AppleTVCatalog.verify(mapping);
        } catch (IllegalArgumentException | org.json.JSONException invalid) {
            return null;
        }
        if (movie(meta)) return null;
        return new JSONObject(active.toString())
                .put("app", "Apple TV")
                .put("apple_tv_metadata", meta)
                .put("time", active.optDouble("last_seen"));
    }

    /** Freeze trusted progress at a locally observed runtime-changing end boundary. */
    static JSONObject handoffBoundary(JSONObject accepted, JSONObject before, JSONObject next)
            throws Exception {
        if (accepted == null || before == null || next == null) return null;
        double elapsed = next.optDouble("time") - before.optDouble("time"),
                age = before.optDouble("time") - accepted.optDouble("time"),
                duration = playerDuration(accepted),
                offset =
                        accepted.has("asset_position")
                                ? accepted.optDouble("asset_position")
                                        - accepted.optDouble("position")
                                : 0,
                position = before.optDouble("position") - offset;
        JSONObject meta = accepted.optJSONObject("apple_tv_metadata");
        String state = next.optString("state"), source = accepted.optString("source");
        double nextDuration = next.optDouble("duration"), nextPosition = next.optDouble("position");
        if (!"Apple TV".equals(accepted.optString("app"))
                || !"Apple TV".equals(next.optString("app"))
                || accepted.optBoolean("ad_break")
                || next.optBoolean("ad_break")
                || !canonical(meta)
                || movie(meta)
                || !("native_apple_tv_signed_account_and_mediasession".equals(source)
                        || "native_apple_tv_watch_next_and_mediasession".equals(source))
                || !("PLAYING".equals(state) || "PAUSED".equals(state))
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400
                || !Double.isFinite(accepted.optDouble("position"))
                || accepted.optDouble("position") > duration
                || !Double.isFinite(nextDuration)
                || nextDuration <= 0
                || nextDuration > 86400
                || Math.abs(duration - nextDuration) <= 1
                || !Double.isFinite(nextPosition)
                || nextPosition < 0
                || nextPosition > Math.min(180, nextDuration)
                || accepted.optDouble("position") < duration * Engine.WATCHED_FRACTION
                || !accepted.optString("session_id").equals(before.optString("session_id"))
                || accepted.optString("session_id").isEmpty()
                || !before.optString("session_id").equals(next.optString("session_id"))
                || before.optBoolean("ad_break")
                || !Double.isFinite(elapsed)
                || elapsed < 0
                || elapsed > 30
                || !Double.isFinite(age)
                || age < 0
                || age > 1800
                || !Double.isFinite(offset)
                || offset < 0
                || offset > 900
                || !Double.isFinite(position)
                || position < duration * Engine.WATCHED_FRACTION
                || position > duration + 2
                || !Double.isFinite(before.optDouble("duration"))
                || Math.abs(before.optDouble("duration") - duration) > 1
                || !("PLAYING".equals(before.optString("state"))
                        || "PAUSED".equals(before.optString("state")))) return null;
        return new JSONObject()
                .put("app", "Apple TV")
                .put("source", accepted.getString("source"))
                .put("provider_id", accepted.getString("provider_id"))
                .put("session_id", accepted.getString("session_id"))
                .put("duration", accepted.getDouble("duration"))
                .put(
                        "apple_tv_metadata",
                        new JSONObject(accepted.getJSONObject("apple_tv_metadata").toString()))
                .put("time", next.getDouble("time"))
                .put("position", Math.min(accepted.getDouble("position"), position))
                .put("next_player_duration", next.getDouble("duration"));
    }

    /** An independently verified new episode resolves only the captured prior boundary. */
    static boolean confirmedHandoff(JSONObject active, JSONObject point, JSONObject mapping) {
        try {
            JSONObject proof = point.getJSONObject("apple_previous_boundary"),
                    prior = AppleTVCatalog.verify(active.getJSONObject("mapping")),
                    next = point.getJSONObject("apple_tv_metadata");
            double age = point.getDouble("time") - proof.getDouble("time"),
                    position = proof.getDouble("position"),
                    duration = active.getDouble("duration");
            return active.optBoolean("apple_seek_identity_pending")
                    && "Apple TV".equals(point.optString("app"))
                    && ("PLAYING".equals(point.optString("state"))
                            || "PAUSED".equals(point.optString("state")))
                    && "native_apple_tv_signed_account_and_mediasession"
                            .equals(point.optString("source"))
                    && !point.optBoolean("ad_break")
                    && canonical(prior)
                    && canonical(next)
                    && !movie(prior)
                    && !movie(next)
                    && identityAgrees(next, AppleTVCatalog.verify(mapping))
                    && mapping.getString("provider_id").equals(point.optString("provider_id"))
                    && identityAgrees(prior, proof.getJSONObject("apple_tv_metadata"))
                    && active.getJSONObject("mapping")
                            .getString("provider_id")
                            .equals(proof.optString("provider_id"))
                    && !proof.optString("session_id").isEmpty()
                    && proof.optString("session_id").equals(point.optString("session_id"))
                    && !identityAgrees(prior, next)
                    && AppleAccountBridge.fresh(next, point.getDouble("time"))
                    && Double.isFinite(age)
                    && age >= 0
                    && age <= 1800
                    && proof.getDouble("time") >= active.getDouble("last_seen")
                    && proof.getDouble("time") >= active.getDouble("started_at")
                    && Double.isFinite(duration)
                    && duration > 0
                    && Double.isFinite(position)
                    && position >= duration * Engine.WATCHED_FRACTION
                    && position <= active.getDouble("position") + .001
                    && Math.abs(proof.getDouble("duration") - duration) <= 1
                    && Math.abs(
                                    proof.getDouble("next_player_duration")
                                            - point.getDouble("duration"))
                            <= 1
                    && Math.abs(duration - point.getDouble("duration")) > 1;
        } catch (Exception invalid) {
            return false;
        }
    }

    static String providerId(JSONObject m) throws Exception {
        return movie(m)
                ? "apple_tv:movie:" + contentId(m)
                : publicId(contentId(m)) ? "apple_tv:" + contentId(m) : ApplePlayerLabel.key(m);
    }

    static String key(JSONObject m) throws Exception {
        return movie(m) ? providerId(m) : ApplePlayerLabel.key(m);
    }

    static boolean canonical(JSONObject m) {
        return m != null
                && (movie(m)
                        ? publicId(contentId(m))
                                && m.opt("title") instanceof String
                                && !m.optString("title").trim().isEmpty()
                                && m.optInt("year") >= 1888
                                && m.optInt("year") <= 2100
                                && !m.has("episode_id")
                                && !m.has("season")
                                && !m.has("episode")
                        : publicId(contentId(m))
                                && publicId(m.optString("series_id"))
                                && m.optInt("season") > 0
                                && m.optInt("episode") > 0
                                && !m.optString("series_name").trim().isEmpty()
                                && !m.optString("episode_name").trim().isEmpty());
    }

    static double playerDuration(JSONObject p) {
        JSONObject m = p.optJSONObject("apple_tv_metadata");
        return movie(m)
                ? m.optDouble("player_duration", m.optDouble("duration"))
                : p.optDouble("duration");
    }

    static boolean durationAgrees(JSONObject m, JSONObject local) {
        return Double.isFinite(m.optDouble("duration"))
                && Double.isFinite(local.optDouble("duration"))
                && Math.abs(
                                (movie(m)
                                                ? m.optDouble(
                                                        "player_duration", m.optDouble("duration"))
                                                : m.optDouble("duration"))
                                        - local.optDouble("duration"))
                        <= 1;
    }

    static JSONObject inheritMovieClock(JSONObject row, JSONObject accepted, JSONObject local)
            throws Exception {
        if (movie(row)
                && accepted != null
                && identityAgrees(row, accepted)
                && accepted.optBoolean("movie_clock_verified")
                && durationAgrees(accepted, local)) {
            row = new JSONObject(row.toString());
            row.put("player_duration", accepted.getDouble("player_duration"));
            row.put("movie_clock_verified", true);
        }
        return row;
    }

    static HashSet<String> ids(String text) {
        HashSet<String> result = new HashSet<>();
        Matcher m =
                Pattern.compile("umc\\.cmc\\.[a-z0-9]{10,64}").matcher(text == null ? "" : text);
        while (m.find()) result.add(m.group());
        return result;
    }

    static JSONObject metadata(
            String title,
            String episode,
            String season,
            String number,
            double duration,
            String intent,
            String content)
            throws Exception {
        HashSet<String> series = ids(content), episodes = ids(intent);
        if (series.size() != 1) throw new IllegalArgumentException("Apple series ID unavailable");
        episodes.removeAll(series);
        if (episodes.size() != 1
                || title == null
                || title.trim().isEmpty()
                || episode == null
                || episode.trim().isEmpty()
                || season == null
                || number == null
                || !season.matches("[1-9][0-9]{0,3}")
                || !number.matches("[1-9][0-9]{0,4}")
                || !Double.isFinite(duration)
                || duration <= 0)
            throw new IllegalArgumentException("Apple regular TV identity unavailable");
        return new JSONObject()
                .put("episode_id", episodes.iterator().next())
                .put("series_id", series.iterator().next())
                .put("series_name", title.trim())
                .put("episode_name", episode.trim())
                .put("season", Integer.parseInt(season))
                .put("episode", Integer.parseInt(number))
                .put("duration", duration);
    }

    static boolean identityAgrees(JSONObject a, JSONObject b) {
        if (a == null
                || b == null
                || !Double.isFinite(a.optDouble("duration"))
                || !Double.isFinite(b.optDouble("duration"))
                || Math.abs(a.optDouble("duration") - b.optDouble("duration")) > 1) return false;
        if (movie(a) || movie(b))
            return movie(a)
                    && movie(b)
                    && canonical(a)
                    && canonical(b)
                    && contentId(a).equals(contentId(b))
                    && a.optInt("year") == b.optInt("year")
                    && MovieMatch.name(a.optString("title"), b.optString("title"));
        boolean labelProof =
                ApplePlayerLabel.verifiedMetadata(a) || ApplePlayerLabel.verifiedMetadata(b);
        if (!ApplePlayerLabel.labelsAgree(a, b)
                && !(labelProof
                        && MediaNames.normalized(ApplePlayerLabel.heading(a))
                                .equals(MediaNames.normalized(ApplePlayerLabel.heading(b)))))
            return false;
        boolean
                canonicalA =
                        publicId(a.optString("episode_id")) && publicId(a.optString("series_id")),
                canonicalB =
                        publicId(b.optString("episode_id")) && publicId(b.optString("series_id"));
        return canonicalA && canonicalB
                ? a.optString("episode_id").equals(b.optString("episode_id"))
                        && a.optString("series_id").equals(b.optString("series_id"))
                : ApplePlayerLabel.verifiedMetadata(a) || ApplePlayerLabel.verifiedMetadata(b);
    }

    static boolean clockAgrees(JSONObject row, JSONObject local) {
        if (row.optBoolean("account_event_bound"))
            return AppleAccountBridge.clockAgrees(row, local);
        double now = local.optDouble("time"),
                position = local.optDouble("position"),
                duration = local.optDouble("duration"),
                bookmark = row.optDouble("bookmark", -1),
                age = now - row.optDouble("engaged_at", 0);
        String state = local.optString("state");
        if (!Double.isFinite(position)
                || !Double.isFinite(duration)
                || !Double.isFinite(bookmark)
                || !Double.isFinite(age)
                || position < 0
                || duration <= 0
                || bookmark < 0
                || bookmark > duration + 1
                || position > duration + 2
                || !durationAgrees(row, local)
                || age < -2
                || age > 1800) return false;
        if ("PLAYING".equals(state)) return Math.abs(bookmark + Math.max(0, age) - position) <= 5;
        return "PAUSED".equals(state) && age <= 120 && Math.abs(bookmark - position) <= 3;
    }

    static JSONObject select(JSONArray rows, JSONObject local) throws Exception {
        return select(rows, local, 0);
    }

    static JSONObject select(JSONArray rows, JSONObject local, double boundary) throws Exception {
        JSONObject selected = null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (row.optDouble("engaged_at") < boundary - 2 || !clockAgrees(row, local)) continue;
            if (selected != null && !identityAgrees(selected, row))
                throw new IllegalArgumentException("Ambiguous Apple episode bookmarks");
            selected = row;
        }
        return selected;
    }

    static boolean boundary(JSONObject prior, JSONObject local) {
        if (prior == null) return false;
        double elapsed = local.optDouble("time") - prior.optDouble("time"),
                expected =
                        "PLAYING".equals(prior.optString("state"))
                                ? Math.max(0, elapsed) * Math.max(0, prior.optDouble("speed", 1))
                                : 0;
        return elapsed < 0
                || elapsed > 30
                || Math.abs(local.optDouble("position") - prior.optDouble("position") - expected)
                        > 8;
    }

    static boolean continuousGap(JSONObject prior, JSONObject local) {
        if (prior == null
                || !prior.optString("session_id").equals(local.optString("session_id"))
                || !"PLAYING".equals(prior.optString("state"))
                || !"PLAYING".equals(local.optString("state"))
                || Math.abs(prior.optDouble("speed", 1) - 1) > .001
                || Math.abs(local.optDouble("speed", 1) - 1) > .001) return false;
        double elapsed = local.optDouble("time") - prior.optDouble("time"),
                monotonic =
                        (local.optDouble("elapsed_realtime_ms")
                                        - prior.optDouble("elapsed_realtime_ms"))
                                / 1000,
                duration = local.optDouble("duration"),
                before = prior.optDouble("position"),
                after = local.optDouble("position");
        return !prior.optString("session_id").isEmpty()
                && Double.isFinite(elapsed)
                && elapsed > 30
                && elapsed <= 1800
                && Double.isFinite(monotonic)
                && Math.abs(elapsed - monotonic) <= 2
                && Double.isFinite(duration)
                && duration > 0
                && Math.abs(duration - prior.optDouble("duration")) <= 1
                && Double.isFinite(before)
                && Double.isFinite(after)
                && before >= 0
                && after >= 0
                && before < duration - 5
                && after < duration - 5
                && Math.abs(after - before - elapsed) <= 5
                && prior.optString("cast_session_id").equals(local.optString("cast_session_id"));
    }

    static boolean ordinarySeek(JSONObject accepted, JSONObject prior, JSONObject local) {
        if (accepted == null
                || prior == null
                || !accepted.optString("session_id").equals(local.optString("session_id"))
                || !prior.optString("session_id").equals(local.optString("session_id"))
                || Math.abs(playerDuration(accepted) - local.optDouble("duration")) > 1)
            return false;
        double elapsed = local.optDouble("time") - prior.optDouble("time"),
                position = local.optDouble("position"),
                duration = local.optDouble("duration");
        String state = local.optString("state");
        return elapsed >= 0
                && elapsed <= 30
                && Double.isFinite(position)
                && position > 30
                && position <= duration + 2
                && ("PLAYING".equals(state) || "PAUSED".equals(state))
                && !(prior.optDouble("position") >= duration * Engine.WATCHED_FRACTION
                        && position <= Math.max(180, duration * .1));
    }

    static boolean seekRetained(JSONObject accepted, JSONObject local, double since) {
        return accepted != null
                && since > 0
                && local.optDouble("time") >= since
                && local.optDouble("time") - since <= 120
                && accepted.optString("session_id").equals(local.optString("session_id"))
                && Math.abs(playerDuration(accepted) - local.optDouble("duration")) <= 1;
    }

    static boolean mayRetain(
            JSONObject programme, JSONObject previous, JSONObject local, JSONArray rows)
            throws Exception {
        if (programme == null
                || previous == null
                || !programme.optString("session_id").equals(local.optString("session_id"))
                || Math.abs(playerDuration(programme) - local.optDouble("duration")) > 1
                || boundary(previous, local)) return false;
        JSONObject meta = programme.optJSONObject("apple_tv_metadata");
        if (meta != null && meta.optBoolean("account_event_bound"))
            return AppleAccountBridge.fresh(meta, local.optDouble("time"));
        if (ApplePlayerLabel.verifiedMetadata(meta == null ? new JSONObject() : meta)) return true;
        for (int i = 0; i < rows.length(); i++)
            if (identityAgrees(meta, rows.getJSONObject(i))) return true;
        return false;
    }

    static String text(Cursor c, String field) {
        int i = c.getColumnIndex(field);
        return i < 0 || c.isNull(i) ? null : c.getString(i);
    }

    static long number(Cursor c, String field) {
        int i = c.getColumnIndex(field);
        return i < 0 || c.isNull(i) ? -1 : c.getLong(i);
    }

    static JSONObject recordSummary(Cursor c) throws Exception {
        JSONObject summary = new JSONObject();
        for (String key :
                new String[] {
                    "title", "episode_title", "season_display_number", "episode_display_number"
                }) summary.put(key, text(c, key));
        for (String key :
                new String[] {
                    "type",
                    "watch_next_type",
                    "duration_millis",
                    "last_playback_position_millis",
                    "last_engagement_time_utc_millis"
                }) summary.put(key, number(c, key));
        return summary.put("intent_ids", new JSONArray(ids(text(c, "intent_uri"))))
                .put("content_ids", new JSONArray(ids(text(c, "content_id"))));
    }

    void readRows() throws Exception {
        if (!dirty && Store.now() - readAt < 60) return;
        dirty = false;
        JSONArray result = new JSONArray(), movies = new JSONArray();
        recordSummaries = new JSONArray();
        appleRecordCount = 0;
        queries++;
        try (Cursor c = context.getContentResolver().query(PROGRAMS, COLUMNS, null, null, null)) {
            if (c != null)
                while (c.moveToNext()) {
                    if (!PACKAGE.equals(text(c, "package_name"))) continue;
                    appleRecordCount++;
                    if (recordSummaries.length() < 16) recordSummaries.put(recordSummary(c));
                    if (number(c, "watch_next_type") != 0) continue;
                    if (number(c, "type") == 0) {
                        try {
                            movies.put(AppleMovieRecord.read(c));
                        } catch (IllegalArgumentException ignored) {
                        }
                        continue;
                    }
                    if (number(c, "type") != 3) continue;
                    try {
                        result.put(
                                metadata(
                                                text(c, "title"),
                                                text(c, "episode_title"),
                                                text(c, "season_display_number"),
                                                text(c, "episode_display_number"),
                                                number(c, "duration_millis") / 1000.0,
                                                text(c, "intent_uri"),
                                                text(c, "content_id"))
                                        .put(
                                                "bookmark",
                                                number(c, "last_playback_position_millis") / 1000.0)
                                        .put(
                                                "engaged_at",
                                                number(c, "last_engagement_time_utc_millis")
                                                        / 1000.0));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
        } catch (Exception e) {
            dirty = true;
            rows = movieRows = new JSONArray();
            throw e;
        }
        rows = result;
        movieRows = movies;
        readAt = Store.now();
    }

    void refreshRecords(boolean permitted, RecordRead read) {
        if (permitted && "unavailable".equals(recordsPhase) && !dirty && Store.now() - readAt < 60)
            return;
        recordsError = "";
        if (permitted) {
            try {
                read.run();
                recordsPhase = "available";
                return;
            } catch (Exception unavailable) {
                recordsError = unavailable.getClass().getSimpleName();
                recordsPhase = "unavailable";
            }
        } else recordsPhase = "permission_required";
        dirty = !permitted;
        if (permitted) readAt = Store.now();
        rows = new JSONArray();
        movieRows = new JSONArray();
        recordSummaries = new JSONArray();
        appleRecordCount = 0;
    }

    void report(String phase, JSONObject local, JSONObject selected) throws Exception {
        JSONObject s =
                new JSONObject()
                        .put("phase", phase)
                        .put("at", Store.now())
                        .put("local_playback_required", true)
                        .put("tv_records_phase", recordsPhase)
                        .put("tv_records_error_type", recordsError)
                        .put("tv_queries", queries)
                        .put("apple_episode_rows", rows.length())
                        .put("apple_movie_rows", movieRows.length())
                        .put("safety_poll_seconds", 60)
                        .put("change_observer", true)
                        .put("session_changes_since_process_start", sessionChanges)
                        .put("resume_anchor", resumeAnchor.status)
                        .put("observed_boundary_at", lastBoundaryAt)
                        .put("zero_start_boundary_at", zeroBoundaryAt)
                        .put("boundary_reason", boundaryReason);
        JSONArray candidates = new JSONArray();
        for (int i = 0; i < Math.min(rows.length(), 8); i++) {
            JSONObject row = rows.getJSONObject(i), item = new JSONObject(row.toString());
            if (local != null) {
                double age = local.optDouble("time") - row.optDouble("engaged_at");
                item.put("bookmark_age_seconds", age)
                        .put(
                                "duration_delta_seconds",
                                local.optDouble("duration") - row.optDouble("duration"))
                        .put(
                                "projected_clock_delta_seconds",
                                row.optDouble("bookmark")
                                        + Math.max(0, age)
                                        - local.optDouble("position"))
                        .put("clock_agrees", clockAgrees(row, local));
            }
            candidates.put(item);
        }
        s.put("candidates", candidates)
                .put("candidates_truncated", rows.length() > 8)
                .put("identity_confirmations", confirmations)
                .put("record_summaries", recordSummaries)
                .put("total_apple_records", appleRecordCount);
        if (local != null)
            s.put("session_id", local.optString("session_id"))
                    .put("state", local.optString("state"))
                    .put("position", local.optDouble("position"))
                    .put("duration", local.optDouble("duration"))
                    .put("clock_at", local.optDouble("time"))
                    .put("clock_basis", local.optString("clock_basis"));
        if (selected != null) {
            s.put(movie(selected) ? "movie_id" : "episode_id", contentId(selected))
                    .put("media_type", movie(selected) ? "movie" : "episode");
            double engaged = selected.optDouble("engaged_at");
            if (Double.isFinite(engaged)) s.put("bookmark_age_seconds", Store.now() - engaged);
        }
        store.put("apple_tv_status", s);
    }

    JSONObject hold(JSONObject local, String reason) throws Exception {
        report(reason, local, null);
        return new JSONObject()
                .put("app", "Apple TV")
                .put("time", Store.now())
                .put("state", "IDENTITY_HOLD")
                .put("hold_reason", reason);
    }

    JSONObject seekHold(JSONObject local) throws Exception {
        JSONObject held = hold(local, "apple_episode_clock_proof_pending");
        if (seekRetained(seekProgramme, local, seekAt))
            held.put("same_episode_seek_pending", true)
                    .put("retained_provider_id", seekProgramme.getString("provider_id"))
                    .put(
                            "keep_current_now_playing",
                            "PLAYING".equals(local.optString("state"))
                                    || "BUFFERING".equals(local.optString("state")));
        else seekProgramme = null;
        return held;
    }

    void beginBoundary(JSONObject local) throws Exception {
        boolean continuous = continuousGap(previous, local);
        JSONObject base = programme == null ? seekProgramme : programme,
                check =
                        "BUFFERING".equals(local.optString("state"))
                                ? new JSONObject(local.toString()).put("state", "PLAYING")
                                : local;
        JSONObject handoff =
                handoffBoundary(base == null ? boundaryProgramme : base, previous, local);
        if (handoff != null) handoffProgramme = handoff;
        else if (handoffProgramme != null
                && (!handoffProgramme.optString("session_id").equals(local.optString("session_id"))
                        || Math.abs(
                                        handoffProgramme.optDouble("next_player_duration")
                                                - local.optDouble("duration"))
                                > 1
                        || local.optDouble("time") - handoffProgramme.optDouble("time") > 1800))
            handoffProgramme = null;
        // A second clock boundary can occur while the first is still held (for
        // example, a credits pause followed by Android's clamped playing clock).
        // Keep the frozen reference for the existing bounded end/successor checks;
        // an empty acquisition is not new identity or progress evidence.
        if (base != null) boundaryProgramme = base;
        if (ordinarySeek(base, previous, check)) {
            if (seekProgramme == null) seekAt = local.optDouble("time");
            seekProgramme = base;
        } else seekProgramme = null;
        programme = null;
        candidate = "";
        confirmations = 0;
        lastBoundaryAt =
                previous == null
                        ? local.optDouble("time")
                        : Math.max(previous.optDouble("time"), local.optDouble("time") - 15);
        boundaryReason = continuous ? "continuous_observation_gap" : "clock_or_session_changed";
        if (!continuous) zeroBoundaryAt = lastBoundaryAt;
    }

    JSONObject transientHold(JSONObject local, JSONObject cast, String reason) throws Exception {
        JSONObject check = new JSONObject(local.toString()).put("state", "PLAYING");
        if (!("PLAYING".equals(local.optString("state"))
                || "BUFFERING".equals(local.optString("state")))) return hold(local, reason);
        if (cast != null
                && (cast.optBoolean("ad_break")
                        || !cast.optBoolean("seek_available")
                        || !Double.isFinite(cast.optDouble("duration"))
                        || Math.abs(cast.optDouble("duration") - local.optDouble("duration")) > 1
                        || !("PLAYING".equals(cast.optString("state"))
                                || "BUFFERING".equals(cast.optString("state")))))
            return hold(local, reason);
        JSONObject base = programme == null ? seekProgramme : programme;
        if (base != null
                && (!ordinarySeek(base, previous, check)
                        || cast != null
                                && !ordinarySeek(
                                        base,
                                        previous,
                                        new JSONObject(check.toString())
                                                .put("position", cast.optDouble("position"))))) {
            seekProgramme = null;
            return hold(local, reason);
        }
        if (programme != null) {
            beginBoundary(local);
            account.beginRecovery(local.optDouble("time"));
        }
        previous = local;
        return seekHold(local);
    }

    JSONObject point(JSONObject local, JSONObject meta) throws Exception {
        String labelKey = key(meta), id = providerId(meta);
        JSONObject base = programme == null ? seekProgramme : programme;
        if (base != null && identityAgrees(base.optJSONObject("apple_tv_metadata"), meta)) {
            id = base.optString("provider_id", id);
            JSONObject prior = base.getJSONObject("apple_tv_metadata");
            if (programme != null
                    && prior.optBoolean("account_event_bound")
                    && !meta.optBoolean("account_event_bound")) meta = prior;
            if (AppleAccountBridge.sameZeroEvent(prior, meta)) {
                meta =
                        new JSONObject(meta.toString())
                                .put("zero_start_verified", true)
                                .put(
                                        "content_offset_upper_bound",
                                        prior.getDouble("content_offset_upper_bound"))
                                .put(
                                        "initial_event_lag_seconds",
                                        prior.getDouble("initial_event_lag_seconds"));
            }
        } else if (store.mapping(labelKey) != null) id = labelKey;
        JSONObject p =
                new JSONObject(local.toString())
                        .put("provider_id", id)
                        .put(
                                "title",
                                movie(meta)
                                        ? meta.getString("title")
                                        : "S"
                                                + meta.getInt("season")
                                                + " E"
                                                + meta.getInt("episode")
                                                + " "
                                                + meta.getString("episode_name"))
                        .put("apple_tv_metadata", new JSONObject(meta.toString()))
                        .put(
                                "source",
                                meta.optBoolean("account_event_bound")
                                        ? "native_apple_tv_signed_account_and_mediasession"
                                        : ApplePlayerLabel.verifiedMetadata(meta)
                                                ? "native_apple_tv_player_label_and_mediasession"
                                                : "native_apple_tv_watch_next_and_mediasession");
        if (meta.optBoolean("account_event_bound")) {
            boolean minimum = meta.optBoolean("content_cursor_pending");
            if (minimum && !meta.optBoolean("zero_start_verified"))
                throw new SecurityException("Unverified Apple zero start");
            double offset = meta.getDouble(minimum ? "content_offset_upper_bound" : "clock_offset");
            double raw = local.getDouble("position"),
                    duration = meta.getDouble("duration"),
                    cap = local.getDouble("duration");
            boolean clamped =
                    !minimum
                            && offset > 0
                            && "PLAYING".equals(local.optString("state"))
                            && raw >= cap
                            && raw <= cap + 2;
            double position = clamped ? cap - offset - 7 : raw - offset;
            p.put("asset_position", raw)
                    .put("position", Math.max(0, Math.min(duration, position)))
                    .put("progress_is_lower_bound", minimum || clamped)
                    .put(
                            "progress_basis",
                            minimum
                                    ? "asset_duration_bounds"
                                    : clamped ? "android_duration_clamp" : "signed_content_cursor");
        }
        if (movie(meta)) p.put("media_type", "movie").put("duration", meta.getDouble("duration"));
        return p;
    }

    static boolean castTerminal(JSONObject cast, JSONObject programme, int localState) {
        return cast != null
                && programme != null
                && "Apple TV".equals(cast.optString("app"))
                && "IDLE".equals(cast.optString("state"))
                && "FINISHED".equals(cast.optString("idle_reason"))
                && !cast.optBoolean("ad_break")
                && (localState == PlaybackState.STATE_PAUSED
                        || localState == PlaybackState.STATE_STOPPED
                        || localState == PlaybackState.STATE_NONE)
                && !programme.optString("cast_session_id").isEmpty()
                && programme.optString("cast_session_id").equals(cast.optString("session_id"))
                && Math.abs(playerDuration(programme) - cast.optDouble("duration")) <= 1
                && Double.isFinite(cast.optDouble("time"))
                && cast.optDouble("time") >= programme.optDouble("time") - 2;
    }

    JSONObject ended(String reason) throws Exception {
        if (terminal == null)
            terminal =
                    new JSONObject(programme.toString())
                            .put("state", "IDLE")
                            .put("idle_reason", reason);
        return new JSONObject(terminal.toString()).put("time", Store.now());
    }

    JSONObject localTerminal(String reason, double now) throws Exception {
        if (programme == null
                && seekProgramme == null
                && ApplePlaybackEnd.recentTerminalCheckpoint(boundaryProgramme, previous, now))
            programme = boundaryProgramme;
        if (programme == null) return null;
        previous = seekProgramme = boundaryProgramme = null;
        return ended(reason).put("time", now);
    }

    JSONObject poll(JSONObject cast) throws Exception {
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        MediaController apple = null;
        String other = "";
        for (MediaController c :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class))) {
            PlaybackState p = c.getPlaybackState();
            if (PACKAGE.equals(c.getPackageName())) {
                if (apple != null) return hold(null, "apple_multiple_local_sessions");
                apple = c;
            } else if (p != null && PlaybackClocks.activeState(p.getState()))
                other = c.getPackageName();
        }
        boolean explicit = cast != null && "Apple TV".equals(cast.optString("app"));
        if (!other.isEmpty()) {
            releaseOwnership();
            return explicit ? new JSONObject().put("app", other).put("time", Store.now()) : null;
        }
        if (apple == null) {
            JSONObject finished = localTerminal("LOCAL_APPLE_SESSION_REMOVED", Store.now());
            retainedSession = null;
            localSessionId = "";
            seekProgramme = boundaryProgramme = handoffProgramme = null;
            lastBoundaryAt = zeroBoundaryAt = 0;
            boundaryReason = "none";
            acquisitionStarted = false;
            if (finished != null) return finished;
            return explicit ? hold(null, "apple_local_session_unavailable") : null;
        }
        PlaybackState state = apple.getPlaybackState();
        MediaMetadata media = apple.getMetadata();
        if (state == null) return explicit ? hold(null, "apple_local_metadata_unavailable") : null;
        if (castTerminal(cast, programme, state.getState())) {
            seekProgramme = null;
            return ended("BOUND_APPLE_CAST_" + cast.optString("idle_reason", "IDLE"));
        }
        if (terminal != null) {
            if (state.getState() != PlaybackState.STATE_PLAYING)
                return ended(terminal.optString("idle_reason"));
            releaseOwnership();
        }
        if (state.getState() == PlaybackState.STATE_STOPPED
                || state.getState() == PlaybackState.STATE_NONE) {
            JSONObject finished = localTerminal("LOCAL_APPLE_SESSION_STOPPED", Store.now());
            seekProgramme = boundaryProgramme = handoffProgramme = null;
            if (finished != null) return finished;
            return explicit ? hold(null, "apple_stopped_without_identity") : null;
        }
        if (media == null) return explicit ? hold(null, "apple_local_metadata_unavailable") : null;
        if (!explicit
                && !localStateAllowed(
                        state.getState(),
                        retainedSession != null && retainedSession.equals(apple.getSessionToken())))
            return null;
        String playback =
                state.getState() == PlaybackState.STATE_PLAYING
                        ? "PLAYING"
                        : state.getState() == PlaybackState.STATE_PAUSED ? "PAUSED" : "BUFFERING";
        double duration = media.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0,
                position =
                        PlaybackClocks.project(
                                state.getPosition() / 1000.0,
                                state.getState(),
                                state.getPlaybackSpeed(),
                                android.os.SystemClock.elapsedRealtime()
                                        - state.getLastPositionUpdateTime());
        JSONObject local =
                new JSONObject()
                        .put("app", "Apple TV")
                        .put("time", Store.now())
                        .put("elapsed_realtime_ms", android.os.SystemClock.elapsedRealtime())
                        .put("state", playback)
                        .put("position", position)
                        .put("duration", duration)
                        .put("speed", state.getPlaybackSpeed())
                        .put("session_id", sessionId(apple.getSessionToken()))
                        .put("clock_basis", "android_projected");
        if (cast != null && !cast.optString("session_id").isEmpty())
            local.put("cast_session_id", cast.getString("session_id"));
        if (!"PLAYING".equals(playback) && !"PAUSED".equals(playback))
            return transientHold(local, cast, "apple_buffering");
        if (cast != null && cast.has("duration")) {
            double age = local.optDouble("time") - cast.optDouble("time"),
                    matched =
                            PlaybackClocks.matchedLocal(
                                    cast.optDouble("position"),
                                    state.getPosition() / 1000.0,
                                    position);
            if (!Double.isFinite(age)
                    || age < -2
                    || age > 5
                    || !Double.isFinite(matched)
                    || Math.abs(cast.optDouble("duration") - duration) > 1
                    || !PlaybackClocks.stateAgrees(cast.optString("state"), state.getState())
                    || cast.optBoolean("ad_break")
                    || !cast.optBoolean("seek_available"))
                return transientHold(local, cast, "apple_cast_local_disagreement");
            local.put("position", matched)
                    .put("clock_basis", matched == position ? "android_projected" : "android_raw");
        }
        refreshRecords(
                context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED,
                () -> {
                    if (!registered) {
                        context.getContentResolver()
                                .registerContentObserver(PROGRAMS, true, observer);
                        registered = true;
                    }
                    readRows();
                });
        account.peek(local);
        JSONObject accepted =
                observeLocal(
                        local,
                        null,
                        ApplePlayerLabelService.buffer.bind(apple.getSessionToken(), local));
        if (programme != null && cast != null && !cast.optString("session_id").isEmpty()) {
            programme.put("cast_session_id", cast.getString("session_id"));
            if (!"IDENTITY_HOLD".equals(accepted.optString("state")))
                accepted.put("cast_session_id", cast.getString("session_id"));
        }
        return accepted;
    }

    /** Isolated tests replay this state machine without account or playback access. */
    JSONObject observeLocal(JSONObject local, JSONArray accountRows, JSONObject observation)
            throws Exception {
        return observeLocal(local, accountRows, observation, null);
    }

    JSONObject observeLocal(
            JSONObject local, JSONArray accountRows, JSONObject observation, JSONObject rawAnchor)
            throws Exception {
        double duration = local.optDouble("duration");
        JSONObject completionBase = programme == null ? boundaryProgramme : programme;
        boolean rawBoundary =
                previous != null
                        && (!previous.optString("session_id").equals(local.optString("session_id"))
                                || boundary(previous, local)
                                || Math.abs(previous.optDouble("duration") - duration) > 1);
        if (!acquisitionStarted || rawBoundary) {
            account.beginRecovery(local.optDouble("time"));
            acquisitionStarted = true;
        }
        if (rawBoundary) beginBoundary(local);
        boolean completionCheck =
                ApplePlaybackEnd.qualifiedPause(completionBase, local) && seekProgramme == null;
        if (completionCheck) {
            if (programme == null) boundaryProgramme = completionBase;
            local.put("apple_completion_check", true);
            if (previous != null && "PLAYING".equals(previous.optString("state")))
                account.beginRecovery(local.optDouble("time"));
        }

        JSONObject selected;
        try {
            selected = select(rows, local, lastBoundaryAt);
        } catch (IllegalArgumentException e) {
            programme = previous = seekProgramme = null;
            candidate = "";
            return hold(local, "apple_ambiguous_bookmarks");
        }
        {
            // A fresh signed event also supplies the content/asset offset when
            // Watch Next recovered first. Keep the existing bounded read cadence.
            JSONObject knownMeta =
                    completionCheck
                            ? completionBase.getJSONObject("apple_tv_metadata")
                            : accountMetadata(programme, selected, seekProgramme);
            String known = knownMeta == null ? null : contentId(knownMeta);
            String knownType = knownMeta == null ? "" : movie(knownMeta) ? "movie" : "episode";
            String predecessor = null;
            if (known == null && seekProgramme == null) {
                JSONObject reference =
                        handoffProgramme == null ? boundaryProgramme : handoffProgramme;
                if (reference == null && accountRows == null)
                    reference = successorCheckpoint(store.get("active"));
                double boundaryAt =
                        boundaryProgramme == null && reference != null
                                ? reference.optDouble("time")
                                : lastBoundaryAt;
                predecessor = successorPrior(reference, local, boundaryAt);
            }
            if (accountRows == null)
                accountRows = account.poll(local, known, predecessor, knownType);
            boolean done = false;
            for (int i = 0; i < accountRows.length(); i++)
                if (accountRows.getJSONObject(i).optBoolean("account_completed")) done = true;
            if (done && completionCheck) {
                JSONObject completed =
                        ApplePlaybackEnd.select(
                                completionBase,
                                accountRows,
                                local,
                                rawAnchor == null ? resumeAnchor.read(20) : rawAnchor,
                                false);
                if (completed != null) {
                    String kind = movie(completed) ? "movie" : "episode";
                    double stamp =
                            AppleAccountBridge.calibrated(completed)
                                    ? completed.getDouble("source_event_at")
                                    : completed.getDouble("engaged_at");
                    String endKey =
                            kind
                                    + "_done:"
                                    + providerId(completed)
                                    + "|"
                                    + stamp
                                    + "|"
                                    + local.getString("session_id");
                    if (!candidate.equals(endKey)) {
                        candidate = endKey;
                        candidateAt = local.getDouble("time");
                        confirmations = 1;
                    } else confirmations++;
                    previous = local;
                    if (confirmations >= 2 && local.getDouble("time") - candidateAt >= 4) {
                        programme =
                                new JSONObject(completionBase.toString())
                                        .put(
                                                "apple_completion_event_at",
                                                completed.getDouble("engaged_at"));
                        report("verified_signed_" + kind + "_end", local, completed);
                        return ended(
                                movie(completed)
                                        ? "SIGNED_APPLE_MOVIE_DONE"
                                        : "SIGNED_APPLE_EPISODE_DONE");
                    }
                    return hold(local, "apple_" + kind + "_done_confirmation_pending");
                }
            }
            for (int i = 0; i < accountRows.length(); i++) {
                JSONObject row = accountRows.getJSONObject(i),
                        prior =
                                programme == null
                                        ? null
                                        : programme.optJSONObject("apple_tv_metadata");
                if (prior == null && movie(row)) {
                    JSONObject savedViewing = store.get("active");
                    if (!AppleResumeAnchor.known(savedViewing, row))
                        savedViewing = store.get("resume:" + providerId(row));
                    if (AppleResumeAnchor.known(savedViewing, row)) {
                        prior = savedViewing.optJSONObject("last_apple_tv_metadata");
                        if (prior == null)
                            prior =
                                    savedViewing
                                            .getJSONObject("mapping")
                                            .getJSONObject("apple_tv_metadata");
                    }
                }
                row = inheritMovieClock(row, prior, local);
                if (!AppleAccountBridge.eligible(row, local, lastBoundaryAt)
                        && !AppleAccountBridge.continuesAccepted(programme, previous, local, row))
                    continue;
                if (selected != null && !identityAgrees(selected, row)) {
                    programme = previous = seekProgramme = null;
                    return hold(local, "apple_local_account_identity_conflict");
                }
                selected = row;
            }
        }
        if ((selected == null || !selected.optBoolean("account_event_bound"))
                && accountRows != null
                && accountRows.length() > 0) {
            JSONObject known = store.get("active");
            for (int i = 0; i < accountRows.length(); i++) {
                JSONObject event = accountRows.getJSONObject(i);
                if (!AppleResumeAnchor.known(known, event)) {
                    known = store.get("resume:" + providerId(event));
                    if (!AppleResumeAnchor.known(known, event))
                        known = store.get("resume:" + key(event));
                }
                if (AppleResumeAnchor.known(known, event)
                        && AppleAccountBridge.fresh(event, local.optDouble("time"))) {
                    JSONObject recovered =
                            AppleResumeAnchor.select(
                                    known,
                                    AppleMovieRecord.corroborate(
                                            rows, movieRows, known, event, local),
                                    accountRows,
                                    local,
                                    rawAnchor == null
                                            ? resumeAnchor.read(
                                                    account.interval(local, Store.now()))
                                            : rawAnchor,
                                    lastBoundaryAt);
                    if (recovered != null) {
                        if (selected != null && !identityAgrees(selected, recovered)) {
                            programme = previous = seekProgramme = null;
                            return hold(local, "apple_local_account_identity_conflict");
                        }
                        selected = recovered;
                        break;
                    }
                }
            }
            boolean zero = false;
            for (int i = 0; i < accountRows.length(); i++)
                if (accountRows.getJSONObject(i).optBoolean("content_cursor_pending")) zero = true;
            if (zero
                    && (selected == null || !selected.optBoolean("account_event_bound"))
                    && ("PLAYING".equals(local.optString("state")) || handoffProgramme != null)) {
                JSONObject initial =
                        AppleResumeAnchor.zeroStart(
                                accountRows,
                                local,
                                rawAnchor == null
                                        ? resumeAnchor.read(account.interval(local, Store.now()))
                                        : rawAnchor,
                                zeroBoundaryAt);
                if (initial != null) {
                    if (selected != null && !identityAgrees(selected, initial)) {
                        programme = previous = seekProgramme = null;
                        return hold(local, "apple_local_account_identity_conflict");
                    }
                    selected = initial;
                }
            }
        }
        if (selected == null && seekProgramme != null) {
            selected =
                    AppleResumeAnchor.seek(
                            seekProgramme,
                            rawBoundary ? null : previous,
                            local,
                            accountRows,
                            rawAnchor == null ? resumeAnchor.read(20) : rawAnchor,
                            lastBoundaryAt);
        }
        boolean labelVerified = false;
        if (ApplePlayerLabel.fresh(observation, local, lastBoundaryAt)) {
            JSONObject ui = ApplePlayerLabel.metadata(observation, rows, duration);
            boolean oldNearEnd =
                    boundaryProgramme != null
                            && programme == null
                            && boundaryProgramme.optDouble("position")
                                    >= duration * Engine.WATCHED_FRACTION
                            && local.optDouble("position") <= Math.max(180, duration * .1)
                            && identityAgrees(
                                    boundaryProgramme.optJSONObject("apple_tv_metadata"), ui);
            if (ui != null && !oldNearEnd) {
                selected = ui;
                labelVerified = true;
            }
        }
        if (selected != null) {
            String key = key(selected) + "|" + local.getString("session_id");
            if (!candidate.equals(key)) {
                candidate = key;
                confirmations = 1;
                candidateAt = local.getDouble("time");
            } else confirmations++;
            if (seekProgramme != null
                    && !identityAgrees(seekProgramme.optJSONObject("apple_tv_metadata"), selected))
                seekProgramme = null;
            if (programme != null
                    && !identityAgrees(programme.optJSONObject("apple_tv_metadata"), selected))
                programme = null;
            if (labelVerified || confirmations >= 2 && local.getDouble("time") - candidateAt >= 4) {
                JSONObject refreshed = point(local, selected);
                if (programme != null
                        && identityAgrees(programme.optJSONObject("apple_tv_metadata"), selected)
                        && programme.has("cast_session_id"))
                    refreshed.put("cast_session_id", programme.getString("cast_session_id"));
                programme = refreshed;
            }
        }
        if (programme != null
                && mayRetain(
                        programme,
                        previous == null || rawBoundary ? local : previous,
                        local,
                        rows)) {
            JSONObject accepted = point(local, programme.getJSONObject("apple_tv_metadata"));
            if (handoffProgramme != null
                    && local.optDouble("time") - handoffProgramme.optDouble("time") <= 1800)
                accepted.put(
                        "apple_previous_boundary", new JSONObject(handoffProgramme.toString()));
            if (programme.has("cast_session_id"))
                accepted.put("cast_session_id", programme.getString("cast_session_id"));
            programme = accepted;
            previous = local;
            seekProgramme = boundaryProgramme = null;
            if (!completionCheck || !account.recovering(local.optDouble("time")))
                account.recovered();
            report(
                    movie(programme.optJSONObject("apple_tv_metadata"))
                            ? "verified_local_movie"
                            : "verified_local_episode",
                    local,
                    selected);
            return accepted;
        }
        previous = local;
        return seekHold(local);
    }

    public void close() {
        if (registered) context.getContentResolver().unregisterContentObserver(observer);
        account.close();
    }
}
