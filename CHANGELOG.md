# Changelog

Changes are grouped by user-visible behavior. App versions come from the Android
manifest; documentation and repository maintenance do not change the app version.

## 0.5.16 — 2027-01-01

- Add optional on-TV JioHotstar sign-in as the final metadata fallback for
  unresolved legacy TV assets. Enroll an asset only after three advancing account
  bookmarks agree with local playback and canonical public identity is verified.
- Use Prime's published parent-series title instead of season marketing labels.
  Refresh older pending metadata once and preserve the same viewing/progress when
  fresh canonical provider proof verifies the parent-title correction.
- Track canonical local Hotstar international movies whose path places a single
  content ID before a packaging timestamp. Keep public Movie classification,
  exact title/year matching and provider runtime through the existing resolver.
- Recognize the canonical Hotstar international episode layout with the version
  marker after its two content IDs, keeping the older layout and public identity
  checks. No account lookup or title mapping is added.
- Recognize JioHotstar series listed under an official Trakt alias when the
  season, episode number and episode title agree with the canonical listing.

- Recognize JioHotstar's canonical Disney episode paths through the existing
  two-ID parser and public catalog checks. Preserve trusted origins, ID/version
  slots and ambiguity guards; no series mapping or account fallback is needed.
- Recover Hotstar resumes that publish synchronized duplicate controllers or keep
  a retired controller beside the live player. Require canonical asset/metadata
  and tightly matching clocks for live mirrors; retain the accepted controller
  and preserve holds for genuinely conflicting live sessions.
- Track local JioHotstar movies when the published media URI carries a canonical
  movie ID. Verify the public Movie record and unique Trakt title/year through
  the existing resolver; retain provider runtime and shared control/end handling.
- Match Netflix parenthetical movie subtitles and main-title punctuation through
  the existing public-credit fallback. Keep unique complete search, exact year,
  signed Netflix ID, director and cast checks; no title mappings are introduced.
- Preserve a current viewing's end signal before unrelated Plex fallback probes.
  Let an unfinished Netflix owner read its local end behind an inactive Cast
  receiver, retain same-provider Plex verification and release ownership after
  completion. Keep the existing watched threshold and end confirmation.
- Complete a qualified paused Prime viewing when TV standby independently
  confirms that playback stopped. Require matching fresh session/identity/clock
  evidence and two standby observations; a pause while the TV is on stays partial.
- Resolve alternate Prime episode titles when every other exact-name series
  definitively lacks the canonical season/episode. Multiple available episodes
  and failed candidate reads still block ambiguous matching.
- Accept up to five seconds of Sony LIV catalog/player packaging drift for an
  otherwise exact asset, series and episode match. Keep the local runtime for
  progress, canonical Trakt verification and existing advertisement holds.
- Resolve a Netflix movie's changed subtitle using a complete unique same-year
  title-prefix search, its exact public Netflix movie record, a shared director
  and at least three shared cast names from canonical Trakt credits. Cache the
  bounded proof; ambiguous/incomplete evidence stays held and provider runtime
  remains authoritative.
- Recover Netflix acquisition when a seek precedes final identity acceptance.
  Recheck only a fresh pending candidate correlated with the same local player;
  three new advancing publications are still required after the reset.
- Preserve Apple's frozen end-check reference through repeated unaccepted clock
  boundaries, including a credits pause followed by a clamped resume. Keep the
  existing signed-DONE and local-anchor guards; an ordinary pause is insufficient.
- Preserve the current provider's terminal when an unrelated adapter only reports
  an ad/identity hold, so that hold cannot defer completion until another viewing.
  Keep same-provider holds and verified new-player takeover intact.
- Recheck shutdown before the worker's timed wait so a missed notification cannot
  delay exit or replacement ownership.
- Recognize guarded natural PAUSED endpoints without waiting for a next episode.
  Extend Apple's standalone signed-DONE completion to accepted Watch Next episodes;
  ordinary pauses, ads, seeks and uncertain identity remain protected.
- Retain Plex's accepted checkpoint across a server read failure so later confirmed
  empty sessions can finish it. Bound writer batches so queued delivery yields to
  playback observation.
- Refresh every stop's acknowledgement window at submission, preserve its original
  watched time and history-only route, and record verified crash reconciliation.
  Accept minute-precision history receipts and preserve owned catalog-repair proof.
- Handle fragmented Cast frames with a bounded deadline, enforce account/server
  body-read deadlines, close queued Plex callback sockets on disposal and tighten
  Netflix sign-in resource origins. Remove duplicate diagnostic HTTP code and an
  unused sign-in flag.
- Normalize `&` and `and` consistently when comparing media names. Recheck older
  Hotstar numbering fallbacks so a unique season title can correct a shifted
  Trakt episode; switch the live target without completing the old target.
- Recognize Hotstar's bounded CDN storage prefix before its canonical video path.
  Preserve trusted-origin, anchored-ID, public metadata, label and runtime checks;
  no content mappings or player controls are added.
- Allow exclusive local Prime/Hotstar acquisition when Cast has no application
  and another provider retains an ended sample. Active source ownership, Cast
  terminal signals, competing sessions and normal identity/ad guards still apply.
- Route fresh Prime/Hotstar package reports from Plex's local ownership probe
  through their existing adapters when a receiver label remains retained. Preserve
  normal Plex data and local identity/conflict holds; record the native Cast app
  name in diagnostics to make receiver ownership visible.
- Retain verified Prime TV viewings when the episode is missing from Trakt.
  Qualified completions survive restarts and retry canonical resolution with
  bounded backoff. Later delivery preserves the original watched time and current
  Now Playing, with history reconciliation before retrying uncertain writes.
- Preserve verified Netflix successor hints for the bounded transition refresh
  schedule when activity comes from the legacy feed. They still cannot identify
  an episode without the existing three advancing, local-clock-correlated bookmarks.
  Canonical predecessor/series, freshness, session and completion guards remain.
- Record bounded private Apple shelf diagnostics when discovery returns no usable
  playback event. These make missing/filtered candidates distinguishable without
  logging credentials, playback URLs or changing identity acceptance.
- Discover numbered Apple episodes carrying new-episode/new-season shelf labels.
  These labels only permit fetching signed playback evidence; canonical asset,
  local clock, runtime and completion checks still decide whether to track.
- Preserve a recent, qualified signed Apple checkpoint through an observed local
  session terminal. Check that terminal briefly during the screen-off handoff so
  an immediate move to standby does not require another service to release it.
  Ordinary pauses, unresolved seeks and unqualified progress remain protected.
- Nominate a verified Apple episode's same-season successor from the canonical
  numbered catalog when the account shelf still lists its predecessor. The
  bounded hint also survives a worker update through existing unfinished state;
  signed playback evidence and local clock checks still control acceptance.
- Keep predecessor discovery hints separate from the current exact identity, so
  a fresh successor shelf entry is not hidden. Preserve the verified current ID
  while checking a pause/resume timeline change, and reload known episode/movie
  metadata directly after a reader restart instead of depending on the shelf.

## 0.5.15 — 2026-11-30

- Add on-TV Trakt device authorization and same-account reconnection with bounded polling,
  cancellation, expiry and account verification. Credentials remain encrypted on TV;
  users enter their own Client ID without a client secret or computer token transfer.
- Add explicit first-use local Cast enrollment without a copied ADB fingerprint.
  Fresh signed challenges and enrolled-key continuity remain required afterward;
  existing receiver identities cannot be overwritten through onboarding.
- Serialize setup changes with the existing worker so token refresh, receiver trust,
  saved viewings and queued history remain owned by one writer. Setup can run while
  tracking is stopped without starting playback observation or Trakt writes.
- Add TV setup links for notification access and optional Apple player labels.
  Privileged Apple diagnostic grants remain optional, outside normal setup.
- Guide users through normal TV Settings when a device lacks the direct
  notification-access shortcut; fix D-pad focus for Client ID entry.
- Restore enabled tracking after an APK update using Android's package-replaced
  broadcast; an explicit Stop tracking remains respected.
- Keep 0.5.x builds debuggable. Fresh isolated receiver enrollment, real phone-approved
  Trakt authorization, encrypted storage and account access after process restart
  passed without touching the installed app's accounts or playback. The isolated
  first-time UI walkthrough also passed notification access through Android Settings,
  remote keyboard entry, receiver enrollment, real phone authorization, Start/Stop
  and setup persistence without privileged grants or credential provisioning.

## 0.5.14 — 2026-11-29

- Prepare the source repository for public beta use with MIT licensing,
  contribution/security/privacy documentation and CI.
- Remove personal viewing logs and obsolete generated artifacts from publication
  history while retaining source development history.
- Replace outdated setup examples with explicit user-selected device steps.
- Enable public-repository branch checks, secret scanning/push protection, private
  vulnerability reporting and dependency security-update pull requests.

- Package the first public technical beta with a dedicated distribution signer,
  APK checksum and sideloading instructions. Local installations keep their original
  key; account/device configuration and private signing material are excluded.

- Apply the owner-selected 85% trusted-progress watched threshold to every service
  and implemented media type. An observed end/item/app boundary is still required;
  pause, ads and unresolved identity/seek evidence cannot qualify completion.
- Centralize the threshold for completion, end-screen/boundary guards, rewatch
  gating and owned-history recovery. Explicitly requested recovery can finish a
  unique eligible episode ended within the last hour without changing the current
  viewing or fabricating progress. Isolated validation, same-signer deployment and
  requested recent-history recovery passed; fresh unattended threshold-boundary
  verification remains pending.

## 0.5.13 — 2026-11-29

- Separate Netflix canonical successor identification from watched qualification.
  A verified next episode can track after a below-threshold prior viewing; the
  shared 90% watched rule remains unchanged.
- Derive one predecessor ID from already-fetched numbered season metadata,
  retaining series/session/reset/window and advancing-publication guards.
  Isolated validation and same-signer deployment passed; live successor recovery
  was observed without player controls. Broader unchanged-build transitions remain pending.

## 0.5.12 — 2026-11-29

- Recover stale Netflix activity across a verified season finale/premiere boundary
  using canonical series IDs, complete numbered season lists and advancing bookmarks.
- Keep the existing prior-progress, session, time-window and conflicting-identity
  checks; no additional account/catalog requests or manual mappings are introduced.
- Execute isolated native/Netflix reader regressions in hosted Android CI without
  using a live TV or account. Same-signer deployment and held-season-transition
  recovery passed live; a fresh unchanged-build season transition remains pending.
- Keep hosted validation manual-only, with no push/PR triggers or mandatory
  hosted-status merge gates. Security protections remain enabled.

## 0.5.11 — 2026-11-28

- Add native Netflix movie identification and typed Trakt movie tracking using
  exact signed metadata and advancing local-clock-correlated bookmarks.
- Reuse shared saved-viewing, partial-stop, completion, outbox and outage handling.

## 0.5.10 — 2026-11-28

- Recover Netflix saved-position acquisition when an older activity event falls
  within the current local playback timeline.

## 0.5.9 — 2026-11-28

- Prevent prolonged acquisition backoff from outliving the fresh Netflix bookmark
  proof window while coherent proof is building.

## 0.5.8 — 2026-11-27

- Corroborate stale Netflix activity with bounded exact-successor metadata after
  qualified progress, retaining fresh advancing bookmark requirements.

Earlier 0.5.x work reviewed provider identity, shared resume/rewatch and durable
Trakt delivery, reorganized source/tools, and documented explicit TV setup.
See [STATUS.md](STATUS.md) for supported scope and pending verification.
