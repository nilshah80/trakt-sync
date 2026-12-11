package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.UUID;

final class Engine {
    static final int WATCHED_PERCENT = 85;
    static final double WATCHED_FRACTION = WATCHED_PERCENT / 100.0;
    final Store store;
    JSONObject active, previous;
    String candidate = "";
    int count;
    double catalogBoundaryAt;
    boolean catalogWritesAllowed = true;

    Engine(Store store) throws Exception {
        this.store = store;
        active = store.get("active");
    }

    static JSONArray merge(JSONArray input) throws Exception {
        ArrayList<double[]> intervals = new ArrayList<>();
        for (int i = 0; i < input.length(); i++) {
            JSONArray pair = input.getJSONArray(i);
            double s = pair.getDouble(0), e = pair.getDouble(1);
            if (Double.isFinite(s) && Double.isFinite(e) && e > s)
                intervals.add(new double[] {s, e});
        }
        Collections.sort(
                intervals,
                new Comparator<double[]>() {
                    public int compare(double[] a, double[] b) {
                        return Double.compare(a[0], b[0]);
                    }
                });
        ArrayList<double[]> merged = new ArrayList<>();
        for (double[] p : intervals) {
            if (!merged.isEmpty() && p[0] <= merged.get(merged.size() - 1)[1])
                merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], p[1]);
            else merged.add(p);
        }
        JSONArray result = new JSONArray();
        for (double[] p : merged) result.put(new JSONArray().put(p[0]).put(p[1]));
        return result;
    }

    double progress() {
        return active == null
                ? 0
                : Math.min(
                        100,
                        Math.max(
                                0,
                                100 * active.optDouble("position") / active.optDouble("duration")));
    }

    double coverage() throws Exception {
        if (active == null) return 0;
        JSONArray a = active.getJSONArray("intervals");
        double seconds = 0;
        for (int i = 0; i < a.length(); i++)
            seconds += a.getJSONArray(i).getDouble(1) - a.getJSONArray(i).getDouble(0);
        return 100 * seconds / active.getDouble("duration");
    }

    void queue(String action) throws Exception {
        queue(action, false);
    }

    private void queue(String action, boolean preserveOtherControls) throws Exception {
        if (active == null || action.equals(active.optString("last_action"))) return;
        if (PendingCatalog.verified(active.getJSONObject("mapping"))) {
            active.put("last_action", action)
                    .put("last_control_source_time", active.optDouble("last_seen", Store.now()))
                    .put("last_control_position", active.optDouble("position"));
            return;
        }
        if (!preserveOtherControls)
            store.db.execSQL(
                    "UPDATE outbox SET status='superseded' WHERE action!='stop' AND status IN"
                            + " ('pending','shadow')");
        MediaTarget target = MediaTarget.mapping(active.getJSONObject("mapping"));
        ContentValues v = new ContentValues();
        v.put("viewing", active.getString("viewing"));
        v.put("action", action);
        target.values(v);
        v.put("progress", progress());
        v.put("created", Store.now());
        store.db.insertOrThrow("outbox", null, v);
        active.put("last_action", action)
                .put("last_control_source_time", active.optDouble("last_seen", Store.now()))
                .put("last_control_position", active.optDouble("position"));
        store.event(
                "queued",
                target.proof(
                        new JSONObject()
                                .put("action", action)
                                .put("progress", progress())
                                .put("coverage", coverage())));
    }

    void finish(String reason) throws Exception {
        if (active == null || active.optBoolean("ended")) return;
        boolean qualifies =
                progress() >= WATCHED_PERCENT
                        && !active.optBoolean("netflix_seek_identity_pending")
                        && !active.optBoolean("apple_seek_identity_pending");
        queue(qualifies ? "stop" : "pause");
        active.put("ended", true)
                .put("completed", qualifies)
                .put("end_reason", reason)
                .put("ended_at", Store.now())
                .put("coverage_percent", coverage());
        if (qualifies && PendingCatalog.verified(active.getJSONObject("mapping")))
            PendingCatalog.completed(store, active, catalogWritesAllowed);
        store.put("resume:" + active.getJSONObject("mapping").getString("provider_id"), active);
        previous = null;
        store.event(
                "viewing_ended",
                new JSONObject()
                        .put("reason", reason)
                        .put("completed", qualifies)
                        .put("progress", progress())
                        .put("coverage", coverage()));
    }

    void standby() throws Exception {
        gap(31);
    }

    void gap(double seconds) throws Exception {
        previous = null;
        if (seconds >= 30 && active != null && !active.optBoolean("ended")) {
            commit(() -> queue("pause"));
        }
    }

    /** A completed viewing needs a real restart, not another end-screen frame. */
    static boolean rewatchRestart(JSONObject prior, JSONObject point, JSONObject probe) {
        double position = point.optDouble("position"), duration = point.optDouble("duration");
        if (position <= 30) return true;
        if (prior == null
                || probe == null
                || position >= duration * WATCHED_FRACTION
                || position > prior.optDouble("position") - 30
                || !point.optString("provider_id").equals(probe.optString("provider_id"))
                || !point.optString("session_id").equals(probe.optString("session_id"))
                || !"PLAYING".equals(probe.optString("state"))) return false;
        boolean server = "native_plex_bound_server_session".equals(point.optString("source"));
        double elapsed = point.optDouble("time") - probe.optDouble("time"),
                movement = position - probe.optDouble("position"),
                expected = elapsed * Math.max(0, probe.optDouble("speed", 1));
        return elapsed > 0
                && elapsed <= (server ? 150 : 15)
                && movement > 0
                && Math.abs(movement - expected) <= (server ? 12 : 2);
    }

    static boolean resumeCompatible(
            JSONObject prior, JSONObject mapping, double duration, String title) {
        try {
            JSONObject old = prior.getJSONObject("mapping");
            if (PendingCatalog.verified(old))
                return PendingCatalog.compatible(old, mapping)
                        && title.equals(old.optString("cast_title"))
                        && Math.abs(duration - prior.getDouble("duration")) <= 1;
            MediaTarget a = MediaTarget.mapping(old), b = MediaTarget.mapping(mapping);
            return a.type.equals(b.type)
                    && a.id == b.id
                    && title.equals(old.optString("cast_title"))
                    && Math.abs(duration - prior.getDouble("duration")) <= 1;
        } catch (Exception invalid) {
            return false;
        }
    }

    void forceControl() throws Exception {
        if (active != null && !active.optBoolean("ended")) {
            commit(() -> active.put("last_action", JSONObject.NULL));
        }
    }

    void recoverPrimeFinished() throws Exception {
        JSONObject p = store.get("last_source");
        if (active == null
                || active.optBoolean("ended")
                || !PrimeSource.confirmedFinished(p)
                || !"IDLE".equals(active.optString("state"))) return;
        JSONObject m = active.getJSONObject("mapping");
        // Replay only the exact durable terminal observation already consumed by
        // this viewing. A newer pause/play/hold or another provider cannot match.
        if (!"prime".equals(m.optString("provider"))
                || !m.optString("provider_id").equals(p.optString("provider_id"))
                || !m.optString("cast_title").equals(p.optString("title"))
                || Math.abs(active.optDouble("duration") - p.optDouble("duration")) > 1
                || Math.abs(active.optDouble("position") - p.optDouble("position")) > 0.001
                || Math.abs(active.optDouble("last_seen") - p.optDouble("time")) > 0.001
                || p.optDouble("time") < active.optDouble("started_at")
                || p.optDouble("time") > Store.now() + 5) return;
        commit(() -> finish("confirmed_prime_finished_recovered"));
    }

    void manualWatched(long episodeId) throws Exception {
        JSONObject target = active;
        boolean archived =
                target == null
                        || !MediaTarget.available(target.getJSONObject("mapping"))
                        || !"episode"
                                .equals(MediaTarget.mapping(target.getJSONObject("mapping")).type)
                        || target.getJSONObject("mapping").optLong("trakt_episode_id") != episodeId;
        if (archived) {
            target = null;
            JSONArray rows = store.rows("SELECT value FROM kv WHERE key LIKE 'resume:%'");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject prior = new JSONObject(rows.getJSONObject(i).getString("value"));
                if (!MediaTarget.available(prior.getJSONObject("mapping"))) continue;
                MediaTarget media = MediaTarget.mapping(prior.getJSONObject("mapping"));
                double age = Store.now() - prior.optDouble("ended_at");
                if (!"episode".equals(media.type)
                        || media.id != episodeId
                        || !prior.optBoolean("ended")
                        || !Double.isFinite(age)
                        || age < 0
                        || age > 3600) continue;
                if (target != null) throw new IllegalArgumentException("Ambiguous recent episode");
                target = prior;
            }
        }
        if (target == null)
            throw new IllegalArgumentException("Requested episode is not active or recently ended");
        if (target.optBoolean("completed")) return;
        double position = target.optDouble("position"), duration = target.optDouble("duration");
        if (!Double.isFinite(position)
                || !Double.isFinite(duration)
                || duration <= 0
                || position < duration * WATCHED_FRACTION
                || position > duration + 5)
            throw new IllegalArgumentException(
                    "Requested completion needs sufficiently advanced trusted progress");
        final JSONObject requested = target;
        final boolean preserveOtherControls = archived;
        commit(
                () -> {
                    JSONObject current = active;
                    try {
                        active = requested;
                        active.put("manual_completion_requested_at", Store.now());
                        queue("stop", preserveOtherControls);
                        active.put("ended", true)
                                .put("completed", true)
                                .put("end_reason", "explicit_user_mark_watched")
                                .put("ended_at", Store.now())
                                .put("coverage_percent", coverage());
                        store.put(
                                "resume:"
                                        + active.getJSONObject("mapping").getString("provider_id"),
                                active);
                        store.event(
                                "manual_watched_requested",
                                new JSONObject()
                                        .put("episode_id", episodeId)
                                        .put("observed_progress", progress())
                                        .put("observed_coverage", coverage())
                                        .put(
                                                "authorization",
                                                "User explicitly requested watched or re-watched"));
                    } finally {
                        if (preserveOtherControls) active = current;
                    }
                    if (!preserveOtherControls) previous = null;
                });
    }

    void confirm(String key) {
        if (candidate.equals(key)) count++;
        else {
            candidate = key;
            count = 1;
        }
    }

    interface Change {
        void run() throws Exception;
    }

    /** Commit control actions and their playback checkpoint as one unit. */
    void commit(Change change) throws Exception {
        try {
            store.db.beginTransaction();
            try {
                change.run();
                store.put("active", active);
                store.db.setTransactionSuccessful();
            } finally {
                store.db.endTransaction();
            }
        } catch (Exception failure) {
            // SQLite has rolled back. In-memory last_action/position must roll back
            // too, otherwise the next frame can suppress an action never persisted.
            previous = null;
            candidate = "";
            count = 0;
            catalogBoundaryAt = 0;
            try {
                active = store.get("active");
            } catch (Exception reloadFailure) {
                active = null;
                failure.addSuppressed(reloadFailure);
            }
            throw failure;
        }
    }

    void observe(JSONObject p, JSONObject mapping) throws Exception {
        commit(() -> process(p, mapping));
    }

    static boolean supported(String app) {
        return CastClient.supported(app) || "Netflix".equals(app);
    }

    /** A naturally reached paused endpoint is an end even if the player keeps its session. */
    static boolean pausedEndpoint(JSONObject before, JSONObject point) {
        if (before == null
                || "Apple TV".equals(point.optString("app"))
                || !"PLAYING".equals(before.optString("state"))
                || !"PAUSED".equals(point.optString("state"))
                || !point.optString("app").equals(before.optString("app"))
                || point.optBoolean("ad_break")
                || before.optBoolean("ad_break")
                || point.optBoolean("progress_is_lower_bound")
                || before.optBoolean("progress_is_lower_bound")
                || point.optString("session_id").isEmpty()
                || !point.optString("session_id").equals(before.optString("session_id"))
                || point.optString("provider_id").isEmpty()
                || !point.optString("provider_id").equals(before.optString("provider_id"))
                || !point.optString("title").equals(before.optString("title"))
                || point.optString("source").isEmpty()
                || !point.optString("source").equals(before.optString("source"))) return false;
        // Apple content and asset clocks differ; its signed done proof owns completion.
        double duration = point.optDouble("duration"),
                position = point.optDouble("position"),
                prior = before.optDouble("position"),
                elapsed = point.optDouble("time") - before.optDouble("time"),
                speed = before.optDouble("speed", 1);
        return Double.isFinite(duration)
                && duration > 0
                && duration <= 86400
                && Math.abs(duration - before.optDouble("duration")) <= 1
                && Double.isFinite(position)
                && Math.abs(position - duration) <= .5
                && Double.isFinite(prior)
                && prior >= duration * WATCHED_FRACTION
                && prior < duration - .5
                && Double.isFinite(elapsed)
                && elapsed > 0
                && elapsed
                        <= ("native_plex_bound_server_session".equals(point.optString("source"))
                                ? 150
                                : 15)
                && Double.isFinite(speed)
                && speed > 0
                && speed <= 4
                && position > prior
                && position - prior <= elapsed * speed + 2;
    }

    void process(JSONObject p, JSONObject mapping) throws Exception {
        if (!supported(p.optString("app"))) {
            confirm("other:" + p.optString("app"));
            if (count >= 2) finish("application_changed");
            return;
        }
        if ("AD_HOLD".equals(p.optString("state"))
                || "IDENTITY_HOLD".equals(p.optString("state"))) {
            previous = null;
            String boundary = CatalogBoundary.change(active, p);
            if (!boundary.isEmpty()) {
                double at = p.getDouble("time");
                String key = "catalog_boundary:" + boundary;
                if (candidate.equals(key) && at > catalogBoundaryAt && at - catalogBoundaryAt <= 30)
                    count++;
                else {
                    candidate = key;
                    count = 1;
                }
                catalogBoundaryAt = at;
                if (count >= 2) {
                    finish("catalog_unresolved_item_changed");
                    store.event(
                            "catalog_boundary_confirmed",
                            PendingCatalog.proof(
                                    active.getJSONObject("mapping"),
                                    new JSONObject()
                                            .put("next_app", p.getString("app"))
                                            .put(
                                                    "next_provider_id",
                                                    p.optString(
                                                            "provider_id",
                                                            p.optString("hotstar_asset_hash")))
                                            .put("progress", progress())));
                } else queue("pause");
                return;
            }
            String application = PlaybackApplicationBoundary.change(active, p);
            if (!application.isEmpty()) {
                double at = p.getDouble("application_playback_at");
                String key = "local_application_boundary:" + application;
                if (candidate.equals(key) && at > catalogBoundaryAt && at - catalogBoundaryAt <= 30)
                    count++;
                else {
                    candidate = key;
                    count = 1;
                }
                catalogBoundaryAt = at;
                if (count >= 2) {
                    finish("verified_local_application_changed");
                    store.event(
                            "local_application_boundary_confirmed",
                            PendingCatalog.proof(
                                    active.getJSONObject("mapping"),
                                    new JSONObject()
                                            .put("next_app", p.getString("app"))
                                            .put("progress", progress())
                                            .put("next_title_unresolved", true)));
                } else queue("pause");
                return;
            }
            // A verified different local player is an application boundary even
            // before that player's account connector resolves its new title.
            if ("Netflix".equals(p.optString("app"))
                    && p.optBoolean("local_playback_verified")
                    && active != null
                    && !active.optBoolean("ended")
                    && !active.getJSONObject("mapping")
                            .optString("provider_id")
                            .startsWith("netflix:")) {
                confirm("verified_local_application:Netflix");
                if (count >= 2) finish("verified_local_application_changed");
                else queue("pause");
                return;
            }
            candidate = "";
            count = 0;
            if (active != null && !active.optBoolean("ended")) {
                boolean apple = "Apple TV".equals(p.optString("app")),
                        sameSeek =
                                ("Netflix".equals(p.optString("app")) || apple)
                                        && p.optBoolean("same_episode_seek_pending")
                                        && active.getJSONObject("mapping")
                                                .optString("provider_id")
                                                .equals(p.optString("retained_provider_id"));
                if (sameSeek)
                    active.put(
                            apple ? "apple_seek_identity_pending" : "netflix_seek_identity_pending",
                            true);
                if (sameSeek
                        && p.optBoolean("keep_current_now_playing")
                        && "PLAYING".equals(active.optString("state"))
                        && !"pause".equals(active.optString("last_action"))) {
                    if (!active.optBoolean("now_playing_seek_retained"))
                        store.event(
                                apple
                                        ? "apple_seek_now_playing_retained"
                                        : "netflix_seek_now_playing_retained",
                                new JSONObject().put("progress", progress()));
                    active.put("now_playing_seek_retained", true);
                    return;
                }
                queue("pause");
                store.event(
                        "source_hold", new JSONObject().put("reason", p.optString("hold_reason")));
            }
            return;
        }
        String state = p.optString("state"),
                pid = p.optString("provider_id"),
                title = p.optString("title");
        double duration = p.optDouble("duration"),
                position = p.optDouble("position"),
                time = p.optDouble("time");
        if (state.equals("BUFFERING")
                || !Double.isFinite(duration)
                || duration <= 0
                || !Double.isFinite(position)
                || position < 0
                || !Double.isFinite(time)) {
            previous = null;
            return;
        }
        if (active != null
                && mapping != null
                && PendingCatalog.compatible(active.getJSONObject("mapping"), mapping)
                && MediaTarget.available(mapping)) {
            active.put("mapping", mapping).put("last_action", JSONObject.NULL);
            store.put("resume:" + pid, active);
            store.event(
                    "pending_catalog_identity_resolved",
                    new JSONObject()
                            .put("provider_id", pid)
                            .put("episode_id", mapping.getLong("trakt_episode_id")));
        }
        if (active != null
                && !active.optBoolean("ended")
                && mapping != null
                && !PendingCatalog.unresolved(mapping)
                && !PendingCatalog.unresolved(active.getJSONObject("mapping"))
                && pid.equals(active.getJSONObject("mapping").optString("provider_id"))) {
            JSONObject old = active.getJSONObject("mapping");
            MediaTarget before = MediaTarget.mapping(old), after = MediaTarget.mapping(mapping);
            if (!before.type.equals(after.type) || before.id != after.id) {
                boolean correction =
                        "JioHotstar".equals(p.optString("app"))
                                && "episode".equals(before.type)
                                && "episode".equals(after.type)
                                && "exact_numbering_unique_show"
                                        .equals(old.optString("episode_match_method"))
                                && HotstarSeasonOrder.correctionMethod(mapping)
                                && title.equals(old.optString("cast_title"))
                                && title.equals(mapping.optString("cast_title"))
                                && Math.abs(duration - active.optDouble("duration")) <= 1
                                && Math.abs(duration - mapping.optDouble("duration")) <= 1
                                && "PLAYING".equals(state)
                                && !p.optBoolean("ad_break")
                                && time >= active.optDouble("last_seen")
                                && Math.abs(Store.now() - time) <= 30;
                previous = null;
                queue("pause");
                if (!correction) {
                    candidate = "";
                    count = 0;
                    store.review(p, "Changed catalog target needs verified identity correction");
                    return;
                }
                String key = "catalog_correction:" + active.getString("viewing") + "|" + after.id;
                boolean same = candidate.equals(key);
                if (same && time > catalogBoundaryAt && time - catalogBoundaryAt <= 30) count++;
                else {
                    candidate = key;
                    count = 1;
                }
                catalogBoundaryAt = time;
                if (count < 2) return;
                long oldId = before.id;
                active =
                        new JSONObject(active.toString())
                                .put("mapping", mapping)
                                .put("viewing", UUID.randomUUID().toString())
                                .put("last_action", JSONObject.NULL)
                                .put("seek_pending", false);
                store.put("resume:" + pid, active);
                store.event(
                        "catalog_target_corrected",
                        new JSONObject()
                                .put("provider_id", pid)
                                .put("old_episode_id", oldId)
                                .put("episode_id", after.id)
                                .put("method", "exact_title_season_order")
                                .put("history_written_for_old_target", false));
            }
        }
        if (active != null
                && mapping != null
                && !pid.equals(active.getJSONObject("mapping").optString("provider_id"))
                && HotstarAssetCatalog.sameViewing(active, p, mapping)) {
            store.put("resume:" + active.getJSONObject("mapping").getString("provider_id"), null);
            active.put("mapping", mapping);
            if (active.optBoolean("ended")) store.put("resume:" + pid, active);
            store.event(
                    "hotstar_identity_route_changed",
                    new JSONObject().put("episode_id", mapping.getLong("trakt_episode_id")));
        }
        confirm(pid + "|" + title + "|" + state.equals("IDLE"));
        if (active != null
                && !active.getJSONObject("mapping").getString("provider_id").equals(pid)) {
            if (count < 2) {
                previous = null;
                return;
            }
            if (mapping != null && AppleTVSource.confirmedHandoff(active, p, mapping)) {
                active.put("apple_seek_identity_pending", false)
                        .put(
                                "position",
                                Math.min(
                                        active.getDouble("position"),
                                        p.getJSONObject("apple_previous_boundary")
                                                .getDouble("position")));
                store.event(
                        "apple_signed_successor_end_confirmed",
                        new JSONObject().put("progress", progress()));
            }
            finish("item_changed");
            active = null;
        }
        if (active == null || active.optBoolean("ended")) {
            if (mapping == null || !state.equals("PLAYING") || count < 2) return;
            JSONObject prior = store.get("resume:" + pid);
            JSONObject completed =
                    prior != null && prior.optBoolean("completed")
                            ? prior
                            : active != null && active.optBoolean("completed") ? active : null;
            if (completed != null && !rewatchRestart(completed, p, previous)) {
                previous = p;
                return;
            }
            // Unfinished unique coverage survives breaks of any length; no 24-hour expiry.
            boolean resume =
                    prior != null
                            && !prior.optBoolean("completed")
                            && resumeCompatible(prior, mapping, duration, title);
            active =
                    resume
                            ? prior
                            : new JSONObject()
                                    .put("viewing", UUID.randomUUID().toString())
                                    .put("mapping", mapping)
                                    .put("duration", duration)
                                    .put("intervals", new JSONArray())
                                    .put("position", position)
                                    .put("started_at", time);
            active.put("mapping", mapping)
                    .put("ended", false)
                    .put("completed", false)
                    .put("last_action", JSONObject.NULL);
            previous = null;
            store.event(
                    resume ? "viewing_resumed" : "viewing_started",
                    new JSONObject()
                            .put("episode", mapping.optString("cast_title"))
                            .put("viewing", active.getString("viewing")));
        }
        if (!title.equals(active.getJSONObject("mapping").getString("cast_title"))
                || Math.abs(duration - active.getDouble("duration")) > 1) {
            previous = null;
            queue("pause");
            store.review(p, "Identity label or duration changed");
            return;
        }
        // PMS bookmarks arrive in coarse heartbeat steps rather than a live clock.
        // Use their bounded sampling tolerance only for the authenticated server source.
        boolean serverClock = "native_plex_bound_server_session".equals(p.optString("source"));
        double stableGap = serverClock ? 150 : 15,
                jitter = serverClock ? 12 : 2,
                seekThreshold = serverClock ? 25 : 8;
        boolean stableMovement = false,
                enteringMinimum =
                        previous != null
                                && !previous.optBoolean("progress_is_lower_bound")
                                && p.optBoolean("progress_is_lower_bound");
        if (enteringMinimum) active.put("seek_pending", false);
        if (previous != null
                && !enteringMinimum
                && (state.equals("PLAYING") || state.equals("PAUSED"))
                && previous.optString("session_id").equals(p.optString("session_id"))) {
            double elapsed = time - previous.optDouble("time"),
                    movement = position - previous.optDouble("position"),
                    expected =
                            "PLAYING".equals(previous.optString("state"))
                                    ? elapsed * Math.max(0, previous.optDouble("speed", 1))
                                    : 0;
            stableMovement =
                    elapsed > 0
                            && elapsed <= stableGap
                            && movement >= 0
                            && Math.abs(movement - expected) <= jitter;
            if (elapsed > 0
                    && elapsed <= stableGap
                    && Math.abs(movement - expected) > seekThreshold)
                active.put("seek_pending", true).put("seek_observed_at", time);
        }
        if (state.equals("PLAYING")
                && !p.optBoolean("progress_is_lower_bound")
                && "start".equals(active.optString("last_action"))
                && active.has("last_control_position")) {
            double projected =
                    active.optDouble("last_control_position")
                            + Math.max(0, time - active.optDouble("last_control_source_time"));
            if (Math.abs(position - projected) > seekThreshold
                    && !active.optBoolean("seek_pending"))
                active.put("seek_pending", true).put("seek_observed_at", time);
        }
        if (previous != null
                && "PLAYING".equals(previous.optString("state"))
                && !previous.optBoolean("progress_is_lower_bound")
                && !p.optBoolean("progress_is_lower_bound")) {
            double elapsed = time - previous.getDouble("time"),
                    movement = position - previous.getDouble("position");
            if (previous.optString("session_id").equals(p.optString("session_id"))
                    && elapsed > 0
                    && elapsed <= 15
                    && movement > 0
                    && movement <= elapsed * Math.max(previous.optDouble("speed", 1), 0) + 2) {
                JSONArray intervals = active.getJSONArray("intervals");
                intervals.put(
                        new JSONArray()
                                .put(Math.max(0, previous.getDouble("position")))
                                .put(Math.min(duration, position)));
                active.put("intervals", merge(intervals));
            }
        }
        boolean endpoint = pausedEndpoint(previous, p);
        boolean retainedSeek = active.optBoolean("now_playing_seek_retained");
        active.put("position", position)
                .put("source", p.optString("source"))
                .put("last_seen", time)
                .put("state", state)
                .put("progress_is_lower_bound", p.optBoolean("progress_is_lower_bound"));
        previous = p;
        if ("Apple TV".equals(p.optString("app"))
                && p.optJSONObject("apple_tv_metadata") != null
                && p.getJSONObject("apple_tv_metadata").optBoolean("account_event_bound"))
            active.put(
                    "last_apple_tv_metadata",
                    new JSONObject(p.getJSONObject("apple_tv_metadata").toString()));
        if (state.equals("PLAYING") || state.equals("PAUSED"))
            active.put("netflix_seek_identity_pending", false)
                    .put("apple_seek_identity_pending", false)
                    .put("now_playing_seek_retained", false);
        if (state.equals("PLAYING")) {
            if (retainedSeek) {
                active.put("last_action", JSONObject.NULL);
                queue("start");
                active.put("seek_pending", false);
                store.event(
                        "Apple TV".equals(p.optString("app"))
                                ? "apple_retained_seek_progress_refreshed"
                                : "netflix_retained_seek_progress_refreshed",
                        new JSONObject().put("progress", progress()));
            } else if (!"start".equals(active.optString("last_action"))) {
                queue("start");
                active.put("seek_pending", false);
            } else if (active.optBoolean("seek_pending")
                    && stableMovement
                    && time - active.optDouble("seek_observed_at") >= 5
                    && time - active.optDouble("last_control_source_time") >= 15) {
                active.put("last_action", JSONObject.NULL);
                queue("start");
                active.put("seek_pending", false);
                store.event(
                        "seek_progress_refreshed", new JSONObject().put("progress", progress()));
            }
        } else if (state.equals("PAUSED")) {
            if (endpoint) finish("natural_paused_endpoint");
            else queue("pause");
            active.put("seek_pending", false);
        } else if (state.equals("IDLE")
                && (count >= 2
                        || PrimeSource.confirmedFinished(p)
                        || HotstarSource.confirmedFinished(p)))
            finish("idle_" + p.optString("idle_reason"));
    }
}
