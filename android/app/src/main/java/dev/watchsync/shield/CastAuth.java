package dev.watchsync.shield;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;
import java.util.Date;

/**
 * DeviceAuth continuity, with explicit on-TV first-use enrollment on a fixed loopback connection.
 */
final class CastAuth {
    static final String NAMESPACE = "urn:x-cast:com.google.cast.tp.deviceauth";
    static final SecureRandom RANDOM = new SecureRandom();

    static final class Failure extends CertificateException {
        final String code;

        Failure(String c) {
            super(c);
            code = c;
        }
    }

    static final class Verified {
        final String pin, key, keyHash, method;

        private Verified(String p, String k, String h, String m) {
            pin = p;
            key = k;
            keyHash = h;
            method = m;
        }
    }

    static String hash(byte[] bytes) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder text = new StringBuilder();
        for (byte b : hash) text.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return text.toString();
    }

    static boolean same(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static byte[] nonce() {
        byte[] value = new byte[16];
        RANDOM.nextBytes(value);
        return value;
    }

    static byte[] challenge(byte[] nonce) throws Failure {
        if (nonce == null || nonce.length != 16) throw new Failure("device_auth_invalid_nonce");
        ByteArrayOutputStream challenge = new ByteArrayOutputStream();
        CastWire.number(challenge, 1, 1);
        CastWire.bytes(challenge, 2, nonce);
        CastWire.number(challenge, 3, 1);
        ByteArrayOutputStream auth = new ByteArrayOutputStream();
        CastWire.bytes(auth, 1, challenge.toByteArray());
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        CastWire.number(frame, 1, 0);
        CastWire.text(frame, 2, "sender-0");
        CastWire.text(frame, 3, "receiver-0");
        CastWire.text(frame, 4, NAMESPACE);
        CastWire.number(frame, 5, 1);
        CastWire.bytes(frame, 7, auth.toByteArray());
        return frame.toByteArray();
    }

    static byte[] responsePayload(byte[] frame) throws Failure {
        CastWire wire = CastWire.parse(frame);
        if (wire.number(1, -1) != 0
                || !wire.text(2, 128).equals("receiver-0")
                || !wire.text(3, 128).equals("sender-0")
                || !wire.text(4, 128).equals(NAMESPACE)
                || wire.number(5, -1) != 1
                || wire.has(6)) throw new Failure("device_auth_wrong_envelope");
        return wire.bytes(7, 1, CastWire.MAX_BYTES, true);
    }

    static X509Certificate certificate(byte[] der) throws Failure {
        if (der == null || der.length == 0 || der.length > 16384)
            throw new Failure("device_auth_invalid_certificate");
        try {
            ByteArrayInputStream in = new ByteArrayInputStream(der);
            X509Certificate cert =
                    (X509Certificate)
                            CertificateFactory.getInstance("X.509").generateCertificate(in);
            if (in.available() != 0) throw new Failure("device_auth_invalid_certificate");
            return cert;
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            throw new Failure("device_auth_invalid_certificate");
        }
    }

    static void validAt(X509Certificate certificate, double now, String code) throws Failure {
        try {
            certificate.checkValidity(new Date((long) (now * 1000)));
        } catch (Exception e) {
            throw new Failure(code);
        }
    }

    static void validateTls(byte[] tls, double now) throws Failure {
        X509Certificate cert = certificate(tls);
        validAt(cert, now, "receiver_tls_certificate_date_invalid");
        if (cert.getNotAfter().getTime() - now * 1000 > 4 * 86400000L)
            throw new Failure("receiver_tls_certificate_lifetime_invalid");
    }

    static Verified verify(
            byte[] tls,
            byte[] payload,
            byte[] nonce,
            String expectedPin,
            String expectedKey,
            double now)
            throws Exception {
        validateTls(tls, now);
        if (nonce == null || nonce.length != 16) throw new Failure("device_auth_invalid_nonce");
        CastWire auth = CastWire.parse(payload);
        if (auth.has(1) || auth.has(3)) throw new Failure("device_auth_receiver_error");
        CastWire response = CastWire.parse(auth.bytes(2, 1, CastWire.MAX_BYTES, true));
        if (response.number(6, 0) != 1) throw new Failure("device_auth_sha256_required");
        long algorithm = response.number(4, 1);
        if (algorithm != 1 && algorithm != 2)
            throw new Failure("device_auth_signature_algorithm_invalid");
        byte[] returnedNonce = response.bytes(5, 16, 16, true);
        if (!MessageDigest.isEqual(nonce, returnedNonce))
            throw new Failure("device_auth_nonce_mismatch");
        X509Certificate device = certificate(response.bytes(2, 1, 16384, true));
        validAt(device, now, "device_auth_certificate_date_invalid");
        if (!(device.getPublicKey() instanceof RSAPublicKey))
            throw new Failure("device_auth_key_invalid");
        int bits = ((RSAPublicKey) device.getPublicKey()).getModulus().bitLength();
        if (bits < 2048 || bits > 4096) throw new Failure("device_auth_key_invalid");
        String pin = hash(tls),
                key = Base64.getEncoder().encodeToString(device.getPublicKey().getEncoded());
        boolean tlsPinned = same(pin, expectedPin),
                keyPinned = !expectedKey.isEmpty() && same(key, expectedKey);
        if (expectedKey.isEmpty()) {
            if (!tlsPinned) throw new Failure("receiver_pin_mismatch");
        } else if (!keyPinned) throw new Failure("receiver_identity_mismatch");
        Signature verifier =
                Signature.getInstance(algorithm == 1 ? "SHA256withRSA" : "SHA256withRSA/PSS");
        if (algorithm == 2)
            verifier.setParameter(
                    new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
        verifier.initVerify(device.getPublicKey());
        verifier.update(nonce);
        verifier.update(tls);
        if (!verifier.verify(response.bytes(1, 1, 512, true)))
            throw new Failure("device_auth_signature_invalid");
        String method =
                expectedKey.isEmpty()
                        ? "device_key_enrolled_over_pinned_tls"
                        : !tlsPinned
                                ? "tls_pin_renewed_by_device_key"
                                : "pinned_tls_and_device_key";
        return new Verified(pin, key, hash(device.getPublicKey().getEncoded()), method);
    }

    // Only explicit on-TV setup may establish first-use trust on the fixed loopback
    // connection. Normal observation and certificate renewal never enter this path.
    static Verified firstUse(byte[] tls, byte[] payload, byte[] nonce, double now)
            throws Exception {
        Verified proof = verify(tls, payload, nonce, hash(tls), "", now);
        return new Verified(
                proof.pin, proof.key, proof.keyHash, "device_key_enrolled_on_loopback_first_use");
    }
}
