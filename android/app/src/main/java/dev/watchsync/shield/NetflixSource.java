package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.database.Cursor;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

/** Adaptive account reads; device-local playback sampled by the native worker. */
final class NetflixSource {
    static final Uri URI = Uri.parse("content://dev.watchsync.shield.accounts.netflix/status");
    final RetryGate readerRetries = new RetryGate();
    final NetflixSeekProof seekProof = new NetflixSeekProof();
    final NetflixHistoryProof historyProof = new NetflixHistoryProof();
    long lastReaderStatus;
    double identityWaitAt;
    boolean wasPlaying, localPlaying;
    final Context context;
    final Store store;
    double lastRefresh = -1000, resetAt, lastPosition = -1, lastTime;
    JSONObject accepted, lastPoint;
    String lastToken = "", resetOldId = "", localSessionId = "";
    int sessionChanges;
    android.media.session.MediaSession.Token retainedSession;
    JSONObject playingCheckpoint;
    boolean restoreCheckpoint, seekRecheck, briefPause;
    double pauseSince, retentionAt, nextEpisodeWaitAt;

    NetflixSource(Context c, Store s) {
        context = c;
        store = s;
        try {
            JSONObject prior = s.get("active"), source = s.get("last_source");
            double now = Store.now();
            if (prior == null || prior.optBoolean("ended")) return;
            String id = prior.getJSONObject("mapping").optString("provider_id");
            if (!id.startsWith("netflix:")) return;
            boolean held =
                    source != null
                            && "Netflix".equals(source.optString("app"))
                            && "IDENTITY_HOLD".equals(source.optString("state"));
            JSONObject proof = held ? source.optJSONObject("seek_identity_proof") : null;
            boolean recentHold =
                    held
                            && now - source.optDouble("time") >= 0
                            && now - source.optDouble("time") <= 30
                            && proof != null
                            && id.equals("netflix:" + proof.optString("expected_episode_id"));
            if (now - prior.optDouble("last_seen") > 600 && !recentHold) return;
            lastPosition = prior.optDouble("position", -1);
            lastTime = prior.optDouble("last_seen");
            resetOldId = id.substring(8);
            resetAt = now;
            identityWaitAt = now;
            if (source != null
                    && "PLAYING".equals(source.optString("state"))
                    && id.equals(source.optString("provider_id"))
                    && now - source.optDouble("time") >= 0
                    && now - source.optDouble("time") <= 30
                    && !"pause".equals(prior.optString("last_action"))) {
                playingCheckpoint = new JSONObject(source.toString());
                restoreCheckpoint = true;
            }
        } catch (Exception ignored) {
        }
    }

    // Retain the token's Binder proxy between polls; Android caches proxies weakly.
    String sessionId(android.media.session.MediaSession.Token token) {
        if (retainedSession == null || !retainedSession.equals(token)) {
            retainedSession = token;
            localSessionId = java.util.UUID.randomUUID().toString();
            sessionChanges++;
        }
        return localSessionId;
    }

    static double localPosition(PlaybackState s) {
        double p = s.getPosition() / 1000.0;
        long age = android.os.SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime();
        if (s.getState() == PlaybackState.STATE_PLAYING
                && age >= 0
                && age <= 15000
                && s.getPlaybackSpeed() > 0) p += age / 1000.0 * s.getPlaybackSpeed();
        return p;
    }

    static boolean otherPlaybackTakesOver(int netflixState, boolean otherPlaying) {
        return !PlaybackClocks.activeState(netflixState) && otherPlaying;
    }

    static String localConflict(int sessions, int state, boolean otherPlaying) {
        if (sessions > 1) return "multiple_netflix_sessions";
        return otherPlaying && PlaybackClocks.activeState(state) ? "competing_local_playback" : "";
    }

    static String playbackState(int code, boolean briefPause) {
        if (code == PlaybackState.STATE_PLAYING) return "PLAYING";
        if (code == PlaybackState.STATE_PAUSED) return briefPause ? "BUFFERING" : "PAUSED";
        if (code == PlaybackState.STATE_STOPPED
                || code == PlaybackState.STATE_NONE
                || code == PlaybackState.STATE_ERROR) return "IDLE";
        // Fast-forward/rewind/skip/connecting are transitions, never completion.
        return "BUFFERING";
    }

    static boolean activityEligible(JSONObject meta, String known, double reset, double now) {
        double at = meta.optDouble("account_activity_at") / 1000;
        String id = "" + meta.optLong("netflix_id");
        if (at <= 0 || at > now + 30) return false;
        if (reset > 0) return at >= reset - 15;
        return id.equals(known) || now - at <= 600;
    }

    static JSONObject seekCandidate(
            JSONObject pinned,
            JSONObject hint,
            JSONObject activity,
            String oldId,
            double position,
            double now,
            double readAt) {
        for (JSONObject value : new JSONObject[] {pinned, hint, activity})
            if (value != null
                    && oldId.equals("" + value.optLong("netflix_id"))
                    && coherent(value, position, now, readAt, 0, "")) return value;
        return null;
    }

    void restoreUnfinishedHint(JSONObject hint, double position, double now, double readAt)
            throws Exception {
        if (accepted != null
                || !resetOldId.isEmpty()
                || hint == null
                || !coherent(hint, position, now, readAt, 0, "")) return;
        String id = "" + hint.optLong("netflix_id");
        JSONObject prior = store.get("resume:netflix:" + id);
        if (prior == null
                || prior.optBoolean("completed")
                || prior.optDouble("ended_at") <= 0
                || now - prior.optDouble("ended_at") < 0
                || !prior.getJSONObject("mapping").optString("provider_id").equals("netflix:" + id))
            return;
        resetOldId = id;
        resetAt = now;
        identityWaitAt = now;
        store.event(
                "netflix_unfinished_identity_guard_restored",
                new JSONObject().put("netflix_id", hint.optLong("netflix_id")));
    }

    static boolean coherent(
            JSONObject meta,
            double position,
            double now,
            double readAt,
            double reset,
            String oldId) {
        double duration = meta.optDouble("metadata_duration_raw", -1),
                bookmark = meta.optDouble("metadata_bookmark_raw", -1);
        return mediaIdentity(meta)
                && position >= 0
                && position <= duration + 5
                && bookmark >= 0
                && Math.abs(position - bookmark) <= 90
                && now - readAt >= 0
                && now - readAt <= 95
                && (reset == 0
                        || !oldId.equals("" + meta.optLong("netflix_id"))
                        || meta.optDouble("account_activity_at") / 1000 >= reset - 15);
    }

    static boolean episodeIdentity(JSONObject meta) {
        double duration = meta == null ? Double.NaN : meta.optDouble("metadata_duration_raw");
        return meta != null
                && meta.optLong("netflix_id") > 0
                && meta.optBoolean("metadata_exact_episode_id")
                && !meta.optBoolean("metadata_exact_movie_id")
                && !"movie".equals(meta.optString("content_type"))
                && !meta.optBoolean("hidden_episode_numbers")
                && meta.optInt("season") > 0
                && meta.optInt("episode") > 0
                && Double.isFinite(duration)
                && duration > 0
                && duration <= 86400;
    }

    static boolean movieIdentity(JSONObject meta) {
        double duration = meta == null ? Double.NaN : meta.optDouble("metadata_duration_raw");
        return meta != null
                && "movie".equals(meta.optString("content_type"))
                && meta.optBoolean("metadata_exact_movie_id")
                && !meta.optBoolean("metadata_exact_episode_id")
                && meta.optLong("netflix_id") > 0
                && meta.optInt("season") == 0
                && meta.optInt("episode") == 0
                && !MovieMatch.text(meta, "title").isEmpty()
                && meta.optInt("year") >= 1888
                && meta.optInt("year") <= 2100
                && Double.isFinite(duration)
                && duration > 0
                && duration <= 86400;
    }

    static boolean mediaIdentity(JSONObject meta) {
        return episodeIdentity(meta) || movieIdentity(meta);
    }

    static String identityKey(JSONObject meta) {
        if (!mediaIdentity(meta)) return "";
        String id = "" + meta.optLong("netflix_id");
        if (movieIdentity(meta))
            return "movie:"
                    + id
                    + ":"
                    + meta.optInt("year")
                    + ":"
                    + MediaNames.normalized(meta.optString("title"));
        return "episode:" + id + ":" + meta.optInt("season") + ":" + meta.optInt("episode");
    }

    static boolean identityAgrees(JSONObject meta, JSONObject accepted) {
        String key = identityKey(meta);
        return !key.isEmpty() && key.equals(identityKey(accepted));
    }

    static boolean continuousIdentity(
            JSONObject meta, JSONObject accepted, double position, double now, double readAt) {
        return identityAgrees(meta, accepted)
                && now - readAt >= 0
                && now - readAt <= 95
                && position >= 0
                && position <= meta.optDouble("metadata_duration_raw") + 5
                && meta.optDouble("metadata_bookmark_raw", -1) >= 0
                && Math.abs(position - meta.optDouble("metadata_bookmark_raw")) <= 150;
    }

    static boolean eligibleHint(
            JSONObject hint,
            JSONObject accepted,
            double position,
            double now,
            double readAt,
            double reset,
            String oldId) {
        if (!mediaIdentity(hint)) return false;
        String id = "" + hint.optLong("netflix_id");
        boolean same =
                accepted != null && accepted.optLong("netflix_id") == hint.optLong("netflix_id");
        if (same && !identityAgrees(hint, accepted)) return false;
        if (!same && (reset <= 0 || oldId.isEmpty() || oldId.equals(id))) return false;
        return coherent(hint, position, now, readAt, reset, oldId)
                || same && continuousIdentity(hint, accepted, position, now, readAt);
    }

    static boolean legacyHintEligible(
            JSONObject hint,
            JSONObject pinned,
            JSONObject accepted,
            JSONObject prior,
            double reset,
            String oldId,
            double now) {
        if (!episodeIdentity(hint) || !episodeIdentity(pinned)) return false;
        if (hint.optLong("netflix_id") == pinned.optLong("netflix_id")
                && (hint.optInt("season") != pinned.optInt("season")
                        || hint.optInt("episode") != pinned.optInt("episode")
                        || !hint.optString("show").equals(pinned.optString("show")))) return false;
        if (accepted != null) {
            return accepted.optBoolean("legacy_bound_metadata_correlated")
                    && hint.optLong("netflix_id") == accepted.optLong("netflix_id")
                    && hint.optLong("netflix_id") == pinned.optLong("netflix_id")
                    && hint.optInt("season") == accepted.optInt("season")
                    && hint.optInt("episode") == accepted.optInt("episode")
                    && hint.optString("show").equals(accepted.optString("show"));
        }
        if (reset <= 0
                || now < reset
                || now - reset > 900
                || oldId.isEmpty()
                || !oldId.equals("" + pinned.optLong("netflix_id"))
                || prior == null
                || prior.optBoolean("ended")
                || prior.optBoolean("completed")) return false;
        JSONObject mapping = prior.optJSONObject("mapping");
        double duration = mapping == null ? 0 : mapping.optDouble("duration");
        if (mapping == null
                || !(duration > 0 && duration <= 86400)
                || !mapping.optString("provider_id").equals("netflix:" + oldId)
                || mapping.optInt("season") != pinned.optInt("season")
                || mapping.optInt("episode") != pinned.optInt("episode")
                || mapping.optString("show").isEmpty()
                || !MediaNames.normalized(mapping.optString("show"))
                        .equals(MediaNames.normalized(pinned.optString("show")))
                || !hint.optString("show").equals(pinned.optString("show"))
                || Math.abs(duration - pinned.optDouble("metadata_duration_raw")) > 1) return false;
        if (hint.optLong("netflix_id") == pinned.optLong("netflix_id"))
            return hint.optInt("season") == pinned.optInt("season")
                    && hint.optInt("episode") == pinned.optInt("episode");
        // A canonical predecessor link bridges stale activity independently of
        // whether the prior viewing qualified as watched. Clock proof follows.
        double priorPosition = prior.optDouble("position");
        boolean sameSeason =
                hint.optInt("season") == pinned.optInt("season")
                        && hint.optInt("episode") == pinned.optInt("episode") + 1;
        boolean nextSeason =
                hint.optInt("season") == pinned.optInt("season") + 1 && hint.optInt("episode") == 1;
        return Double.isFinite(priorPosition)
                && priorPosition >= 0
                && priorPosition <= duration + 5
                && hint.optLong("metadata_series_id") > 0
                && hint.optLong("metadata_series_id") == pinned.optLong("metadata_series_id")
                && hint.optLong("metadata_previous_episode_id") == pinned.optLong("netflix_id")
                && (sameSeason || nextSeason);
    }

    JSONObject legacyIdentity(
            JSONObject activity,
            JSONObject hint,
            JSONObject pinned,
            double position,
            double now,
            double readAt,
            String token)
            throws Exception {
        String known = accepted == null ? resetOldId : "" + accepted.optLong("netflix_id");
        boolean bound =
                legacyHintEligible(
                        hint, pinned, accepted, store.get("active"), resetAt, known, now);
        JSONObject candidate = bound ? hint : activity;
        boolean verified =
                bound
                        ? accepted != null
                                        && continuousIdentity(hint, accepted, position, now, readAt)
                                || historyProof.correlate(
                                        hint, localPlaying, position, now, readAt, resetAt, token)
                        : historyProof.observe(
                                activity,
                                accepted,
                                localPlaying,
                                position,
                                now,
                                readAt,
                                resetAt,
                                known,
                                token);
        if (!verified) return null;
        JSONObject result =
                new JSONObject(candidate.toString()).put("legacy_progress_correlated", true);
        if (bound) result.put("legacy_bound_metadata_correlated", true);
        if (accepted == null) {
            resetAt = 0;
            resetOldId = "";
            seekProof.clear();
            store.event(
                    "netflix_legacy_progress_correlated",
                    new JSONObject()
                            .put("netflix_id", result.optLong("netflix_id"))
                            .put("proof", historyProof.status()));
        }
        return result;
    }

    JSONObject snapshot() throws Exception {
        try (Cursor c = context.getContentResolver().query(URI, null, null, null, null)) {
            return c != null && c.moveToFirst() ? new JSONObject(c.getString(0)) : new JSONObject();
        }
    }

    double refreshInterval(boolean playing, double now, JSONObject sample) throws Exception {
        double readAt = sample == null ? 0 : sample.optDouble("updated_at_epoch_ms") / 1000;
        JSONObject metadata = sample == null ? null : sample.optJSONObject("metadata_hint"),
                hint = metadata == null ? null : metadata.optJSONObject("candidate");
        // Legacy hints cannot supply identity before clock proof. A canonical
        // successor may still request the existing bounded acquisition budget.
        boolean next = NetflixRefreshPolicy.nextHint(hint, resetOldId, readAt, now);
        if (next && NetflixHistoryProof.legacy(sample.optString("history_source")))
            next =
                    legacyHintEligible(
                            hint,
                            sample.optJSONObject("known_episode_candidate"),
                            accepted,
                            store.get("active"),
                            resetAt,
                            resetOldId,
                            now);
        return NetflixRefreshPolicy.interval(
                accepted != null,
                playing,
                now - identityWaitAt,
                nextEpisodeWaitAt,
                now,
                next,
                Math.max(historyProof.clock.readAt, seekProof.readAt));
    }

    String resetIdentity(String previous, String token, double now) {
        if (accepted != null || playingCheckpoint != null) return previous;
        NetflixSeekProof clock = historyProof.clock;
        double age = now - clock.readAt;
        // A seek can precede final acquisition. Keep its fresh, locally
        // correlated candidate as a read hint instead of an older viewing's ID.
        // The new reset still requires three post-reset advancing publications.
        return !historyProof.candidate.isEmpty()
                        && !token.isEmpty()
                        && token.equals(historyProof.token)
                        && clock.readAt > 0
                        && age >= 0
                        && age <= 95
                        && Math.abs(lastPosition - clock.bookmark) <= 90
                ? historyProof.candidate
                : previous;
    }

    JSONObject hold(String reason, double now) throws Exception {
        return new JSONObject()
                .put("app", "Netflix")
                .put("state", "IDENTITY_HOLD")
                .put("time", now)
                .put("hold_reason", reason)
                .put("local_playback_verified", localPlaying)
                .put("same_episode_seek_pending", seekRecheck && resetAt > 0)
                .put(
                        "keep_current_now_playing",
                        NetflixSeekRetention.mayRetain(
                                seekRecheck, localPlaying, briefPause, retentionAt, now))
                .put("retention_started_at", retentionAt)
                .put(
                        "retained_provider_id",
                        playingCheckpoint == null ? "" : playingCheckpoint.optString("provider_id"))
                .put("legacy_history_proof", historyProof.status())
                .put(
                        "seek_identity_proof",
                        seekProof
                                .status()
                                .put("reset_at", resetAt)
                                .put("expected_episode_id", resetOldId)
                                .put("current_local_position", lastPosition)
                                .put("session_changes_since_process_start", sessionChanges));
    }

    JSONObject poll() throws Exception {
        localPlaying = false;
        briefPause = false;
        double now = Store.now();
        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        MediaController selected = null;
        int sessions = 0;
        boolean otherPlaying = false;
        for (MediaController c :
                manager.getActiveSessions(new ComponentName(context, PlaybackAccess.class)))
            if ("com.netflix.ninja".equals(c.getPackageName())) {
                selected = c;
                sessions++;
            } else {
                PlaybackState other = c.getPlaybackState();
                if (other != null && other.getState() == PlaybackState.STATE_PLAYING)
                    otherPlaying = true;
            }
        if (selected == null) {
            nextEpisodeWaitAt = 0;
            if (lastPoint == null) return null;
            return new JSONObject(lastPoint.toString())
                    .put("time", now)
                    .put("state", "IDLE")
                    .put("idle_reason", "LOCAL_SESSION_ENDED");
        }
        PlaybackState state = selected.getPlaybackState();
        if (state == null) return hold("local_state_unavailable", now);
        int code = state.getState();
        String conflict = localConflict(sessions, code, otherPlaying);
        if (!conflict.isEmpty()) {
            playingCheckpoint = null;
            seekRecheck = false;
            nextEpisodeWaitAt = 0;
            historyProof.clear();
            seekProof.clear();
            return hold(conflict, now);
        }
        localPlaying = code == PlaybackState.STATE_PLAYING && !otherPlaying;
        String token = sessionId(selected.getSessionToken());
        double position = localPosition(state);
        String oldId = accepted == null ? resetOldId : "" + accepted.optLong("netflix_id");
        if (restoreCheckpoint) {
            restoreCheckpoint = false;
            if (NetflixSeekRetention.restartContinuous(
                    playingCheckpoint, position, now, localPlaying)) {
                playingCheckpoint.put("session_id", token);
                lastPoint = new JSONObject(playingCheckpoint.toString());
                seekRecheck = true;
                retentionAt = resetAt;
            } else playingCheckpoint = null;
        }
        if (playingCheckpoint != null && !token.equals(playingCheckpoint.optString("session_id"))) {
            playingCheckpoint = null;
            seekRecheck = false;
            nextEpisodeWaitAt = 0;
        }
        if (code == PlaybackState.STATE_PAUSED) {
            if (pauseSince == 0) pauseSince = now;
            briefPause =
                    !otherPlaying
                            && (NetflixSeekRetention.transientPause(
                                            pauseSince, now, playingCheckpoint)
                                    || now - pauseSince < 7
                                            && NetflixSeekRetention.continuesSeek(
                                                    playingCheckpoint,
                                                    "netflix:" + oldId,
                                                    token,
                                                    seekRecheck,
                                                    retentionAt,
                                                    now));
        } else pauseSince = 0;
        if (code == PlaybackState.STATE_BUFFERING || code == PlaybackState.STATE_CONNECTING)
            briefPause =
                    !otherPlaying
                            && NetflixSeekRetention.continuesSeek(
                                    playingCheckpoint,
                                    "netflix:" + oldId,
                                    token,
                                    seekRecheck,
                                    retentionAt,
                                    now);
        if (otherPlaying || code == PlaybackState.STATE_PAUSED && !briefPause) {
            playingCheckpoint = null;
            seekRecheck = false;
            nextEpisodeWaitAt = 0;
        }
        if (lastPoint != null && otherPlaybackTakesOver(code, otherPlaying))
            return new JSONObject(lastPoint.toString())
                    .put("time", now)
                    .put("state", "IDLE")
                    .put("idle_reason", "OTHER_LOCAL_PLAYER_STARTED");
        if (code == PlaybackState.STATE_STOPPED
                || code == PlaybackState.STATE_NONE
                || code == PlaybackState.STATE_ERROR) {
            nextEpisodeWaitAt = 0;
            if (lastPoint != null)
                return new JSONObject(lastPoint.toString())
                        .put("time", now)
                        .put("state", "IDLE")
                        .put("idle_reason", "LOCAL_STATE_" + code);
            return null;
        }
        if (lastPosition >= 0
                && (position < lastPosition - 15
                        || (now - lastTime <= 15
                                && position - lastPosition > now - lastTime + 15))) {
            oldId = resetIdentity(oldId, token, now);
            boolean continuing =
                    NetflixSeekRetention.continuesSeek(
                            playingCheckpoint,
                            "netflix:" + oldId,
                            token,
                            seekRecheck,
                            retentionAt,
                            now);
            resetAt = now;
            identityWaitAt = now;
            if (!oldId.isEmpty()) resetOldId = oldId;
            boolean boundary =
                    NetflixSeekRetention.sameEpisodeSeek(
                                    playingCheckpoint, "netflix:" + resetOldId, token, now)
                            && NetflixSeekRetention.episodeBoundary(playingCheckpoint, position);
            if (boundary && nextEpisodeWaitAt == 0) nextEpisodeWaitAt = now;
            seekRecheck =
                    (continuing
                                    || NetflixSeekRetention.sameEpisodeSeek(
                                            playingCheckpoint, "netflix:" + resetOldId, token, now))
                            && !NetflixSeekRetention.episodeBoundary(playingCheckpoint, position);
            if (!continuing) retentionAt = now;
            accepted = null;
            seekProof.clear();
            store.event(
                    "netflix_clock_reset",
                    new JSONObject()
                            .put("from", lastPosition)
                            .put("to", position)
                            .put("retain_now_playing", seekRecheck));
        }
        lastPosition = position;
        lastTime = now;
        boolean playing = code == PlaybackState.STATE_PLAYING,
                paused = code == PlaybackState.STATE_PAUSED;
        if (accepted == null && (identityWaitAt == 0 || playing && !wasPlaying))
            identityWaitAt = now;
        wasPlaying = playing;
        JSONObject data;
        try {
            data = snapshot();
        } catch (Exception e) {
            return hold("signed_account_connector_unavailable", now);
        }
        JSONObject reader = data.optJSONObject("reader");
        if (reader != null && reader.optLong("updated_at_epoch_ms") > lastReaderStatus) {
            lastReaderStatus = reader.optLong("updated_at_epoch_ms");
            String phase = reader.optString("phase");
            if (phase.equals("account_candidates") || phase.equals("session_saved"))
                readerRetries.success("reader");
            else if (phase.equals("sign_in_required") || phase.equals("profile_required"))
                readerRetries.failed("reader", Math.min(now, lastReaderStatus / 1000.0), 900);
            else if (phase.equals("rate_limited"))
                readerRetries.failed("reader", Math.min(now, lastReaderStatus / 1000.0), 300);
            else if (phase.equals("read_failed")
                    || phase.equals("account_unavailable")
                    || phase.equals("history_unavailable")
                    || phase.equals("history_format_changed")
                    || phase.equals("account_page_changed")
                    || phase.equals("time_limit"))
                readerRetries.failed("reader", Math.min(now, lastReaderStatus / 1000.0));
        }
        JSONArray samples = data.optJSONArray("samples");
        JSONObject newest = null, seekCandidate = null, hint = null, sample = null;
        double readAt = 0;
        boolean legacyVerified = false;
        if (samples != null && samples.length() > 0) {
            sample = samples.getJSONObject(0);
            readAt = sample.optDouble("updated_at_epoch_ms") / 1000;
            JSONArray candidates = sample.optJSONArray("candidates");
            if (candidates != null && candidates.length() > 0) newest = candidates.getJSONObject(0);
            JSONObject h = sample.optJSONObject("metadata_hint"),
                    pinned = sample.optJSONObject("known_episode_candidate");
            hint = h == null ? null : h.optJSONObject("candidate");
            if (NetflixHistoryProof.legacy(sample.optString("history_source"))
                    || movieIdentity(newest)) {
                newest = legacyIdentity(newest, hint, pinned, position, now, readAt, token);
                legacyVerified = newest != null;
                // Current-episode hints and pinned candidates cannot bypass the
                // legacy route's repeated, device-bound progress proof.
                pinned = null;
                hint = null;
            } else historyProof.clear();
            restoreUnfinishedHint(hint, position, now, readAt);
            seekCandidate = seekCandidate(pinned, hint, newest, resetOldId, position, now, readAt);
            String known = accepted == null ? resetOldId : "" + accepted.optLong("netflix_id");
            if (newest != null && !legacyVerified && !activityEligible(newest, known, resetAt, now))
                newest = null;
            if (eligibleHint(pinned, accepted, position, now, readAt, resetAt, resetOldId))
                newest = pinned;
            if ((newest == null || !coherent(newest, position, now, readAt, resetAt, resetOldId))
                    && eligibleHint(hint, accepted, position, now, readAt, resetAt, resetOldId))
                newest = hint;
        }
        if (readerRetries.allowed("reader", now)
                && (playing || accepted == null)
                && now - lastRefresh >= refreshInterval(playing, now, sample)) {
            try {
                String known = accepted == null ? resetOldId : "" + accepted.optLong("netflix_id");
                context.getContentResolver()
                        .call(URI, "refresh", known.isEmpty() ? null : known, null);
                lastRefresh = now;
            } catch (Exception e) {
                store.event(
                        "netflix_refresh_unavailable",
                        new JSONObject().put("type", e.getClass().getSimpleName()));
                lastRefresh = now;
            }
        }
        if (seekCandidate != null
                && seekProof.observe(
                        seekCandidate, position, now, readAt, resetAt, resetOldId, token)) {
            newest = seekCandidate;
            resetAt = 0;
            resetOldId = "";
            store.event(
                    "netflix_seek_identity_reconfirmed",
                    new JSONObject()
                            .put("netflix_id", newest.optLong("netflix_id"))
                            .put("local_position", position));
            seekProof.clear();
        }
        boolean knownContinuous =
                resetAt == 0 && continuousIdentity(newest, accepted, position, now, readAt);
        if (newest != null
                && (coherent(newest, position, now, readAt, resetAt, resetOldId)
                        || knownContinuous)) {
            if (accepted == null || accepted.optLong("netflix_id") != newest.optLong("netflix_id"))
                store.event(
                        "netflix_local_identity",
                        new JSONObject()
                                .put("netflix_id", newest.optLong("netflix_id"))
                                .put("show", newest.optString("show"))
                                .put("local_position", position)
                                .put(
                                        "account_bookmark",
                                        newest.optDouble("metadata_bookmark_raw")));
            if (accepted != null
                    && accepted.optLong("netflix_id") != newest.optLong("netflix_id")
                    && resetAt == 0
                    && token.equals(lastToken))
                return hold("account_changed_without_local_item_boundary", now);
            accepted = new JSONObject(newest.toString()).put("accepted_account_at", readAt);
            resetAt = 0;
            resetOldId = "";
            identityWaitAt = 0;
            nextEpisodeWaitAt = 0;
        }
        if (accepted == null) return hold("waiting_for_fresh_coherent_episode_identity", now);
        if (!token.equals(lastToken)
                && !coherent(
                        accepted, position, now, accepted.optDouble("accepted_account_at"), 0, ""))
            return hold("new_local_session_needs_metadata", now);
        if (playing && now - accepted.optDouble("accepted_account_at") > 120)
            return hold("account_metadata_stale", now);
        boolean movie = movieIdentity(accepted);
        String
                label =
                        movie
                                ? accepted.getString("title")
                                : "S"
                                        + accepted.optInt("season")
                                        + " E"
                                        + accepted.optInt("episode")
                                        + " "
                                        + accepted.optString("episode_title"),
                player = playbackState(code, briefPause);
        JSONObject p =
                new JSONObject()
                        .put("app", "Netflix")
                        .put("provider_id", "netflix:" + accepted.optLong("netflix_id"))
                        .put("title", label)
                        .put("time", now)
                        .put(
                                "position",
                                Math.max(
                                        0,
                                        Math.min(
                                                accepted.optDouble("metadata_duration_raw"),
                                                position)))
                        .put("duration", accepted.optDouble("metadata_duration_raw"))
                        .put("state", player)
                        .put("speed", state.getPlaybackSpeed())
                        .put("session_id", token)
                        .put("idle_reason", "LOCAL_STATE_" + code)
                        .put("netflix_metadata", accepted)
                        .put(
                                "account_metadata_age_seconds",
                                now - accepted.optDouble("accepted_account_at"))
                        .put("source", "native_netflix_mediasession_and_signed_account_metadata");
        if (movie) p.put("media_type", "movie").put("year", accepted.getInt("year"));
        lastPoint = p;
        lastToken = token;
        if (playing) {
            playingCheckpoint = new JSONObject(p.toString());
            seekRecheck = false;
        }
        return p;
    }
}
