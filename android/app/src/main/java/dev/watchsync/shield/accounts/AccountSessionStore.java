package dev.watchsync.shield.accounts;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Separate provider vaults, shared implementation; never touches Trakt/Plex state. */
public final class AccountSessionStore {
    static final Object LOCK = new Object();
    final String provider;
    final File directory;

    public AccountSessionStore(Context context, String provider) {
        this.provider = checked(provider);
        directory = directory(context, provider);
    }

    static String checked(String provider) {
        if (!"netflix".equals(provider) && !"apple".equals(provider) && !"hotstar".equals(provider))
            throw new IllegalArgumentException("Unknown account");
        return provider;
    }

    public static File directory(Context c, String provider) {
        File d = new File(c.getFilesDir(), "accounts/" + checked(provider));
        if (!d.isDirectory() && !d.mkdirs() && !d.isDirectory())
            throw new IllegalStateException("Account storage unavailable");
        return d;
    }

    interface Operation<T> {
        T run() throws Exception;
    }

    <T> T locked(Operation<T> operation) throws Exception {
        synchronized (LOCK) {
            try (RandomAccessFile file =
                            new RandomAccessFile(new File(directory, "session.lock"), "rw");
                    FileLock guard = file.getChannel().lock()) {
                return operation.run();
            }
        }
    }

    SecretKey key() throws Exception {
        String alias = "watchsync-account-" + provider + "-v1";
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (!keys.containsAlias(alias)) {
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
        return (SecretKey) keys.getKey(alias, null);
    }

    public File sessionFile() {
        return new File(directory, "session.bin");
    }

    JSONObject readLocked() throws Exception {
        if (!sessionFile().exists()) return new JSONObject();
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(sessionFile().toPath()));
        if (b.remaining() < 32 || b.getInt() != 12)
            throw new SecurityException("Invalid account vault");
        byte[] iv = new byte[12], encrypted = new byte[b.remaining() - 12];
        b.get(iv);
        b.get(encrypted);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new JSONObject(new String(c.doFinal(encrypted), StandardCharsets.UTF_8));
    }

    void writeLocked(JSONObject session) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(),
                value = c.doFinal(session.toString().getBytes(StandardCharsets.UTF_8));
        write(
                sessionFile(),
                ByteBuffer.allocate(4 + iv.length + value.length)
                        .putInt(iv.length)
                        .put(iv)
                        .put(value)
                        .array());
    }

    public JSONObject load() throws Exception {
        return locked(() -> readLocked());
    }

    public void save(JSONObject session) throws Exception {
        locked(
                () -> {
                    writeLocked(session);
                    return null;
                });
    }

    public void update(String expectedCookies, JSONObject session) throws Exception {
        update(expectedCookies, null, session);
    }

    public void update(String expectedCookies, String generation, JSONObject session)
            throws Exception {
        locked(
                () -> {
                    if (!sessionFile().exists()
                            || !readLocked().optString("cookies").equals(expectedCookies)
                            || generation != null
                                    && !generation.equals(
                                            readLocked().optString("session_generation")))
                        throw new InterruptedException("Account changed during read");
                    writeLocked(session);
                    return null;
                });
    }

    public void rotateCookies(String expected, String replacement) throws Exception {
        locked(
                () -> {
                    if (!sessionFile().exists()) throw new InterruptedException("Account removed");
                    JSONObject value = readLocked();
                    if (!value.optString("cookies").equals(expected))
                        throw new InterruptedException("Account changed during read");
                    value.put("cookies", replacement)
                            .put("saved_at_epoch_ms", System.currentTimeMillis());
                    writeLocked(value);
                    return null;
                });
    }

    public void clear() {
        try {
            locked(
                    () -> {
                        new AtomicFile(sessionFile()).delete();
                        for (String name :
                                new String[] {
                                    "status.json", "observations.json", "last-refresh.json"
                                }) new File(directory, name).delete();
                        return null;
                    });
        } catch (Exception e) {
            throw new IllegalStateException("Could not clear account", e);
        }
    }

    static String cookie(String header, String name) {
        for (String pair : header.split(";")) {
            int equal = pair.indexOf('=');
            if (equal > 0 && pair.substring(0, equal).trim().equals(name))
                return pair.substring(equal + 1).trim();
        }
        return "";
    }

    public static boolean validSession(String provider, JSONObject session) {
        checked(provider);
        String cookies = session.optString("cookies");
        if (cookies.length() > 65536 || cookies.contains("\r") || cookies.contains("\n"))
            return false;
        if ("hotstar".equals(provider)) {
            JSONObject headers = session.optJSONObject("headers");
            String token = headers == null ? "" : headers.optString("x-hs-usertoken");
            return token.length() >= 32
                    && token.length() <= 16384
                    && !token.contains("\r")
                    && !token.contains("\n")
                    && headers.optString("x-hs-device-id").matches("[A-Za-z0-9_-]{8,128}")
                    && session.optString("session_generation").matches("[a-f0-9-]{36}");
        }
        if (cookies.isEmpty()) return false;
        return "netflix".equals(provider)
                ? !cookie(cookies, "NetflixId").isEmpty()
                        || !cookie(cookies, "SecureNetflixId").isEmpty()
                : !cookie(cookies, "media-user-token").isEmpty();
    }

    public boolean configured() throws Exception {
        return validSession(provider, load());
    }

    public JSONObject readStatus() throws Exception {
        File f = new File(directory, "status.json");
        return f.exists()
                ? new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                : new JSONObject();
    }

    public void status(JSONObject value) throws Exception {
        value.put("updated_at_epoch_ms", System.currentTimeMillis())
                .put("read_only", true)
                .put("trakt_writes_enabled", false)
                .put("mac_required", false)
                .put("pid", android.os.Process.myPid());
        write(
                new File(directory, "status.json"),
                value.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    public static void write(File target, byte[] bytes) throws Exception {
        AtomicFile file = new AtomicFile(target);
        FileOutputStream out = file.startWrite();
        try {
            out.write(bytes);
            file.finishWrite(out);
        } catch (Exception e) {
            file.failWrite(out);
            throw e;
        }
    }
}
