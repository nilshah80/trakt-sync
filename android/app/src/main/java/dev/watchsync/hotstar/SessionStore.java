package dev.watchsync.hotstar;

import android.content.Context;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.File;

/** Separate encrypted Hotstar credentials; the tracking process receives metadata only. */
final class SessionStore {
    final AccountSessionStore delegate;

    SessionStore(Context c) {
        delegate = new AccountSessionStore(c, "hotstar");
    }

    JSONObject load() throws Exception {
        return delegate.load();
    }

    void save(JSONObject value) throws Exception {
        delegate.save(value);
    }

    void update(JSONObject old, JSONObject value) throws Exception {
        delegate.update(old.optString("cookies"), old.getString("session_generation"), value);
    }

    static File directory(Context c) {
        return AccountSessionStore.directory(c, "hotstar");
    }

    static void status(Context c, JSONObject value) throws Exception {
        new AccountSessionStore(c, "hotstar").status(value);
    }
}
