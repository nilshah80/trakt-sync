package dev.watchsync.netflix;

import android.content.Context;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.File;

/** Provider-specific files and keys inside the single Watch Sync app. */
final class SessionStore {
    final AccountSessionStore delegate;

    SessionStore(Context context) {
        delegate = new AccountSessionStore(context, "netflix");
    }

    static File directory(Context c) {
        return AccountSessionStore.directory(c, "netflix");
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

    void update(String expected, JSONObject value) throws Exception {
        delegate.update(expected, value);
    }

    void clear() {
        delegate.clear();
    }

    static void write(File target, byte[] data) throws Exception {
        AccountSessionStore.write(target, data);
    }

    static void status(Context c, JSONObject value) throws Exception {
        new AccountSessionStore(c, "netflix").status(value);
    }
}
