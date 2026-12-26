# Shield Watch Sync

[Download beta v0.5.15](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.15) · [MIT licensed](LICENSE) · [Validation guide](docs/testing.md)

Watch Sync runs on an Android TV device, observes supported video apps and scrobbles TV episodes and movies to Trakt. Tracking, account readers, token refresh and queued writes stay on the TV. The current source supports on-TV setup without ADB or a tracking computer.

**Version note:** **0.5.15** includes on-TV setup. Older **0.5.14** installations use the [legacy computer setup](docs/setup.md#legacy-adb-setup), or can update in place with the same signer.

## Who can use it today?

**Current stage: 0.5.x technical beta.** Sideload the APK, enable playback access, enroll the local receiver and connect Trakt inside Watch Sync. You need your own Trakt Development app Client ID and a phone or browser for authorization. The live-tested device is NVIDIA Shield running Android 11. Other Cast-enabled Android TV / Google TV devices can be evaluated using this guide, but they are not yet certified compatible.

**Tested region: India only, across all six services.** Other regions, provider storefronts, catalogs and locales are unverified. Region refers to the service/catalog used during testing.

General production readiness still requires broader device testing, the remaining provider/control/lifecycle checks, real account-expiry and outage testing, and longer resource measurements. Builds intentionally remain debuggable. See [current verification and release work](STATUS.md#services-and-verification) before choosing unattended use.

## Features

- Automatic episode/movie identification for the services and media types below, without a manually maintained title-mapping file.
- Trakt Now Playing, pause/resume handling, partial-stop handling, watched entries and guarded rewatch tracking.
- Automatic episode and service transitions when the new identity can be verified.
- Saved viewing state and a durable completion queue, with bounded retries and history reconciliation after API failures.
- Verified Prime TV episodes missing from Trakt can retain their progress and completion locally, then submit history with the original watched time when a canonical Trakt match becomes available.
- Background tracking, boot startup when enabled, and same-signer updates that preserve accounts and unfinished viewings.
- Sony LIV ad holds; identity, clock and seek guards that prevent uncertain evidence from becoming watched progress.
- Plex server-session observation, with webhooks and polling fallback.
- On-TV Trakt device authorization, same-account reconnection and explicit local Cast enrollment.
- One TV app containing Netflix/Apple sign-in and Plex linking. No separate probe apps, Home Assistant or always-on tracking computer is required.

Watch Sync observes existing playback. It does not start videos or operate player controls. Plex still needs its media server online as usual.

## Device requirements

- Android TV / Google TV with Android 8.0 or later and a working built-in Google Cast receiver. The current observer connects to that receiver on the same device.
- Internet access, a Trakt account and the relevant streaming apps installed.
- A personal Trakt Development app Client ID, and a phone/browser to approve its device code.
- Playback metadata access enabled through Android TV settings. ADB is optional for development and privileged Apple TV diagnostic fallbacks.

The APK has no bundled CPU-specific native libraries or fixed TV address. Devices without a local Cast receiver are unsupported. JioHotstar and Sony LIV discovery currently targets Indian catalogs; none of the six services has been validated outside India. Outstanding work is tracked in [STATUS.md](STATUS.md).

## Supported media

| App | TV episodes implemented | Movies implemented | Additional setup |
| --- | --- | --- | --- |
| JioHotstar | Yes | Yes | Canonical Cast/local media IDs and public catalog; optional account fallback for legacy TV assets in current source |
| Netflix | Yes | Yes | Sign in through Watch Sync |
| Prime Video | Yes | Yes | Local playback metadata and public catalog |
| Plex | Yes | Yes | Link your owned server through Watch Sync |
| Sony LIV | Yes, with ad holds | No | Local playback metadata and public catalog |
| Apple TV | Yes | Yes | Sign in through Watch Sync |

Live TV, sports, trailers and extras are outside the supported scope. Jellyfin keeps its own integration; Watch Sync ignores it. Provider metadata delays and incomplete identity can delay or prevent tracking; see the [verification matrix](STATUS.md#services-and-verification).

Implemented support does not mean every playback variant has passed live verification. In particular, Apple TV startup/seek/end-screen cases, broader ad formats, movie lifecycle/rewatch cases and account/network failures remain open.

**Use one TV writer per Trakt account.** Multi-TV coordination is not implemented. Do not rely on automatic isolation between family profiles or simultaneous devices: Prime profile filtering and Plex managed-user filtering are not implemented, and Netflix concurrent-profile/device discrimination is not guaranteed.

## First-time setup overview

These steps apply to **0.5.15**. Existing configured TVs keep their accounts and receiver trust when updated with the same signer; do not reset app data or repeat enrollment.

1. Install the APK on your TV.
2. Open **Shield Watch Sync → Set up / reconnect Trakt**.
3. Enable **Playback metadata access** in Android's notification-access settings.
4. Choose **Prepare this TV** to enroll its built-in Cast receiver.
5. Enter your own Trakt Client ID and choose **Connect / reconnect Trakt**. Approve the displayed code on your phone.
6. Choose **Start tracking**, then sign in/link the streaming services you use.
7. Verify one viewing before leaving tracking unattended.

No terminal, developer mode, ADB connection, Home Assistant or always-on tracking computer is needed for this flow.

## Install the APK

Download the APK from the project's GitHub release page, or build the current source using the optional development instructions below.

Download directly on the TV or transfer the APK using a method you trust. Open it with a file manager and allow that installer to install unknown apps when Android asks. Install Watch Sync, then open it from Apps. Provider apps still need their normal subscriptions and sign-ins.

The public APK uses the distribution signing key. Existing local source builds may use a different key and must continue using their original signer. Do not uninstall or clear data to bypass a signing mismatch; that would lose accounts and unfinished viewings.

## Connect Trakt and prepare this TV

Create a personal Development app using [Trakt's developer portal](https://developer.trakt.tv/apps) on your phone/browser. Trakt requires a verified GitHub connection for registration; [current registration requirements](https://developer.trakt.tv/docs/create-an-app) apply. Set its callback to `http://localhost:8765/callback`. Enter its **Client ID** in Watch Sync's setup screen using the TV keyboard or your phone's TV remote keyboard. No client secret, pasted access token, username entry or `.env` file is needed by on-TV setup.

Choose **Connect / reconnect Trakt**, open the verification URL shown on the TV, enter its short code and approve the intended account. Watch Sync verifies the account and saves its tokens encrypted on the TV. Device codes remain in memory, expire and can be cancelled. Denial or failed verification preserves existing configuration. Reconnection must use the existing Trakt account so unfinished viewings and queued history cannot move to somebody else's account.

**Prepare this TV** performs a bounded authentication exchange only with the same-device loopback Cast receiver. Initial enrollment uses explicit trust on first use, then stores the receiver's public key and current certificate pin privately. It does not validate a Google root certificate chain. Future connections require that enrolled identity and a fresh signed challenge; a changed identity is refused. This action sends no player controls and never replaces an existing enrolled key. Authenticated receiver certificate renewal continues automatically afterward.

Enable **Playback metadata access**, then choose **Start tracking**. Only this TV owns token refresh and Trakt writes. Keep one Watch Sync writer per Trakt account.

On TVs without a direct notification-access shortcut, Watch Sync shows directions and opens the normal TV Settings screen. On Shield, choose **Apps → Special app access → Notification access → Shield Watch Sync**, enable it, then press Back to return. Other TVs may use different menu names.

Netflix/Apple sign-in and Plex linking are below. For Apple TV, optional passive label access can be enabled from setup through Android Accessibility settings. Privileged TV-listing/DUMP grants are optional developer fallbacks; they are not part of ADB-free setup. Apple startup/seek/end-screen behavior without those grants still needs broader live verification. See [setup and optional diagnostics](docs/setup.md).

## Link the services you use

| Service | First-time action in Watch Sync |
| --- | --- |
| Netflix | **Streaming accounts → Sign in to Netflix**. Select the intended profile, then **Save session & close**. |
| Apple TV | **Streaming accounts → Sign in to Apple TV**. Use the intended Apple account, complete verification, then **Save session & close**. |
| Plex | **Link Plex server**. Enter the TV's link code at Plex's displayed URL using your server-owner account. Keep the server reachable. |
| JioHotstar | Normal playback needs no additional sign-in. Current unreleased 0.5.16 source adds **Streaming accounts → Sign in to JioHotstar** for unresolved legacy TV assets. |
| Prime Video / Sony LIV | No separate Watch Sync sign-in. Sign in and play normally in the provider app. |

For the optional JioHotstar fallback in current source, sign in through Watch Sync
using the TV app's account, choose the intended profile, open **Continue Watching**,
then choose **Save session & close**. The background reader makes a fixed metadata
read without running a WebView or playing a video. A missing provider metadata
context permits one bootstrap before the feed GET; ordinary polls use one request.
It runs only after canonical
Cast/URI identity, saved bindings and the guarded unique Trakt lookup have failed.
Three advancing account bookmarks must agree with the local clock before a public
canonical match can enroll that asset. Account publication can delay acquisition;
ambiguous or conflicting evidence remains held. A separate browser login may
appear in the provider's device list even though no second video is played.

Current 0.5.16 source also supports direct-TV movies whose local media URI
publishes a canonical movie ID. Opaque legacy movie assets remain unsupported;
the optional account and asset-binding fallbacks cover TV episodes only.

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

After successful setup, tracking runs independently on the TV. Any Plex media server must remain online for Plex playback. **Stop tracking** disables the native worker until you start it again; stopping a computer monitor only stops those computer checks.

A watched entry requires **at least 85% trusted provider progress and an observed end or item/app boundary**. Pause alone does not mark watched. Resuming from another device is supported; observed coverage is diagnostic. Ads, unresolved seeks and ambiguous identity hold completion. The provider's playback duration drives progress; Trakt runtime is informational.

In current 0.5.16 source, TV standby can also close a qualified paused Prime Video
viewing when its local session confirms the same stopped playback. A pause while
the TV remains on does not complete that viewing.

In the **unreleased 0.5.16 source**, if a verified Prime TV episode has no Trakt
entry yet, Watch Sync saves its viewing state without showing it in Trakt Now
Playing. A qualified completion survives
app/device restarts and is retried with increasing delays while native tracking is
enabled. Once a canonical match is verified, its history is submitted using the
original completion time, preserving whatever is currently playing. This pending-
catalog path currently covers Prime TV episodes; other services and movies still
require a resolved Trakt ID before their completion can be queued.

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
- **Expired provider session:** use the relevant sign-in screen under **Streaming accounts** again. For revoked Trakt authorization, open **Set up / reconnect Trakt → Connect / reconnect Trakt** and authorize the same account again. Older 0.5.14 builds need the legacy computer recovery flow.
- **Unknown Hotstar legacy episode:** without a canonical ID or independently learned binding, Watch Sync first tries a complete Trakt search with one exact episode-title and season/episode match. Current source can then use the optional signed-in account reader as its last fallback. Missing, ambiguous or conflicting proof stays untracked. Accepted results are cached per asset; no manual title mappings are needed. These legacy fallbacks cover TV episodes.
- **Ad-supported playback:** Sony LIV ad holds are implemented, but every ad format is not certified. Prime ad-supported playback still needs live verification.

Keep `.env`, `.state/`, `captures/`, generated builds and signing keys private. These paths are excluded by `.gitignore`.

## Development

Runtime Java and resources are in `android/app/src/main/`; isolated tests and fixtures are in `android/app/src/androidTest/`. Computer build/setup/diagnostic tools are in `tools/`. No Python runs on the TV.

See [architecture and development](docs/development.md), [test coverage and maintenance](docs/testing.md), [current tasks](STATUS.md) and [code review findings](docs/code-review.md). Personal test receipts and viewing logs belong in ignored local captures, outside the source repository.

## Connect to your TV

These optional ADB steps are for developers, diagnostics or legacy setup. They are not required for on-TV setup with 0.5.15.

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

For optional computer installation, download `watch-sync-v0.5.15-beta.apk` and `SHA256SUMS` from the
[v0.5.15 beta release](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.15).
This is a debuggable technical beta. No accounts or device configuration are bundled.
From the download directory, verify and install it on your explicitly selected TV:

```sh
shasum -a 256 -c SHA256SUMS
adb -s "$TV_DEVICE" install --no-incremental -r watch-sync-v0.5.15-beta.apk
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
