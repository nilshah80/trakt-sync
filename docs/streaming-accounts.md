# Netflix and Apple account readers

Both readers and sign-in screens are part of the main Watch Sync application.
There are no separate probe apps to install. Use [setup](setup.md) to configure
Trakt, receiver trust and playback permissions before linking providers.

## Sign in

Open **Watch Sync → Streaming accounts → Sign in to Netflix / Apple TV**. Use the
intended provider account/profile, complete the provider's verification, then
choose **Save session & close**. Return to the provider app and play normally.
Passwords/codes/cookies should never be pasted into issues or sent to a maintainer.

The signed website session supplies metadata, not playback control. Readers make
no Trakt writes. The shared native worker validates provider identity against the
current local player before resolving and scrobbling it. A selected website
profile alone does not prove which profile/device generated concurrent activity.

## Metadata and recovery

Netflix combines exact account episode/movie IDs, runtime and bookmarks with local
MediaSession state. Legacy activity and movies require three advancing correlated
bookmarks; provider publication can take minutes. Canonical series and season
order from the same metadata response can link a verified finale to the next
season's premiere; incomplete or conflicting lists cannot supply that proof. Fresh coherent proof keeps reads
within its bounded window, while stale/absent evidence and reader errors retain
backoff. Movies require explicit classification and exact title/year evidence.

Apple uses signed canonical metadata, account event/bookmark clocks and exclusive
local playback ownership. Content and asset timelines can differ; only verified
cursor offsets are applied. Watch Next and passive player labels are optional
corroboration. The app never opens controls to obtain identity. Stale, contradictory
or ambiguous metadata can leave playback untracked until fresh evidence arrives.

Known playback normally refreshes account metadata about once per minute. Bounded
acquisition/seek bursts and error backoff are provider-specific; inactive sources
and standby suppress unnecessary reads. A read cycle may include several bounded
HTTP requests. Cached public identities avoid recurring catalog lookups.

## Sessions and removal

Sessions live in separate app-private provider stores using Android Keystore-backed
encryption. Same-signer updates preserve them. Re-sign when the provider revokes or
expires a session; inspect the app's account status before resetting anything.

**Forget Netflix / Apple TV session** removes that reader's saved session and
clears its sign-in WebView state. It does not remove Trakt history or sign the
provider's own installed app out. See [privacy](privacy.md) and [security](../SECURITY.md).

## Development

Follow [isolated reader tests](testing.md#account-reader-and-computer-tool-tests).
Use the README's explicit `TV_DEVICE`; never instrument the live app UID. Normal
builds exclude test fixtures and instrumentation. Account expiry, simultaneous
profiles/devices, broader locales and lifecycle variants remain in [STATUS.md](../STATUS.md).
