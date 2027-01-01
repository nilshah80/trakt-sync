# Install and configure a TV

For version 0.5.15 or later, use [on-TV setup](../README.md#first-time-setup-overview). Sideload the APK, enable playback access, choose **Prepare this TV**, enter your own Trakt Client ID and approve the device code on your phone. Then select **Start tracking**. No ADB, `.env` or computer provisioning is required by this flow. Older 0.5.14 builds use the legacy steps below.

If the direct playback-access settings screen is unavailable, follow Watch Sync's fallback dialog. On Shield, open **Settings → Apps → Special app access → Notification access**, enable **Shield Watch Sync**, then return with Back. The app uses standard settings intents; menu names can differ on other TVs. Client ID entry supports D-pad focus and the TV/phone keyboard.

First-use receiver enrollment is explicit trust on the fixed same-device loopback connection, followed by a nonce/signature check and persisted key continuity. It is not a Google-root certificate-chain validation. An existing enrolled receiver cannot be replaced through the setup screen. Failed authorization or a different Trakt account does not replace existing credentials or viewings.

## Legacy ADB setup

These optional computer steps remain for 0.5.14 installations and developer recovery. Use the [README connection steps](../README.md#connect-to-your-tv). `TV_DEVICE` is the explicitly authorized ADB serial. Normal same-signer updates preserve accounts and trust; do not reprovision them routinely.

## Playback metadata access

Install the app, then enable its notification access in the TV's special app access settings. Watch Sync uses this listener to read playback MediaSessions; it does not store notification contents. On devices exposing the standard ADB notification command, the equivalent is:

```sh
adb -s "$TV_DEVICE" shell cmd notification allow_listener dev.watchsync.shield/.PlaybackAccess
```

Apple TV uses signed account metadata with a verified local playback clock. `READ_TV_LISTINGS` enables optional local-record corroboration; `DUMP` enables the original-state resume-anchor fallback:

```sh
adb -s "$TV_DEVICE" shell pm grant dev.watchsync.shield android.permission.READ_TV_LISTINGS
adb -s "$TV_DEVICE" shell pm grant dev.watchsync.shield android.permission.DUMP
```

`READ_TV_LISTINGS` permits local TV-programme reads. `DUMP` permits system-diagnostic reads; the implementation uses media-session playback fields. If a device refuses a grant, treat that local fallback as unavailable. Signed account identity can still be used when its own clock and ownership checks pass. The optional Apple TV accessibility reader is enabled separately in the TV's Accessibility settings; it reads non-editable player labels passively and never opens controls.

## Initial Trakt authorization

Create your own Development app at [Trakt developer apps](https://developer.trakt.tv/apps). Use `http://localhost:8765/callback` as the configured callback. Keep the callback identical in local configuration. A client secret is not needed by the included device authorization helper.

```sh
cp -n .env.example .env
# Edit .env: set TRAKT_CLIENT_ID and TRAKT_USERNAME for your own account.
python3 -m tools.setup.trakt auth
```

Complete device authorization using the link/code shown by the helper. Tokens are saved to `.env`; do not paste or commit them. After stopping any other Watch Sync writer for this account, set `TRAKT_WRITER_OWNER=shield` in `.env`. That value identifies the native writer, not a particular device model.

## Enroll this TV's receiver and provision

Read its receiver certificate through the already-authorized ADB connection:

```sh
python3 -m tools.setup.cast_pin --device "$TV_DEVICE" --output .state/this-tv-cast-pin.txt
python3 -m tools.setup.provision --device "$TV_DEVICE" --enable-writer --cast-pin-file .state/this-tv-cast-pin.txt
```

The fingerprint helper forwards a temporary local port through the selected ADB transport to that TV's loopback Cast receiver. It removes its forward afterward and refuses to overwrite an existing fingerprint file. This bootstrap does not fetch a video or send playback controls. A missing receiver is a compatibility failure; do not substitute another TV's fingerprint.

Provisioning sends credentials over ADB stdin into an app-private bootstrap file. The native app encrypts and consumes it. A fresh installation starts with empty viewing state. `--import-legacy-state /path/to/watchsync.sqlite3` is only for an explicit one-time migration and refuses in-flight legacy writes.

Same-account reprovisioning preserves rotated native tokens and rejects a silent account switch. Authenticated Cast certificate renewal runs on the TV after enrollment; reboot does not require a new computer-generated pin. Never clear trusted keys just to bypass a mismatch.

Open Watch Sync once to check configuration and start tracking. The setup helper also starts its foreground worker after import. Playback observation and Trakt writes then run on the TV.

## Provider accounts

- **Netflix / Apple TV:** open Watch Sync → **Streaming accounts**, sign in to the intended account/profile and save the session. Passwords, cookies and sessions remain on the TV.
- **Plex:** use **Link Plex server** with your server-owner account. The active player is selected using this TV's discovered network addresses and Plex client identity; no server or TV IP is embedded in the app. Plex Media Server must remain reachable. Webhook setup is available in the app with polling fallback.
- **JioHotstar, Prime Video, Sony LIV:** use the provider app normally; Watch Sync does not need its account password. Provider metadata must establish an unambiguous current identity.

Repeat setup for another TV using that TV's serial, receiver fingerprint and provider sessions. Keystore-encrypted files from one TV cannot be restored by copying them to another device. Concurrent TVs writing to one Trakt account still require a clear single-writer policy; multi-device coordination is not implemented.

## Expiry and recovery

Once the TV owns OAuth refresh, its stored Trakt token is authoritative and any original `.env` copy can be stale. For 0.5.15 or later, reconnect the same account through **Set up / reconnect Trakt**. This preserves receiver trust and viewing state. Real provider/Trakt revocation and broader lifecycle verification remain pending. Legacy computer recovery obtains new tokens and explicitly reprovisions the same account with `--replace-credentials` and its fingerprint file; never restore a stale `.env` token copy routinely.

Provider session expiry uses the relevant sign-in screen inside Watch Sync. Permission revocation, uninstall or app data reset requires setup again. Android force-stop prevents background/boot startup until the user launches the app; avoid force-stop for routine testing.

Preserve signing keys and local configuration privately. Generated builds, account payloads, runtime state, fingerprints and diagnostic captures belong in ignored local paths.

See [privacy](privacy.md) for data retention/removal and [SECURITY.md](../SECURITY.md) for private reporting.
