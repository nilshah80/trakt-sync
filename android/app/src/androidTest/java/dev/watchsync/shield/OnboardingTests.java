package dev.watchsync.shield;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class OnboardingTests {
    static final String CLIENT = "synthetic-trakt-client-for-isolated-tests";

    static JSONObject tokens() throws Exception {
        return new JSONObject()
                .put("access_token", "synthetic-access-token-value")
                .put("refresh_token", "synthetic-refresh-token-value")
                .put("created_at", Store.now())
                .put("expires_in", 604800)
                .put("token_type", "bearer");
    }

    static Http.Reply reply(int status, JSONObject body) {
        return new Http.Reply(status, body == null ? "" : body.toString(), 1);
    }

    static JSONObject codes() throws Exception {
        return new JSONObject()
                .put("device_code", "synthetic-device-code-value")
                .put("user_code", "ABCD-1234")
                .put("verification_url", "https://trakt.tv/activate")
                .put("expires_in", 600)
                .put("interval", 5);
    }

    static final class Rig implements TraktDeviceAuth.Gateway, TraktDeviceAuth.Clock {
        long now = 1000;
        final ArrayDeque<Http.Reply> replies = new ArrayDeque<>();
        final List<String> urls = new ArrayList<>();

        public long millis() {
            return now;
        }

        public Http.Reply call(String url, JSONObject headers, JSONObject payload)
                throws Exception {
            SelfTestRunner.check(
                    url.equals(TraktDeviceAuth.AUTH + "/oauth/device/code")
                            || url.equals(TraktDeviceAuth.AUTH + "/oauth/device/token")
                            || url.equals(TraktDeviceAuth.API + "/users/settings"),
                    "Unexpected network operation");
            if (url.endsWith("/users/settings"))
                SelfTestRunner.check(
                        payload == null
                                && headers.getString("Authorization")
                                        .equals("Bearer synthetic-access-token-value"),
                        "Wrong account verification");
            else
                SelfTestRunner.check(
                        payload.getString("client_id").equals(CLIENT), "Wrong OAuth client");
            urls.add(url);
            return replies.remove();
        }

        TraktDeviceAuth start() throws Exception {
            replies.add(reply(200, codes()));
            TraktDeviceAuth session = new TraktDeviceAuth(CLIENT, this, this);
            session.start();
            return session;
        }

        void advance() {
            now += 5000;
        }
    }

    interface Check {
        void run() throws Exception;
    }

    static void fails(Check check) throws Exception {
        boolean failed = false;
        try {
            check.run();
        } catch (Exception expected) {
            failed = true;
        }
        SelfTestRunner.check(failed, "Invalid authorization accepted");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "APK updates restart enabled tracking but never override an explicit stop",
                () -> {
                    Context context = r.getTargetContext();
                    int[] starts = {0};
                    Context routed =
                            new ContextWrapper(context) {
                                public android.content.ComponentName startForegroundService(
                                        Intent intent) {
                                    starts[0]++;
                                    return intent.getComponent();
                                }
                            };
                    try {
                        for (boolean enabled : new boolean[] {false, true}) {
                            context.getSharedPreferences("tracking-control", 0)
                                    .edit()
                                    .putBoolean("enabled", enabled)
                                    .commit();
                            int before = starts[0];
                            new BootReceiver()
                                    .onReceive(
                                            routed, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
                            new BootReceiver().onReceive(routed, new Intent("unrelated.action"));
                            SelfTestRunner.check(
                                    starts[0] - before == (enabled ? 1 : 0),
                                    "Update changed tracking preference");
                        }
                    } finally {
                        context.getSharedPreferences("tracking-control", 0)
                                .edit()
                                .putBoolean("enabled", true)
                                .commit();
                    }
                });
        r.test(
                "Setup launch failure returns on the UI thread without persisting a request",
                () -> {
                    Context refused =
                            new ContextWrapper(r.getTargetContext()) {
                                public android.content.ComponentName startForegroundService(
                                        Intent intent) {
                                    throw new IllegalStateException("synthetic launch failure");
                                }
                            };
                    CountDownLatch done = new CountDownLatch(1);
                    boolean[] result = {false};
                    SyncService.setup(
                            refused,
                            (vault, store) -> {
                                throw new AssertionError("Failed launch applied setup");
                            },
                            error -> {
                                result[0] =
                                        error != null
                                                && android.os.Looper.myLooper()
                                                        == android.os.Looper.getMainLooper();
                                done.countDown();
                            });
                    SelfTestRunner.check(
                            done.await(5, TimeUnit.SECONDS) && result[0],
                            "Setup failure escaped the UI callback");
                });
        r.test(
                "TV authorization rejects invalid client IDs and foreign verification origins",
                () -> {
                    for (String id :
                            new String[] {
                                "", "short", "https://wrong.example/client", CLIENT + "\n"
                            }) fails(() -> TraktDeviceAuth.validateClientId(id));
                    for (String url :
                            new String[] {
                                "http://trakt.tv/activate",
                                "https://trakt.tv.evil.example",
                                "https://trakt.tv@evil.example",
                                "https://trakt.tv:8443/activate",
                                "file:///tmp/code"
                            })
                        SelfTestRunner.check(
                                !TraktDeviceAuth.verificationUrlAllowed(url),
                                "Untrusted verification URL");
                    SelfTestRunner.check(
                            TraktDeviceAuth.verificationUrlAllowed(
                                    "https://auth.trakt.tv/activate"),
                            "Official URL rejected");
                });
        r.test(
                "Device-code response bounds reject malformed polling or display data",
                () -> {
                    for (String key :
                            new String[] {
                                "interval",
                                "expires_in",
                                "user_code",
                                "device_code",
                                "verification_url"
                            }) {
                        Rig rig = new Rig();
                        JSONObject code =
                                codes().put(
                                                key,
                                                key.equals("interval") || key.equals("expires_in")
                                                        ? 0
                                                        : "bad");
                        rig.replies.add(reply(200, code));
                        fails(() -> new TraktDeviceAuth(CLIENT, rig, rig).start());
                    }
                });
        r.test(
                "Device authorization honors cadence, 429 and account-only retry after token issue",
                () -> {
                    Rig rig = new Rig();
                    TraktDeviceAuth session = rig.start();
                    SelfTestRunner.check(
                            session.poll() == null && rig.urls.size() == 1,
                            "Polled before server interval");
                    rig.replies.add(reply(400, null));
                    rig.advance();
                    session.poll();
                    rig.replies.add(reply(429, null));
                    rig.advance();
                    session.poll();
                    int calls = rig.urls.size();
                    rig.advance();
                    session.poll();
                    SelfTestRunner.check(rig.urls.size() == calls, "429 slowdown ignored");
                    rig.replies.add(reply(200, tokens()));
                    rig.replies.add(reply(503, null));
                    rig.advance();
                    session.poll();
                    SelfTestRunner.check(
                            session.phase.equals("verifying_account"),
                            "Issued token was discarded");
                    rig.replies.add(
                            reply(
                                    200,
                                    new JSONObject()
                                            .put(
                                                    "user",
                                                    new JSONObject()
                                                            .put("username", "fixture-owner"))));
                    rig.now += 10000;
                    TraktDeviceAuth.Grant grant = session.poll();
                    SelfTestRunner.check(
                            grant != null
                                    && grant.username.equals("fixture-owner")
                                    && rig.urls.size() == 6
                                    && rig.urls.get(5).endsWith("/users/settings"),
                            "Wrong OAuth retry route");
                    fails(() -> session.poll());
                });
        r.test(
                "Denied, consumed, invalid and expired device codes stop without a grant",
                () -> {
                    for (int status : new int[] {401, 404, 409, 410, 418}) {
                        Rig rig = new Rig();
                        TraktDeviceAuth session = rig.start();
                        rig.replies.add(reply(status, null));
                        rig.advance();
                        fails(() -> session.poll());
                        SelfTestRunner.check(
                                rig.urls.size() == 2, "Terminal OAuth response retried");
                    }
                    Rig rig = new Rig();
                    TraktDeviceAuth session = rig.start();
                    rig.now += 601000;
                    fails(() -> session.poll());
                    SelfTestRunner.check(rig.urls.size() == 1, "Expired code sent to server");
                });
        r.test(
                "Cancellation makes no further OAuth calls; invalid tokens never verify an account",
                () -> {
                    Rig rig = new Rig();
                    TraktDeviceAuth session = rig.start();
                    session.cancel();
                    rig.advance();
                    fails(() -> session.poll());
                    SelfTestRunner.check(rig.urls.size() == 1, "Cancelled authorization polled");
                    for (JSONObject value :
                            new JSONObject[] {
                                tokens().put("access_token", ""),
                                tokens().put("expires_in", -1),
                                tokens().put("token_type", "other")
                            }) {
                        Rig invalid = new Rig();
                        TraktDeviceAuth pending = invalid.start();
                        invalid.replies.add(reply(200, value));
                        invalid.advance();
                        fails(() -> pending.poll());
                        SelfTestRunner.check(
                                invalid.urls.size() == 2, "Invalid token used for account request");
                    }
                });
        r.test(
                "Native same-account connection preserves receiver identity, state and writer"
                        + " choice",
                () -> {
                    Context context = CastAuthTests.folder(r, "setup-vault");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        vault.save(
                                new JSONObject()
                                        .put("cast_pin", "fixture-pin")
                                        .put("cast_device_key", "fixture-key")
                                        .put("execute", false)
                                        .put(
                                                "redirect_uri",
                                                "https://example.invalid/owned-callback"));
                        vault.connectTrakt(CLIENT, tokens(), "fixture-owner");
                        SelfTestRunner.check(
                                TraktDeviceAuth.configured(vault.get())
                                        && !vault.execute()
                                        && vault.get()
                                                .getString("cast_device_key")
                                                .equals("fixture-key"),
                                "Connection erased independent settings");
                        vault.enableWriter();
                        String before = vault.get().toString();
                        fails(() -> vault.connectTrakt(CLIENT, tokens(), "different-owner"));
                        SelfTestRunner.check(
                                vault.get().toString().equals(before),
                                "Wrong account modified vault");
                        vault.connectTrakt(
                                CLIENT,
                                tokens().put("refresh_token", "synthetic-reauthorized-refresh"),
                                "fixture-owner");
                        SelfTestRunner.check(
                                vault.execute()
                                        && vault.get().getString("cast_pin").equals("fixture-pin")
                                        && vault.get()
                                                .getString("redirect_uri")
                                                .equals("https://example.invalid/owned-callback")
                                        && vault.get()
                                                .getString("refresh_token")
                                                .equals("synthetic-reauthorized-refresh"),
                                "Reauthorization lost settings");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        r.test(
                "Incomplete native setup cannot enable Trakt writes",
                () -> {
                    Context context = CastAuthTests.folder(r, "setup-incomplete");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        fails(() -> vault.enableWriter());
                        vault.connectTrakt(CLIENT, tokens(), "fixture-owner");
                        fails(() -> vault.enableWriter());
                        SelfTestRunner.check(!vault.execute(), "Unenrolled setup enabled writer");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        r.test(
                "Explicit loopback first-use enrolls one key; failed proof and reenrollment are"
                        + " refused",
                () -> {
                    r.fresh();
                    Context context = CastAuthTests.folder(r, "setup-cast");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        JSONObject fixture = CastAuthTests.fixture(r);
                        Vault vault = new Vault(context);
                        CastTrust trust = new CastTrust(vault, r.db);
                        byte[] tls = CastAuthTests.bytes(fixture, "tls_one"),
                                nonce = CastAuthTests.bytes(fixture, "nonce");
                        fails(
                                () ->
                                        trust.accept(
                                                trust.snapshot(),
                                                tls,
                                                CastAuthTests.bytes(
                                                        fixture, "response_bad_signature"),
                                                nonce,
                                                fixture.getDouble("verification_epoch"),
                                                true));
                        SelfTestRunner.check(
                                vault.get().optString("cast_device_key").isEmpty(),
                                "Failed enrollment saved identity");
                        trust.accept(
                                trust.snapshot(),
                                tls,
                                CastAuthTests.bytes(fixture, "response_one"),
                                nonce,
                                fixture.getDouble("verification_epoch"),
                                true);
                        SelfTestRunner.check(
                                vault.get()
                                                .getString("cast_device_key")
                                                .equals(fixture.getString("device_spki"))
                                        && r.db.get("cast_auth_status")
                                                .getString("method")
                                                .equals("device_key_enrolled_on_loopback_first_use")
                                        && r.db.get("cast_auth_status").getInt("tls_pin_renewals")
                                                == 0,
                                "Initial trust mislabeled or missing");
                        fails(
                                () ->
                                        trust.accept(
                                                trust.snapshot(),
                                                tls,
                                                CastAuthTests.bytes(fixture, "response_one"),
                                                nonce,
                                                fixture.getDouble("verification_epoch"),
                                                true));
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        r.test(
                "Setup tasks run on the sole worker while stopped without observing or network"
                        + " writes",
                () -> {
                    Context context = r.getTargetContext();
                    SelfTestRunner.check(
                            context.getPackageName().equals("dev.watchsync.shield.tests"),
                            "Wrong test UID");
                    Context routed =
                            new ContextWrapper(context) {
                                public android.content.ComponentName startForegroundService(
                                        Intent intent) {
                                    return context.startForegroundService(
                                            intent.setClass(context, LifecycleTestService.class));
                                }
                            };
                    Intent service = new Intent(context, LifecycleTestService.class);
                    context.getSharedPreferences("tracking-control", 0)
                            .edit()
                            .putBoolean("enabled", false)
                            .commit();
                    context.deleteDatabase("watchsync.db");
                    new java.io.File(context.getFilesDir(), "vault.bin").delete();
                    LifecycleTestService.reset();
                    LifecycleTestService.setupMode = true;
                    CountDownLatch done = new CountDownLatch(1);
                    Exception[] error = {null};
                    long calls = Http.requests;
                    try {
                        SyncService.setup(
                                routed,
                                (vault, store) ->
                                        vault.connectTrakt(CLIENT, tokens(), "fixture-owner"),
                                failure -> {
                                    error[0] = failure;
                                    done.countDown();
                                });
                        SelfTestRunner.check(
                                done.await(10, TimeUnit.SECONDS) && error[0] == null,
                                "Setup task did not complete");
                        SelfTestRunner.check(
                                TraktDeviceAuth.configured(new Vault(context).get())
                                        && !context.getSharedPreferences("tracking-control", 0)
                                                .getBoolean("enabled", true)
                                        && Http.requests == calls,
                                "Setup resumed playback or made network writes");
                    } finally {
                        context.stopService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.setupExited.await(10, TimeUnit.SECONDS),
                                "Setup worker still owns storage during cleanup");
                        LifecycleTestService.setupMode = false;
                        context.getSharedPreferences("tracking-control", 0)
                                .edit()
                                .putBoolean("enabled", true)
                                .commit();
                        context.deleteDatabase("watchsync.db");
                        new java.io.File(context.getFilesDir(), "vault.bin").delete();
                    }
                });
    }

    static void liveCast(SelfTestRunner r) {
        r.test(
                "Real fresh isolated Cast enrollment needs no copied pin, account or privileged"
                        + " grant",
                () -> {
                    SelfTestRunner.check(
                            r.getTargetContext()
                                    .getPackageName()
                                    .equals("dev.watchsync.shield.tests"),
                            "Wrong test UID");
                    r.fresh();
                    Context context = CastAuthTests.folder(r, "setup-live-cast");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    long requests = Http.requests;
                    try {
                        Vault vault = new Vault(context);
                        SelfTestRunner.check(
                                vault.get().length() == 0, "Live first-use test has prior trust");
                        CastClient.enrollLocal(vault, r.db);
                        JSONObject after = vault.get();
                        SelfTestRunner.check(
                                after.getString("cast_pin").matches("[0-9a-f]{64}")
                                        && !after.getString("cast_device_key").isEmpty()
                                        && r.db.get("cast_auth_status")
                                                .getString("method")
                                                .equals("device_key_enrolled_on_loopback_first_use")
                                        && after.optString("access_token").isEmpty()
                                        && !vault.execute()
                                        && Http.requests == requests,
                                "Fresh local enrollment failed or used account/network writes");
                        CastClient.enrollLocal(vault, r.db);
                        SelfTestRunner.check(
                                vault.get().toString().equals(after.toString()),
                                "Existing trust was re-enrolled");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
    }
}
