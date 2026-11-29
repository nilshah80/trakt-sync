package dev.watchsync.shield;

import org.json.JSONObject;

/** Stores only verified receiver-trust changes, independently of account token rotation. */
final class CastTrust {
    final Vault vault;
    final Store store;

    static final class Snapshot {
        final String pin, key;

        Snapshot(String p, String k) {
            pin = p;
            key = k;
        }
    }

    CastTrust(Vault v, Store s) {
        vault = v;
        store = s;
    }

    Snapshot snapshot() throws Exception {
        JSONObject config = vault.get();
        return new Snapshot(config.optString("cast_pin"), config.optString("cast_device_key"));
    }

    CastAuth.Verified accept(Snapshot before, byte[] tls, byte[] response, byte[] nonce, double now)
            throws Exception {
        return accept(before, tls, response, nonce, now, false);
    }

    CastAuth.Verified accept(
            Snapshot before,
            byte[] tls,
            byte[] response,
            byte[] nonce,
            double now,
            boolean firstUse)
            throws Exception {
        if (firstUse && (!before.pin.isEmpty() || !before.key.isEmpty()))
            throw new SecurityException("Receiver already enrolled");
        CastAuth.Verified proof =
                firstUse
                        ? CastAuth.firstUse(tls, response, nonce, now)
                        : CastAuth.verify(tls, response, nonce, before.pin, before.key, now);
        boolean changed = vault.rememberCastTrust(before.pin, before.key, proof);
        JSONObject previous = store.get("cast_auth_status");
        int renewals = previous == null ? 0 : previous.optInt("tls_pin_renewals");
        if (!before.pin.isEmpty() && !CastAuth.same(before.pin, proof.pin)) renewals++;
        store.put(
                "cast_auth_status",
                new JSONObject()
                        .put("phase", "authenticated")
                        .put("method", proof.method)
                        .put("device_key_enrolled", true)
                        .put("device_key_sha256", proof.keyHash)
                        .put("last_verified_at", now)
                        .put("tls_pin_renewals", renewals)
                        .put("fresh_nonce_verified", true)
                        .put("sha256_signature_verified", true)
                        .put("trust_saved", changed)
                        .put("internet_requests", 0));
        if (changed)
            store.event(
                    "receiver_trust_updated_native",
                    new JSONObject()
                            .put("method", proof.method)
                            .put("paired_adb_maintenance", false));
        return proof;
    }

    void failed(String code, double now) {
        try {
            JSONObject prior = store.get("cast_auth_status");
            if (prior == null) prior = new JSONObject();
            prior.put("phase", "authentication_failed")
                    .put("error", code)
                    .put("last_failure_at", now)
                    .put("fresh_nonce_verified", false)
                    .put("sha256_signature_verified", false)
                    .put("internet_requests", 0);
            store.put("cast_auth_status", prior);
        } catch (Exception ignored) {
        }
    }
}
