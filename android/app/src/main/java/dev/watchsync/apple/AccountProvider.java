package dev.watchsync.apple;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Private same-UID metadata bridge; credentials are never returned. */
public final class AccountProvider extends ContentProvider {
    public boolean onCreate() {
        return true;
    }

    static boolean refreshDue(double now, double last) {
        return !Double.isFinite(last) || now - last >= 55 || now < last;
    }

    static boolean refreshDue(double now, double last, boolean recovery) {
        return recovery
                ? (!Double.isFinite(last) || now - last >= 20 || now < last)
                : refreshDue(now, last);
    }

    static double expectedDuration(Bundle extras) {
        double value = extras == null ? 0 : extras.getDouble("expected_duration", 0);
        if (!Double.isFinite(value) || value < 0 || value > 86400)
            throw new IllegalArgumentException("Invalid local duration");
        return value;
    }

    void check() {
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid())
            throw new SecurityException("Internal account metadata only");
    }

    public Cursor query(Uri u, String[] p, String s, String[] a, String order) {
        check();
        MatrixCursor c = new MatrixCursor(new String[] {"json"});
        if (!"/status".equals(u.getPath())) return c;
        try {
            File f = new File(SessionStore.directory(getContext()), "status.json");
            JSONObject value =
                    f.exists()
                            ? new JSONObject(
                                    new String(
                                            Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                            : new JSONObject();
            c.addRow(new Object[] {value.toString()});
        } catch (Exception ignored) {
        }
        return c;
    }

    public synchronized Bundle call(String method, String arg, Bundle extras) {
        check();
        if (!"refresh".equals(method)
                || arg != null && !arg.isEmpty() && !AccountClient.publicId(arg))
            throw new IllegalArgumentException("Invalid metadata request");
        double duration = expectedDuration(extras);
        String predecessor = extras == null ? "" : extras.getString("predecessor_id", "");
        if (!predecessor.isEmpty() && !AccountClient.publicId(predecessor))
            throw new IllegalArgumentException("Invalid predecessor reference");
        String knownType = extras == null ? "" : extras.getString("known_media_type", "");
        if (!knownType.isEmpty() && !"episode".equals(knownType) && !"movie".equals(knownType))
            throw new IllegalArgumentException("Invalid known media type");
        boolean recovery = extras != null && extras.getBoolean("recovery", false);
        long caller = android.os.Binder.clearCallingIdentity();
        try {
            File f = new File(SessionStore.directory(getContext()), "last-refresh.json");
            double now = System.currentTimeMillis() / 1000.0;
            JSONObject last =
                    f.exists()
                            ? new JSONObject(
                                    new String(
                                            Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                            : new JSONObject();
            if (refreshDue(now, last.optDouble("at"), recovery)) {
                SessionStore.write(
                        f,
                        new JSONObject()
                                .put("at", now)
                                .toString()
                                .getBytes(StandardCharsets.UTF_8));
                getContext()
                        .startForegroundService(
                                new Intent(getContext(), ReadService.class)
                                        .putExtra("known_episode_id", arg == null ? "" : arg)
                                        .putExtra("predecessor_id", predecessor)
                                        .putExtra("known_media_type", knownType)
                                        .putExtra("expected_duration", duration));
            }
        } catch (Exception ignored) {
        } finally {
            android.os.Binder.restoreCallingIdentity(caller);
        }
        return Bundle.EMPTY;
    }

    public String getType(Uri u) {
        return "application/json";
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
