package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;

final class Writer {
    interface Gateway {
        Http.Reply trakt(String path, JSONObject payload, boolean authenticated) throws Exception;
    }

    final Store store;
    final Vault vault;
    final Gateway http;

    Writer(Store store, Vault vault, Http http) {
        this(
                store,
                vault,
                (path, payload, authenticated) -> http.trakt(path, payload, authenticated));
    }

    Writer(Store store, Vault vault, Gateway http) {
        this.store = store;
        this.vault = vault;
        this.http = http;
    }

    JSONArray history(MediaTarget target) throws Exception {
        Http.Reply r = http.trakt(target.historyPath(), null, true);
        if (r.code != 200) throw new IllegalStateException("History readback HTTP " + r.code);
        JSONArray rows = new JSONArray(r.body);
        for (int i = 0; i < rows.length(); i++)
            if (!target.matches(rows.getJSONObject(i)))
                throw new IllegalArgumentException("History target mismatch");
        return rows;
    }

    JSONArray ids(JSONArray rows) throws Exception {
        JSONArray ids = new JSONArray();
        for (int i = 0; i < rows.length(); i++) ids.put("" + rows.getJSONObject(i).getLong("id"));
        return ids;
    }

    static boolean sameWatchedAt(JSONObject item, JSONObject row) {
        if (item.optInt("history_only") != 1) return true;
        double expected = item.optDouble("watched_at");
        try {
            double actual =
                    java.time.Instant.parse(row.getString("watched_at")).toEpochMilli() / 1000.0;
            // History may normalize an explicitly supplied watch time to its minute.
            return Double.isFinite(expected)
                    && expected > 0
                    && Math.floor(expected / 60) == Math.floor(actual / 60);
        } catch (Exception invalid) {
            return false;
        }
    }

    static boolean targetCleared(MediaTarget target, Http.Reply watching) throws Exception {
        if (watching.code == 204) return true;
        if (watching.code != 200) return false;
        JSONObject body = watching.object();
        return MediaTarget.known(body) && !target.matches(body);
    }

    static boolean knownWatching(Http.Reply watching) throws Exception {
        return watching.code == 204 || watching.code == 200 && MediaTarget.known(watching.object());
    }

    void deferWatching(JSONObject item, Http.Reply reply) throws Exception {
        double retry = Store.now() + Math.max(60, reply == null ? 60 : reply.retryAfter);
        store.db.beginTransaction();
        try {
            store.update(
                    item.getLong("id"),
                    "pending",
                    -1,
                    retry,
                    "Remote watching state unavailable",
                    null);
            if (reply != null && reply.code == 429)
                store.put("trakt_writer_backoff", new JSONObject().put("until", retry));
            store.db.setTransactionSuccessful();
        } finally {
            store.db.endTransaction();
        }
    }

    boolean reconcileEarlyPause(JSONObject item) throws Exception {
        double progress = item.getDouble("progress");
        if (!Double.isFinite(progress) || progress < 0 || progress > 100) return false;
        Http.Reply watching = http.trakt("/users/me/watching", null, true);
        if (!"pause".equals(item.getString("action"))
                || !targetCleared(MediaTarget.item(item), watching)) return false;
        JSONObject proof =
                new JSONObject()
                        .put("http_status", 422)
                        .put("pause_target_absent_from_now_playing", true)
                        .put("progress", item.getDouble("progress"));
        store.update(item.getLong("id"), "pause_verified_cleared", -1, -1, proof.toString(), null);
        store.event("early_pause_verified_cleared", proof);
        return true;
    }

    void reconcile(JSONObject item) throws Exception {
        long id = item.getLong("id");
        String baseline = item.optString("baseline");
        if (baseline.isEmpty() || baseline.equals("null")) {
            store.update(id, "needs_review", -1, -1, "Missing pre-write baseline", null);
            return;
        }
        MediaTarget target = MediaTarget.item(item);
        HashSet<String> old = new HashSet<>();
        JSONArray original = new JSONArray(baseline);
        for (int i = 0; i < original.length(); i++) old.add(original.getString(i));
        JSONArray current = history(target), fresh = new JSONArray();
        for (int i = 0; i < current.length(); i++)
            if (!old.contains("" + current.getJSONObject(i).getLong("id"))
                    && sameWatchedAt(item, current.getJSONObject(i)))
                fresh.put(current.getJSONObject(i));
        if (fresh.length() == 1) {
            JSONObject proof =
                    target.proof(
                            new JSONObject()
                                    .put("history_id", fresh.getJSONObject(0).getLong("id"))
                                    .put("reconciled", true)
                                    .put("history_verified", true));
            store.db.beginTransaction();
            try {
                store.update(id, "sent", -1, -1, proof.toString(), null);
                PendingCatalog.deliveryResult(store, item, true);
                NowPlayingVerifier.reconciledCompletion(store, item);
                store.event("history_reconciled", proof);
                store.db.setTransactionSuccessful();
            } finally {
                store.db.endTransaction();
            }
        } else if (Store.now() - item.getDouble("created") > 120) {
            store.db.beginTransaction();
            try {
                store.update(
                        id, "needs_review", -1, -1, "Ambiguous stop outcome; not retried", null);
                PendingCatalog.deliveryResult(store, item, false);
                store.db.setTransactionSuccessful();
            } finally {
                store.db.endTransaction();
            }
        }
    }

    void tick() throws Exception {
        if (!vault.execute()) {
            store.db.execSQL("UPDATE outbox SET status='shadow' WHERE status='pending'");
            return;
        }
        JSONObject backoff = store.get("trakt_writer_backoff");
        if (backoff != null && Store.now() < backoff.optDouble("until")) return;
        JSONArray early =
                store.rows(
                        "SELECT * FROM outbox WHERE action='pause' AND progress>=0 AND"
                            + " progress<=100 AND status='needs_review' AND response='HTTP 422 or"
                            + " response identity/action mismatch' AND next_try<=? ORDER BY"
                            + " next_try,id LIMIT 1",
                        "" + Store.now());
        for (int i = 0; i < early.length(); i++) {
            JSONObject item = early.getJSONObject(i);
            try {
                reconcileEarlyPause(item);
            } catch (Exception ignored) {
            }
            store.update(item.getLong("id"), null, -1, Store.now() + 300, null, null);
        }
        JSONArray uncertain =
                store.rows(
                        "SELECT * FROM outbox WHERE status='uncertain' AND next_try<=?"
                                + " ORDER BY next_try,id LIMIT 1",
                        "" + Store.now());
        for (int i = 0; i < uncertain.length(); i++) {
            JSONObject item = uncertain.getJSONObject(i);
            try {
                reconcile(item);
            } catch (Exception ignored) {
            }
            store.update(item.getLong("id"), null, -1, Store.now() + 60, null, null);
        }
        JSONArray items =
                store.rows(
                        "SELECT * FROM outbox WHERE status='pending' AND next_try<=? ORDER BY id"
                                + " LIMIT 2",
                        "" + Store.now());
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            long id = item.getLong("id");
            MediaTarget target = MediaTarget.item(item);
            String action = item.getString("action");
            if (action.equals("pause")) {
                try {
                    Http.Reply watching = http.trakt("/users/me/watching", null, true);
                    if (!knownWatching(watching)) {
                        deferWatching(item, watching);
                        if (watching.code == 401 || watching.code == 429) return;
                        continue;
                    }
                    if (targetCleared(target, watching)) {
                        store.update(
                                id,
                                "pause_verified_cleared",
                                -1,
                                -1,
                                "Target already absent from Now Playing",
                                null);
                        continue;
                    }
                } catch (Exception unavailable) {
                    deferWatching(item, null);
                    if (unavailable instanceof Http.AuthorizationUnavailable) return;
                    continue;
                }
            }
            JSONArray fresh = store.rows("SELECT status FROM outbox WHERE id=?", "" + id);
            if (!fresh.getJSONObject(0).getString("status").equals("pending")) continue;
            if (action.equals("stop") && item.isNull("baseline")) {
                try {
                    JSONArray prior = history(target);
                    if (item.optInt("history_only") == 1) {
                        JSONArray matching = new JSONArray();
                        for (int j = 0; j < prior.length(); j++)
                            if (sameWatchedAt(item, prior.getJSONObject(j)))
                                matching.put(prior.getJSONObject(j));
                        if (matching.length() > 0) {
                            JSONObject proof =
                                    target.proof(
                                            new JSONObject()
                                                    .put("history_verified", matching.length() == 1)
                                                    .put("reconciled", true)
                                                    .put("existing_completion", true));
                            if (matching.length() == 1)
                                proof.put("history_id", matching.getJSONObject(0).getLong("id"));
                            store.db.beginTransaction();
                            try {
                                store.update(
                                        id,
                                        matching.length() == 1 ? "sent" : "needs_review",
                                        -1,
                                        -1,
                                        proof.toString(),
                                        null);
                                PendingCatalog.deliveryResult(store, item, matching.length() == 1);
                                store.db.setTransactionSuccessful();
                            } finally {
                                store.db.endTransaction();
                            }
                            continue;
                        }
                    }
                    String baseline = ids(prior).toString();
                    store.update(id, null, -1, -1, null, baseline);
                    item.put("baseline", baseline);
                } catch (Exception e) {
                    store.update(id, null, -1, Store.now() + 60, null, null);
                    continue;
                }
            }
            int attempts = item.optInt("attempts") + 1;
            boolean historyOnly = action.equals("stop") && item.optInt("history_only") == 1;
            if (action.equals("stop") && !historyOnly) {
                try {
                    Http.Reply remote = http.trakt("/users/me/watching", null, true);
                    if (!knownWatching(remote)) {
                        deferWatching(item, remote);
                        if (remote.code == 401 || remote.code == 429) return;
                        continue;
                    }
                    historyOnly = remote.code == 200 && targetCleared(target, remote);
                } catch (Exception unavailable) {
                    deferWatching(item, null);
                    if (unavailable instanceof Http.AuthorizationUnavailable) return;
                    continue;
                }
            }
            if (action.equals("stop")) {
                // Any offline completion may have waited for hours. Start its
                // acknowledgement window at submission, preserving its end time
                // and the delivery route for crash recovery/history matching.
                double submitted = Store.now();
                double watchedAt = item.optDouble("watched_at", item.getDouble("created"));
                store.db.execSQL(
                        "UPDATE outbox SET status='sending',attempts=?,created=?,watched_at=?,"
                                + "history_only=? WHERE id=?",
                        new Object[] {attempts, submitted, watchedAt, historyOnly ? 1 : 0, id});
                item.put("created", submitted)
                        .put("watched_at", watchedAt)
                        .put("history_only", historyOnly ? 1 : 0);
            } else store.update(id, "sending", attempts, -1, null, null);
            JSONObject payload = target.payload(item.getDouble("progress"));
            if (historyOnly) {
                java.text.SimpleDateFormat format =
                        new java.text.SimpleDateFormat(
                                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US);
                format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                JSONObject entry =
                        target.reference()
                                .put(
                                        "watched_at",
                                        format.format(
                                                new java.util.Date(
                                                        (long)
                                                                (item.optDouble(
                                                                                "watched_at",
                                                                                item.getDouble(
                                                                                        "created"))
                                                                        * 1000))));
                payload = new JSONObject().put(target.plural(), new JSONArray().put(entry));
            }
            Http.Reply reply;
            try {
                reply =
                        http.trakt(
                                historyOnly ? "/sync/history" : "/scrobble/" + action,
                                payload,
                                true);
            } catch (Exception e) {
                store.update(
                        id,
                        action.equals("stop") && !(e instanceof Http.AuthorizationUnavailable)
                                ? "uncertain"
                                : "pending",
                        -1,
                        Store.now() + 60,
                        e.getClass().getSimpleName(),
                        null);
                if (e instanceof Http.AuthorizationUnavailable) return;
                continue;
            }
            JSONObject result;
            try {
                result = reply.object();
            } catch (Exception ignored) {
                result = new JSONObject();
            }
            if (historyOnly && (reply.code == 200 || reply.code == 201)) {
                JSONObject missing = result.optJSONObject("not_found"),
                        added = result.optJSONObject("added");
                JSONArray rejected = missing == null ? null : missing.optJSONArray(target.plural());
                JSONObject rejectedItem =
                        rejected != null && rejected.length() == 1
                                ? rejected.optJSONObject(0)
                                : null;
                if (added != null
                        && added.optInt(target.plural(), -1) == 0
                        && rejectedItem != null
                        && rejectedItem.optJSONObject("ids") != null
                        && rejectedItem.getJSONObject("ids").optLong("trakt") == target.id) {
                    store.db.execSQL(
                            "UPDATE outbox SET status='pending',next_try=?,baseline=NULL,response=?"
                                    + " WHERE id=?",
                            new Object[] {
                                Store.now() + 900,
                                "Canonical target not yet writable in history",
                                id
                            });
                    continue;
                }
                store.update(
                        id,
                        "uncertain",
                        -1,
                        Store.now() + 60,
                        "History-only completion preserves another player's Now Playing",
                        null);
                try {
                    reconcile(item);
                } catch (Exception ignored) {
                }
                continue;
            }
            String expected = action.equals("stop") ? "scrobble" : action;
            if (reply.code == 422 && action.equals("pause")) {
                // Keep the true percentage. Verify the requested paused state by GET;
                // never inflate progress or retry a write just to suppress HTTP 422.
                try {
                    if (reconcileEarlyPause(item)) continue;
                } catch (Exception ignored) {
                }
            }
            if (reply.code == 201
                    && expected.equals(result.optString("action"))
                    && target.matches(result)) {
                JSONObject proof =
                        target.proof(
                                new JSONObject()
                                        .put("action", expected)
                                        .put("history_id", result.optLong("id"))
                                        .put("progress", item.getDouble("progress")));
                if (action.equals("start")) proof.put("accepted_at", Store.now());
                store.update(
                        id,
                        action.equals("stop") ? "uncertain" : "sent",
                        -1,
                        action.equals("stop") ? Store.now() + 60 : -1,
                        proof.toString(),
                        null);
                if (action.equals("stop")) {
                    boolean verified = false;
                    try {
                        JSONArray records = history(target);
                        for (int h = 0; h < records.length(); h++)
                            if (records.getJSONObject(h).getLong("id") == result.optLong("id"))
                                verified = true;
                    } catch (Exception ignored) {
                    }
                    proof.put("history_verified", verified);
                    store.update(
                            id,
                            verified ? "sent" : "uncertain",
                            -1,
                            verified ? -1 : Store.now() + 60,
                            proof.toString(),
                            null);
                    JSONObject active = store.get("active");
                    if (active != null
                            && !active.optBoolean("ended")
                            && MediaTarget.available(active.optJSONObject("mapping"))
                            && "start".equals(active.optString("last_action"))
                            && !active.getString("viewing").equals(item.getString("viewing"))) {
                        store.db.execSQL(
                                "UPDATE outbox SET status='superseded' WHERE action!='stop' AND"
                                        + " status='pending'");
                        ContentValues v = new ContentValues();
                        v.put("viewing", active.getString("viewing"));
                        v.put("action", "start");
                        MediaTarget.mapping(active.getJSONObject("mapping")).values(v);
                        v.put(
                                "progress",
                                Math.min(
                                        100,
                                        100
                                                * active.getDouble("position")
                                                / active.getDouble("duration")));
                        v.put("created", Store.now());
                        store.db.insert("outbox", null, v);
                    }
                }
                store.event("trakt_accepted", proof);
            } else if (reply.code == 409 && action.equals("stop")) {
                store.update(id, "duplicate", -1, -1, "Recent duplicate rejected by Trakt", null);
            } else if (reply.code == 401) {
                // A rejected authorization did not accept a scrobble. Leave it
                // durable until the native account preflight can recover.
                store.update(
                        id, "pending", -1, Store.now() + 60, "Trakt authorization rejected", null);
                return;
            } else if (reply.code == 429) {
                double retry =
                        Store.now()
                                + Math.max(
                                        reply.retryAfter,
                                        Math.min(900, 60 * Math.pow(2, Math.min(attempts, 4))));
                store.db.beginTransaction();
                try {
                    store.update(id, "pending", -1, retry, "Rate limited", null);
                    store.put("trakt_writer_backoff", new JSONObject().put("until", retry));
                    store.db.setTransactionSuccessful();
                } finally {
                    store.db.endTransaction();
                }
                return;
            } else if (reply.code >= 500) {
                store.update(
                        id,
                        action.equals("stop") ? "uncertain" : "pending",
                        -1,
                        Store.now() + 60,
                        "HTTP " + reply.code,
                        null);
            } else {
                store.update(
                        id,
                        "needs_review",
                        -1,
                        -1,
                        "HTTP " + reply.code + " or response identity/action mismatch",
                        null);
                store.event(
                        "write_needs_review",
                        new JSONObject()
                                .put("action", action)
                                .put("http_status", reply.code)
                                .put("error", result.optString("error"))
                                .put("message", result.optString("error_description"))
                                .put("validation", result.opt("errors")));
            }
        }
    }
}
