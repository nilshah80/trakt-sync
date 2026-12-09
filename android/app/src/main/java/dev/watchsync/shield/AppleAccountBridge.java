package dev.watchsync.shield;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

/** Internal metadata only; Apple credentials remain in a dedicated account vault. */
final class AppleAccountBridge {
    static final Uri URI = Uri.parse("content://dev.watchsync.shield.accounts.apple/status");
    final Context context;
    final Store store;
    double lastRefresh = -1000, retryAt, recoveryUntil, lastResultAt, lastPeek = -1000;
    int failures, recoveryRequests;
    boolean registered;
    volatile boolean dirty = true;
    JSONObject cached = new JSONObject();
    final android.database.ContentObserver observer =
            new android.database.ContentObserver(null) {
                public void onChange(boolean self) {
                    dirty = true;
                    SyncService.wakeMetadata();
                }
            };

    AppleAccountBridge(Context c, Store s) {
        context = c;
        store = s;
    }

    void beginRecovery(double now) {
        if (now >= recoveryUntil) {
            recoveryUntil = now + 120;
            recoveryRequests = 0;
        }
    }

    void recovered() {
        recoveryUntil = 0;
    }

    boolean recovering(double now) {
        return now < recoveryUntil && recoveryRequests < 6;
    }

    double interval(JSONObject local, double now) {
        return "PLAYING".equals(local.optString("state"))
                ? (recovering(now) ? 20 : 60)
                : "PAUSED".equals(local.optString("state"))
                                && local.optBoolean("apple_completion_check")
                                && recovering(now)
                        ? 20
                        : 180;
    }

    static boolean fresh(JSONObject m, double now) {
        double at = m.optDouble("account_read_at");
        return m.optBoolean("account_event_bound")
                && "dev.watchsync.shield".equals(m.optString("reader_package"))
                && Double.isFinite(at)
                && now - at >= -2
                && now - at <= 125;
    }

    static boolean calibrated(JSONObject m) {
        double raw = m.optDouble("source_event_at"),
                offset = m.optDouble("server_clock_offset_seconds"),
                measured = m.optDouble("server_clock_measured_at"),
                read = m.optDouble("account_read_at");
        return "https_response_date".equals(m.optString("event_time_basis"))
                && Double.isFinite(raw)
                && raw > 0
                && Double.isFinite(offset)
                && Math.abs(offset) <= 300
                && Double.isFinite(measured)
                && Double.isFinite(read)
                && read - measured >= -2
                && read - measured <= 30
                && Math.abs(raw - offset - m.optDouble("engaged_at")) <= .001;
    }

    static boolean sameEventTime(JSONObject a, JSONObject b) {
        if ("https_response_date".equals(a.optString("event_time_basis"))
                || "https_response_date".equals(b.optString("event_time_basis")))
            return calibrated(a)
                    && calibrated(b)
                    && Math.abs(a.optDouble("source_event_at") - b.optDouble("source_event_at"))
                            <= .001;
        double x = a.optDouble("engaged_at"), y = b.optDouble("engaged_at");
        return Double.isFinite(x) && Double.isFinite(y) && Math.abs(x - y) <= .001;
    }

    static boolean eligible(JSONObject m, JSONObject local, double boundary) {
        return clockAgrees(m, local) && m.optDouble("engaged_at") >= boundary - 2;
    }

    static boolean sameZeroEvent(JSONObject accepted, JSONObject row) {
        if (accepted == null
                || !accepted.optBoolean("zero_start_verified")
                || !accepted.optBoolean("content_cursor_pending")
                || !row.optBoolean("content_cursor_pending")
                || !AppleTVSource.identityAgrees(accepted, row)) return false;
        if (!sameEventTime(accepted, row)) return false;
        for (String field : new String[] {"bookmark", "asset_duration"}) {
            double a = accepted.optDouble(field), b = row.optDouble(field);
            if (!Double.isFinite(a) || !Double.isFinite(b) || Math.abs(a - b) > .001) return false;
        }
        return true;
    }

    /** Renew only an already verified, uninterrupted viewing; this cannot acquire an episode. */
    static boolean continuesAccepted(
            JSONObject programme, JSONObject previous, JSONObject local, JSONObject row) {
        if (programme == null
                || previous == null
                || !programme.optString("session_id").equals(local.optString("session_id"))
                || !previous.optString("session_id").equals(local.optString("session_id"))
                || AppleTVSource.boundary(previous, local)
                || Math.abs(AppleTVSource.playerDuration(programme) - local.optDouble("duration"))
                        > 1
                || !("PLAYING".equals(local.optString("state"))
                        || "PAUSED".equals(local.optString("state")))
                || !fresh(row, local.optDouble("time"))) return false;
        JSONObject accepted = programme.optJSONObject("apple_tv_metadata");
        return sameCheckpoint(accepted, row);
    }

    static boolean sameCheckpoint(JSONObject accepted, JSONObject row) {
        if (accepted == null
                || !accepted.optBoolean("account_event_bound")
                || !AppleTVSource.identityAgrees(accepted, row)) return false;
        if (sameZeroEvent(accepted, row)) return true;
        if (!sameEventTime(accepted, row)) return false;
        for (String field :
                new String[] {"bookmark", "content_bookmark", "asset_duration", "clock_offset"}) {
            double a = accepted.optDouble(field), b = row.optDouble(field);
            if (!Double.isFinite(a) || !Double.isFinite(b) || Math.abs(a - b) > .001) return false;
        }
        return true;
    }

    static boolean clockAgrees(JSONObject m, JSONObject local) {
        return fresh(m, local.optDouble("time")) && clockMatches(m, local);
    }

    /** Clock/cursor validity is separate from freshness of the signed reader response. */
    static boolean clockMatches(JSONObject m, JSONObject local) {
        double now = local.optDouble("time"),
                duration = m.optDouble("duration"),
                assetDuration = m.optDouble("asset_duration"),
                offset = m.optDouble("clock_offset"),
                bookmark = m.optDouble("bookmark"),
                content = m.optDouble("content_bookmark"),
                at = m.optDouble("engaged_at"),
                position = local.optDouble("position"),
                age = now - at;
        String state = local.optString("state");
        if (!AppleTVSource.canonical(m)
                || !Double.isFinite(duration)
                || !Double.isFinite(assetDuration)
                || !Double.isFinite(offset)
                || !Double.isFinite(bookmark)
                || !Double.isFinite(content)
                || !Double.isFinite(position)
                || !Double.isFinite(age)
                || duration <= 0
                || !AppleTVSource.durationAgrees(m, local)
                || assetDuration < duration - 1
                || assetDuration > duration + 900
                || position < 0
                || position > assetDuration + 2
                || bookmark < 0
                || bookmark > assetDuration + 1
                || content < 0
                || content > duration + 1
                || offset < -1
                || offset > 900
                || Math.abs(bookmark - content - offset) > .01
                || age < -2
                || age > 1800) return false;
        return "PLAYING".equals(state)
                ? Math.abs(bookmark + Math.max(0, age) - position) <= 5
                : "PAUSED".equals(state) && age <= 120 && Math.abs(bookmark - position) <= 3;
    }

    void acceptResult(JSONObject data, double now) {
        double at = data.optDouble("updated_at_epoch_ms") / 1000;
        String phase = data.optString("phase");
        if (!Double.isFinite(at) || at <= 0 || at == lastResultAt) return;
        lastResultAt = at;
        if ("account_metadata".equals(phase) || "session_saved".equals(phase)) {
            failures = 0;
            retryAt = 0;
        } else if ("sign_in_required".equals(phase)) retryAt = Math.max(retryAt, at + 900);
        else if ("read_failed".equals(phase)) {
            String reason = data.optString("failure_reason");
            boolean network =
                    "network_read_failed".equals(reason) || "reader_unavailable".equals(reason);
            if (network) failures++;
            double delay =
                    network
                            ? Math.min(900, 60 * Math.pow(2, Math.min(failures - 1, 4)))
                            : recovering(now) ? 20 : 60;
            retryAt = Math.max(retryAt, at + delay);
        }
    }

    void report(JSONObject data, JSONObject local, double now) throws Exception {
        JSONObject status =
                new JSONObject()
                        .put("phase", data.optString("phase", "waiting_for_account_metadata"))
                        .put("at", now)
                        .put("last_refresh", lastRefresh)
                        .put("retry_at", retryAt)
                        .put("reader_result_at", lastResultAt)
                        .put("playing_refresh_seconds", 60)
                        .put("current_refresh_seconds", interval(local, now))
                        .put("recovery_until", recoveryUntil)
                        .put("recovery_requests", recoveryRequests)
                        .put("credentials_in_account_vault", true);
        if (data.has("failure_reason"))
            status.put("failure_reason", data.optString("failure_reason"));
        if (data.has("cache_revalidations"))
            status.put("cache_revalidations", data.optInt("cache_revalidations"));
        JSONArray rejected = data.optJSONArray("candidate_rejections");
        if (rejected != null) status.put("rejected_candidates", rejected.length());
        store.put("apple_account_status", status);
    }

    JSONObject peek(JSONObject local) throws Exception {
        double now = Store.now();
        try {
            if (!registered) {
                context.getContentResolver().registerContentObserver(URI, true, observer);
                registered = true;
            }
            if (dirty || now - lastPeek >= 15) {
                dirty = false;
                try (Cursor c = context.getContentResolver().query(URI, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) cached = new JSONObject(c.getString(0));
                }
                lastPeek = now;
                acceptResult(cached, now);
                report(cached, local, now);
            }
            return cached;
        } catch (Exception e) {
            dirty = true;
            if (now >= retryAt) {
                failures++;
                retryAt = now + Math.min(900, 60 * Math.pow(2, Math.min(failures - 1, 4)));
            }
            store.put(
                    "apple_account_status",
                    new JSONObject()
                            .put("phase", "account_reader_unavailable")
                            .put("at", now)
                            .put("retry_at", retryAt));
            return new JSONObject().put("phase", "account_reader_unavailable");
        }
    }

    JSONArray poll(JSONObject local, String known, String predecessor, String knownType)
            throws Exception {
        double now = Store.now();
        JSONObject data = peek(local);
        try {
            boolean recovery = recovering(now);
            if (now - lastRefresh >= interval(local, now) && now >= retryAt) {
                Bundle extras = new Bundle();
                extras.putDouble("expected_duration", local.optDouble("duration", 0));
                extras.putBoolean("recovery", recovery);
                if (AppleTVSource.publicId(predecessor))
                    extras.putString("predecessor_id", predecessor);
                extras.putString("known_media_type", knownType);
                context.getContentResolver().call(URI, "refresh", known, extras);
                lastRefresh = now;
                if (recovery) recoveryRequests++;
            }
            report(data, local, now);
        } catch (Exception e) {
            if (now >= retryAt) {
                failures++;
                retryAt = now + Math.min(900, 60 * Math.pow(2, Math.min(failures - 1, 4)));
            }
            store.put(
                    "apple_account_status",
                    new JSONObject()
                            .put("phase", "account_reader_unavailable")
                            .put("at", now)
                            .put("retry_at", retryAt));
        }
        JSONArray rows = data.optJSONArray("native_metadata"), result = new JSONArray();
        if (rows != null)
            for (int i = 0; i < Math.min(rows.length(), 4); i++) {
                JSONObject m = rows.optJSONObject(i);
                if (m != null && fresh(m, local.optDouble("time"))) result.put(m);
            }
        return result;
    }

    void close() {
        if (registered) context.getContentResolver().unregisterContentObserver(observer);
    }
}
