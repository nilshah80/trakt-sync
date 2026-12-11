package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Repair only one history ID proven to have been created by this worker's stop. */
final class HistoryCatalogRepair {
    interface Resolver {
        JSONObject resolve(JSONObject point) throws Exception;
    }

    final Store store;
    final Resolver resolver;
    final Writer.Gateway api;
    static final String KEY = "catalog_history_repair";

    HistoryCatalogRepair(Store s, Resolver r, Writer.Gateway a) {
        store = s;
        resolver = r;
        api = a;
    }

    void request(long id) throws Exception {
        JSONObject prior = store.get(KEY);
        if (prior != null && prior.optLong("source_stop_id") == id) return;
        if (prior != null
                && !"done".equals(prior.optString("phase"))
                && !"needs_review".equals(prior.optString("phase")))
            throw new IllegalArgumentException("History correction already pending");
        store.put(
                KEY,
                new JSONObject()
                        .put("source_stop_id", id)
                        .put("phase", "prepare")
                        .put("requested_at", Store.now())
                        .put("next_try", 0));
    }

    static double epoch(String value) {
        try {
            return java.time.Instant.parse(value).toEpochMilli() / 1000.0;
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    static boolean sameTime(String a, String b) {
        double x = epoch(a), y = epoch(b);
        return Double.isFinite(x) && Double.isFinite(y) && Math.floor(x / 60) == Math.floor(y / 60);
    }

    JSONArray history(long id) throws Exception {
        Http.Reply r = api.trakt("/users/me/history/episodes/" + id + "?limit=100", null, true);
        if (r.code != 200) throw new java.io.IOException("History verification unavailable");
        JSONArray rows = new JSONArray(r.body);
        MediaTarget target = new MediaTarget("episode", id);
        for (int i = 0; i < rows.length(); i++)
            if (!target.matches(rows.getJSONObject(i)))
                throw new SecurityException("History target conflict");
        return rows;
    }

    static JSONObject byId(JSONArray rows, long id) throws Exception {
        JSONObject found = null;
        for (int i = 0; i < rows.length(); i++)
            if (rows.getJSONObject(i).optLong("id") == id) {
                if (found != null) throw new SecurityException("Duplicate history ID");
                found = rows.getJSONObject(i);
            }
        return found;
    }

    static JSONObject atTime(JSONArray rows, String at) throws Exception {
        JSONObject found = null;
        for (int i = 0; i < rows.length(); i++)
            if (sameTime(rows.getJSONObject(i).optString("watched_at"), at)) {
                if (found != null) throw new SecurityException("Ambiguous corrected history");
                found = rows.getJSONObject(i);
            }
        return found;
    }

    JSONObject source(JSONObject job) throws Exception {
        JSONArray rows =
                store.rows("SELECT * FROM outbox WHERE id=?", "" + job.getLong("source_stop_id"));
        if (rows.length() != 1) throw new SecurityException("Owned completion unavailable");
        JSONObject stop = rows.getJSONObject(0),
                proof = new JSONObject(stop.optString("response", "{}"));
        if (!"stop".equals(stop.optString("action"))
                || !"sent".equals(stop.optString("status"))
                || !"episode".equals(stop.optString("media_type"))
                || (!Double.isFinite(stop.optDouble("progress"))
                        || stop.optDouble("progress") < Engine.WATCHED_PERCENT
                        || stop.optDouble("progress") > 100)
                || !proof.optBoolean("history_verified")
                || proof.optLong("history_id") <= 0
                || stop.isNull("baseline"))
            throw new SecurityException("Owned completion proof unavailable");
        JSONArray baseline = new JSONArray(stop.getString("baseline"));
        for (int i = 0; i < baseline.length(); i++)
            if (String.valueOf(proof.getLong("history_id")).equals(baseline.getString(i)))
                throw new SecurityException("History predates this worker write");
        return stop;
    }

    JSONObject viewing(JSONObject stop) throws Exception {
        JSONArray rows =
                store.rows("SELECT key,value FROM kv WHERE key LIKE 'resume:%' LIMIT 2000");
        JSONObject found = null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject candidate = new JSONObject(rows.getJSONObject(i).getString("value"));
            if (stop.getString("viewing").equals(candidate.optString("viewing"))) {
                if (found != null) throw new SecurityException("Ambiguous source viewing");
                found = candidate;
            }
        }
        if (found == null
                || !found.optBoolean("ended")
                || !found.optBoolean("completed")
                || !Double.isFinite(found.optDouble("duration"))
                || found.optDouble("duration") <= 0
                || found.optDouble("duration") > 86400
                || !Double.isFinite(found.optDouble("position"))
                || found.optDouble("position")
                        < found.optDouble("duration") * Engine.WATCHED_FRACTION
                || found.optDouble("position") > found.optDouble("duration") + 5)
            throw new SecurityException("Completed source viewing unavailable");
        return found;
    }

    void prepare(JSONObject job) throws Exception {
        JSONObject stop = source(job), view = viewing(stop), old = view.getJSONObject("mapping");
        long oldId = stop.getLong("media_id");
        if (old.optLong("trakt_episode_id") != oldId
                || old.optLong("show_trakt_id") <= 0
                || !old.optString("provider_show_id").matches("[0-9]{8,12}")
                || !old.optString("provider_id").matches("[0-9]{8,12}")
                || !"exact_numbering_unique_show".equals(old.optString("episode_match_method")))
            throw new SecurityException("Completion is outside numbering-correction scope");
        JSONObject point =
                new JSONObject()
                        .put("app", "JioHotstar")
                        .put("provider_id", old.getString("provider_id"))
                        .put("hotstar_show_id", old.getString("provider_show_id"))
                        .put("title", old.getString("cast_title"))
                        .put("duration", old.getDouble("duration"));
        JSONObject corrected = resolver.resolve(point);
        if (corrected == null)
            throw new java.io.IOException("Corrected catalog evidence unavailable");
        if (!"episode".equals(corrected.optString("media_type", "episode"))
                || corrected.optLong("trakt_movie_id") > 0
                || corrected.optInt("season") != old.optInt("season")
                || corrected.optInt("episode") != old.optInt("episode")
                || !Double.isFinite(corrected.optDouble("duration"))
                || !HotstarSeasonOrder.correctionMethod(corrected)
                || corrected.optLong("trakt_episode_id") <= 0
                || corrected.optLong("trakt_episode_id") == oldId
                || !old.getString("provider_id").equals(corrected.optString("provider_id"))
                || !old.getString("provider_show_id")
                        .equals(corrected.optString("provider_show_id"))
                || old.optLong("show_trakt_id") != corrected.optLong("show_trakt_id")
                || !old.getString("cast_title").equals(corrected.optString("cast_title"))
                || Math.abs(old.getDouble("duration") - corrected.optDouble("duration")) > 1)
            throw new SecurityException("Corrected catalog proof conflicts with source viewing");
        long wrong = new JSONObject(stop.getString("response")).getLong("history_id");
        JSONObject entry = byId(history(oldId), wrong);
        double watchedAt =
                stop.optInt("history_only") == 1
                        ? stop.optDouble("watched_at")
                        : stop.getDouble("created");
        if (entry == null
                || !Double.isFinite(watchedAt)
                || watchedAt <= 0
                || !Double.isFinite(epoch(entry.optString("watched_at")))
                || Math.abs(epoch(entry.getString("watched_at")) - watchedAt) > 120)
            throw new SecurityException("Exact owned history receipt unavailable");
        job.put("old_episode_id", oldId)
                .put("wrong_history_id", wrong)
                .put("corrected_episode_id", corrected.getLong("trakt_episode_id"))
                .put("corrected_mapping", corrected)
                .put("source_viewing", stop.getString("viewing"))
                .put("watched_at", entry.getString("watched_at"))
                .put("phase", "add_correct");
        store.put(KEY, job);
    }

    void add(JSONObject job) throws Exception {
        long id = job.getLong("corrected_episode_id");
        JSONArray rows = history(id);
        JSONObject existing = atTime(rows, job.getString("watched_at"));
        if (existing != null) {
            job.put("correct_history_id", existing.getLong("id")).put("phase", "remove_wrong");
            store.put(KEY, job);
            return;
        }
        for (int i = 0; i < rows.length(); i++) {
            double at = epoch(rows.getJSONObject(i).optString("watched_at"));
            if (Double.isFinite(at)
                    && at >= epoch(job.getString("watched_at"))
                    && at <= Store.now() + 60)
                throw new SecurityException(
                        "Recent correct history needs review before adding another play");
        }
        // Persist the uncertain-write stage before POST. A timeout is followed by
        // reads, never a blind repeat that could duplicate watched history.
        job.put("phase", "verify_correct").put("add_attempted_at", Store.now());
        store.put(KEY, job);
        JSONObject episode =
                new JSONObject()
                        .put("ids", new JSONObject().put("trakt", id))
                        .put("watched_at", job.getString("watched_at"));
        Http.Reply r =
                api.trakt(
                        "/sync/history",
                        new JSONObject().put("episodes", new JSONArray().put(episode)),
                        true);
        if (r.code != 201) throw new java.io.IOException("Corrected history write unconfirmed");
    }

    void verifyCorrect(JSONObject job) throws Exception {
        JSONObject entry =
                atTime(history(job.getLong("corrected_episode_id")), job.getString("watched_at"));
        if (entry == null) {
            if (Store.now() - job.getDouble("add_attempted_at") > 180)
                throw new SecurityException("Corrected write outcome needs review");
            throw new java.io.IOException("Corrected history not yet visible");
        }
        job.put("correct_history_id", entry.getLong("id")).put("phase", "remove_wrong");
        store.put(KEY, job);
    }

    void remove(JSONObject job) throws Exception {
        JSONObject old =
                byId(history(job.getLong("old_episode_id")), job.getLong("wrong_history_id"));
        if (old == null) {
            job.put("phase", "verify_removed");
            store.put(KEY, job);
            return;
        }
        if (!sameTime(old.getString("watched_at"), job.getString("watched_at")))
            throw new SecurityException("Owned history changed before correction");
        job.put("phase", "verify_removed");
        store.put(KEY, job);
        Http.Reply r =
                api.trakt(
                        "/sync/history/remove",
                        new JSONObject()
                                .put("ids", new JSONArray().put(job.getLong("wrong_history_id"))),
                        true);
        if (r.code != 200) throw new java.io.IOException("Owned history removal unconfirmed");
    }

    void finish(JSONObject job, Engine engine) throws Exception {
        if (byId(history(job.getLong("old_episode_id")), job.getLong("wrong_history_id")) != null)
            throw new SecurityException("Owned history removal needs review");
        JSONObject correct =
                byId(
                        history(job.getLong("corrected_episode_id")),
                        job.getLong("correct_history_id"));
        if (correct == null
                || !sameTime(correct.optString("watched_at"), job.getString("watched_at")))
            throw new SecurityException("Correct history proof disappeared");
        JSONObject stop = source(job),
                view = viewing(stop),
                m = job.getJSONObject("corrected_mapping"),
                proof = new JSONObject(stop.getString("response"));
        proof.put("history_verified", false)
                .put("wrong_history_removed", true)
                .put("corrected_history_verified", true)
                .put("correct_history_id", job.getLong("correct_history_id"))
                .put("correct_episode_id", job.getLong("corrected_episode_id"));
        view.put("mapping", m)
                .put(
                        "history_correction",
                        new JSONObject()
                                .put("old_history_id", job.getLong("wrong_history_id"))
                                .put("correct_history_id", job.getLong("correct_history_id")));
        engine.commit(
                () -> {
                    store.update(
                            stop.getLong("id"),
                            "history_corrected",
                            -1,
                            -1,
                            proof.toString(),
                            null);
                    store.put("resume:" + m.getString("provider_id"), view);
                    if (engine.active != null
                            && engine.active
                                    .optString("viewing")
                                    .equals(view.getString("viewing"))) {
                        engine.active = view;
                    }
                    job.put("phase", "done").put("completed_at", Store.now());
                    store.put(KEY, job);
                    store.event("catalog_history_correction_verified", job);
                });
    }

    void tick(Engine engine) throws Exception {
        JSONObject job = store.get(KEY);
        if (job == null
                || "done".equals(job.optString("phase"))
                || "needs_review".equals(job.optString("phase"))
                || Store.now() < job.optDouble("next_try")) return;
        try {
            if ("prepare".equals(job.optString("phase"))) prepare(job);
            else if ("add_correct".equals(job.optString("phase"))) add(job);
            else if ("verify_correct".equals(job.optString("phase"))) verifyCorrect(job);
            else if ("remove_wrong".equals(job.optString("phase"))) remove(job);
            else if ("verify_removed".equals(job.optString("phase"))) finish(job, engine);
        } catch (Exception error) {
            // A failed local transaction must resume its durable stage, not a
            // mutated in-memory "done"/"verify" stage that never committed.
            JSONObject persisted = store.get(KEY);
            if (persisted == null
                    || persisted.optLong("source_stop_id") != job.optLong("source_stop_id"))
                throw error;
            job = persisted;

            job.put(
                            "error_reason",
                            error instanceof SecurityException
                                            && error.getStackTrace().length > 0
                                            && HistoryCatalogRepair.class
                                                    .getName()
                                                    .equals(error.getStackTrace()[0].getClassName())
                                    ? error.getMessage()
                                    : error.getClass().getSimpleName())
                    .put(
                            "phase",
                            error instanceof SecurityException
                                    ? "needs_review"
                                    : job.optString("phase"))
                    .put("error_type", error.getClass().getSimpleName())
                    .put("next_try", Store.now() + 60);
            store.put(KEY, job);
        }
    }
}
