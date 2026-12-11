package dev.watchsync.shield;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Opt-in real authorization in the isolated UID; never enables playback or history writes. */
final class LiveSetupTests {
    static void report(Context context, JSONObject value) throws Exception {
        Store.write(
                new File(context.getFilesDir(), "setup-proof.json"),
                value.toString().getBytes(StandardCharsets.UTF_8));
    }

    static void apply(Context context, SyncService.SetupWork work) throws Exception {
        Context routed =
                new ContextWrapper(context) {
                    public android.content.ComponentName startForegroundService(Intent intent) {
                        return context.startForegroundService(
                                intent.setClass(context, LifecycleTestService.class));
                    }
                };
        CountDownLatch done = new CountDownLatch(1);
        Exception[] failure = {null};
        SyncService.setup(
                routed,
                work,
                error -> {
                    failure[0] = error;
                    done.countDown();
                });
        SelfTestRunner.check(done.await(30, TimeUnit.SECONDS), "Setup worker timed out");
        if (failure[0] != null) throw failure[0];
    }

    static void run(SelfTestRunner runner, boolean reopen) {
        runner.test(
                reopen
                        ? "Real isolated Trakt account and receiver trust survive process restart"
                        : "Fresh isolated enrollment and real Trakt approval preserve stopped"
                              + " ownership",
                () -> {
                    Context context = runner.getTargetContext();
                    SelfTestRunner.check(
                            context.getPackageName().equals("dev.watchsync.shield.tests"),
                            "Live setup requires the isolated UID");
                    if (reopen) {
                        Vault vault = new Vault(context);
                        JSONObject config = vault.get();
                        SelfTestRunner.check(
                                TraktDeviceAuth.configured(config) && !vault.execute(),
                                "Saved setup is missing or enabled writes");
                        Http.Reply reply =
                                Http.call(
                                        TraktDeviceAuth.API + "/users/settings",
                                        new TraktDeviceAuth(config.getString("client_id"))
                                                .headers()
                                                .put(
                                                        "Authorization",
                                                        "Bearer "
                                                                + config.getString("access_token")),
                                        null,
                                        262144);
                        SelfTestRunner.check(
                                reply.code == 200
                                        && config.getString("username")
                                                .equals(
                                                        reply.object()
                                                                .getJSONObject("user")
                                                                .getString("username")),
                                "Saved authorization failed account verification");
                        report(
                                context,
                                new JSONObject()
                                        .put("phase", "reopened")
                                        .put("account_verified", true)
                                        .put(
                                                "receiver_enrolled",
                                                !config.optString("cast_device_key").isEmpty())
                                        .put("writer_enabled", false)
                                        .put("process", android.os.Process.myPid()));
                        return;
                    }
                    SelfTestRunner.check(
                            new Vault(context).get().length() == 0, "Fresh UID required");
                    File client = new File(context.getFilesDir(), "setup-client-id.txt");
                    String clientId =
                            new String(Files.readAllBytes(client.toPath()), StandardCharsets.UTF_8)
                                    .trim();
                    SelfTestRunner.check(client.delete(), "Temporary Client ID was not removed");
                    context.getSharedPreferences("tracking-control", 0)
                            .edit()
                            .putBoolean("enabled", false)
                            .commit();
                    LifecycleTestService.reset();
                    LifecycleTestService.setupMode = true;
                    try {
                        apply(context, (vault, store) -> CastClient.enrollLocal(vault, store));
                        TraktDeviceAuth auth = new TraktDeviceAuth(clientId);
                        auth.start();
                        report(
                                context,
                                new JSONObject()
                                        .put("phase", "awaiting_approval")
                                        .put("verification_url", auth.verificationUrl)
                                        .put("user_code", auth.userCode));
                        TraktDeviceAuth.Grant grant = null;
                        while (grant == null) {
                            Thread.sleep(1000);
                            grant = auth.poll();
                        }
                        final TraktDeviceAuth.Grant approved = grant;
                        apply(
                                context,
                                (vault, store) -> {
                                    vault.connectTrakt(
                                            approved.clientId, approved.tokens, approved.username);
                                    SelfTestRunner.check(
                                            store.rows("SELECT id FROM outbox").length() == 0,
                                            "Setup queued a playback write");
                                    SelfTestRunner.check(
                                            !vault.execute(), "Authorization enabled writes");
                                    vault.enableWriter();
                                    SelfTestRunner.check(
                                            vault.execute(),
                                            "Completed setup cannot enable writer");
                                    vault.save(vault.get().put("execute", false));
                                });
                        Vault saved = new Vault(context);
                        JSONObject config = saved.get();
                        String encrypted =
                                new String(
                                        Files.readAllBytes(
                                                new File(context.getFilesDir(), "vault.bin")
                                                        .toPath()),
                                        StandardCharsets.ISO_8859_1);
                        SelfTestRunner.check(
                                TraktDeviceAuth.configured(config)
                                        && !saved.execute()
                                        && !context.getSharedPreferences("tracking-control", 0)
                                                .getBoolean("enabled", true)
                                        && !encrypted.contains(config.getString("access_token"))
                                        && !encrypted.contains(config.getString("refresh_token")),
                                "Setup lost encrypted stopped ownership");
                        report(
                                context,
                                new JSONObject()
                                        .put("phase", "authorized")
                                        .put("account_verified", true)
                                        .put(
                                                "receiver_enrolled",
                                                !config.optString("cast_device_key").isEmpty())
                                        .put("encrypted_at_rest", true)
                                        .put("writer_enabled", false)
                                        .put("process", android.os.Process.myPid()));
                    } finally {
                        context.stopService(new Intent(context, LifecycleTestService.class));
                        SelfTestRunner.check(
                                LifecycleTestService.setupExited.await(10, TimeUnit.SECONDS),
                                "Setup worker did not stop");
                        LifecycleTestService.setupMode = false;
                    }
                });
    }
}
