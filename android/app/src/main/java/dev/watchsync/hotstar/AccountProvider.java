package dev.watchsync.hotstar;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Same-UID, metadata-only bridge. One bounded read at most every minute. */
public final class AccountProvider extends ContentProvider {
    public boolean onCreate() {
        return true;
    }

    void check() {
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid())
            throw new SecurityException("Internal metadata only");
    }

    public Cursor query(Uri u, String[] p, String s, String[] a, String order) {
        check();
        MatrixCursor result = new MatrixCursor(new String[] {"json"});
        if (!"/status".equals(u.getPath())) return result;
        try {
            AccountSessionStore store = new AccountSessionStore(getContext(), "hotstar");
            JSONObject status =
                    store.sessionFile().exists()
                            ? store.readStatus()
                            : new JSONObject().put("phase", "sign_in_required");
            result.addRow(new Object[] {status.toString()});
        } catch (Exception ignored) {
        }
        return result;
    }

    public synchronized Bundle call(String method, String arg, Bundle extras) {
        check();
        if (!"refresh".equals(method) || arg != null || extras != null && !extras.isEmpty())
            throw new IllegalArgumentException("Fixed metadata read only");
        long identity = android.os.Binder.clearCallingIdentity();
        try {
            File dir = SessionStore.directory(getContext());
            if (!new File(dir, "session.bin").exists()) return Bundle.EMPTY;
            File last = new File(dir, "last-refresh.json");
            double now = System.currentTimeMillis() / 1000.0;
            JSONObject value =
                    last.exists()
                            ? new JSONObject(
                                    new String(
                                            Files.readAllBytes(last.toPath()),
                                            StandardCharsets.UTF_8))
                            : new JSONObject();
            double at = value.optDouble("at");
            if (!Double.isFinite(at) || now - at >= 55 || now < at) {
                AccountSessionStore.write(
                        last,
                        new JSONObject()
                                .put("at", now)
                                .toString()
                                .getBytes(StandardCharsets.UTF_8));
                getContext().startForegroundService(new Intent(getContext(), ReadService.class));
            }
        } catch (Exception ignored) {
        } finally {
            android.os.Binder.restoreCallingIdentity(identity);
        }
        return Bundle.EMPTY;
    }

    public String getType(Uri u) {
        return "application/json";
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
