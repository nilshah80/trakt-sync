# Watch Sync status

Updated **4 December 2026**. Development build: **0.5.16, debuggable, versionCode 104**.
The published technical beta remains **0.5.15**.
The earlier same-signer update restarted tracking automatically. Existing Trakt readiness
and receiver identity were preserved; certificate renewal used the enrolled key.
No controls, app-data reset, setup-screen launch or continuous Mac monitor was used.
Same-signer deployment, preserved account readiness, the installed 85% policy and
unchanged streaming-player process were verified. Netflix season/successor
recovery and an explicitly requested recent completion have live receipts. A later
unchanged-build same-season completion/autoplay cycle passed history verification
and two matching successor Now Playing checks. Account publication still delayed
that handoff by several minutes. An unattended 85–90% completion on the unchanged
build subsequently passed history verification, followed by a verified successor.
This is a technical beta. Source review, automated checks and live verification
are separate; open cases below prevent a general stable-release claim.

Personal viewing logs, account identifiers and receipts are kept in ignored
local evidence, not in this public-facing status document.

## ADB-free onboarding in 0.5.15

Implemented: on-TV Trakt device-code authorization and same-account reconnection;
explicit first-use local Cast enrollment; Android-settings links for playback
access and optional Apple labels; enabled-tracking restart after APK replacement.
Fresh setup needs a personal Trakt Client ID and phone/browser approval, without
computer provisioning. Existing accounts, independent receiver trust and viewings
are preserved. First-use receiver trust is local-loopback TOFU with signed challenge
proof, not Google-root-chain validation. Established identities cannot be replaced.

Automated: the broader native regression passed; final focused setup cases cover
OAuth validation/cadence/denial/expiry/cancellation, account verification retries,
same-account/receiver preservation, UI-thread failure dispatch, stopped-worker
ownership and update restart preferences. Build/tool/document checks passed.
Fresh real-receiver enrollment passed inside the isolated test UID without a copied
pin or Trakt credentials. No test instrumented the installed app UID or sent controls.

Live isolated native path: real phone-approved Trakt device authorization, account
verification, encrypted persistence and account verification in a new process
passed after fresh receiver enrollment. No existing tokens were copied; the test
tracking stayed disabled and made no playback/history writes. The installed worker
and current viewing continued unchanged with account readiness preserved.

Live isolated UI walkthrough passed: initially missing access, normal TV Settings
permission enablement, fresh receiver enrollment, D-pad/keyboard Client ID entry,
real phone approval, Start/Stop and setup persistence after closing/reopening.
The walkthrough found and corrected an unavailable notification-settings shortcut
and skipped text-field focus. The fallback uses normal Settings intents and visible
directions, without device-specific component names. No privileged permission grant,
copied receiver trust, token provisioning or playback/history write was used.
All existing encrypted account files and the installed worker were preserved.

Still pending: actual revoked-account reconnection, cancellation/process-loss
lifecycle on TV, and Apple playback without optional privileged grants. The 0.5.15
technical beta includes on-TV onboarding; these checks do not establish general
stable-release readiness.

## Services and verification

| Service | Implemented media | Live cases verified | Verification still pending |
| --- | --- | --- | --- |
| JioHotstar | Regular numbered TV; explicitly classified movies | Core controls, standby/resume, TV completion/transitions, numbering corrections; movie resume/Now Playing and FINISHED completion | Rich-Cast asset-binding enrollment/restart; unknown legacy assets; cold starts/rewatches, movie controls/lifecycle and lost-terminal/outage variants |
| Netflix | Regular numbered TV; explicitly classified movies | TV identity, controls, partial stops, later resume, completion and repeated same-season transitions; movie identity/Now Playing, below-threshold partial stops, later resumes, movie↔TV handoffs and qualifying local-session-end completion | Broader seeks/pause/buffering/lifecycle on current reader modes; clean season-boundary autoplay, long outages, expiry/revocation and concurrent profiles/devices; movie ordinary control timing, natural end-screen, rewatch and restart/standby variants |
| Prime Video | Regular TV; movies with explicit original-edition fallback | Exact GTI identity, pause/resume, seeking, partial stop/later resume, standby/wake, TV completion/rewatch/transitions; movie identity/Now Playing, partial clearing and translated-edition matching | One-shot/seek-near-end completion; movie full controls/completion/rewatch/lifecycle; broader editions and ad-supported playback; profile filtering is not implemented |
| Plex | Regular TV and movies through a linked owned server | Bound sessions, real playback webhooks, 60-second safety reads and polling fallback; TV controls, seeking, natural completion and automatic transitions; movie identity/Now Playing and partial handoff | Lost/delayed/reordered real callbacks, extended outage/standby and rounded terminal clocks; movie controls/later resume/completion/rewatch; managed-user filtering is not implemented |
| Sony LIV | Regular TV with absolute-order proof and ad holds | Automatic episode matching, repeated ad holds/resumes excluding ad coverage, qualified TV rewatch on exit | Next-episode Trakt start, standalone end card, other/missing ad signals, larger cold catalogs, broader order/lifecycle; movies are not implemented |
| Apple TV | Regular TV; signed canonical movies | Earlier identity/control cases, warm recovery, saved-position resume behind retained Cast and automatic IDLE completion; new-season acquisition and a fast same-season completion/autoplay with signed evidence and the existing diagnostic grant; successor pause/resume; movie identity/Now Playing and qualified app-handoff completion | Standalone hidden-controls PAUSED end-screen completion; repeated autoplay and pause/resume on the latest correction, broader cold/new-show acquisition including without optional grants, unassisted seek/restart recovery, ordinary-pause safety, isolated movie resume, standalone movie end/rewatch and account/lifecycle variants |

Jellyfin remains an external integration; Watch Sync ignores its playback.
Use one TV writer per Trakt account. Simultaneous-device/profile discrimination
is not guaranteed. All six services have live coverage **only in India**, on
**NVIDIA Shield / Android 11**. Other regions and Cast-enabled TVs are unverified;
devices without a local Cast receiver are unsupported.

## Playback without an active Cast application

A fresh receiver check returned no active Cast application while Prime published
an exact local GTI and a moving clock. The tracker therefore never entered catalog
resolution; Trakt authorization was ready and no completion was queued. A local
player package reported by the Plex ownership probe was not a changed Cast label.

The correction routes exclusive local Prime and JioHotstar sessions through their
existing catalog resolvers when Cast has no usable owner. Prime requires agreeing
local identity fields and obtains a missing runtime from the exact public title.
Hotstar still requires a canonical path or an independently learned asset binding.
Raw published clocks are used without projecting coarse timestamps. Ads,
nonseekable or competing playback, unknown IDs and conflicting runtimes remain
held. The shared completion policy, catalog budgets and writer are unchanged.

Grouped isolated regressions passed for routing, missing runtime, conflicting IDs,
ads, clock bounds, URI removal, pause safety and qualified local completion. The
full native suite, tool checks and repository checks passed. The same-signer
update is deployed; the streaming-player process and encrypted accounts were
preserved. Prime acquired a fresh episode without Cast and passed authenticated
Trakt Now Playing readback. A later watched-qualified completion passed history
verification, followed by automatic successor tracking and two matching Now
Playing checks without player controls or manual history recovery. This verifies
one local-session transition; standalone end cards, seeking, ads and lifecycle
variants remain open. Hotstar acquisition on this path still needs live verification.

A later user-confirmed seek briefly let a Plex missing-session hold replace Prime
before local-source recovery ran. Prime restored itself, but Now Playing briefly
cleared. Local recovery now runs before PMS safety reads, and queued webhooks
cannot replace a known local owner without actual local Plex playback. Other
players' seek/buffering states count as active. Inactive old local sessions yield
to another active player and cannot replace the current owner's paused state.
Grouped ownership regressions and the full isolated suite pass. The same-signer
correction is deployed. A user-confirmed rewind retained Prime ownership, refreshed
the same episode's position without a pause/stop and passed two matching Trakt
checks. Two subsequent qualified completions passed history verification and their
successors started automatically with matching Now Playing checks. User-confirmed
pause/resume combined with rewind also cleared/restored Now Playing on the same
episode; crossing the watched threshold while paused did not queue completion.
A later user-confirmed forward/intro skip also refreshed the same episode without
a pause/stop or Plex takeover and passed two matching Trakt checks. Forward,
rewind and actual pause/resume therefore have selected live passes on the local
Prime path. Cross-service verification of this selection change, broader seeks,
ads, standalone end cards and lifecycle variants remain pending.

Follow-up integration replay found that the catalog-outage boundary guard still
recognized only the older Cast-backed source markers. Valid local Prime/Hotstar
IDs therefore could not finish a known qualified prior viewing while the next
catalog match was unavailable. The new grouped regression reproduced both
failures on the old guard. The correction accepts the two verified local markers
through the same freshness/session, identity, ad, seek and progress checks. It
never starts an unknown target or changes prior progress/coverage. The corrected
full isolated suite passes, and the same-signer update is deployed. No live API
outage was induced; a natural outage on these new paths remains separate live work.

## Latest Netflix correction

The legacy activity route discarded its metadata hint before selecting the
refresh interval, making the intended fast transition budget unreachable there.
The scheduling decision now uses the original signed sample and requires the
existing canonical prior/successor linkage. This changes only read timing: the
three advancing bookmarks and all acceptance/completion guards remain unchanged.
Faster checks are limited to active playback in the existing five-minute
transition window; normal cadence and reader retry gates remain. Live timing and
request-volume comparison on a fresh Netflix transition are pending.
The positive scheduling regression failed against the earlier decision and passed
after correction, alongside the native regression and unchanged identity/clock
families. The same-signer debuggable update is deployed on the test TV. Account
file hashes and the streaming-player process were preserved, and current Apple
episode tracking resumed automatically without controls or a setup screen.

The signed reader links same-season successors and an adjacent season premiere
to their canonical predecessor using matching series IDs and complete contiguous
numbered season lists from already-fetched metadata. Missing/duplicate/hidden/conflicting evidence cannot
supply this link. Canonical predecessor identity, local reset/session, time window and
three-advancing-bookmark proof are retained, with no extra HTTP requests. Successor
identification is independent of watched qualification.
The new positive regression failed against old behavior; corrected hosted tests
passed **967 native scenarios and 18 Netflix-reader scenarios**, zero failures.
Those Netflix checks did not install tests on the live TV. The later Apple
correction used a separate account-free test UID; the installed Watch Sync UID
was never instrumented. Private receipts remain in captures.

## Latest Apple investigation

An empty signed account discovery held acquisition while the local player clock
continued normally. The missing event later appeared and tracking recovered;
this does not establish that cold acquisition latency is fixed. Private empty-
discovery diagnostics now summarize the already-read shelf within its existing
item bound, without additional HTTP requests or weaker identity checks. A current
hidden-controls episode acquisition and two matching Trakt checks passed. The
end-screen and lifecycle cases above remain pending.

A subsequent new-show start was held: fresh successful account reads omitted
the playing episode from the discovery shelf, while local playback exposed only
its clock. A fresh local Watch Next bookmark restored tracking after user
pause/resume and controls visibility; a control label did not supply the accepted
identity. This does not verify untouched automatic recovery. The new-season
correction below does not resolve this missing-record case. No manual identity or
title mapping was inserted; broader new-show acquisition remains open.

A later new-season transition exposed a concrete discovery failure: a matching
numbered episode was labeled `NewSeason` rather than `Continue`/`NextEpisode`, so
the reader never fetched its signed event. Numbered `NewSeason`, `NextSeason` and
`NewEpisode` candidates are now eligible for the existing bounded reads. Trailers,
previews, other recommendation contexts and missing/conflicting playback events
remain rejected. This does not make a shelf label playback proof. The isolated
new-season regression fails against the previous filter and passes after the
correction. Same-signer deployment, automatic new-season acquisition from a signed
zero-start event, the existing optional diagnostic grant and two matching Trakt
Now Playing checks passed without opening controls. Account files and the player
process were preserved. Broader cold acquisition without optional grants remains
pending; this is not a blanket resolution of Apple feed publication delays.

A finished episode later finalized only after wake/application handoff. The
terminal path could discard its qualified checkpoint when the local Apple session
vanished during an end-clock transition, and the standby loop stopped observing.
The correction retains only a recent signed checkpoint for an actual local
terminal and checks eligible Apple playback for at most one minute after screen
off. Existing seek, identity, typed-owner and watched-progress guards remain; a
pause or screen-off alone is insufficient. Fresh unassisted end-to-standby live
verification remains pending. The terminal-loss regression reproduces the earlier
checkpoint discard and the corrected full native suite passes. The same-signer
update is deployed; current Prime playback resumed with two matching Trakt checks,
unchanged accounts and an unchanged streaming-player process.

A later same-season autoplay recovered on the unchanged installed build only
after a lengthy signed-account publication delay, then verified the prior watched
entry and successor Now Playing. A further correction nominates only a known
episode's canonical same-season successor when a qualified prior viewing is
followed by a different local runtime and the shelf still lists the predecessor.
Existing unfinished state can supply that discovery reference after an update;
it cannot supply new playback proof. The reference expires after 30 minutes.
Cold new shows, equal-runtime transitions, absent prior shelf records and missing
catalog entries remain outside this fallback. The isolated reader regression
fails without the correction and passes with it; the full native suite also
passes. Request-volume and repeated transition comparisons remain pending.
The same-signer update is deployed, with unchanged encrypted account hashes and
streaming-player process. The current episode resumed tracking and passed two
Trakt checks without controls; this is update recovery, not yet a fresh test of
the successor fallback. A later untouched warm completion/autoplay verified the
prior history and accepted the signed successor on Trakt in about 22 seconds.
The successor's pause and resume were also observed correctly. This single
handoff does not resolve cold new-show publication delays or standalone end cards.

Follow-up review reproduced a hint-routing failure: using the predecessor as an
exact current-ID filter can hide an already-published successor after the prior
leaves the shelf. Those inputs are now separate, and ordinary discovery takes
precedence. A later pause/resume clock change also discarded the retained current
ID before account refresh, reverting to a stale shelf. Timeline recovery now
keeps that verified read ID within its existing retention bound. Known typed
episodes/movies can reload canonical metadata directly after a reader restart;
ambiguous assets or failed signed events remain rejected. Reader regressions
pass, including empty-shelf recovery and no cache poisoning. Two consecutive
warm transitions on the follow-up build verified their prior watched entries and
accepted each successor in about 20 seconds, with two matching Trakt checks and
no controls. Fresh pause/resume on that build, cold/seek/lifecycle variants and
request-volume comparisons remain pending.
The follow-up native suite passes, and the same-signer update is deployed with
unchanged account hashes and player process. The running episode recovered
automatically with a matching Trakt check. Unknown cold titles still require
independent identity evidence; a known-ID read is not a general discovery fix.

A later intro-skip/seek on the follow-up build triggered a clock-proof hold and
a delayed Trakt restart. The native worker stayed running and recovered
automatically when matching bookmark evidence arrived, followed by two matching
Trakt checks. This exposes a remaining seek-recovery delay; it is not a passed
uninterrupted-seek case. The snapshots do not establish how much delay came from
provider publication versus recovery-hint expiry.

A later rewind reproduced two separate handoff failures: pending seek state
discarded a canonical lookup reference, and the guarded prior completion stayed
blocked when the next item arrived. The correction keeps discovery independent
of watched qualification. A captured same-session, different-runtime near-end
boundary may resolve completion only after a fresh signed canonical same-season
successor passes the normal two-sample handoff; progress remains capped at the
earlier trusted position and the conservative local content position. The isolated
regression reproduces the discarded reference on the previous code. The corrected
native suite passed, including the real adapter/engine handoff and grouped false-
completion rejection cases. The same-signer update is deployed; continuing player
execution, provider sign-ins and native Trakt readiness were verified. A completion
and successor start after user pause/resume also passed, using passive labels for
the successor. A fresh post-seek live handoff without that recovery remains
pending. The two-minute Now Playing retention expiry itself is unchanged:
uninterrupted forward/backward seek recovery remains unresolved. Recovery after
user pause/resume or separately opened controls does not verify that case.

A later repeated forward/backward seek test recovered through player labels
without an extra user pause/play or separately opened controls. A brief native
pause/restart interval was observed. This verifies recovery when seeking exposes
usable labels; it does not establish uninterrupted Now Playing or recovery when
the heading stays unavailable. The same viewing later completed with verified
watched history and automatic successor tracking, without an extra recovery action.

## Shared behavior

Implemented and automated-tested:

- TV owns observation, OAuth refresh and every Trakt write; computer diagnostics
  are read-only after setup.
- Watched qualification requires at least 85% trusted provider progress plus an
  observed end/item/application boundary. Pause or crossing 85% alone is insufficient.
- Explicit requested recovery accepts one unambiguous eligible episode ended
  within the last hour, preserving the current viewing and pending controls. It
  does not automatically scan or backfill unrelated history.
- Typed movie/episode mappings, saved unfinished viewings, guarded rewatches,
  durable queued writes and uncertain-completion history reconciliation.
- Unique canonical numbering/alternate-title matching; Trakt runtime and release
  dates are informational. Ads, ambiguous identity and unresolved seeks hold progress.
- Bounded provider/catalog retries, native account recovery and writer-wide rate limits.
- Foreground/boot operation, encrypted accounts, authenticated Cast certificate
  renewal and same-signer updates preserving sign-ins and unfinished viewings.

Recorded live cases include boot/Cast renewal, standby/resume, source handoffs,
qualified completion and recovery from bounded provider/API outages. These do not
certify every terminal state, account mode, device or interruption.

## Code review status

| ID | Area | Review result | Remaining work |
| --- | --- | --- | --- |
| CR-01 | JioHotstar identity | Reviewed; canonical/asset-binding guards regression-tested | Real rich-Cast enrollment/restart and missing-ID/unknown-asset cases |
| CR-02 | Apple ownership/start/seek/resume | Reviewed; ownership release, optional records, Android-user anchors and terminal guards regression-tested | Hidden-controls end/start/handoff/seek/lifecycle cases listed above |
| CR-03 | Shared rewatch/resume | Reviewed; typed target/timeline and backward-reset guards tested | Real resumed rewatches across supported TV/movie paths |
| CR-04 | Trakt/auth/outbox | Reviewed; 401/429, durable queue and uncertain-history reconciliation tested; fresh on-TV authorization/UI passed | Real expiry/revocation, interrupted/ambiguous writes and revoked-account reconnection |
| CR-05 | Netflix ownership/recovery | Reviewed; advancing proof, freshness, typed movies and saved-position recovery tested | Broader lifecycle, season boundaries and simultaneous-profile/device discrimination |
| CR-06 | Plex | Reviewed; server binding, callback disposal/order, GUID conflicts and safety polling tested | Real callback/outage/movie/lifecycle matrix |
| CR-07 | Sony LIV | Reviewed; bounded catalog cache, order anchors and ad guards tested | Cold large catalogs, other ad formats and standalone terminal/autoplay |
| CR-08 | Prime and shared HTTP/storage | Reviewed; GTI/edition/runtime, ad precedence, retry/storage boundaries tested | Real ad-supported/movie/outage/storage-interruption cases |
| CR-09 | Test maintenance | Scenario overlap, fixture boundaries and runner registration reviewed | Extract large runner sections only when a focused change benefits |
| PORT-01 | Other TVs / Android versions | Pending live verification | Permissions, background startup, WebView sign-in, receiver and lifecycle compatibility |
| PORT-02 | Other regions/locales | Pending live verification | Storefronts, catalogs, account feeds, title matching and playback behavior |

See [review notes](docs/code-review.md) for technical findings and
[testing](docs/testing.md) for reproduction and maintenance guidance.

## Remaining release work

- Finish the service-specific live matrix, especially Apple PAUSED end screens.
- Exercise process/network loss during writes, offline completion/recovery and
  extended cross-service use; verify no missing/duplicate history or interference
  with another player's Now Playing.
- Test actual OAuth/provider revocation, recovery, API rate limits and concurrent users.
- Measure sustained CPU/RAM/network behavior during idle/standby and 4K/HDR playback.
- Broaden device/region validation and guided setup; preserve per-install trust,
  account storage and signing identity.
- Keep deployment debuggable and within 0.5.x. Minor versions and non-debuggable
  distribution require a separate maintainer decision.

## Source publication preparation

Completed:

- [v0.5.15 Technical Beta](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.15)
  is published with a debuggable APK, SHA-256 checksum, bundled license notices and
  source archives. The dedicated distribution key is private and separate from
  existing local installation keys. Public download/hash and exact runtime/resource
  equivalence to the tested installed app were verified; packaging did not modify
  the live TV. Other signers cannot update an existing installation in place.
- MIT license detected by GitHub; contributor, security, privacy, changelog and
  third-party/provenance guidance added.
- Personal viewing logs, obsolete PoC outputs, generated artifacts and planning
  material removed from publication history; source development commits retained.
  Author/committer addresses in that cleaned history use the owner's public
  GitHub noreply identity.
- Private rollback bundles retained locally outside tracked source. Runtime
  sources, app version, signing identity and installed TV state were preserved.
- Issue/PR templates, Dependabot configuration, description and repository topics added.
- Local repository/link checks, workflow linting and 17 computer-tool tests passed.
  Debug application and all three isolated test APKs compiled; no device test or
  installation was performed for this repository-only change.
- Hosted CI passed repository checks, history secret scanning and Android builds.
  CI has read-only permissions, disposable signing keys and no live account/TV access.
- Repository URL retained. The owner changed visibility to **public** on
  29 November 2026. The app remains a technical 0.5.x beta.
- Dependency alerts/security-fix pull requests, GitHub secret scanning/push protection
  and private vulnerability reporting are enabled. Dependency updates still need review.
- Hosted validation is manual-only; pushes and pull requests do not start jobs,
  and hosted status checks are optional. Force pushes/deletion remain disabled
  and conversation-resolution protection stays enabled, with owner-admin bypass.
- Contributor/automation instructions and a regression guard keep personal viewing
  receipts out of tracked Markdown; detailed evidence stays in private captures.

Optional historical-data cleanup:

- GitHub still resolves a superseded commit by SHA after the history rewrite.
  Cleaned refs do not erase GitHub's cached/unreferenced objects. These contain
  historical personal metadata and obsolete artifacts; scans found no credential
  or private-key matches. Requesting GitHub-side removal is an optional privacy
  choice, not a blocker for the cleaned source release. No old object IDs or
  personal payloads are recorded here.

Manual hosted validation executes isolated native/Netflix-reader packages on a
disposable Android 11 emulator on one standard public Ubuntu runner. No artifacts,
persistent caches, production keys, account sessions or private evidence are
uploaded. Jobs are skipped for private/internal repositories. Apple-reader APKs are compiled.
These checks do not replace remaining provider/device live verification.
