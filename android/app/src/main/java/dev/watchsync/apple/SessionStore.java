package dev.watchsync.apple;

import android.content.Context;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.File;

/** Provider-specific files and keys inside the single Watch Sync app. */
final class SessionStore {
    final AccountSessionStore delegate;

    SessionStore(Context context) {
        delegate = new AccountSessionStore(context, "apple");
    }

    static File directory(Context c) {
        return AccountSessionStore.directory(c, "apple");
    }

    File sessionFile() {
        return delegate.sessionFile();
    }

    JSONObject load() throws Exception {
        return delegate.load();
    }

    void save(JSONObject value) throws Exception {
        delegate.save(value);
    }

    void rotateCookies(String expected, String replacement) throws Exception {
        delegate.rotateCookies(expected, replacement);
    }

    void clear() {
        delegate.clear();
        AccountClient.shared = null;
    }

    static void write(File target, byte[] data) throws Exception {
        AccountSessionStore.write(target, data);
    }

    static void status(Context c, JSONObject value) throws Exception {
        new AccountSessionStore(c, "apple").status(value);
        try {
            c.getContentResolver()
                    .notifyChange(
                            android.net.Uri.parse(
                                    "content://" + c.getPackageName() + ".accounts.apple/status"),
                            null);
        } catch (RuntimeException ignored) {
        }
    }
}
