package dev.watchsync.shield;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

class Store {
    final Context context;
    final SQLiteDatabase db;

    Store(Context context, String name) {
        this.context = context;
        db = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null);
        db.enableWriteAheadLogging();
        db.execSQL("PRAGMA synchronous=FULL");
        db.execSQL("CREATE TABLE IF NOT EXISTS kv(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS mappings(provider_id TEXT PRIMARY KEY,value TEXT NOT"
                    + " NULL)");
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS reviews(provider_id TEXT PRIMARY KEY,reason"
                    + " TEXT,observed TEXT,updated REAL)");
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS outbox(id INTEGER PRIMARY KEY,viewing TEXT,action"
                    + " TEXT,episode_id INTEGER,progress REAL,status TEXT DEFAULT"
                    + " 'pending',attempts INTEGER DEFAULT 0,next_try REAL DEFAULT 0,created"
                    + " REAL,baseline TEXT,response TEXT)");
        db.beginTransaction();
        try {
            java.util.HashSet<String> columns = new java.util.HashSet<>();
            try (Cursor c = db.rawQuery("PRAGMA table_info(outbox)", null)) {
                while (c.moveToNext()) columns.add(c.getString(c.getColumnIndexOrThrow("name")));
            }
            if (!columns.contains("media_type"))
                db.execSQL(
                        "ALTER TABLE outbox ADD COLUMN media_type TEXT NOT NULL DEFAULT 'episode'");
            if (!columns.contains("media_id")) {
                db.execSQL("ALTER TABLE outbox ADD COLUMN media_id INTEGER");
                db.execSQL("UPDATE outbox SET media_id=episode_id WHERE media_type='episode'");
            }
            if (!columns.contains("media_title"))
                db.execSQL("ALTER TABLE outbox ADD COLUMN media_title TEXT");
            if (!columns.contains("media_year"))
                db.execSQL("ALTER TABLE outbox ADD COLUMN media_year INTEGER");
            if (!columns.contains("history_only"))
                db.execSQL("ALTER TABLE outbox ADD COLUMN history_only INTEGER NOT NULL DEFAULT 0");
            if (!columns.contains("watched_at"))
                db.execSQL("ALTER TABLE outbox ADD COLUMN watched_at REAL");
            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS catalog_completions(viewing TEXT PRIMARY KEY,"
                        + " provider_id TEXT NOT NULL, value TEXT NOT NULL, status TEXT NOT NULL"
                        + " DEFAULT 'pending', attempts INTEGER NOT NULL DEFAULT 0, next_try REAL"
                        + " NOT NULL DEFAULT 0)");
            db.execSQL(
                    "CREATE INDEX IF NOT EXISTS catalog_completions_due ON"
                        + " catalog_completions(status,next_try)");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY,at REAL,kind TEXT,data"
                    + " TEXT)");
    }

    static double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    JSONObject get(String key) throws Exception {
        try (Cursor c = db.rawQuery("SELECT value FROM kv WHERE key=?", new String[] {key})) {
            return c.moveToFirst() ? new JSONObject(c.getString(0)) : null;
        }
    }

    void put(String key, JSONObject value) {
        if (value == null) {
            db.delete("kv", "key=?", new String[] {key});
            return;
        }
        ContentValues v = new ContentValues();
        v.put("key", key);
        v.put("value", value.toString());
        db.insertWithOnConflict("kv", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    JSONObject mapping(String id) throws Exception {
        try (Cursor c =
                db.rawQuery("SELECT value FROM mappings WHERE provider_id=?", new String[] {id})) {
            return c.moveToFirst() ? new JSONObject(c.getString(0)) : null;
        }
    }

    void mapping(JSONObject m) throws Exception {
        ContentValues v = new ContentValues();
        v.put("provider_id", m.getString("provider_id"));
        v.put("value", m.toString());
        db.insertWithOnConflict("mappings", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        db.delete("reviews", "provider_id=?", new String[] {m.getString("provider_id")});
    }

    void review(JSONObject p, String reason) throws Exception {
        ContentValues v = new ContentValues();
        v.put("provider_id", p.optString("provider_id"));
        v.put("reason", reason);
        v.put("observed", p.toString());
        v.put("updated", now());
        db.insertWithOnConflict("reviews", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void event(String kind, JSONObject data) {
        ContentValues v = new ContentValues();
        v.put("at", now());
        v.put("kind", kind);
        v.put("data", data.toString());
        long id = db.insert("events", null, v);
        if (id % 100 == 0) db.execSQL("DELETE FROM events WHERE id < ?", new Object[] {id - 5000});
    }

    void update(
            long id, String status, int attempts, double next, String response, String baseline) {
        ContentValues v = new ContentValues();
        if (status != null) v.put("status", status);
        if (attempts >= 0) v.put("attempts", attempts);
        if (next >= 0) v.put("next_try", next);
        if (response != null) v.put("response", response);
        if (baseline != null) v.put("baseline", baseline);
        db.update("outbox", v, "id=?", new String[] {"" + id});
    }

    JSONArray rows(String sql, String... args) throws Exception {
        JSONArray result = new JSONArray();
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                JSONObject r = new JSONObject();
                for (int i = 0; i < c.getColumnCount(); i++) {
                    switch (c.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL:
                            r.put(c.getColumnName(i), JSONObject.NULL);
                            break;
                        case Cursor.FIELD_TYPE_INTEGER:
                            r.put(c.getColumnName(i), c.getLong(i));
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            r.put(c.getColumnName(i), c.getDouble(i));
                            break;
                        default:
                            r.put(c.getColumnName(i), c.getString(i));
                    }
                }
                result.put(r);
            }
        }
        return result;
    }

    void recover() {
        db.execSQL("UPDATE outbox SET status='uncertain' WHERE status='sending' AND action='stop'");
        db.execSQL("UPDATE outbox SET status='pending' WHERE status='sending' AND action!='stop'");
    }

    void importState(JSONObject state) throws Exception {
        if (state == null || get("bootstrap_imported") != null) return;
        db.beginTransaction();
        try {
            JSONObject kv = state.optJSONObject("kv");
            if (kv != null) {
                java.util.Iterator<String> keys = kv.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    put(key, kv.getJSONObject(key));
                }
            }
            JSONArray maps = state.optJSONArray("mappings");
            if (maps != null)
                for (int i = 0; i < maps.length(); i++) mapping(maps.getJSONObject(i));
            put(
                    "bootstrap_imported",
                    new JSONObject()
                            .put("at", now())
                            .put("source", "authorized Mac coverage checkpoint"));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void status(JSONObject value) throws Exception {
        write(
                new File(context.getFilesDir(), "status.json"),
                value.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    static void write(File target, byte[] bytes) throws Exception {
        AtomicFile atomic = new AtomicFile(target);
        FileOutputStream out = atomic.startWrite();
        try {
            out.write(bytes);
            atomic.finishWrite(out);
        } catch (Exception e) {
            atomic.failWrite(out);
            throw e;
        }
    }
}
