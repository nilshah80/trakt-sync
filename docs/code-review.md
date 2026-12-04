# Code review notes

The six provider adapters and shared engine/writer/storage paths have source and
regression review coverage. This records technical findings, not a stable-release
certification. [STATUS.md](../STATUS.md) separates live passes from remaining work.

## Identity and source ownership

- JioHotstar no longer infers an unknown legacy asset from a prior show or matching
  title/runtime. Bindings need independent canonical Cast identity and matching
  local playback. The guarded global fallback additionally permits one exact
  episode-title/coordinate result from a complete Trakt search, followed by
  canonical verification and per-asset caching. Search misses, incomplete results,
  ambiguity and contradictory evidence remain held. Search-index omissions still
  prevent acquisition even when a canonical episode record exists.
- Apple releases retained ownership on proved handoff. Exclusive local Apple
  playback can be probed behind retained Cast labels; competing local players and
  bound Plex server sessions remain guarded. Optional TV records recover after
  permission/provider failures without becoming mandatory identity evidence.
- Apple resume anchors resolve the current package UID and matching Android-user
  fields. Cast FINISHED needs no ad and a settled local player; generic idle/error
  or an unresolved seek cannot manufacture terminal proof. PAUSED end-screen
  completion has regressions but still needs fresh hidden-controls live verification.
- Netflix requires exact typed account identity and local-clock correlation.
  Legacy acquisition and movies need three distinct advancing bookmarks. Duplicate
  snapshots cannot count as new evidence or erase proof merely through aging.
  Fresh proof caps ordinary refresh backoff so polling cannot outlive its window.
  Cold saved-position activity must fall within the local timeline; reset/session,
  stale/future, conflicting-type/year/title and numbering checks remain enforced.
- A bounded Netflix successor fallback uses canonical series/predecessor links
  for same-season and adjacent-season episodes. It requires guarded prior identity, advancing proof
  and a fixed acquisition window; cold/unrelated/conflicting hints cannot use it.
- Plex uses authenticated server sessions bound to the selected TV. Webhooks
  prompt reconciliation, not independent progress/completion authority. Conflicting
  GUIDs need agreeing independent external IDs; overlapping conflicts are rejected.
- Sony's bounded catalog cache survives request-budget retries. Translated-title
  order recovery requires unique bracketing anchors rather than standalone guesses.
- Prime retains exact GTI/type and explicit original-edition relationships. The
  playing edition supplies runtime. Local and Cast advertisement evidence precede
  terminal acceptance for Prime/Sony.

## Shared resume, completion and delivery

- Unfinished resumes require the same typed canonical target and runtime timeline.
  Rewatches above the opening seconds need a substantial backward reset followed
  by coherent advancing samples below the watched threshold.
- Lingering end clocks, ads and unresolved seek evidence cannot generate coverage
  or watched entries. Provider runtime drives progress; Trakt runtime is informational.
- Qualified prior completion can be queued during a successor's catalog outage.
  Delayed accepted-stop verification triggers a bounded successor recheck.
- OAuth 401 invalidates writer readiness for native preflight/refresh. Failure
  before POST keeps the action pending. Accepted stops remain uncertain until
  history verification; uncertain writes are reconciled rather than blindly replayed.
- Rate limiting retains a durable writer-wide deadline. Unknown/malformed remote
  player state defers destructive pause/stop so unrelated playback stays protected.
- Plex start-only lease refresh tolerates bounded authenticated safety snapshots
  without creating observed coverage or terminal evidence.
- Encrypted account writes, SQLite rollback, response/request limits, callback
  disposal and test/production package isolation have regression coverage.

## Latest automated and live scope

The app source most recently passed 967 isolated native scenarios and 18 Netflix
reader scenarios; unchanged Apple-reader/tool results are recorded independently.
Counts include shared storage/network/auth behavior, not only provider parsers.
They do not prove runtime performance or provider stability.

Netflix movie acquisition, partial-stop/later-resume and qualified local-session
completion have live evidence. Repeated TV transitions and selected cross-service
handoffs also passed; publication/bookmark proof can delay Netflix identification
by minutes. No guarantee of simultaneous-profile/device isolation is made.

Remaining work is in CR-01–CR-09 and PORT-01–PORT-02 in [STATUS.md](../STATUS.md).
Real expiry, interruption, prolonged outages and the full control/lifecycle matrix
remain required before a stable-release claim. Personal logs and receipts are
kept outside the tracked repository.

## Canonical Netflix successor recovery

A stale activity row could hold a successor whose signed metadata already supplied
an advancing bookmark. The reader now carries the canonical series ID and one
predecessor ID derived from complete numbered season lists. The source verifies
the pinned prior identity, matching series, reset/window bounds and unchanged
three-publication clock proof. The successor can be identified independently of
whether the prior viewing qualifies as watched. No additional HTTP request,
account, component or manual title mapping is introduced.

The initial season-boundary regression failed against old behavior. Corrected
isolated tests passed, and same-signer updates restored held season/successor
tracking without player controls. These are update-recovery passes; a fresh
unchanged-build season transition remains pending. A subsequent unchanged-build
same-season completion/autoplay cycle passed history verification and two matching
successor Now Playing checks, with several minutes of account-publication delay.

## Shared watched threshold

The shared owner-selected threshold is 85% trusted provider progress plus an
observed end/item/app boundary. One engine constant also drives end-screen and
boundary guards, rewatch gating and owned-history repair. Pause, ads and unresolved
seek/identity evidence remain guarded.

Grouped regressions cover 84.99% versus 85% across implemented media/provider
paths and exact requested recent-history recovery. The latter requires one
unambiguous eligible ended episode within an hour, preserves the current viewing
and pending controls, and queues once. It runs only on an explicit request and
does not backfill unrelated history. Source validation, deployment and a requested
history recovery passed; fresh unattended 85–90% live completion remains pending.
