package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONObject;

/** Verified Prime episode viewings may outlive a missing Trakt catalog entry. */
final class PendingCatalog {
    static final class Conflict extends Exception {
        Conflict(String message) {
            super(message);
        }
    }

    final Store store;
    final PrimeCatalog catalog;

    PendingCatalog(Store store, PrimeCatalog catalog) {
        this.store = store;
        this.catalog = catalog;
    }

    static String providerKey(String gti) {
        return "pending_prime_identity:" + gti;
    }

    static JSONObject provisional(JSONObject metadata) throws Exception {
        if (!"episode".equals(metadata.optString("media_type", "episode")))
            throw new IllegalArgumentException(
                    "Only canonical Prime TV episodes may await catalog");
        JSONObject p = new JSONObject();
        for (String field :
                new String[] {
                    "gti",
                    "season_gti",
                    "series_name",
                    "season_title",
                    "parent_series_title",
                    "season",
                    "episode",
                    "episode_name",
                    "duration",
                    "release_date",
                    "season_release_year",
                    "duration_source",
                    "provenance",
                    "media_type"
                }) if (metadata.has(field)) p.put(field, metadata.get(field));
        JSONObject m =
                new JSONObject()
                        .put("provider", "prime")
                        .put("media_type", "episode")
                        .put("provider_id", "prime:" + p.getString("gti"))
                        .put("prime_gti", p.getString("gti"))
                        .put("show", p.getString("series_name"))
                        .put("season", p.getInt("season"))
                        .put("episode", p.getInt("episode"))
                        .put("episode_name", p.getString("episode_name"))
                        .put(
                                "cast_title",
                                "S"
                                        + p.getInt("season")
                                        + " E"
                                        + p.getInt("episode")
                                        + " "
                                        + p.getString("episode_name"))
                        .put("duration", p.getDouble("duration"))
                        .put("prime_metadata", p)
                        .put("awaiting_catalog", true);
        if (!verified(m)) throw new IllegalArgumentException("Unverified pending Prime identity");
        return m;
    }

    static boolean unresolved(JSONObject m) {
        return m != null && m.optBoolean("awaiting_catalog");
    }

    static boolean sameMetadata(JSONObject a, JSONObject b) {
        if (!sameEpisode(a, b)
                || !PrimeCatalog.sameSeries(a, b)
                || a.optString("episode_name").trim().isEmpty()
                || !MediaNames.normalized(a.optString("episode_name"))
                        .equals(MediaNames.normalized(b.optString("episode_name")))) return false;
        return Double.isFinite(a.optDouble("duration"))
                && Double.isFinite(b.optDouble("duration"))
                && a.optDouble("duration") > 0
                && a.optDouble("duration") <= 86400
                && Math.abs(a.optDouble("duration") - b.optDouble("duration")) <= 1;
    }

    static boolean sameEpisode(JSONObject a, JSONObject b) {
        if (a == null
                || b == null
                || !"episode".equals(a.optString("media_type", "episode"))
                || !"episode".equals(b.optString("media_type", "episode"))) return false;
        for (String field : new String[] {"gti", "season_gti"})
            if (!PrimeCatalog.validGti(a.optString(field))
                    || !a.optString(field).equals(b.optString(field))) return false;
        return a.optInt("season") > 0
                && a.optInt("episode") > 0
                && a.optInt("season") == b.optInt("season")
                && a.optInt("episode") == b.optInt("episode");
    }

    static boolean verified(JSONObject m) {
        if (!unresolved(m)
                || !"prime".equals(m.optString("provider"))
                || !"episode".equals(m.optString("media_type"))
                || m.has("trakt_episode_id")
                || m.has("trakt_movie_id")) return false;
        JSONObject p = m.optJSONObject("prime_metadata");
        return sameMetadata(p, p)
                && m.optString("prime_gti").equals(p.optString("gti"))
                && m.optString("provider_id").equals("prime:" + p.optString("gti"))
                && m.optInt("season") == p.optInt("season")
                && m.optInt("episode") == p.optInt("episode")
                && MediaNames.normalized(m.optString("show"))
                        .equals(MediaNames.normalized(p.optString("series_name")))
                && MediaNames.normalized(m.optString("episode_name"))
                        .equals(MediaNames.normalized(p.optString("episode_name")))
                && m.optString("cast_title")
                        .equals(
                                "S"
                                        + p.optInt("season")
                                        + " E"
                                        + p.optInt("episode")
                                        + " "
                                        + p.optString("episode_name"))
                && Double.isFinite(m.optDouble("duration"))
                && Math.abs(m.optDouble("duration") - p.optDouble("duration")) <= 1;
    }

    static boolean compatible(JSONObject pending, JSONObject resolved) {
        return verified(pending)
                && resolved != null
                && "prime".equals(resolved.optString("provider"))
                && "episode".equals(resolved.optString("media_type", "episode"))
                && pending.optString("provider_id").equals(resolved.optString("provider_id"))
                && pending.optString("cast_title").equals(resolved.optString("cast_title"))
                && sameMetadata(
                        pending.optJSONObject("prime_metadata"),
                        resolved.optJSONObject("prime_metadata"))
                && (verified(resolved) || MediaTarget.available(resolved));
    }

    static JSONObject proof(JSONObject mapping, JSONObject fields) throws Exception {
        if (verified(mapping))
            return fields.put("provider_id", mapping.getString("provider_id"))
                    .put("awaiting_catalog", true);
        return MediaTarget.mapping(mapping).proof(fields);
    }

    static void completed(Store store, JSONObject active, boolean writesAllowed) throws Exception {
        JSONObject m = active.getJSONObject("mapping");
        double duration = active.optDouble("duration"), position = active.optDouble("position");
        if (!verified(m)
                || !active.optBoolean("ended")
                || !active.optBoolean("completed")
                || !Double.isFinite(position)
                || !Double.isFinite(duration)
                || duration <= 0
                || position < duration * Engine.WATCHED_FRACTION
                || position > duration + 3)
            throw new IllegalArgumentException("Pending completion lacks qualified end evidence");
        JSONObject value = new JSONObject().put("mapping", m);
        for (String field :
                new String[] {
                    "viewing",
                    "started_at",
                    "ended_at",
                    "end_reason",
                    "duration",
                    "position",
                    "coverage_percent"
                }) value.put(field, active.get(field));
        ContentValues v = new ContentValues();
        v.put("viewing", active.getString("viewing"));
        v.put("provider_id", m.getString("provider_id"));
        v.put("value", value.toString());
        v.put("next_try", Store.now() + 60);
        v.put("status", writesAllowed ? "pending" : "shadow");
        store.db.insertWithOnConflict(
                "catalog_completions",
                null,
                v,
                android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE);
        store.event(
                "completion_awaiting_catalog",
                new JSONObject()
                        .put("provider_id", m.getString("provider_id"))
                        .put("viewing", active.getString("viewing"))
                        .put("progress", 100 * position / duration));
    }

    void tick(Engine engine) throws Exception {
        tick(engine, Store.now());
    }

    void tick(Engine engine, double now) throws Exception {
        JSONObject writerBackoff = store.get("trakt_writer_backoff");
        if (writerBackoff != null && now < writerBackoff.optDouble("until")) return;
        JSONObject global = store.get("pending_catalog_cadence");
        if (global != null && now < global.optDouble("next_at")) return;
        JSONArray due =
                store.rows(
                        "SELECT * FROM catalog_completions WHERE status='pending' AND next_try<=?"
                            + " ORDER BY next_try,viewing LIMIT 1",
                        "" + now);
        if (due.length() == 0) return;
        JSONObject row = due.getJSONObject(0);
        store.put("pending_catalog_cadence", new JSONObject().put("next_at", now + 60));
        int attempts = row.optInt("attempts") + 1, retryAfter = 0;
        String viewing = row.getString("viewing");
        double next = now + Math.min(21600, 900 * Math.pow(2, Math.min(attempts - 1, 5)));
        // Reserve before network access; a crash cannot create a retry burst.
        store.db.execSQL(
                "UPDATE catalog_completions SET attempts=?,next_try=? WHERE viewing=?",
                new Object[] {attempts, next, viewing});
        Http.beginCatalog(6, 6000);
        try {
            JSONObject value;
            try {
                value = new JSONObject(row.getString("value"));
            } catch (org.json.JSONException invalid) {
                throw new Conflict("Malformed durable completion");
            }
            JSONObject old = value.optJSONObject("mapping");
            double ended = value.optDouble("ended_at"),
                    d = value.optDouble("duration"),
                    pos = value.optDouble("position");
            if (!verified(old)
                    || !viewing.equals(value.optString("viewing"))
                    || !row.optString("provider_id").equals(old.optString("provider_id"))
                    || !Double.isFinite(ended)
                    || ended <= 0
                    || ended > now + 5
                    || !Double.isFinite(value.optDouble("started_at"))
                    || value.optDouble("started_at") <= 0
                    || value.optDouble("started_at") > ended
                    || !Double.isFinite(d)
                    || d <= 0
                    || Math.abs(d - old.optDouble("duration")) > 1
                    || !Double.isFinite(pos)
                    || pos < d * Engine.WATCHED_FRACTION
                    || pos > d + 3) throw new Conflict("Invalid persisted catalog completion");
            JSONObject fresh = catalog.gateway.title(old.getString("prime_gti"));
            if ("movie".equals(fresh.optString("media_type")))
                throw new Conflict("Prime episode changed type");
            JSONObject current = provisional(fresh);
            if (!sameEpisode(old.getJSONObject("prime_metadata"), fresh))
                throw new Conflict("Prime episode identity changed while awaiting catalog");
            store.put(providerKey(old.getString("prime_gti")), current);
            JSONObject lookup =
                    new JSONObject()
                            .put("app", "Prime Video")
                            .put("state", "ENDED")
                            .put("prime_gti", old.getString("prime_gti"))
                            .put("provider_id", old.getString("provider_id"))
                            .put("duration", fresh.getDouble("duration"));
            JSONObject mapping = catalog.resolve(lookup);
            if (mapping == null || unresolved(mapping)) return;
            if (!MediaTarget.available(mapping)
                    || !"episode".equals(mapping.optString("media_type", "episode"))
                    || !sameEpisode(
                            old.getJSONObject("prime_metadata"),
                            mapping.optJSONObject("prime_metadata")))
                throw new Conflict("Resolved catalog completion target conflicts");
            engine.commit(
                    () -> {
                        JSONArray existing =
                                store.rows(
                                        "SELECT id FROM outbox WHERE viewing=? AND action='stop'",
                                        viewing);
                        if (existing.length() == 0) {
                            ContentValues item = new ContentValues();
                            item.put("viewing", viewing);
                            item.put("action", "stop");
                            MediaTarget.mapping(mapping).values(item);
                            item.put("progress", Math.min(100, 100 * pos / d));
                            item.put("created", Store.now());
                            item.put("watched_at", ended);
                            item.put("history_only", 1);
                            store.db.insertOrThrow("outbox", null, item);
                        }
                        store.db.execSQL(
                                "UPDATE catalog_completions SET status='queued' WHERE viewing=?",
                                new Object[] {viewing});
                        store.put(providerKey(old.getString("prime_gti")), null);
                        store.event(
                                "pending_catalog_completion_resolved",
                                MediaTarget.mapping(mapping)
                                        .proof(
                                                new JSONObject()
                                                        .put("viewing", viewing)
                                                        .put("watched_at", ended)
                                                        .put("history_only", true)));
                        if (engine.active != null
                                && engine.active.optBoolean("ended")
                                && viewing.equals(engine.active.optString("viewing"))
                                && verified(engine.active.optJSONObject("mapping"))) {
                            engine.active.put("mapping", mapping);
                            store.put("resume:" + mapping.getString("provider_id"), engine.active);
                        }
                        String resumeKey = "resume:" + mapping.getString("provider_id");
                        JSONObject savedResume = store.get(resumeKey);
                        if (savedResume != null
                                && savedResume.optBoolean("ended")
                                && viewing.equals(savedResume.optString("viewing"))
                                && verified(savedResume.optJSONObject("mapping")))
                            store.put(resumeKey, savedResume.put("mapping", mapping));
                    });
        } catch (Conflict conflict) {
            store.db.execSQL(
                    "UPDATE catalog_completions SET status='needs_review' WHERE viewing=?",
                    new Object[] {viewing});
            store.event(
                    "pending_catalog_conflict",
                    new JSONObject()
                            .put("viewing", viewing)
                            .put("error_type", conflict.getClass().getSimpleName()));
        } catch (Exception unavailable) {
            store.event(
                    "pending_catalog_retry",
                    new JSONObject()
                            .put("viewing", viewing)
                            .put("error_type", unavailable.getClass().getSimpleName()));
        } finally {
            retryAfter = Http.catalogRetryAfter();
            Http.endCatalog();
            if (retryAfter > 0) {
                store.db.execSQL(
                        "UPDATE catalog_completions SET next_try=MAX(next_try,?) WHERE viewing=?"
                            + " AND status='pending'",
                        new Object[] {now + retryAfter, viewing});
                store.put(
                        "pending_catalog_cadence",
                        new JSONObject().put("next_at", Math.max(now + 60, now + retryAfter)));
            }
        }
    }

    static JSONObject status(Store store) throws Exception {
        JSONObject value = new JSONObject();
        JSONArray rows =
                store.rows(
                        "SELECT status,count(*) AS count,min(next_try) AS next_try FROM"
                            + " catalog_completions GROUP BY status");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            value.put(row.getString("status"), row.getInt("count"));
            if ("pending".equals(row.getString("status")))
                value.put("next_retry_at", row.optDouble("next_try"));
        }
        return value;
    }

    static void deliveryResult(Store store, JSONObject item, boolean verified) throws Exception {
        if (item.optInt("history_only") != 1) return;
        if (verified)
            store.db.delete(
                    "catalog_completions", "viewing=?", new String[] {item.getString("viewing")});
        else
            store.db.execSQL(
                    "UPDATE catalog_completions SET status='needs_review' WHERE viewing=?",
                    new Object[] {item.getString("viewing")});
    }
}
