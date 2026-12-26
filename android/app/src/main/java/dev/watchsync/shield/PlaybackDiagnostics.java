package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded read-only completion trace for an explicit typed target; no vault or raw payloads. */
final class PlaybackDiagnostics {
    static JSONObject fields(JSONObject value, String... names) throws Exception {
        JSONObject out = new JSONObject();
        if (value == null) return out;
        for (String name : names) {
            Object v = value.opt(name);
            if (v instanceof Number
                    || v instanceof Boolean
                    || v instanceof String && ((String) v).length() <= 500) out.put(name, v);
        }
        return out;
    }

    static JSONObject completion(Store store, String type, long id) throws Exception {
        if (!("movie".equals(type) || "episode".equals(type)) || id <= 0)
            throw new IllegalArgumentException("Explicit typed target required");
        JSONArray actions =
                store.rows(
                        "SELECT id,viewing,action,progress,status,created FROM outbox"
                                + " WHERE media_type=? AND media_id=? ORDER BY id DESC LIMIT 8",
                        type,
                        "" + id);
        JSONObject out =
                new JSONObject()
                        .put("read_only", true)
                        .put("media_type", type)
                        .put("media_id", id)
                        .put("actions", actions);
        if (actions.length() == 0) return out;
        String viewing = actions.getJSONObject(0).getString("viewing");
        JSONObject state = store.get("active");
        if (state == null || !viewing.equals(state.optString("viewing"))) {
            state = null;
            JSONArray rows =
                    store.rows(
                            "SELECT value FROM kv WHERE key LIKE 'resume:%' AND instr(value,?)>0"
                                + " LIMIT 2",
                            viewing);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject candidate = new JSONObject(rows.getJSONObject(i).getString("value"));
                if (viewing.equals(candidate.optString("viewing"))) state = candidate;
            }
        }
        out.put(
                "viewing",
                fields(
                        state,
                        "viewing",
                        "started_at",
                        "last_seen",
                        "ended_at",
                        "end_reason",
                        "state",
                        "position",
                        "duration",
                        "source",
                        "completed",
                        "ended",
                        "seek_pending",
                        "seek_observed_at",
                        "netflix_seek_identity_pending",
                        "now_playing_seek_retained",
                        "last_action"));
        double end = actions.getJSONObject(0).getDouble("created") + 30;
        double start =
                Math.max(
                        end - 900,
                        actions.getJSONObject(Math.min(1, actions.length() - 1))
                                        .getDouble("created")
                                - 60);
        JSONArray
                rows =
                        store.rows(
                                "SELECT at,kind,data FROM events WHERE at>=? AND at<=? ORDER BY id"
                                    + " LIMIT 128",
                                "" + start,
                                "" + end),
                events = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i), data;
            try {
                data = new JSONObject(row.optString("data"));
            } catch (Exception malformed) {
                data = new JSONObject();
            }
            events.put(
                    new JSONObject()
                            .put("at", row.getDouble("at"))
                            .put("kind", row.getString("kind"))
                            .put(
                                    "data",
                                    fields(
                                            data,
                                            "reason",
                                            "from",
                                            "to",
                                            "retain_now_playing",
                                            "completed",
                                            "progress",
                                            "coverage",
                                            "netflix_id",
                                            "local_position",
                                            "account_bookmark")));
        }
        return out.put("events", events)
                .put("event_limit", 128)
                .put("may_be_truncated", rows.length() == 128);
    }
}
