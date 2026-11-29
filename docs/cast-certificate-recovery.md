# Native Cast certificate recovery

After initial receiver enrollment, normal TLS certificate rotation is recovered
on the TV without a computer-generated replacement pin.

## Trust model

1. Initial enrollment uses the explicitly selected TV's trusted TLS fingerprint.
2. On that pinned connection, DeviceAuth requests a fresh nonce and SHA-256 proof.
3. The receiver must sign the nonce and exact TLS certificate. Envelope, dates,
   RSA strength and signature are validated before playback status is read.
4. The device public key is saved in the Keystore-encrypted trust vault.
5. A changed TLS certificate needs fresh proof from the same enrolled key before
   the fingerprint is updated atomically, preserving current Trakt credentials.
6. A different device key requires explicit re-enrollment; it is never silently trusted.

This establishes continuity from the paired receiver, not trust in arbitrary
Cast devices. Intermediate certificates/CRLs are bounded untrusted inputs and do
not bootstrap a new identity. Authentication failures close the candidate
connection and use bounded backoff; there is no trust-all playback fallback.

## Runtime and testing

Authentication occurs once per new local TLS connection, not each playback poll.
It adds no Internet polling or playback controls. Standby has no certificate
refresh job; the next connection verifies the receiver when needed.

Synthetic public fixtures contain no private keys or real receiver identity.
Regenerate with the optional computer dependencies using
`python3 -m tools.android.generate_cast_auth_fixtures`. See
[isolated testing](testing.md) before any explicit live loopback test. Never use
the live app UID or replace its vault to simulate rotation.

Selected real boot/certificate-renewal and standby cases have passed. Broader
receiver/OEM and lifecycle compatibility remains in [STATUS.md](../STATUS.md).

Protocol references and license provenance are in
[third-party notices](../THIRD_PARTY_NOTICES.md).
