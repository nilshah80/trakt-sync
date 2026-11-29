# Shield Watch Sync

[Download beta v0.5.14](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.14) · [MIT licensed](LICENSE) · [Validation guide](docs/testing.md)

Watch Sync runs on an Android TV device, observes supported video apps and scrobbles TV episodes and movies to Trakt. Tracking, account readers, token refresh and queued writes stay on the TV. A computer is needed for initial setup and development, not everyday tracking.

## Who can use it today?

**Current stage: 0.5.x beta for technical users.** Installation requires sideloading the beta APK (or a source build), ADB setup and your own Trakt configuration. The live-tested device is NVIDIA Shield running Android 11. Other Cast-enabled Android TV / Google TV devices can be evaluated using this guide, but they are not yet certified compatible.

**Tested region: India only, across all six services.** Other regions, provider storefronts, catalogs and locales are unverified. Region refers to the service/catalog used during testing.

General production readiness still requires broader device testing, the remaining provider/control/lifecycle checks, real account-expiry and outage testing, and longer resource measurements. Builds intentionally remain debuggable. See [current verification and release work](STATUS.md#services-and-verification) before choosing unattended use.

## Features

- Automatic episode/movie identification for the services and media types below, without a manually maintained title-mapping file.
- Trakt Now Playing, pause/resume handling, partial-stop handling, watched entries and guarded rewatch tracking.
- Automatic episode and service transitions when the new identity can be verified.
- Saved viewing state and a durable completion queue, with bounded retries and history reconciliation after API failures.
- Background tracking, boot startup when enabled, and same-signer updates that preserve accounts and unfinished viewings.
- Sony LIV ad holds; identity, clock and seek guards that prevent uncertain evidence from becoming watched progress.
- Plex server-session observation, with webhooks and polling fallback.
- One TV app containing Netflix/Apple sign-in and Plex linking. No separate probe apps, Home Assistant or always-on tracking computer is required.

Watch Sync observes existing playback. It does not start videos or operate player controls. Plex still needs its media server online as usual.

## Device requirements

- Android TV / Google TV with Android 8.0 or later and a working built-in Google Cast receiver. The current observer connects to that receiver on the same device.
- Internet access, a Trakt account and the relevant streaming apps installed.
- ADB authorization for initial installation, metadata permissions and Trakt configuration.

The APK has no bundled CPU-specific native libraries or fixed TV address. Devices without a local Cast receiver are unsupported. JioHotstar and Sony LIV discovery currently targets Indian catalogs; none of the six services has been validated outside India. Outstanding work is tracked in [STATUS.md](STATUS.md).

## Supported media

| App | TV episodes implemented | Movies implemented | Additional setup |
| --- | --- | --- | --- |
| JioHotstar | Yes | Yes | Local playback metadata and public catalog |
| Netflix | Yes | Yes | Sign in through Watch Sync |
| Prime Video | Yes | Yes | Local playback metadata and public catalog |
| Plex | Yes | Yes | Link your owned server through Watch Sync |
| Sony LIV | Yes, with ad holds | No | Local playback metadata and public catalog |
| Apple TV | Yes | Yes | Sign in through Watch Sync |

Live TV, sports, trailers and extras are outside the supported scope. Jellyfin keeps its own integration; Watch Sync ignores it. Provider metadata delays and incomplete identity can delay or prevent tracking; see the [verification matrix](STATUS.md#services-and-verification).

Implemented support does not mean every playback variant has passed live verification. In particular, Apple TV startup/seek/end-screen cases, broader ad formats, movie lifecycle/rewatch cases and account/network failures remain open.

**Use one TV writer per Trakt account.** Multi-TV coordination is not implemented. Do not rely on automatic isolation between family profiles or simultaneous devices: Prime profile filtering and Plex managed-user filtering are not implemented, and Netflix concurrent-profile/device discrimination is not guaranteed.

## First-time setup overview

Clone or download this repository, open a terminal in its root directory, then complete these steps in order:

1. Prepare a Mac with Python 3 and Android Platform Tools (`adb`). Building from source additionally requires JDK 26 (`java`, `javac` and `keytool`).
2. Connect and authorize the intended TV over ADB.
3. Download and install the beta APK, or build it from source.
4. Enable playback metadata access; configure optional Apple TV fallbacks if needed.
5. Authorize your Trakt account, enroll this TV's receiver and provision the native writer.
6. Sign in or link the streaming services you use.
7. Verify one viewing before leaving tracking unattended.

Computer setup is currently validated on macOS. Windows/Linux setup is not documented or validated. These steps are for a **fresh installation**; existing users should follow [updating](#update-and-troubleshoot).

## Connect to your TV

1. On the TV, open **Settings → Network / Internet → connection details** and note its IP address. Menu names vary by manufacturer.
2. Enable Developer options by selecting the Android TV build number repeatedly in **Settings → About**. Enable the device's **Network debugging** or **Wireless debugging** option.
3. For wireless debugging with pairing, use the pairing address and port shown by the TV: `adb pair TV_IP:PAIRING_PORT`. Enter the pairing code when prompted. The normal debugging port can differ from the pairing port.
4. Connect using the debugging address shown by your device. For a USB-connected TV, use its serial from `adb devices -l` instead.

```sh
printf 'TV debugging address (IP:port): '
read -r TV_DEVICE
adb connect "$TV_DEVICE"
adb devices -l
```

Accept the authorization prompt on the TV if shown. Its entry must say `device`, not `offline` or `unauthorized`. Keep `TV_DEVICE` set to that exact serial for the commands below; choose explicitly when multiple devices are connected. Do not assume a particular IP address or debugging port. See the [official ADB connection guide](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi) for device-specific connection options.

## Build and install

Download `watch-sync-v0.5.14-beta.apk` and `SHA256SUMS` from the
[v0.5.14 beta release](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.14).
This is a debuggable technical beta. No accounts or device configuration are bundled.
From the download directory, verify and install it on your explicitly selected TV:

```sh
shasum -a 256 -c SHA256SUMS
adb -s "$TV_DEVICE" install --no-incremental -r watch-sync-v0.5.14-beta.apk
```

The public APK uses the project's distribution signing key. An existing local
source build usually has a different key and cannot be updated with this APK.
Continue building with that installation's original key to preserve its accounts
and viewing state; no uninstall/reset is needed.

### Optional source build

The included build helper uses macOS, Python 3, a JDK and pinned Android SDK packages. Install ADB from Android SDK Platform Tools and ensure `adb`, `java` and `javac` are on your PATH. The current toolchain was validated with JDK 26, Java 8 bytecode, Android platform 30 and build-tools 35.0.0.

From the repository root:

```sh
python3 -m tools.android.setup_sdk  # First build only
python3 -m tools.android.build     # Debuggable APK
adb -s "$TV_DEVICE" install --no-incremental -r android/app/build/debug/watchsync-shield-debug.apk
```

Preserve `android/private/debug.p12`, the local signing key generated on the first build. Use the same key and package for later updates; replacing the key prevents an in-place update. Do not commit or distribute the private key. The default build stays debuggable while reliability testing continues.

## Enable playback metadata access

Open **Shield Watch Sync → Playback metadata access** and enable Watch Sync in the TV's notification-access settings. Android grants notification-listener access; Watch Sync uses it to find playback MediaSessions and does not store notification contents. On devices supporting the standard ADB command, the equivalent is:

```sh
adb -s "$TV_DEVICE" shell cmd notification allow_listener dev.watchsync.shield/.PlaybackAccess
```

For Apple TV, the [setup guide](docs/setup.md#playback-metadata-access) explains optional TV-listing, system-diagnostic and passive accessibility fallbacks, their access scope and ADB grants. Device support varies. The signed-account path can still operate when optional records are unavailable and its own identity/clock checks pass.

## Configure Trakt and enroll the TV

Create your own Development app in [Trakt's developer portal](https://developer.trakt.tv/apps). Configure `http://localhost:8765/callback` as its callback, matching `.env`. The included device-authorization helper does not require a client secret.

Create local configuration without overwriting an existing file:

```sh
cp -n .env.example .env
```

Edit `.env` and set `TRAKT_CLIENT_ID` to that app's Client ID and `TRAKT_USERNAME` to your Trakt username, rather than an email address or display name. Leave token fields empty on a fresh setup, then run:

```sh
python3 -m tools.setup.trakt auth
```

Open the verification link shown by the helper, enter its code and approve access to your intended Trakt account. The helper saves tokens privately; do not paste them into chat or commit `.env`.

After stopping any other **Watch Sync writer** for this account, set `TRAKT_WRITER_OWNER=shield` in `.env`. This value names the native writer; it does not restrict the app to NVIDIA hardware. Keep your normal streaming apps and their account sign-ins in place.

Enroll the selected TV's receiver, then provision its writer:

```sh
python3 -m tools.setup.cast_pin --device "$TV_DEVICE" --output .state/this-tv-cast-pin.txt
python3 -m tools.setup.provision --device "$TV_DEVICE" --enable-writer --cast-pin-file .state/this-tv-cast-pin.txt
```

The fingerprint helper refuses to overwrite an existing file. For an existing installation, reuse its enrolled fingerprint and follow the [update/recovery instructions](docs/setup.md); do not repeatedly enroll or reprovision it. After initial enrollment, authenticated receiver certificate renewal runs on the TV.

Each TV needs its own receiver trust and account sessions. Do not copy another TV's encrypted credentials or fingerprint. The native TV app owns token refresh and Trakt writes after setup; the original `.env` token copy can become stale.

## Link the services you use

| Service | First-time action in Watch Sync |
| --- | --- |
| Netflix | **Streaming accounts → Sign in to Netflix**. Select the intended profile, then **Save session & close**. |
| Apple TV | **Streaming accounts → Sign in to Apple TV**. Use the intended Apple account, complete verification, then **Save session & close**. |
| Plex | **Link Plex server**. Enter the TV's link code at Plex's displayed URL using your server-owner account. Keep the server reachable. |
| JioHotstar / Prime Video / Sony LIV | No separate Watch Sync sign-in. Sign in and play normally in the provider app. |

For Plex, first let Watch Sync identify a playing item and bind the TV to its server session. If you have Plex Pass, open **Plex playback events → Enable or repair Plex webhooks** for event delivery with polling fallback. See [Plex's webhook requirements](https://support.plex.tv/articles/115002267687-webhooks/). Polling remains available without webhooks.

The provider apps still require their usual subscriptions/access. Watch Sync account linking does not provide streaming access. Netflix/Apple sessions and Trakt/Plex credentials stay in app-private storage; credential vaults use Android Keystore-backed encryption.

## Verify your first viewing

1. Open Watch Sync, choose **Start tracking**, then play a supported episode in its streaming app.
2. Allow time for identity acquisition. Netflix/Apple account publication can take minutes. Check that the correct episode appears in Trakt Now Playing.
3. Pause once and confirm Now Playing clears; resume and confirm the same episode returns.
4. Let the episode finish normally and check Trakt history. Confirm the next episode starts tracking if you use autoplay.

Optional computer diagnostics are read-only:

```sh
python3 -m tools.diagnostics.status --device "$TV_DEVICE"
```

During verified playback, expect `running: true`, `writer_enabled: true`, `writer_ready: true`, phase `playing` and the correct media identity. An identity/ad hold or queued action is not confirmation that Trakt received a watched entry. Check receipts/history before manually marking it watched.

## Use Watch Sync

Open **Shield Watch Sync** and start tracking. Then use your video apps normally. A foreground service continues observing playback; boot startup restores it after a device restart. Android force-stop prevents background startup until you launch the app again.

After successful setup, the Mac and ADB connection can be disconnected. Any Plex media server must remain online for Plex playback. **Stop tracking** disables the native worker until you start it again; stopping a computer monitor only stops those computer checks.

A watched entry requires **at least 85% trusted provider progress and an observed end or item/app boundary**. Pause alone does not mark watched. Resuming from another device is supported; observed coverage is diagnostic. Ads, unresolved seeks and ambiguous identity hold completion. The provider's playback duration drives progress; Trakt runtime is informational.

For read-only diagnostics from a connected computer:

```sh
python3 -m tools.diagnostics.status --device "$TV_DEVICE"
python3 -m tools.diagnostics.monitor --device "$TV_DEVICE"
```

The monitor reads native status and requests an authenticated Trakt GET at most once every three minutes during fresh playing state. The TV owns OAuth and all writes. Stopping the monitor does not stop TV tracking, and the monitor never restarts a stopped worker.

## Update and troubleshoot

- **Update:** install a newer public APK signed with the same distribution key, or rebuild with your original local key, using `install -r`. Account data and unfinished viewings remain on the TV. Normal updates do not require reprovisioning.
- **Nothing on Trakt:** check native status for missing permissions, account expiry, identity holds or network errors. Provider feed delays can take time; do not manually mark watched while a completion is still being reconciled.
- **ADB disconnected:** confirm the current network/debugging address and reconnect. This affects computer diagnostics; native tracking runs independently.
- **New TV / app data reset:** repeat initial setup and provider sign-in. Encrypted sessions are bound to the app and device.
- **Expired provider session:** use the relevant sign-in screen under **Streaming accounts** again. For revoked Trakt authorization, follow [explicit credential recovery](docs/setup.md#expiry-and-recovery); an in-app Trakt reauthorization flow is not yet implemented.
- **Unknown Hotstar legacy item:** an asset without a canonical ID or independently learned binding stays untracked. A matching title/runtime alone is insufficient.
- **Ad-supported playback:** Sony LIV ad holds are implemented, but every ad format is not certified. Prime ad-supported playback still needs live verification.

Keep `.env`, `.state/`, `captures/`, generated builds and signing keys private. These paths are excluded by `.gitignore`.

## Development

Runtime Java and resources are in `android/app/src/main/`; isolated tests and fixtures are in `android/app/src/androidTest/`. Computer build/setup/diagnostic tools are in `tools/`. No Python runs on the TV.

See [architecture and development](docs/development.md), [test coverage and maintenance](docs/testing.md), [current tasks](STATUS.md) and [code review findings](docs/code-review.md). Personal test receipts and viewing logs belong in ignored local captures, outside the source repository.

## Contributing, privacy and license

Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request. Report
vulnerabilities through [SECURITY.md](SECURITY.md), and review
[privacy and data handling](docs/privacy.md) before sharing diagnostics.
User-facing changes are in [CHANGELOG.md](CHANGELOG.md).

Original project code and documentation are licensed under [MIT](LICENSE).
[Third-party notices](THIRD_PARTY_NOTICES.md) describe dependencies and provenance.
Watch Sync is an independent, unofficial project and is not affiliated with or
endorsed by NVIDIA, Google, Trakt or the streaming services it observes. Their
names and trademarks belong to their respective owners. Provider access and
terms apply separately from this project's source license.
