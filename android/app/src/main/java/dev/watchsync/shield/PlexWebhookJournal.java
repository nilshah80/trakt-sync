package dev.watchsync.shield;

import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded, persistent, credential-free event inbox. Events are hints until reconciled. */
final class PlexWebhookJournal {
    final Store store;

    PlexWebhookJournal(Store s) {
        store = s;
        store.db.execSQL(
                "CREATE TABLE IF NOT EXISTS plex_webhook_inbox(id INTEGER PRIMARY KEY,received REAL NOT NULL,fingerprint TEXT NOT NULL,data TEXT NOT NULL)");
    }

    static boolean supported(String event) {
        return event.equals("media.play")
                || event.equals("media.resume")
                || event.equals("media.pause")
                || event.equals("media.stop")
                || event.equals("media.scrobble");
    }

    static boolean accountMatches(JSONObject account, JSONObject binding) {
        if (account == null) return false;
        String id = account.optString("id"), owner = binding.optString("owner_account_id");
        return !id.isEmpty()
                && (id.equals(binding.optString("account", "1"))
                        || owner.matches("[1-9][0-9]{0,17}") && id.equals(owner));
    }

    static JSONObject normalize(JSONObject raw, JSONObject binding, double at) throws Exception {
        String event = raw.optString("event");
        if (!supported(event)) return null;
        JSONObject server = raw.optJSONObject("Server"),
                player = raw.optJSONObject("Player"),
                account = raw.optJSONObject("Account"),
                meta = raw.optJSONObject("Metadata");
        if (server == null
                || player == null
                || account == null
                || meta == null
                || !binding.optString("server").equals(server.optString("uuid"))
                || !binding.optString("player").equals(player.optString("uuid"))
                || !accountMatches(account, binding))
            throw new SecurityException("Webhook identity rejected");
        String guid = meta.optString("guid"), type = meta.optString("type");
        if (!("episode".equals(type) && PlexSource.episodeGuid(guid)
                || "movie".equals(type) && PlexSource.movieGuid(guid))) return null;
        JSONObject out = new JSONObject().put("event", event).put("guid", guid).put("received", at);
        double offset = meta.optDouble("viewOffset", Double.NaN),
                duration = meta.optDouble("duration", Double.NaN);
        if (Double.isFinite(duration) && duration > 0 && duration <= 43200000)
            out.put("duration", duration / 1000);
        if (Double.isFinite(offset) && offset >= 0 && offset <= 43200000)
            out.put("position", offset / 1000);
        return out;
    }

    synchronized boolean append(JSONObject event) throws Exception {
        String fingerprint =
                PlexServerSource.shortHash(
                        event.optString("event")
                                + "|"
                                + event.optString("guid")
                                + "|"
                                + Double.toString(event.optDouble("position", -1)));
        JSONArray last =
                store.rows(
                        "SELECT fingerprint,received FROM plex_webhook_inbox ORDER BY id DESC LIMIT 1");
        JSONObject state = store.get("plex_webhook_state");
        if (state == null) state = new JSONObject();
        if ((last.length() > 0
                        && last.getJSONObject(0).optString("fingerprint").equals(fingerprint)
                        && event.getDouble("received") - last.getJSONObject(0).optDouble("received")
                                < 15)
                || state.optString("last_fingerprint").equals(fingerprint)
                        && event.getDouble("received") - state.optDouble("last_received") < 15) {
            state.put("duplicates", state.optLong("duplicates") + 1);
            store.put("plex_webhook_state", state);
            return false;
        }
        ContentValues row = new ContentValues();
        row.put("received", event.getDouble("received"));
        row.put("fingerprint", fingerprint);
        row.put("data", event.toString());
        store.db.insertOrThrow("plex_webhook_inbox", null, row);
        store.db.execSQL(
                "DELETE FROM plex_webhook_inbox WHERE id NOT IN (SELECT id FROM plex_webhook_inbox ORDER BY id DESC LIMIT 64)");
        state.put("accepted", state.optLong("accepted") + 1)
                .put("last_received", event.getDouble("received"))
                .put("last_event", event.getString("event"))
                .put("last_fingerprint", fingerprint)
                .put("last_accepted", new JSONObject(event.toString()));
        store.put("plex_webhook_state", state);
        return true;
    }

    synchronized JSONArray drain(double now) throws Exception {
        JSONArray rows = store.rows("SELECT id,data FROM plex_webhook_inbox ORDER BY id LIMIT 64"),
                events = new JSONArray();
        long last = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            last = row.getLong("id");
            JSONObject e = new JSONObject(row.getString("data"));
            if (now - e.optDouble("received") <= 120 && now >= e.optDouble("received"))
                events.put(e);
        }
        if (last > 0)
            store.db.execSQL("DELETE FROM plex_webhook_inbox WHERE id<=?", new Object[] {last});
        return events;
    }

    synchronized boolean pending(double now) throws Exception {
        JSONArray a =
                store.rows("SELECT received FROM plex_webhook_inbox ORDER BY id DESC LIMIT 1");
        return a.length() > 0 && now - a.getJSONObject(0).getDouble("received") <= 120;
    }

    synchronized void confirmed(double now) throws Exception {
        JSONObject s = store.get("plex_webhook_state");
        if (s == null) s = new JSONObject();
        s.put("delivery_confirmed_at", now);
        store.put("plex_webhook_state", s);
    }

    synchronized void suspect(double now) throws Exception {
        JSONObject s = store.get("plex_webhook_state");
        if (s == null) s = new JSONObject();
        s.put("delivery_confirmed_at", 0)
                .put("missed_event_recoveries", s.optLong("missed_event_recoveries") + 1)
                .put("last_recovery_at", now);
        store.put("plex_webhook_state", s);
    }

    JSONObject status() throws Exception {
        JSONObject s = store.get("plex_webhook_state");
        if (s == null) s = new JSONObject();
        return new JSONObject()
                .put("accepted", s.optLong("accepted"))
                .put("duplicates", s.optLong("duplicates"))
                .put("last_received", s.optDouble("last_received", 0))
                .put("last_event", s.optString("last_event"))
                .put("last_accepted", s.optJSONObject("last_accepted"))
                .put("delivery_confirmed_at", s.optDouble("delivery_confirmed_at", 0))
                .put(
                        "pending_count",
                        store.rows("SELECT count(*) AS n FROM plex_webhook_inbox")
                                .getJSONObject(0)
                                .getInt("n"));
    }

    boolean healthy() throws Exception {
        return status().optDouble("delivery_confirmed_at") > 0;
    }

    synchronized void resetDelivery() throws Exception {
        JSONObject s = store.get("plex_webhook_state");
        if (s == null) s = new JSONObject();
        s.put("delivery_confirmed_at", 0).put("last_fingerprint", "");
        store.put("plex_webhook_state", s);
        store.db.execSQL("DELETE FROM plex_webhook_inbox");
    }

    static double interval(boolean healthy, JSONObject point, int confirmations) {
        if (confirmations < 2) return 5;
        if (point == null || "IDLE".equals(point.optString("state"))) return healthy ? 300 : 60;
        if ("PAUSED".equals(point.optString("state"))) return healthy ? 180 : 30;
        return healthy ? 60 : 15;
    }

    static boolean matches(JSONObject event, JSONObject point) {
        return event != null
                && point != null
                && event.optString("guid").equals(point.optString("plex_guid"))
                && (!event.has("duration")
                        || Math.abs(event.optDouble("duration") - point.optDouble("duration"))
                                <= 1);
    }

    // Delivery health is independent of webhook content metadata. Only a bound
    // callback plus a fresh authenticated PMS state can confirm this route.
    // Identity, progress and completion continue to use PMS data and strict boundaries.
    static boolean stateAgrees(JSONObject event, JSONObject point) {
        if (event == null
                || point == null
                || event.optString("guid").isEmpty()
                || !event.optString("guid").equals(point.optString("plex_guid"))) return false;
        double age = point.optDouble("time") - event.optDouble("received");
        if (age < 0 || age > 120) return false;
        String type = event.optString("event"), state = point.optString("state");
        return type.equals("media.pause") && state.equals("PAUSED")
                || (type.equals("media.play") || type.equals("media.resume"))
                        && state.equals("PLAYING");
    }

    static JSONObject boundary(JSONObject event, JSONObject last, double now) throws Exception {
        if (!matches(event, last)) return null;
        double age = now - event.optDouble("received");
        if (!Double.isFinite(age) || age < 0 || age > 120) return null;
        String type = event.optString("event");
        if (!type.equals("media.pause") && !type.equals("media.stop")) return null;
        JSONObject result =
                new JSONObject(last.toString())
                        .put("time", now)
                        .put("state", type.equals("media.stop") ? "IDLE" : "PAUSED")
                        .put("idle_reason", "WEBHOOK_STOP_CONFIRMED_SESSION_ABSENT");
        if (event.has("position")) {
            double p = event.getDouble("position");
            if (p < 0 || p > last.getDouble("duration") + 2) return null;
            result.put("position", Math.min(p, last.getDouble("duration")));
        }
        return result;
    }
}
