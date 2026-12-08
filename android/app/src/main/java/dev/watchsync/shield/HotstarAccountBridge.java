package dev.watchsync.shield;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

/** Last-resort, account/local correlation. No account access when ordinary identity works. */
final class HotstarAccountBridge {
    static final Uri URI = Uri.parse("content://dev.watchsync.shield.accounts.hotstar/status");
    final Context context;
    final Store store;
    final HotstarIdentity identity;
    final Proof proof = new Proof();
    String failedAsset = "";
    double lastPeek = -1000, lastRefresh = -1000, retryAt, lastFailure;
    int failures;
    JSONObject cached = new JSONObject();

    HotstarAccountBridge(Context c, Store s, HotstarIdentity i) {
        context = c;
        store = s;
        identity = i;
    }

    void unresolved(JSONObject point) {
        if (HotstarAssetCatalog.eligible(point))
            failedAsset = point.optString("hotstar_asset_hash");
    }

    static boolean eligible(JSONObject p, String failed) {
        return HotstarAssetCatalog.eligible(p)
                && "PLAYING".equals(p.optString("reported_state"))
                && !failed.isEmpty()
                && failed.equals(p.optString("hotstar_asset_hash"));
    }

    static boolean clock(JSONObject row, JSONObject point) {
        double now = point.optDouble("time"),
                read = row.optDouble("account_read_at"),
                event = row.optDouble("event_at"),
                d = row.optDouble("duration"),
                position = row.optDouble("position"),
                local = point.optDouble("position");
        return row.optString("episode_id").matches("[0-9]{8,12}")
                && row.optString("show_id").matches("[0-9]{8,12}")
                && Double.isFinite(now)
                && Double.isFinite(read)
                && now - read >= -2
                && now - read <= 125
                && Double.isFinite(event)
                && now - event >= -5
                && now - event <= 180
                && Double.isFinite(d)
                && d > 0
                && d <= 86400
                && Math.abs(d - point.optDouble("duration")) <= 1
                && Double.isFinite(position)
                && position >= 0
                && position <= d + 3
                && Double.isFinite(local)
                && Math.abs(position + Math.max(0, now - event) - local) <= 8;
    }

    static final class Proof {
        String key = "";
        JSONObject previous;
        int count;

        boolean offer(JSONObject row, JSONObject point, String generation) throws Exception {
            String current =
                    point.getString("hotstar_asset_hash")
                            + "|"
                            + point.getString("session_id")
                            + "|"
                            + generation
                            + "|"
                            + row.getString("episode_id");
            if (!current.equals(key)) {
                key = current;
                previous = null;
                count = 0;
            }
            if (!clock(row, point) || generation.isEmpty()) {
                previous = null;
                count = 0;
                return false;
            }
            if (previous != null) {
                double event = row.getDouble("event_at") - previous.getDouble("event_at"),
                        read =
                                row.getDouble("account_read_at")
                                        - previous.getDouble("account_read_at"),
                        position = row.getDouble("position") - previous.getDouble("position");
                if (event == 0 && read >= 0) return false;
                if (event < 5 || read < 5 || position < 5 || Math.abs(position - event) > 10)
                    count = 0;
            }
            previous = new JSONObject(row.toString());
            count++;
            return count >= 3;
        }

        void clear() {
            key = "";
            previous = null;
            count = 0;
        }
    }

    boolean recover(JSONObject raw, JSONObject point) throws Exception {
        if (!eligible(point, failedAsset)) return false;
        String asset;
        try {
            asset = HotstarIdentity.asset(raw.optString("uri"));
        } catch (Exception invalid) {
            return false;
        }
        if (asset.isEmpty()
                || !HotstarIdentity.key(asset).equals("hotstar_asset:" + failedAsset)
                || !point.optString("unverified_title").equals(raw.optString("title"))
                || !point.optString("session_id").equals(raw.optString("session_id"))) return false;
        double now = point.getDouble("time");
        try {
            if (now - lastPeek >= 15 || now < lastPeek) {
                try (Cursor c = context.getContentResolver().query(URI, null, null, null, null)) {
                    cached =
                            c != null && c.moveToFirst()
                                    ? new JSONObject(c.getString(0))
                                    : new JSONObject();
                }
                lastPeek = now;
                String phase = cached.optString("phase");
                double at = cached.optDouble("updated_at_epoch_ms") / 1000;
                if ("account_metadata".equals(phase)) {
                    failures = 0;
                    retryAt = 0;
                } else if (at > lastFailure) {
                    lastFailure = at;
                    failures++;
                    retryAt =
                            Math.max(
                                    cached.optDouble("retry_at", 0),
                                    at
                                            + ("sign_in_required".equals(phase)
                                                    ? 900
                                                    : Math.min(
                                                            900,
                                                            60
                                                                    * Math.pow(
                                                                            2,
                                                                            Math.min(
                                                                                    failures - 1,
                                                                                    4)))));
                }
            }
            if (!"sign_in_required".equals(cached.optString("phase"))
                    && now >= retryAt
                    && (now - lastRefresh >= 60 || now < lastRefresh)) {
                context.getContentResolver().call(URI, "refresh", null, null);
                lastRefresh = now;
            }
        } catch (Exception unavailable) {
            retryAt = now + 60;
        }
        JSONArray rows = cached.optJSONArray("rows");
        JSONObject selected = null;
        if ("account_metadata".equals(cached.optString("phase"))
                && rows != null
                && rows.length() <= 100)
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (!clock(row, point)) continue;
                if (selected != null) {
                    selected = null;
                    break;
                }
                selected = row;
            }
        boolean ready = false;
        if (selected == null) proof.clear();
        else ready = proof.offer(selected, point, cached.optString("session_generation"));
        store.put(
                "hotstar_account_status",
                new JSONObject()
                        .put("at", now)
                        .put("phase", cached.optString("phase", "waiting_for_account_metadata"))
                        .put("proof_samples", proof.count)
                        .put("last_refresh", lastRefresh)
                        .put("retry_at", retryAt)
                        .put("refresh_seconds", 60)
                        .put("requests", cached.optInt("requests"))
                        .put("response_bytes", cached.optInt("response_bytes")));
        if (!ready || now < retryAt) return false;
        retryAt = now + 60;
        JSONObject metadata;
        Http.beginCatalog();
        try {
            metadata = identity.catalog.get(selected.getString("episode_id"));
        } finally {
            Http.endCatalog();
        }
        JSONObject supplied =
                new JSONObject(point.toString())
                        .put("provider_id", selected.getString("episode_id"));
        if (!selected.getString("show_id").equals(metadata.optString("provider_show_id"))
                || !identity.bindAccount(
                        raw.getString("uri"), raw.getString("title"), supplied, metadata))
            return false;
        store.event(
                "hotstar_account_asset_enrolled",
                new JSONObject()
                        .put("asset_hash", failedAsset)
                        .put("provider_id", selected.getString("episode_id")));
        return true;
    }
}
