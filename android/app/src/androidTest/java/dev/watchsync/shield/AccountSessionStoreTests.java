package dev.watchsync.shield;

import android.content.Context;
import android.content.ContextWrapper;

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

final class AccountSessionStoreTests {
    static Context isolated(SelfTestRunner r) {
        File root =
                new File(r.getTargetContext().getCacheDir(), "accounts-test-" + UUID.randomUUID());
        root.mkdirs();
        return new ContextWrapper(r.getTargetContext()) {
            public File getFilesDir() {
                return root;
            }
        };
    }

    static JSONObject session(String cookie) throws Exception {
        return new JSONObject().put("cookies", cookie).put("profileName", "Fixture");
    }

    static void remove(File f) {
        if (f.isDirectory()) for (File child : f.listFiles()) remove(child);
        f.delete();
    }

    interface Body {
        void run(Context c) throws Exception;
    }

    static void isolated(SelfTestRunner r, Body body) throws Exception {
        Context c = isolated(r);
        try {
            body.run(c);
        } finally {
            remove(c.getFilesDir());
        }
    }

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar vault is encrypted and relinking fences stale reader updates",
                () ->
                        isolated(
                                r,
                                c -> {
                                    AccountSessionStore h = new AccountSessionStore(c, "hotstar");
                                    JSONObject value =
                                            session("")
                                                    .put(
                                                            "headers",
                                                            new JSONObject()
                                                                    .put(
                                                                            "x-hs-usertoken",
                                                                            "fixture-account-token-long-enough-to-save")
                                                                    .put(
                                                                            "x-hs-device-id",
                                                                            "fixture-device-123"))
                                                    .put(
                                                            "session_generation",
                                                            UUID.randomUUID().toString());
                                    check(
                                            AccountSessionStore.validSession("hotstar", value),
                                            "Valid Hotstar session rejected");
                                    h.save(value);
                                    check(
                                            h.configured()
                                                    && !new String(
                                                                    Files.readAllBytes(
                                                                            h.sessionFile()
                                                                                    .toPath()),
                                                                    StandardCharsets.ISO_8859_1)
                                                            .contains("fixture-account-token"),
                                            "Account token stored in plaintext");
                                    JSONObject replacement =
                                            new JSONObject(value.toString())
                                                    .put(
                                                            "session_generation",
                                                            UUID.randomUUID().toString());
                                    h.save(replacement);
                                    boolean rejected = false;
                                    try {
                                        h.update("", value.getString("session_generation"), value);
                                    } catch (InterruptedException expected) {
                                        rejected = true;
                                    }
                                    check(
                                            rejected
                                                    && h.load()
                                                            .getString("session_generation")
                                                            .equals(
                                                                    replacement.getString(
                                                                            "session_generation")),
                                            "Old reader restored a prior profile/session");
                                    replacement
                                            .getJSONObject("headers")
                                            .put("x-hs-usertoken", "bad\r\nheader");
                                    check(
                                            !AccountSessionStore.validSession(
                                                    "hotstar", replacement),
                                            "Unsafe token accepted");
                                }));
        r.test(
                "Account saves isolate provider vaults and preserve existing links",
                () ->
                        isolated(
                                r,
                                c -> {
                                    File trakt = new File(c.getFilesDir(), "vault.bin"),
                                            plex = new File(c.getFilesDir(), "plex-vault.bin");
                                    Files.write(trakt.toPath(), new byte[] {1, 2});
                                    Files.write(plex.toPath(), new byte[] {3, 4});
                                    AccountSessionStore n = new AccountSessionStore(c, "netflix"),
                                            a = new AccountSessionStore(c, "apple");
                                    n.save(session("NetflixId=fixture-netflix"));
                                    a.save(session("media-user-token=fixture-apple"));
                                    check(
                                            n.load()
                                                            .getString("cookies")
                                                            .equals("NetflixId=fixture-netflix")
                                                    && a.load()
                                                            .getString("cookies")
                                                            .equals(
                                                                    "media-user-token=fixture-apple")
                                                    && !n.sessionFile().equals(a.sessionFile()),
                                            "Account crossed provider boundary");
                                    check(
                                            Files.readAllBytes(trakt.toPath())[1] == 2
                                                    && Files.readAllBytes(plex.toPath())[1] == 4,
                                            "Existing link changed");
                                }));
        r.test(
                "Account vault reload decrypts and never stores plaintext cookies",
                () ->
                        isolated(
                                r,
                                c -> {
                                    AccountSessionStore n = new AccountSessionStore(c, "netflix");
                                    n.save(session("NetflixId=fixture-secret"));
                                    check(
                                            !new String(
                                                                    Files.readAllBytes(
                                                                            n.sessionFile()
                                                                                    .toPath()),
                                                                    StandardCharsets.ISO_8859_1)
                                                            .contains("fixture-secret")
                                                    && new AccountSessionStore(c, "netflix")
                                                            .configured(),
                                            "Encrypted restart failed");
                                }));
        r.test(
                "Account provider and cookie validation reject mixed or unsafe inputs",
                () -> {
                    boolean rejected = false;
                    try {
                        new AccountSessionStore(r.getTargetContext(), "../escape");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(
                            rejected
                                    && !AccountSessionStore.validSession(
                                            "netflix", session("media-user-token=x"))
                                    && !AccountSessionStore.validSession(
                                            "apple", session("NetflixId=x"))
                                    && !AccountSessionStore.validSession(
                                            "apple", session("media-user-token=x\r\nInjected: x")),
                            "Invalid account accepted");
                });
        r.test(
                "Forgetting an account prevents a late reader from restoring it",
                () ->
                        isolated(
                                r,
                                c -> {
                                    AccountSessionStore n = new AccountSessionStore(c, "netflix");
                                    n.save(session("NetflixId=old"));
                                    n.clear();
                                    boolean rejected = false;
                                    try {
                                        n.update("NetflixId=old", session("NetflixId=late"));
                                    } catch (InterruptedException e) {
                                        rejected = true;
                                    }
                                    check(
                                            rejected && !n.configured(),
                                            "Forgotten account restored");
                                }));
        r.test(
                "Relinking an account prevents stale cookie rotation",
                () ->
                        isolated(
                                r,
                                c -> {
                                    AccountSessionStore a = new AccountSessionStore(c, "apple");
                                    a.save(session("media-user-token=new"));
                                    boolean rejected = false;
                                    try {
                                        a.rotateCookies(
                                                "media-user-token=old", "media-user-token=late");
                                    } catch (InterruptedException e) {
                                        rejected = true;
                                    }
                                    check(
                                            rejected
                                                    && a.load()
                                                            .getString("cookies")
                                                            .equals("media-user-token=new"),
                                            "Old reader replaced relinked account");
                                }));
    }
}
