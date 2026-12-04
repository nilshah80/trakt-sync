package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Refresh a short server-side watching lease without changing actual progress/history. */
final class NowPlayingLease {
    interface Gateway {
        Http.Reply get(String path, boolean authenticated) throws Exception;
    }

    final Store store;
    final Gateway gateway;
    String viewing = "";
    double retryAt, lastReport;

    NowPlayingLease(Store s, Gateway g) {
        store = s;
        gateway = g;
    }

    static boolean eligible(JSONObject active, String phase, boolean enabled, double now) {
        if (!enabled
                || active == null
                || !MediaTarget.available(active.optJSONObject("mapping"))
                || active.optBoolean("ended")
                || !"playing".equals(phase)
                || !"PLAYING".equals(active.optString("state"))
                || !"start".equals(active.optString("last_action"))
                || active.optBoolean("seek_pending")
                || active.optBoolean("netflix_seek_identity_pending")
                || active.optBoolean("apple_seek_identity_pending")
                || active.optBoolean("now_playing_seek_retained")) return false;
        double age = now - active.optDouble("last_seen"),
                duration = active.optDouble("duration"),
                position = active.optDouble("position");
        return Double.isFinite(age)
                && age >= -2
                // PMS safety snapshots are deliberately 60 seconds apart. This
                // permits a start-only lease renewal, never synthetic completion
                // or additional coverage from an extrapolated clock.
                && age
                        <= ("native_plex_bound_server_session".equals(active.optString("source"))
                                ? 75
                                : 15)
                && Double.isFinite(duration)
                && duration > 0
                && Double.isFinite(position)
                && position >= 0
                && position < duration;
    }

    static boolean mismatch(double actual, double server) {
        return Double.isFinite(actual)
                && Double.isFinite(server)
                && server > 0
                && actual > server + Math.max(30, server * .05);
    }

    static double dueAt(double accepted, double progress, double runtime) {
        if (!Double.isFinite(accepted)
                || !Double.isFinite(progress)
                || !Double.isFinite(runtime)
                || progress < 0
                || progress >= 100
                || runtime <= 0) return Double.POSITIVE_INFINITY;
        double remaining = runtime * (1 - progress / 100);
        if (remaining <= 15) return Double.POSITIVE_INFINITY;
        return accepted + Math.max(15, remaining - Math.min(60, Math.max(5, remaining * .15)));
    }

    static boolean mayRefresh(Http.Reply watching, MediaTarget target) throws Exception {
        return watching.code == 204 || watching.code == 200 && target.matches(watching.object());
    }

    double runtime(JSONObject mapping, double now) throws Exception {
        MediaTarget target = MediaTarget.mapping(mapping);
        boolean movie = "movie".equals(target.type);
        String key = "trakt_runtime:" + (movie ? "movie:" : "") + target.id;
        JSONObject cached = store.get(key);
        if (cached != null
                && now - cached.optDouble("at") >= 0
                && now - cached.optDouble("at") < 86400
                && cached.optDouble("seconds") > 0) return cached.getDouble("seconds");
        Http.Reply reply =
                gateway.get(
                        movie
                                ? "/movies/" + target.id + "?extended=full"
                                : EpisodeCoordinates.path(mapping) + "?extended=full",
                        false);
        if (reply.code != 200) {
            if (reply.code == 429) retryAt = now + reply.retryAfter;
            throw new IllegalStateException("Runtime catalog HTTP " + reply.code);
        }
        JSONObject ep = reply.object();
        double seconds = ep.optDouble("runtime", 0) * 60;
        if (ep.optJSONObject("ids") == null
                || ep.getJSONObject("ids").optLong("trakt") != target.id
                || (movie
                        ? !MovieMatch.matches(mapping, ep)
                        : !EpisodeCoordinates.matches(mapping, ep))
                || !Double.isFinite(seconds)
                || seconds <= 0
                || seconds > 86400)
            throw new IllegalArgumentException("Runtime catalog identity unavailable");
        store.put(key, new JSONObject().put("at", now).put("seconds", seconds));
        return seconds;
    }

    void report(String phase, double actual, double runtime, double due, int count, double now)
            throws Exception {
        if (now - lastReport < 30 && !phase.equals("refresh_queued")) return;
        lastReport = now;
        JSONObject s =
                new JSONObject()
                        .put("phase", phase)
                        .put("at", now)
                        .put("actual_duration_seconds", actual)
                        .put("trakt_runtime_seconds", runtime)
                        .put("refreshes_this_viewing", count)
                        .put("maximum_refreshes_per_viewing", 20)
                        .put("minimum_refresh_interval_seconds", 15);
        if (Double.isFinite(due)) s.put("next_due_at", due);
        store.put("now_playing_lease_status", s);
    }

    boolean tick(Engine engine, String phase, boolean enabled) throws Exception {
        JSONObject active = engine.active;
        double now = Store.now();
        if (!eligible(active, phase, enabled, now)) return false;
        String current = active.getString("viewing");
        if (!current.equals(viewing)) {
            viewing = current;
            retryAt = 0;
            lastReport = 0;
        }
        if (now < retryAt) return false;
        if (store.rows(
                                "SELECT id FROM outbox WHERE viewing=? AND action='start' AND"
                                        + " status IN ('pending','sending') LIMIT 1",
                                viewing)
                        .length()
                > 0) return false;
        JSONArray sent =
                store.rows(
                        "SELECT created,progress,response FROM outbox WHERE viewing=? AND"
                                + " action='start' AND status='sent' ORDER BY id DESC LIMIT 1",
                        viewing);
        if (sent.length() != 1) return false;
        JSONObject start = sent.getJSONObject(0), budget = store.get("lease_budget:" + viewing);
        int count = budget == null ? 0 : budget.optInt("refreshes");
        double actual = active.getDouble("duration"), runtime;
        try {
            runtime = runtime(active.getJSONObject("mapping"), now);
        } catch (Exception e) {
            retryAt = Math.max(retryAt, now + 900);
            report("runtime_unavailable", actual, 0, retryAt, count, now);
            return false;
        }
        if (!mismatch(actual, runtime) && !active.optBoolean("progress_is_lower_bound")) {
            report("runtime_matches", actual, runtime, Double.POSITIVE_INFINITY, count, now);
            return false;
        }
        double accepted = start.getDouble("created");
        try {
            accepted =
                    new JSONObject(start.optString("response", "{}"))
                            .optDouble("accepted_at", accepted);
        } catch (Exception ignored) {
        }
        double due = dueAt(accepted, start.getDouble("progress"), runtime);
        if (count >= 20) {
            report("refresh_budget_exhausted", actual, runtime, due, count, now);
            return false;
        }
        if (now < due || now < accepted + 15 || !Double.isFinite(due)) {
            report("waiting_for_expiry", actual, runtime, due, count, now);
            return false;
        }
        Http.Reply watching;
        try {
            watching = gateway.get("/users/me/watching", true);
        } catch (Exception e) {
            retryAt = now + 60;
            report("watching_read_failed", actual, runtime, retryAt, count, now);
            return false;
        }
        boolean may = false;
        try {
            may = mayRefresh(watching, MediaTarget.mapping(active.getJSONObject("mapping")));
        } catch (Exception ignored) {
        }
        if (!may) {
            retryAt = now + Math.max(60, watching.code == 429 ? watching.retryAfter : 60);
            report(
                    watching.code == 200 ? "another_item_is_watching" : "watching_read_failed",
                    actual,
                    runtime,
                    retryAt,
                    count,
                    now);
            return false;
        }
        if (!eligible(active, phase, enabled, Store.now())) return false;
        // The same control queue/writer owns this write; never send a stop or alter duration.
        engine.commit(
                () -> {
                    active.put("last_action", JSONObject.NULL);
                    engine.queue("start");
                    store.put(
                            "lease_budget:" + viewing,
                            new JSONObject().put("refreshes", count + 1));
                });
        store.event(
                "now_playing_runtime_refresh_queued",
                MediaTarget.mapping(active.getJSONObject("mapping"))
                        .proof(
                                new JSONObject()
                                        .put("progress", engine.progress())
                                        .put("actual_duration", actual)
                                        .put("trakt_runtime", runtime)));
        report("refresh_queued", actual, runtime, Double.POSITIVE_INFINITY, count + 1, now);
        return true;
    }
}
