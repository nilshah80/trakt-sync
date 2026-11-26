package dev.watchsync.netflix;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Private same-UID metadata bridge. Never returns cookies or credentials. */
public final class AccountProvider extends ContentProvider {

    public boolean onCreate() {
        return true;
    }

    void check() {
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid())
            throw new SecurityException("Internal account metadata only");
    }

    JSONObject snapshot() throws Exception {
        JSONObject out = new JSONObject().put("read_only", true);
        File f = new File(SessionStore.directory(getContext()), "observations.json");
        JSONArray samples = new JSONArray();
        if (f.exists()) {
            JSONArray rows =
                    new JSONArray(
                            new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = rows.length() - 1; i >= 0 && samples.length() < 4; i--) {
                JSONObject s = rows.getJSONObject(i);
                if ("account_candidates".equals(s.optString("phase"))
                        && dev.watchsync.shield.NetflixHistoryProof.supported(
                                s.optString("history_source"))) samples.put(s);
            }
        }
        out.put("samples", samples);
        File status = new File(SessionStore.directory(getContext()), "status.json");
        if (status.exists()) {
            JSONObject value =
                    new JSONObject(
                            new String(
                                    Files.readAllBytes(status.toPath()), StandardCharsets.UTF_8));
            out.put(
                    "reader",
                    new JSONObject()
                            .put("phase", value.optString("phase"))
                            .put("updated_at_epoch_ms", value.optLong("updated_at_epoch_ms")));
        }
        return out;
    }

    public Cursor query(
            Uri uri, String[] projection, String selection, String[] args, String order) {
        check();
        MatrixCursor c = new MatrixCursor(new String[] {"json"});
        try {
            c.addRow(new Object[] {snapshot().toString()});
        } catch (Exception e) {
            c.addRow(new Object[] {"{\"samples\":[],\"error\":\"metadata_unavailable\"}"});
        }
        return c;
    }

    static long knownId(String arg) {
        return arg != null && arg.matches("[1-9][0-9]{0,11}") ? Long.parseLong(arg) : 0;
    }

    public Bundle call(String method, String arg, Bundle extras) {
        check();
        if (!"refresh".equals(method))
            throw new UnsupportedOperationException("Read-only metadata refresh only");
        long known = knownId(arg), identity = android.os.Binder.clearCallingIdentity();
        try {
            getContext()
                    .startForegroundService(
                            new Intent(getContext(), ReadService.class)
                                    .putExtra("known_episode_id", known));
        } finally {
            android.os.Binder.restoreCallingIdentity(identity);
        }
        Bundle b = new Bundle();
        b.putBoolean("scheduled", true);
        return b;
    }

    public String getType(Uri uri) {
        return "application/json";
    }

    public Uri insert(Uri uri, ContentValues v) {
        throw new UnsupportedOperationException("Read only");
    }

    public int update(Uri uri, ContentValues v, String where, String[] args) {
        throw new UnsupportedOperationException("Read only");
    }

    public int delete(Uri uri, String where, String[] args) {
        throw new UnsupportedOperationException("Read only");
    }
}
