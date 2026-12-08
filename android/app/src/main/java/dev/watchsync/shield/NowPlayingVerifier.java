package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded readback of accepted starts; never creates watched history. */
final class NowPlayingVerifier {
    interface Gateway {
        Http.Reply watching() throws Exception;
    }

    static final String COMPLETION_RECHECK = "watching_completion_recheck";
    final Store store;
    final Gateway gateway;
    String viewing = "";
    JSONObject state;

    NowPlayingVerifier(Store store, Gateway gateway) {
        this.store = store;
        this.gateway = gateway;
    }

    static void reconciledCompletion(Store store, JSONObject stop) throws Exception {
        JSONObject active = store.get("active");
        if (active == null
                || active.optBoolean("ended")
                || active.optString("viewing").equals(stop.optString("viewing"))) return;
        JSONArray starts =
                store.rows(
                        "SELECT id,status FROM outbox WHERE viewing=? AND action='start' ORDER BY"
                            + " id DESC LIMIT 1",
                        active.getString("viewing"));
        if (starts.length() != 1 || !"sent".equals(starts.getJSONObject(0).optString("status")))
            return;
        store.put(
                COMPLETION_RECHECK,
                new JSONObject()
                        .put("viewing", active.getString("viewing"))
                        .put("start_id", starts.getJSONObject(0).getLong("id"))
                        .put("stop_id", stop.getLong("id")));
    }

    int readLimit() {
        return (state != null && state.optBoolean("completion_recheck_used") ? 6 : 4)
                + (state != null && state.optBoolean("missing_confirmation_reserved") ? 1 : 0);
    }

    void save() throws Exception {
        store.put("watching_check:" + viewing, state);
        store.put(
                "now_playing_verification_status",
                new JSONObject(state.toString())
                        .put("viewing", viewing)
                        .put("maximum_repairs_per_viewing", 2)
                        .put("maximum_reads_per_start", readLimit()));
    }

    void suspend() throws Exception {
        if (state != null && (state.optInt("misses") > 0 || state.has("repair_source_time"))) {
            state.remove("repair_source_time");
            state.put("misses", 0).put("phase", "suspended");
            save();
        }
    }

    boolean tick(Engine engine, String phase, boolean enabled) throws Exception {
        return tick(engine, phase, enabled, Store.now());
    }

    boolean tick(Engine engine, String phase, boolean enabled, double now) throws Exception {
        JSONObject active = engine.active;
        if (!NowPlayingLease.eligible(active, phase, enabled, now)) {
            suspend();
            return false;
        }
        String current = active.getString("viewing");
        if (!current.equals(viewing)) {
            viewing = current;
            state = store.get("watching_check:" + viewing);
        }
        JSONArray sent =
                store.rows(
                        "SELECT id,created,response,status FROM outbox WHERE viewing=? AND"
                            + " action='start' ORDER BY id DESC LIMIT 1",
                        viewing);
        if (sent.length() != 1 || !"sent".equals(sent.getJSONObject(0).optString("status")))
            return false;
        JSONObject start = sent.getJSONObject(0);
        long startId = start.getLong("id");
        double accepted = start.getDouble("created");
        try {
            double at = new JSONObject(start.optString("response", "{}")).optDouble("accepted_at");
            if (Double.isFinite(at) && at > 0) accepted = at;
        } catch (Exception ignored) {
        }
        if (!Double.isFinite(accepted) || accepted > now + 2) return false;
        if (state == null || state.optLong("start_id") != startId) {
            int repairs = state == null ? 0 : state.optInt("repairs");
            state =
                    new JSONObject()
                            .put("start_id", startId)
                            .put("accepted_at", accepted)
                            .put("reads", 0)
                            .put("matches", 0)
                            .put("misses", 0)
                            .put("repairs", repairs)
                            .put("next_at", accepted + 15)
                            .put("phase", "waiting_for_confirmation");
            save();
        }
        JSONObject completion = store.get(COMPLETION_RECHECK);
        if (completion != null) {
            try {
                engine.commit(
                        () -> {
                            if (current.equals(completion.optString("viewing"))
                                    && startId == completion.optLong("start_id")
                                    && state.optBoolean("complete")
                                    && "confirmed".equals(state.optString("phase"))
                                    && !state.optBoolean("completion_recheck_used")) {
                                // An older timed-out stop may settle after this start's checks.
                                // Allow one bounded recheck; the existing two-GET/fresh-local
                                // proof and per-viewing repair budget still own any new start.
                                state.put("completion_recheck_used", true)
                                        .put("complete", false)
                                        .put("matches", 0)
                                        .put("misses", 0)
                                        .put("next_at", now + 15)
                                        .put("phase", "waiting_after_reconciled_completion")
                                        .put("completion_stop_id", completion.getLong("stop_id"));
                                save();
                            }
                            store.put(COMPLETION_RECHECK, null);
                        });
            } catch (Exception failure) {
                state = store.get("watching_check:" + viewing);
                throw failure;
            }
        }
        int baseLimit = state.optBoolean("completion_recheck_used") ? 6 : 4;
        if (!state.optBoolean("missing_confirmation_reserved")
                && state.optInt("reads") == baseLimit
                && state.optInt("misses") == 1
                && state.has("missing_source_time")
                && ("missing_waiting_for_second_read".equals(state.optString("phase"))
                        || "verification_budget_exhausted".equals(state.optString("phase")))) {
            // The last ordinary GET can discover absence. Reserve exactly one
            // confirmation, including for an exhausted checkpoint from an older worker.
            state.put("missing_confirmation_reserved", true)
                    .put("complete", false)
                    .put("phase", "missing_waiting_for_second_read");
            save();
        }
        if (state.optBoolean("complete")) return false;
        if (state.has("repair_source_time")) {
            // A new local observation must still be playing AFTER both GETs.
            // A stop/pause during network I/O is consumed before this can queue.
            double checked = state.optDouble("checked_at"),
                    observed = state.optDouble("repair_source_time");
            if (now - checked > 30) {
                state.remove("repair_source_time");
                state.put("misses", 0)
                        .put("next_at", now + 15)
                        .put("phase", "missing_confirmation_expired");
                save();
                return false;
            }
            if (active.optDouble("last_seen") <= observed) return false;
            try {
                engine.commit(
                        () -> {
                            active.put("last_action", JSONObject.NULL);
                            engine.queue("start");
                            state.remove("repair_source_time");
                            state.put("repairs", state.optInt("repairs") + 1)
                                    .put("complete", true)
                                    .put("phase", "repair_queued");
                            save();
                            store.event(
                                    "now_playing_missing_repair_queued",
                                    MediaTarget.mapping(active.getJSONObject("mapping"))
                                            .proof(
                                                    new JSONObject()
                                                            .put("progress", engine.progress())
                                                            .put("accepted_start_id", startId)
                                                            .put("missing_readbacks", 2)));
                        });
            } catch (Exception failure) {
                state = store.get("watching_check:" + viewing);
                throw failure;
            }
            return true;
        }
        if (now < state.optDouble("next_at")
                || state.optInt("misses") > 0
                        && active.optDouble("last_seen") <= state.optDouble("missing_source_time"))
            return false;
        if (state.optInt("reads") >= readLimit()) {
            state.put("phase", "verification_budget_exhausted").put("complete", true);
            save();
            return false;
        }
        state.put("reads", state.optInt("reads") + 1).put("checked_at", now);
        Http.Reply reply;
        try {
            reply = gateway.watching();
        } catch (Exception e) {
            failed(now, 0, 60);
            return false;
        }
        state.put("http_status", reply.code);
        MediaTarget target = MediaTarget.mapping(active.getJSONObject("mapping"));
        if (reply.code == 200) {
            JSONObject body;
            try {
                body = reply.object();
                if (!MediaTarget.known(body)) throw new IllegalArgumentException();
            } catch (Exception e) {
                failed(now, 200, 60);
                return false;
            }
            if (!target.matches(body)) {
                state.put("phase", "another_item_is_watching")
                        .put("complete", true)
                        .put("misses", 0);
                save();
                return false;
            }
            int matches = state.optInt("matches") + 1;
            state.remove("missing_source_time");
            state.put("matches", matches)
                    .put("misses", 0)
                    .put("phase", matches >= 2 ? "confirmed" : "confirmed_waiting_for_settle_check")
                    .put("complete", matches >= 2)
                    .put("next_at", Math.max(now + 15, accepted + 120));
            save();
            return false;
        }
        if (reply.code == 204) {
            if (state.optInt("repairs") >= 2) {
                state.put("phase", "repair_budget_exhausted").put("complete", true);
                save();
                return false;
            }
            int misses = state.optInt("misses") + 1;
            state.put("misses", misses)
                    .put("missing_source_time", active.getDouble("last_seen"))
                    .put(
                            "phase",
                            misses >= 2
                                    ? "missing_confirmed_waiting_for_local_playback"
                                    : "missing_waiting_for_second_read")
                    .put("next_at", now + 15);
            if (misses >= 2) state.put("repair_source_time", active.getDouble("last_seen"));
            save();
            return false;
        }
        failed(now, reply.code, reply.retryAfter);
        return false;
    }

    void failed(double now, int code, int retry) throws Exception {
        int reads = state.optInt("reads");
        state.put("http_status", code)
                .put("misses", 0)
                .put(
                        "phase",
                        reads >= readLimit() ? "verification_budget_exhausted" : "read_failed")
                .put("complete", reads >= readLimit())
                .put(
                        "next_at",
                        now
                                + Math.max(
                                        code == 429 ? retry : 60,
                                        Math.min(300, 60 * Math.pow(2, reads - 1))));
        save();
    }
}
