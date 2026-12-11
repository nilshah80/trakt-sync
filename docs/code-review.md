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

The December review includes a full, line-by-line read of every maintained runtime,
test and computer-tool source file, plus the supporting configuration/resources.
The follow-up completed the test-file reads that were previously limited to
scenario-contract audits and full reads of changed/critical files. The private
ledger records each file's ranges and hash; no source file remains partially read.

The test-file findings were an obsolete Netflix-movie exclusion in shared rewatch
coverage, worker cleanup that could delete fixtures before exit or ignore an exit
timeout, and a positive Apple successor fixture that reused its series ID as an
episode ID. These were corrected directly. The catalog-budget rejection fixture
now uses a reserved `.invalid` host, and an unused fixture local was removed.
No extra test framework or runtime fallback was added.

Requiring cleanup to confirm worker exit exposed a real missed-shutdown race.
The worker could receive its stop notification just before beginning a timed
wait. `waitFor` now checks the stopped flag while holding the signal monitor.
A deterministic regression fails on the old behavior; the fixture shutdown checks
remain strict. This guard is included in the same-signer build 133 update. The
corrected full isolated suite passes, including the new regression and strict
setup/lifecycle cleanup.

Validation groups cover provider identity/ownership, TV/movie state transitions,
completion delivery, encrypted storage, account readers, network bounds and tool
safety. The complete native, three isolated account-reader and computer-tool
regressions pass, as do repository and APK packaging checks. Build 133 is deployed
with the original signer, encrypted account files and ongoing player process
preserved. These checks do not establish runtime performance or provider stability.

The later terminal-routing replay reproduced an unrelated missing-session hold
overwriting the active provider's end signal. Routing now preserves that terminal
while retaining same-provider hold protection and verified new-player takeover.
The real engine replay covers qualified and partial ends without a successor,
with unchanged progress/coverage and no duplicate completion. Fresh provider
end-screen verification is still separate from that synthetic pass.

Netflix movie acquisition, partial-stop/later-resume and qualified local-session
completion have live evidence. Repeated TV transitions and selected cross-service
handoffs also passed; publication/bookmark proof can delay Netflix identification
by minutes. No guarantee of simultaneous-profile/device isolation is made.

Remaining work is in CR-01–CR-09 and PORT-01–PORT-02 in [STATUS.md](../STATUS.md).
Real expiry, interruption, prolonged outages and the full control/lifecycle matrix
remain required before a stable-release claim. Personal logs and receipts are
kept outside the tracked repository.

## Completion and resource review — December 2026

- A naturally advancing PLAYING clock that becomes PAUSED at the actual provider
  endpoint can now complete independently of a successor. The shared route needs
  the same identity/session/runtime, qualified prior progress and bounded natural
  advancement. Apple uses its separate signed end proof. Ordinary near-end pauses,
  seek jumps, ads, uncertain clocks and lingering end cards cannot use this route.
- An accepted numbered Apple Watch Next episode can use fresh signed DONE proof
  for a standalone PAUSED end screen, including the existing bounded standby
  check. Canonical identity, original event anchor, session/runtime, two local
  confirmations and unchanged trusted progress remain required. Movies keep their
  signed-account requirement. No successor, controls or invented progress is used.
- Plex retains its accepted checkpoint across a failed server read. Failure
  itself cannot end a viewing; subsequent confirmed empty server reads can resolve
  the natural end through the existing engine.
- Every successful uncertain-stop reconciliation now records verified history.
  Stops reserve their submission/recovery state before posting, retaining the
  original watched time separately from the fresh acknowledgement window. This
  also applies when delivery switches to history-only to protect another player.
  Timestamp proof accommodates minute-precision history without accepting a
  different watch minute. Owned catalog repair uses that original watched time.
- Each writer turn handles bounded reconciliation and delivery batches, yielding
  to observation between turns instead of draining a backlog synchronously.
- Cast reads preserve fragmented frame headers across socket timeouts and enforce
  one frame deadline. Plex server and Netflix body reads respect bounded deadlines;
  Plex callback shutdown closes accepted and queued sockets. Netflix sign-in
  resources reject credentials and non-default ports. Duplicate diagnostic HTTP
  code and an unused sign-in flag were removed.

Counterfactual regressions reproduced the endpoint, Apple source eligibility,
Plex outage and delivery failures on the previous behavior. Positive and rejection
tables exercise the real adapter/engine/writer boundaries in isolated packages.
Fresh provider end-screen and outage runs remain separate live verification.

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
