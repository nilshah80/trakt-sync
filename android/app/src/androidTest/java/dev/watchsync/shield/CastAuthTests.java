package dev.watchsync.shield;

import android.content.Context;
import android.content.ContextWrapper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Arrays;
import java.util.Base64;

/** Public synthetic vectors; optional live probe runs only in the isolated test UID. */
final class CastAuthTests {
    static byte[] bytes(JSONObject f, String key) throws Exception {
        return Base64.getDecoder().decode(f.getString(key));
    }

    static JSONObject fixture(SelfTestRunner r) throws Exception {
        return new JSONObject(r.fixture("cast_auth_fixture.json"));
    }

    static CastAuth.Verified verify(
            JSONObject f, String tls, String response, String expectedPin, String key)
            throws Exception {
        return CastAuth.verify(
                bytes(f, tls),
                bytes(f, response),
                bytes(f, "nonce"),
                expectedPin,
                key,
                f.getDouble("verification_epoch"));
    }

    static String pin(JSONObject f, String tls) throws Exception {
        return CastAuth.hash(bytes(f, tls));
    }

    static void reject(String code, SelfTestRunner.Test action) throws Exception {
        try {
            action.run();
        } catch (CastAuth.Failure e) {
            SelfTestRunner.check(e.code.equals(code), "Unexpected rejection: " + e.code);
            return;
        }
        throw new AssertionError("Invalid authentication accepted");
    }

    static Context folder(SelfTestRunner r, String name) {
        File directory = new File(r.getTargetContext().getFilesDir(), name);
        directory.mkdirs();
        return new ContextWrapper(r.getTargetContext()) {
            public File getFilesDir() {
                return directory;
            }
        };
    }

    static Vault vault(SelfTestRunner r, JSONObject f) throws Exception {
        r.fresh();
        Vault vault = new Vault(folder(r, "cast-auth-test-vault"));
        vault.save(
                new JSONObject()
                        .put("cast_pin", pin(f, "tls_one"))
                        .put("cast_device_key", f.getString("device_spki"))
                        .put("access_token", "fixture-access")
                        .put("refresh_token", "fixture-refresh-v1"));
        return vault;
    }

    static void erase(Context c) {
        File[] children = c.getFilesDir().listFiles();
        if (children != null) for (File f : children) f.delete();
        c.getFilesDir().delete();
    }

    static void run(SelfTestRunner r, String livePin) {
        r.test(
                "Cast status framing survives a timeout inside a split header",
                () -> {
                    ByteArrayOutputStream message = new ByteArrayOutputStream();
                    CastClient.string(message, 4, CastClient.MEDIA);
                    CastClient.string(
                            message,
                            6,
                            "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"mediaSessionId\":1,"
                                + "\"media\":{\"duration\":100,\"contentId\":\"1234567890\","
                                + "\"metadata\":{\"title\":\"Synthetic\"}},\"currentTime\":50,"
                                + "\"playerState\":\"PLAYING\",\"supportedMediaCommands\":2}]}");
                    ByteArrayOutputStream packet = new ByteArrayOutputStream();
                    java.io.DataOutputStream out = new java.io.DataOutputStream(packet);
                    out.writeInt(message.size());
                    out.write(message.toByteArray());
                    byte[] raw = packet.toByteArray();
                    java.io.InputStream fragments =
                            new java.io.InputStream() {
                                int at;
                                boolean interrupted;

                                public int read() throws java.io.IOException {
                                    if (at == 1 && !interrupted) {
                                        interrupted = true;
                                        throw new java.net.SocketTimeoutException(
                                                "Synthetic header gap");
                                    }
                                    if (at >= raw.length) {
                                        android.os.SystemClock.sleep(10);
                                        throw new java.net.SocketTimeoutException("No new frame");
                                    }
                                    return raw[at++] & 255;
                                }

                                public int read(byte[] b, int offset, int length)
                                        throws java.io.IOException {
                                    if (length == 0) return 0;
                                    b[offset] = (byte) read();
                                    return 1;
                                }
                            };
                    try (CastClient client = new CastClient("")) {
                        client.socket =
                                (javax.net.ssl.SSLSocket)
                                        javax.net.ssl.SSLSocketFactory.getDefault().createSocket();
                        client.input = new java.io.DataInputStream(fragments);
                        client.output = new java.io.DataOutputStream(new ByteArrayOutputStream());
                        client.app = "JioHotstar";
                        JSONObject point = client.poll();
                        SelfTestRunner.check(
                                point != null
                                        && "1234567890".equals(point.optString("provider_id")),
                                "Fragmented status discarded or corrupted the terminal stream");
                        boolean bounded = false;
                        try {
                            client.readBytes(4, android.os.SystemClock.elapsedRealtime() - 1);
                        } catch (java.net.SocketTimeoutException expected) {
                            bounded = true;
                        }
                        SelfTestRunner.check(bounded, "Status frame ignored its absolute deadline");
                    }
                });
        r.test(
                "Cast DeviceAuth enrolls only over the existing trusted TLS pin",
                () -> {
                    JSONObject f = fixture(r);
                    CastAuth.Verified v =
                            verify(f, "tls_one", "response_one", pin(f, "tls_one"), "");
                    SelfTestRunner.check(
                            v.key.equals(f.getString("device_spki"))
                                    && v.method.equals("device_key_enrolled_over_pinned_tls"),
                            "Trusted initial identity not enrolled");
                });
        r.test(
                "Cast changed TLS certificate authenticates with the enrolled device key",
                () -> {
                    JSONObject f = fixture(r);
                    CastAuth.Verified v =
                            verify(
                                    f,
                                    "tls_two",
                                    "response_two",
                                    pin(f, "tls_one"),
                                    f.getString("device_spki"));
                    SelfTestRunner.check(
                            v.pin.equals(pin(f, "tls_two"))
                                    && v.method.equals("tls_pin_renewed_by_device_key"),
                            "Verified certificate rotation was blocked");
                });
        r.test(
                "Cast unknown TLS certificate without an enrolled key fails closed",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "receiver_pin_mismatch",
                            () -> verify(f, "tls_two", "response_two", pin(f, "tls_one"), ""));
                });
        r.test(
                "Cast changed receiver identity cannot replace the enrolled identity",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "receiver_identity_mismatch",
                            () ->
                                    verify(
                                            f,
                                            "tls_two",
                                            "response_other_device",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast enrolled device identity cannot change even with the old TLS pin",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "receiver_identity_mismatch",
                            () ->
                                    verify(
                                            f,
                                            "tls_one",
                                            "response_key_refresh",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast nonce mismatch rejects an otherwise signed response",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "device_auth_nonce_mismatch",
                            () ->
                                    verify(
                                            f,
                                            "tls_two",
                                            "response_nonce_mismatch",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast tampered signature is rejected",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "device_auth_signature_invalid",
                            () ->
                                    verify(
                                            f,
                                            "tls_two",
                                            "response_bad_signature",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast signed response is bound to the exact TLS certificate",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "device_auth_signature_invalid",
                            () ->
                                    verify(
                                            f,
                                            "tls_two",
                                            "response_one",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast SHA1 downgrade is rejected",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "device_auth_sha256_required",
                            () ->
                                    verify(
                                            f,
                                            "tls_two",
                                            "response_sha1",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki")));
                });
        r.test(
                "Cast RSA PSS SHA256 proof is supported",
                () -> {
                    JSONObject f = fixture(r);
                    SelfTestRunner.check(
                            verify(
                                            f,
                                            "tls_two",
                                            "response_pss",
                                            pin(f, "tls_one"),
                                            f.getString("device_spki"))
                                    .key
                                    .equals(f.getString("device_spki")),
                            "Strong PSS proof rejected");
                });
        r.test(
                "Cast weak device key is rejected",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "device_auth_key_invalid",
                            () -> verify(f, "tls_one", "response_weak", pin(f, "tls_one"), ""));
                });
        r.test(
                "Cast expired and future TLS certificates fail closed",
                () -> {
                    JSONObject f = fixture(r);
                    double now = f.getDouble("verification_epoch");
                    reject(
                            "receiver_tls_certificate_date_invalid",
                            () -> CastAuth.validateTls(bytes(f, "tls_one"), now + 3 * 86400));
                    reject(
                            "receiver_tls_certificate_date_invalid",
                            () -> CastAuth.validateTls(bytes(f, "tls_one"), now - 86400));
                });
        r.test(
                "Cast excessive TLS certificate lifetime is rejected",
                () -> {
                    JSONObject f = fixture(r);
                    reject(
                            "receiver_tls_certificate_lifetime_invalid",
                            () ->
                                    verify(
                                            f,
                                            "tls_long",
                                            "response_long_tls",
                                            pin(f, "tls_long"),
                                            ""));
                });
        r.test(
                "Cast invalid certificate bytes fail closed",
                () ->
                        reject(
                                "device_auth_invalid_certificate",
                                () -> CastAuth.validateTls(new byte[] {1, 2, 3}, Store.now())));
        r.test(
                "Cast DeviceAuth response envelope is routed strictly",
                () -> {
                    JSONObject f = fixture(r);
                    SelfTestRunner.check(
                            Arrays.equals(
                                    CastAuth.responsePayload(bytes(f, "response_frame")),
                                    bytes(f, "response_one")),
                            "Independent protobuf envelope failed");
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    b.write(bytes(f, "response_frame"));
                    CastWire.text(b, 2, "receiver-0");
                    reject(
                            "device_auth_invalid_wire",
                            () -> CastAuth.responsePayload(b.toByteArray()));
                });
        r.test(
                "Cast protobuf parser rejects bounds overflow and truncated lengths",
                () -> {
                    reject(
                            "device_auth_invalid_wire",
                            () -> CastWire.parse(new byte[CastWire.MAX_BYTES + 1]));
                    reject(
                            "device_auth_invalid_wire",
                            () -> CastWire.parse(new byte[] {10, 100, 1}));
                    reject(
                            "device_auth_invalid_wire",
                            () ->
                                    CastWire.parse(
                                            new byte[] {
                                                8,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                (byte) 255,
                                                2
                                            }));
                });
        r.test(
                "Cast duplicate critical nonce field is rejected",
                () -> {
                    JSONObject f = fixture(r);
                    CastWire auth = CastWire.parse(bytes(f, "response_two"));
                    ByteArrayOutputStream response = new ByteArrayOutputStream();
                    response.write(auth.bytes(2, 1, CastWire.MAX_BYTES, true));
                    CastWire.bytes(response, 5, bytes(f, "nonce"));
                    ByteArrayOutputStream duplicate = new ByteArrayOutputStream();
                    CastWire.bytes(duplicate, 2, response.toByteArray());
                    reject(
                            "device_auth_invalid_wire",
                            () ->
                                    CastAuth.verify(
                                            bytes(f, "tls_two"),
                                            duplicate.toByteArray(),
                                            bytes(f, "nonce"),
                                            pin(f, "tls_one"),
                                            f.getString("device_spki"),
                                            f.getDouble("verification_epoch")));
                });
        r.test(
                "Cast challenge contains a fresh nonce and requests SHA256",
                () -> {
                    byte[] nonce = CastAuth.nonce();
                    SelfTestRunner.check(
                            nonce.length == 16 && !Arrays.equals(nonce, CastAuth.nonce()),
                            "Nonce reused");
                    CastWire frame = CastWire.parse(CastAuth.challenge(nonce));
                    SelfTestRunner.check(
                            frame.text(4, 128).equals(CastAuth.NAMESPACE)
                                    && frame.number(5, -1) == 1,
                            "Challenge envelope invalid");
                    CastWire challenge =
                            CastWire.parse(
                                    CastWire.parse(frame.bytes(7, 1, 1024, true))
                                            .bytes(1, 1, 512, true));
                    SelfTestRunner.check(
                            Arrays.equals(challenge.bytes(2, 16, 16, true), nonce)
                                    && challenge.number(3, -1) == 1,
                            "Strong nonce challenge missing");
                });
        r.test(
                "Cast trust renewal preserves concurrently rotated account tokens",
                () -> {
                    JSONObject f = fixture(r);
                    Vault v = vault(r, f);
                    CastTrust trust = new CastTrust(v, r.db);
                    CastTrust.Snapshot before = trust.snapshot();
                    v.save(v.get().put("refresh_token", "fixture-refresh-v2"));
                    trust.accept(
                            before,
                            bytes(f, "tls_two"),
                            bytes(f, "response_two"),
                            bytes(f, "nonce"),
                            f.getDouble("verification_epoch"));
                    SelfTestRunner.check(
                            v.get().getString("refresh_token").equals("fixture-refresh-v2")
                                    && v.get().getString("cast_pin").equals(pin(f, "tls_two")),
                            "Receiver renewal replaced account credentials");
                });
        r.test(
                "Cast failed proof cannot change saved trust",
                () -> {
                    JSONObject f = fixture(r);
                    Vault v = vault(r, f);
                    CastTrust trust = new CastTrust(v, r.db);
                    reject(
                            "device_auth_signature_invalid",
                            () ->
                                    trust.accept(
                                            trust.snapshot(),
                                            bytes(f, "tls_two"),
                                            bytes(f, "response_bad_signature"),
                                            bytes(f, "nonce"),
                                            f.getDouble("verification_epoch")));
                    SelfTestRunner.check(
                            v.get().getString("cast_pin").equals(pin(f, "tls_one"))
                                    && v.get()
                                            .getString("refresh_token")
                                            .equals("fixture-refresh-v1"),
                            "Failed auth changed trust or account tokens");
                });
        r.test(
                "Cast renewal refuses a conflicting concurrent trust change",
                () -> {
                    JSONObject f = fixture(r);
                    Vault v = vault(r, f);
                    CastTrust trust = new CastTrust(v, r.db);
                    CastTrust.Snapshot before = trust.snapshot();
                    String concurrent = new String(new char[64]).replace('\0', 'f');
                    v.save(v.get().put("cast_pin", concurrent));
                    boolean rejected = false;
                    try {
                        trust.accept(
                                before,
                                bytes(f, "tls_two"),
                                bytes(f, "response_two"),
                                bytes(f, "nonce"),
                                f.getDouble("verification_epoch"));
                    } catch (SecurityException expected) {
                        rejected = true;
                    }
                    SelfTestRunner.check(
                            rejected && v.get().getString("cast_pin").equals(concurrent),
                            "Concurrent trust overwritten");
                });
        r.test(
                "Cast unchanged authenticated trust avoids rewriting encrypted config",
                () -> {
                    JSONObject f = fixture(r);
                    Vault v = vault(r, f);
                    CastTrust trust = new CastTrust(v, r.db);
                    trust.accept(
                            trust.snapshot(),
                            bytes(f, "tls_one"),
                            bytes(f, "response_one"),
                            bytes(f, "nonce"),
                            f.getDouble("verification_epoch"));
                    SelfTestRunner.check(
                            !r.db.get("cast_auth_status").getBoolean("trust_saved"),
                            "Unchanged trust rewrote vault");
                });
        r.test(
                "Cast public auth status excludes keys and account credentials",
                () -> {
                    JSONObject f = fixture(r);
                    Vault v = vault(r, f);
                    CastTrust trust = new CastTrust(v, r.db);
                    trust.accept(
                            trust.snapshot(),
                            bytes(f, "tls_two"),
                            bytes(f, "response_two"),
                            bytes(f, "nonce"),
                            f.getDouble("verification_epoch"));
                    String status = r.db.get("cast_auth_status").toString();
                    SelfTestRunner.check(
                            !status.contains(f.getString("device_spki"))
                                    && !status.contains("fixture-access")
                                    && !status.contains("fixture-refresh"),
                            "Public diagnostics exposed trust material");
                    trust.failed("fixture_failure", Store.now());
                    SelfTestRunner.check(
                            !r.db.get("cast_auth_status").getBoolean("fresh_nonce_verified"),
                            "Failed attempt retained a fresh-proof claim");
                });
        if (livePin != null && !livePin.isEmpty())
            r.test(
                    "Real Shield enrolls and repairs a simulated stale TLS pin inside isolated"
                            + " vault",
                    () -> {
                        SelfTestRunner.check(
                                r.getTargetContext()
                                                .getPackageName()
                                                .equals("dev.watchsync.shield.tests")
                                        && livePin.matches("[0-9a-f]{64}"),
                                "Live auth probe requires isolated test UID and public TLS pin");
                        r.fresh();
                        Context context = folder(r, "cast-auth-live-vault");
                        Vault v = new Vault(context);
                        v.save(
                                new JSONObject()
                                        .put("cast_pin", livePin)
                                        .put("access_token", "fixture-only-access")
                                        .put("refresh_token", "fixture-only-refresh"));
                        try {
                            try (CastClient client = new CastClient(v, r.db)) {
                                client.poll();
                            }
                            String key = v.get().getString("cast_device_key");
                            SelfTestRunner.check(
                                    !key.isEmpty(),
                                    "Live pinned connection did not enroll identity");
                            v.save(
                                    v.get()
                                            .put(
                                                    "cast_pin",
                                                    new String(new char[64]).replace('\0', '0')));
                            try (CastClient client = new CastClient(v, r.db)) {
                                client.poll();
                            }
                            SelfTestRunner.check(
                                    v.get().getString("cast_pin").equals(livePin)
                                            && v.get().getString("cast_device_key").equals(key)
                                            && v.get()
                                                    .getString("refresh_token")
                                                    .equals("fixture-only-refresh"),
                                    "Native live pin recovery failed");
                            SelfTestRunner.check(
                                    r.db.get("cast_auth_status")
                                            .optString("method")
                                            .equals("tls_pin_renewed_by_device_key"),
                                    "Live probe did not exercise renewal path");
                        } finally {
                            erase(context);
                        }
                    });
        erase(folder(r, "cast-auth-test-vault"));
    }
}
