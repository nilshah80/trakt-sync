# Privacy and data handling

This describes the current source implementation. Watch Sync observes playback
and sends scrobble/history requests to the Trakt account you configure. The
project has no hosted tracking backend or analytics endpoint in this source.

## Data on the TV

| Data | Use and storage |
| --- | --- |
| Trakt tokens and receiver trust | OAuth refresh, writes and local Cast authentication; app-private encrypted vault backed by Android Keystore |
| Netflix / Apple sessions | Signed account metadata reads; separate provider vaults and WebView storage inside the app |
| Plex authorization and player/server binding | Authenticated server-session reads and webhook setup; app-private account storage |
| Media identity, progress and queued actions | Resume, completion and delivery reconciliation; app-private database/status files |
| Diagnostics | Playback state, parsed metadata, timestamps, API outcomes and receipts; app-private files, with computer captures only when explicitly requested |

The sign-in screens disable password/form saving in their WebViews. Watch Sync
does not persist entered passwords as application credentials. Providers still
receive sign-in information directly and may retain their own session data.
Encrypted files depend on the app/device Keystore; copying them to another TV
does not transfer a usable sign-in.

State and diagnostics can identify what and when you watched. They remain local
until you deliberately export them; this does not make every diagnostic field
safe to post publicly. There is no user-configurable automatic retention period.

## Network destinations

- **Trakt:** authorized account checks, token refresh, catalog matching,
  Now Playing and watched-history operations.
  On-TV setup also requests a device code and polls for authorization at the
  server's interval. Users approve on Trakt's own website; passwords are not
  entered into Watch Sync. Unused device codes remain in memory and expire.
- **Netflix / Apple:** account sign-in and read-only personalized playback metadata
  through the selected session. Those web interfaces can change or expire.
  A Netflix movie catalog-title mismatch can additionally request its public
  Netflix title page without account cookies, then compare published credits with
  Trakt. This discloses the content ID to Netflix but plays no additional stream;
  page images, trailers and other resources are not loaded. Verified evidence is
  cached instead of repeating those public lookups during playback.
- **JioHotstar / Prime Video / Sony LIV:** provider catalog requests needed to
  resolve the playing item's identity. These requests disclose content IDs/titles
  to the service being queried.
- **Plex:** Plex account linking/discovery and authenticated requests to your owned
  server; an optional keyed LAN listener receives server playback events.
- **Local Cast receiver:** authenticated loopback playback observation on the TV.
  Explicit first-use setup trusts the local loopback receiver and enrolls its
  public key after a fresh signed challenge. Google-root certificate-chain
  validation is not performed. Later identity changes are rejected.

Provider websites may load their own resources during sign-in. Their privacy
policies and account controls apply separately. Watch Sync's license does not
grant streaming access or change a provider's terms.

## Android access

Notification access allows playback MediaSession discovery; notification contents
are not stored. Optional TV-listing access reads local programme records. Optional
DUMP access reads media-session diagnostic state. Optional accessibility access
reads non-editable Apple TV player headings; it sends no controls, captures no
screenshots and does not read other apps' editable/password text. Android grants
broader capabilities than these implementation-specific uses.

In debug builds, authorized system diagnostics can request a bounded completion
trace for one explicit typed Trakt target from the running Watch Sync service.
It exposes selected personal viewing/action/timing fields, not account vaults,
cookies or raw provider payloads. This read-only dump sends no network requests
and changes no playback/history. Treat its output as private viewing evidence.

Builds are intentionally debuggable. An authorized ADB computer can read private
application files. Keep debugging on a trusted network and revoke computer
authorization when it is no longer needed.

## Remove or revoke data

- **Streaming accounts → Forget Netflix/Apple TV session** removes that reader's
  saved session and clears its sign-in WebView state. It does not sign the provider
  app itself out or delete previously written Trakt history.
- Revoke Watch Sync in Trakt/Plex account settings to invalidate those external
  grants. Provider account settings can revoke website sessions separately.
- Android's clear-app-data or uninstall removes Watch Sync's local state and
  accounts. This also loses unfinished viewings, queued completions and receiver
  enrollment; setup is required afterward.
- Delete local computer `.env`, `.state/` and `captures/` copies when no longer
  needed, preserving any private signing key required for future in-place updates.
- Existing Trakt history remains on Trakt until you remove it there.

Use [SECURITY.md](../SECURITY.md) for private security reporting. Review and redact
all diagnostic output before attaching it to an issue.
