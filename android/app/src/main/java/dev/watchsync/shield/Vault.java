package dev.watchsync.shield;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Vault {
    private final String alias;
    private final File file;
    private JSONObject config;

    Vault(Context context) throws Exception {
        this(context, "vault.bin", "watchsync-config-v1");
    }

    Vault(Context context, String name, String alias) throws Exception {
        this.alias = alias;
        file = new File(context.getFilesDir(), name);
        config = file.exists() ? decrypt(Files.readAllBytes(file.toPath())) : new JSONObject();
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(alias)) {
            KeyGenerator g =
                    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(
                    new KeyGenParameterSpec.Builder(
                                    alias,
                                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build());
            g.generateKey();
        }
        return (SecretKey) store.getKey(alias, null);
    }

    private JSONObject decrypt(byte[] value) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(value);
        int length = b.getInt();
        if (length != 12 || b.remaining() < length + 16)
            throw new SecurityException("Invalid vault");
        byte[] iv = new byte[length];
        b.get(iv);
        byte[] ciphertext = new byte[b.remaining()];
        b.get(ciphertext);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new JSONObject(new String(c.doFinal(ciphertext), StandardCharsets.UTF_8));
    }

    synchronized JSONObject get() throws Exception {
        return new JSONObject(config.toString());
    }

    synchronized boolean execute() {
        return config.optBoolean("execute", false);
    }

    // Called only by the existing worker, serially with token refresh and trust updates.
    synchronized void connectTrakt(String clientId, JSONObject tokens, String username)
            throws Exception {
        TraktDeviceAuth.validateClientId(clientId);
        TraktDeviceAuth.validateTokens(tokens);
        if (username == null || username.trim().isEmpty() || username.length() > 80)
            throw new SecurityException("Invalid Trakt account");
        JSONObject next = get();
        if (!next.optString("username").isEmpty() && !next.getString("username").equals(username))
            throw new SecurityException("Reconnect the existing Trakt account");
        next.put("client_id", clientId)
                .put("username", username)
                .put(
                        "redirect_uri",
                        next.optString("redirect_uri", "http://localhost:8765/callback"));
        for (String name :
                new String[] {"access_token", "refresh_token", "created_at", "expires_in"})
            next.put(name, tokens.get(name));
        save(next);
    }

    synchronized void enableWriter() throws Exception {
        JSONObject next = get();
        if (!TraktDeviceAuth.configured(next) || next.optString("cast_device_key").isEmpty())
            throw new IllegalStateException("Complete Trakt and receiver setup first");
        save(next.put("execute", true));
    }

    synchronized void save(JSONObject value) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(),
                cipher = c.doFinal(value.toString().getBytes(StandardCharsets.UTF_8));
        Store.write(
                file,
                ByteBuffer.allocate(4 + iv.length + cipher.length)
                        .putInt(iv.length)
                        .put(iv)
                        .put(cipher)
                        .array());
        config = new JSONObject(value.toString());
    }

    synchronized boolean rememberCastTrust(
            String expectedPin, String expectedKey, CastAuth.Verified proof) throws Exception {
        JSONObject current = get();
        String pin = current.optString("cast_pin"), key = current.optString("cast_device_key");
        if ((!CastAuth.same(pin, expectedPin) && !CastAuth.same(pin, proof.pin))
                || (!CastAuth.same(key, expectedKey) && !CastAuth.same(key, proof.key)))
            throw new SecurityException("Receiver trust changed during authentication");
        if (CastAuth.same(pin, proof.pin) && CastAuth.same(key, proof.key)) return false;
        current.put("cast_pin", proof.pin)
                .put("cast_device_key", proof.key)
                .put("cast_device_key_sha256", proof.keyHash)
                .put("cast_trust_version", 1)
                .put("cast_trust_updated_at", Store.now());
        save(current);
        return true;
    }

    synchronized boolean consume(Context context, Store store) throws Exception {
        // A paired ADB maintenance operation can update only the public receiver
        // fingerprint. Never re-import or export either account's credentials.
        boolean pinChanged = false;
        File pinFile = new File(context.getFilesDir(), "cast-pin.txt");
        if (pinFile.exists()) {
            String pin =
                    new String(Files.readAllBytes(pinFile.toPath()), StandardCharsets.UTF_8).trim();
            if (!pin.matches("[0-9a-f]{64}")) throw new SecurityException("Invalid receiver pin");
            JSONObject updated = get().put("cast_pin", pin);
            save(updated);
            if (!pinFile.delete())
                throw new IllegalStateException("Could not remove receiver pin update");
            pinChanged = true;
            store.event(
                    "receiver_pin_updated",
                    new JSONObject().put("at", Store.now()).put("paired_adb_maintenance", true));
        }
        File bootstrap = new File(context.getFilesDir(), "bootstrap.json");
        if (!bootstrap.exists()) return pinChanged;
        JSONObject value =
                new JSONObject(
                        new String(Files.readAllBytes(bootstrap.toPath()), StandardCharsets.UTF_8));
        JSONObject next = value.getJSONObject("config");
        if (!next.optString("cast_pin").matches("[0-9a-f]{64}"))
            throw new SecurityException("Invalid local receiver pin");
        String username = next.optString("username");
        if (username.trim().isEmpty()
                || username.length() > 80
                || (!config.optString("username").isEmpty()
                        && !config.getString("username").equals(username)))
            throw new SecurityException("Unexpected account");
        // After ownership moves to Shield, its rotated refresh token is authoritative.
        // A later APK update or mode change must not restore a stale Mac token copy.
        if (!value.optBoolean("replace_credentials")
                && !config.optString("access_token").isEmpty()
                && config.optString("client_id").equals(next.optString("client_id"))) {
            for (String name :
                    new String[] {"access_token", "refresh_token", "created_at", "expires_in"})
                if (config.has(name)) next.put(name, config.get(name));
        }
        // Trakt reauthorization/mode changes do not reset the independently
        // authenticated local Cast identity or its current certificate pin.
        if (!config.optString("cast_device_key").isEmpty()) {
            for (String name :
                    new String[] {
                        "cast_pin",
                        "cast_device_key",
                        "cast_device_key_sha256",
                        "cast_trust_version",
                        "cast_trust_updated_at"
                    }) if (config.has(name)) next.put(name, config.get(name));
        }
        save(next);
        store.importState(value.optJSONObject("state"));
        if (!bootstrap.delete())
            throw new IllegalStateException("Could not remove provisioning file");
        return true;
    }
}
