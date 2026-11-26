package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;

final class VaultAccountTests {
    static void bootstrap(Context context, String username) throws Exception {
        Store.write(
                new File(context.getFilesDir(), "bootstrap.json"),
                new JSONObject()
                        .put(
                                "config",
                                new JSONObject()
                                        .put("username", username)
                                        .put(
                                                "cast_pin",
                                                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
                        .toString()
                        .getBytes(StandardCharsets.UTF_8));
    }

    static void run(SelfTestRunner t) {
        t.test(
                "Explicit Trakt reauthorization replaces tokens while preserving Cast trust",
                () -> {
                    t.fresh();
                    Context context = CastAuthTests.folder(t, "vault-reauthorize");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        String oldPin =
                                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
                        vault.save(
                                new JSONObject()
                                        .put("username", "example-owner")
                                        .put("client_id", "fixture-client")
                                        .put("access_token", "fixture-old-access")
                                        .put("refresh_token", "fixture-old-refresh")
                                        .put("cast_pin", oldPin)
                                        .put("cast_device_key", "fixture-public-device-key")
                                        .put("cast_device_key_sha256", "fixture-key-hash")
                                        .put("cast_trust_version", 1));
                        JSONObject config =
                                new JSONObject()
                                        .put("username", "example-owner")
                                        .put("client_id", "fixture-client")
                                        .put("access_token", "fixture-new-access")
                                        .put("refresh_token", "fixture-new-refresh")
                                        .put(
                                                "cast_pin",
                                                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff");
                        Store.write(
                                new File(context.getFilesDir(), "bootstrap.json"),
                                new JSONObject()
                                        .put("config", config)
                                        .put("replace_credentials", true)
                                        .toString()
                                        .getBytes(StandardCharsets.UTF_8));
                        vault.consume(context, t.db);
                        JSONObject after = vault.get();
                        t.check(
                                after.getString("access_token").equals("fixture-new-access")
                                        && after.getString("refresh_token")
                                                .equals("fixture-new-refresh"),
                                "Explicit reauthorization retained revoked tokens");
                        t.check(
                                after.getString("cast_pin").equals(oldPin)
                                        && after.getString("cast_device_key")
                                                .equals("fixture-public-device-key")
                                        && after.optInt("cast_trust_version") == 1,
                                "Trakt setup discarded authenticated Cast enrollment");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });

        t.test(
                "Initial provisioning accepts the configured account without a personal-name constant",
                () -> {
                    t.fresh();
                    Context context = CastAuthTests.folder(t, "vault-generic-account");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        bootstrap(context, "example-owner");
                        t.check(
                                vault.consume(context, t.db)
                                        && vault.get()
                                                .getString("username")
                                                .equals("example-owner"),
                                "Configured account rejected");
                        t.check(
                                !new File(context.getFilesDir(), "bootstrap.json").exists(),
                                "Plaintext bootstrap retained");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        t.test(
                "Reprovision cannot silently switch the Trakt account",
                () -> {
                    t.fresh();
                    Context context = CastAuthTests.folder(t, "vault-owner-guard");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        vault.save(
                                new JSONObject()
                                        .put("username", "example-owner")
                                        .put("access_token", "fixture-token"));
                        for (String username : new String[] {"", "other-owner"}) {
                            bootstrap(context, username);
                            boolean rejected = false;
                            try {
                                vault.consume(context, t.db);
                            } catch (SecurityException expected) {
                                rejected = true;
                            }
                            t.check(
                                    rejected
                                            && vault.get()
                                                    .getString("access_token")
                                                    .equals("fixture-token")
                                            && vault.get()
                                                    .getString("username")
                                                    .equals("example-owner"),
                                    "Account guard changed encrypted config");
                        }
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
    }
}
