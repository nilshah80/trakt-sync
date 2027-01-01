# Architecture and maintenance

## Runtime ownership

`SetupActivity` handles native device-code authorization and reads a private setup
snapshot. It never saves the shared credential vault itself. Successful account
and local receiver setup requests are queued to `SyncService` and applied by its
existing owner thread, serially with OAuth refresh and Cast renewal. Setup can
operate while tracking is disabled; that loop branch precedes observation, webhook
maintenance and Trakt writes. New installations stay stopped until Start tracking.

First-use Cast trust is explicit local-loopback TOFU, with the existing bounded
TLS validity, RSA, nonce and signature checks before persistence. It is available
only to Prepare this TV when both saved anchors are empty, not to ordinary
observation. No Google root-chain validation is claimed. Established identities
remain immutable; the original pin/device-key renewal path is unchanged.


`SyncService` runs one foreground observation loop. Each provider has an explicit source adapter for playback evidence and a catalog resolver for canonical identity. `Engine` owns viewing transitions, trusted progress, diagnostic coverage and queued actions. `Writer` owns Trakt requests and history readback. `Store` persists viewing state, mappings and the durable outbox; `Vault` protects Trakt credentials with Android Keystore.

The main runtime is under `android/app/src/main/java/dev/watchsync/shield/`. Class prefixes identify provider adapters (`Hotstar*`, `Prime*`, `Plex*`, `Sony*`, `Netflix*`, `Apple*`). Shared matching uses `EpisodeMatch`, `MovieMatch`, `MediaNames` and `MediaTarget`. Account readers live in `dev.watchsync.apple`, `dev.watchsync.netflix` and `dev.watchsync.hotstar`; sign-in/reader processes share the installed app's UID but use separate provider vaults through `shield.accounts.AccountSessionStore`.

Keep provider-specific evidence checks in the adapter. Put common completion, queueing and history behavior in the shared engine/writer. Do not create another worker or writer for a provider. Package, component names, provider authorities, account directories and key aliases are deployment interfaces; changing them requires an explicit migration.

Worker waits recheck the stopped flag under the signal monitor before sleeping.
This prevents a shutdown notification delivered between the loop check and the
wait from delaying exit and replacement ownership.

Local routing preserves a terminal from the active provider when a different
adapter only reports an ad/identity hold. The active provider's own holds still
apply, and verified new playback may take over. A retained missing-session hold
must not hide an end sample before it reaches the engine.

Hotstar may retain two distinct controllers after resume. Local selection can
collapse live mirrors only when their trusted canonical URI paths, exact titles,
media IDs, durations, actions, states and speeds agree. Published positions and
monotonic update times must agree within 250 ms; playing samples must also be
fresh within 15 seconds, seekable and free of ad flags. Signed query parameters
are excluded from URI identity. Other providers keep the multiple-session hold.
Selection prefers the retained controller so list reordering cannot change the
logical session. A retired NONE/STOPPED Hotstar controller cannot displace a live
or paused one; when differing controllers are both retired, an established
controller is preferred for its own terminal. Conflicting live sessions remain
held. These are local reads, with no extra account/catalog polling or controls.

An unfinished Netflix owner can still read its local session when Cast supplies
no media point or only an idle point, even if another receiver name is retained.
An active different provider remains authoritative. Plex acquisition/webhook
fallback cannot replace a different current owner's terminal; Plex's own terminal
continues through server verification. Once the old viewing is ended, ordinary
Plex acquisition resumes. An Apple ownership hold uses the same terminal-preserving
selection rule. This retains the engine's existing two-observation local-end
confirmation and adds no timeout-based completion or extra catalog request.

## Pending Prime TV catalog entries

Prime's public season record may publish a parent-series title separately from
its season marketing label. A typed nonempty `parentTitle` is used only from the
canonical season GTI; missing/null parent data retains the existing season-label
normalization. Structured numbering and conflicting known season suffix guards
remain intact. Generic words such as “Part” are not removed from a series name.

Parsed episode metadata retains the raw season label and published parent title.
An older unresolved provider snapshot without this marker receives one fresh
public metadata read before lookup and then uses the usual cache. Pending viewing
compatibility permits the older name only when the fresh canonical record's raw
season label reproduces it and its published parent agrees with the new series
name. GTI, season GTI, numbered episode, episode title and runtime must still agree.
This preserves the viewing UUID and progress through canonical promotion; unrelated
or current-policy renames stay held. No new endpoint, writer or polling mode is added.

Prime's season `releaseYear` is a storefront/distribution field, not proof of the
series premiere year, including season one. TV metadata retains it as
`season_release_year`; series lookup uses the shared exact-name candidates without
that year veto. The existing episode matcher still requires canonical numbering
and a unique show for alternate titles. Ambiguous same-name series stay held.
Older pending metadata's `year` field is discarded during normalization; identity
and promotion compatibility do not depend on it. Prime movie year checks remain
separate and unchanged.

Prime checks the requested canonical episode for every exact-name show before
allowing the alternate-title fallback. Only an explicit episode HTTP 404 excludes
a show from that numbered candidate set. If exactly one remains, canonical
numbering can resolve the title variation. Multiple available candidates remain
ambiguous; failed/rate-limited reads abort the lookup. Existing saved pending
viewings promote through the same path, preserving progress and viewing identity.
No extra endpoint, polling loop or title mapping is added.

`PendingCatalog` admits only numbered Prime episodes with verified public GTI,
season membership, titles and provider runtime. Its provisional mapping has no
Trakt target. `Engine` retains the usual viewing/resume state and progress/end
guards but suppresses playback outbox actions for that mapping. Qualified ends
are saved in `catalog_completions`, keyed by viewing UUID; shadow ends cannot be
delivered. A live canonical promotion keeps the viewing UUID and trusted progress.

The existing native owner processes at most one due catalog item per minute with
a six-request/six-second budget. Per-item retries back off from 15 minutes to six
hours, honoring rate limits. Fresh provider metadata and normal canonical matching
must preserve GTI, season GTI and episode coordinates. Conflicting identity stays
`needs_review`; missing metadata/catalog availability is retried.

Resolution atomically creates a typed stop in the existing outbox with
`history_only=1` and the original `watched_at`. Before a history submission,
`Writer` atomically reserves its existing `sending` recovery state and refreshes
`created` for the bounded acknowledgement window. Long availability delays cannot
consume that window; `watched_at` remains unchanged. `Writer` uses `/sync/history`
and exact target/timestamp readback, without changing current Now Playing. It deletes the
catalog snapshot only after verified history delivery. An interrupted/ambiguous
POST is reconciled before any retry; definite missing-target responses can retry
without duplicating an accepted write. Other providers and movies do not use this
admission path. No second worker or writer is introduced.

## Supported fallbacks

A fallback must address an observed provider behavior, have a bounded request/time budget, reject conflicting identity and have regression coverage.

- Hotstar: rich Cast/canonical URI and independently enrolled asset bindings remain primary. An otherwise unbound local legacy episode may use a complete global Trakt search with exactly one exact full episode-title and season/episode match, followed by canonical parent/episode verification. Missing pagination, truncated/multiple-page results, ambiguity and conflicting proof stay held. The verified result is cached per asset hash; a stable canonical episode key preserves viewing identity across renditions. Prior-show context and manual title mappings are not used. Movies are outside this fallback; the obsolete inferred-series pagination fallback remains removed.
- Netflix: signed exact account episode/movie identity must correlate with the local clock. Legacy acquisition and every movie acquisition need three advancing correlated bookmarks. Movies require explicit movie classification, an exact signed movie ID, title/year and runtime; a unique shared movie match creates a typed Trakt movie target. Provider runtime drives progress. The shared engine/writer handles movie controls, resume, completion and delivery; no separate writer or account sign-in is added. Cold saved-position acquisition can use older activity within the local playback timeline; activity before that timeline or in the future cannot use this allowance, and a detected local reset retains its own boundary guard. The existing clock validator checks each distinct HTTP snapshot; rereading the same snapshot neither counts as fresh proof nor erases collected proof while it ages. A new incoherent snapshot still resets acquisition. Fresh correlated acquisition/seek proof keeps the ordinary refresh interval at no more than 60 seconds, so prolonged-wait backoff cannot starve proof; absent/stale or paused evidence retains backoff, and reader failure gates still apply. When legacy activity is stale, exact signed metadata may corroborate an unfinished canonical prior episode or its exact successor. Successors require matching canonical series IDs and a predecessor ID derived from complete contiguous numbered season lists in the same fetched metadata. A season boundary must join a finale to the adjacent season premiere. Both paths require guarded prior identity, three advancing publications and acquisition within 900 seconds; cold/unrelated/conflicting successor hints remain held. Identifying a successor does not qualify its predecessor as watched; the shared ≥85% progress rule remains separate. Established metadata continuity keeps the ordinary freshness/clock checks. A bounded same-episode seek check can retain Now Playing while trusted progress freezes. Account publication can delay acquisition/autoplay.
- Prime: exact local GTI with public catalog classification. If Cast has no active application, an exclusive local session can provide matching media/Alexa IDs and the published clock; the same public catalog supplies an omitted runtime. Ads, nonseekable or competing playback stay held. Movies may use an explicitly published original-edition relationship; the playing edition's runtime remains authoritative.
- Plex: authenticated owned-server session bound to Shield. Webhooks wake/reconcile server reads; healthy operation retains safety polling. Missing/unhealthy callbacks use polling fallback. Callback progress cannot independently mark an item watched.
- Sony LIV: matching local/Cast metadata remains supported. Without usable Cast playback, an exclusive local session supplies the episode manifest stem, series label, bundle and raw content clock to the same public catalog/order resolver. Only Sony HTTPS authorities, including the explicitly observed provider CDN, may supply a manifest stem; that stem still needs the public sprite/title/episode/runtime match. Ad flags and missing seek capability hold progress before any terminal check. A local stopped state may reuse only an unheld same-asset/session/series/runtime checkpoint no older than 30 seconds, without raising progress. A missing local session alone stays held because it cannot distinguish an ad from an end. Contradictory/competing metadata remains held.
- Apple TV: signed event/local clock correlation is primary. Exclusive local Apple playback can be probed behind a retained Cast receiver; competing local players and the bound Plex server path stay guarded. Ownership tokens are released on handoff. Watch Next is optional corroboration: unavailable records are cleared and retried on change or a 60-second safety interval while signed metadata can continue. Passive labels retain strict session/boundary guards; the app never opens controls. Seek retention remains bounded to 120 seconds, and a paused seek clears Now Playing. A Cast terminal needs FINISHED, no ad flag and a settled local state; qualified paused end screens can also use fresh signed done/reset proof. Fresh live end/seek/handoff cases remain pending.

Apple zero-start acquisition can accept a later original device state that
reaffirms the signed start origin after a bootstrap clock correction. The original
anchor must be live and agree with the local timeline; the unique fresh canonical
zero event still needs the existing origin/time and duration proof. Old anchors
cannot cross a real boundary. Possible padding plus clock tolerance is bounded
by the shared watched fraction and 900-second ceiling. Progress subtracts that
entire upper bound until a precise signed content cursor is available.

Repeated Apple clock boundaries keep the last frozen programme reference when
there is no newly accepted or retained seek programme. This covers a credits
pause beyond Android's content-duration cap followed by a clamped playing clock.
The reference does not accept progress or extend seek retention. Standalone end
selection still needs the same session/runtime, qualified frozen progress, fresh
canonical signed DONE, original paused anchor and the existing 30-minute bound.
A new accepted programme or ownership release clears the checkpoint normally.

Hotstar canonical paths may carry the known `/gsvod1/movies-prod-origin1` storage
root before `/videos/`. Only that exact root is normalized, after validating the
HTTPS media authority; the existing anchored canonical path and numeric ID slots
still apply. Arbitrary/nested/encoded prefixes, asset suffixes and query parameters
cannot supply identity. Public metadata and local label/runtime checks are unchanged.

The two-ID episode layout also permits the observed `disney` namespace alongside
`hotstar` and `world`. Only the namespace allowlist changes: trusted HTTPS origin,
anchored path, numeric show/episode slots, literal version marker, canonical public
episode identity and title/runtime checks still apply. Unknown namespaces and
embedded or encoded ID substitutions stay held. The single-ID movie layout is
unchanged; a namespace is not a title mapping.

The international episode namespace also publishes
`/videos/hotstarint/<show-id>/<episode-id>/v3/`. This is a separate anchored grammar
from the older `hotstarint/v3/<show-id>/<episode-id>/` layout and from namespaces
with an asset-name segment. It uses the same trusted origin, exact two numeric
slots, distinct-ID check and canonical catalog verification. Other versions,
extra segments, encoded substitutions and arbitrary storage roots remain held.

For local movies, the same trusted URI parser recognizes the single content-ID
slot before `/v3/` in `/videos/hotstar|world/<asset-name>/<id>/v3/`. The two-ID
episode layouts remain separate. An ordinary movie title can nominate that ID
without an episode label; it still needs the public canonical Movie/WebSite,
explicit MOVIE classification, exact title/runtime and a unique canonical Trakt
title/year match. The existing movie resolver, cache, engine and writer handle
the viewing. Queries and asset suffixes never supply identity, no stream is
fetched or retained, and opaque movie assets do not enter the TV account/binding
fallbacks. Normal local ownership, competing-session, ad and seek guards remain.

International local movies can use
`/videos/hotstarint/v3/<movie-id>/<13-digit-packaging-timestamp>/`. The timestamp
is a required packaging slot, never a second content ID. This exact single-ID
layout shares the trusted-origin and known-storage-root checks; ordinary two-ID
episode paths cannot supply a movie ID. The public Movie record still verifies
classification, canonical ID, title, year and runtime before Trakt matching.
Queries and later asset segments do not supply identity, and no stream is fetched.

Sony's public asset lookup permits at most five seconds between finite, positive
catalog and player runtimes (each at most one day). Exact series, episode number
and sprite/manifest stem agreement still precedes canonical Trakt verification.
The public runtime remains in catalog/order evidence; the local runtime remains
authoritative for viewing progress. This bounded packaging allowance does not
change ad holds, cached-viewing continuity or terminal evidence.

Prime's existing short standby probe also accepts a previously paused exact-local
session when a fresh local read remains paused with the same identity/session and
unchanged trusted position. Canonical duration may fill an unpublished local
runtime. Positive local runtimes must still agree. The ordinary paused state while
interactive does not become terminal. Screen-off ownership, qualified progress,
freshness, ad/seek guards and two distinct terminal observations remain required;
the resulting stop uses the existing position, coverage and native writer. No
additional polling loop, permission or progress projection is introduced.

## KISS and YAGNI rules

The optional Hotstar account reader is a final fallback for a local legacy TV
asset whose ordinary catalog attempt has failed. A working canonical path,
enrolled asset or global exact episode match never schedules account reads.
Credentials remain in a separate encrypted `accounts/hotstar` vault and isolated
account processes. The background service sends the fixed Continue Watching slug
GET. A missing provider metadata context permits one fixed startup metadata POST
before that GET, at most two requests in the same bounded read. Subsequent reads
reuse the encrypted context and refresh it only from provider response headers.
There is no background WebView, player, stream/DRM request or Trakt access.
The private bridge accepts three distinct advancing provider timestamps/bookmarks
correlated with the same local asset/session, then verifies public canonical
metadata through the existing catalog budget. It enrolls the ordinary durable
asset binding and leaves completion to the shared engine/writer. Minute-level
cadence, bounded body/deadline and retry gates keep this path limited to a
demonstrated missing-identity case. Session-generation checks prevent a late
reader from overwriting a relinked or forgotten account.

Hotstar's fixed request includes the selected household/profile context. When the
captured headers omit it, the reader mirrors the provider web wrapper by deriving
`x-hs-hid`/`x-hs-pid` from that session's `userHID`/`userPID` cookies. Conflicting
cookie values are rejected. Token rotation updates both the token header and
`userUP` cookie through the existing generation-fenced encrypted update. Every
outgoing request also aligns that cookie to the saved token header, repairing
sessions written before synchronized rotation. A
profile-selection response stays held as `profile_required`; the reader never
chooses a profile or makes a profile-change request.
Provider proxy-context headers are captured only on the dedicated first-party
metadata requests and persisted through the same generation-fenced vault update.
Conflicting response household/profile IDs are refused. Uncompressed responses
avoid the observed Android gzip-decoder failure; native diagnostics expose only
safe error types, code locations and response structure, never account payloads.

For an explicitly requested setup check, debuggable builds accept
`dev.watchsync.CHECK_HOTSTAR_ACCOUNT` on the existing DUMP-protected `SyncService`.
It requests the same fixed metadata read through the private provider, with the
persisted 55-second floor. It opens no UI, sends no player controls or Trakt writes,
and does not enable stopped tracking. This diagnostic does not change ordinary
last-fallback scheduling. Inspect only the provider's metadata status, never copy
its encrypted session to a computer. Remove this diagnostic if native setup gains
an equivalent noninterrupting recheck that makes it unnecessary.

Shared name normalization treats `&` as `and` before removing punctuation.
Hotstar checks complete season titles before keeping a numbering fallback, and
matching-policy version 3 revalidates older fallback mappings. Ambiguous normalized
titles remain held. A verified order correction uses the existing two-sample
retargeting guard, preserving progress without writing watched history for the
previous target.

Missing-Cast local acquisition covers Prime, JioHotstar and Sony LIV. The existing
Plex ownership probe may report the actual Android package instead of a Cast
application; routing that package to its source does not accept a title. Local
session tokens are retained per installation/process, competing players are held,
and only published positions count. Hotstar needs a canonical media path, an
independently enrolled asset binding or the guarded global episode match described
above. An unknown legacy asset cannot inherit its prior show's identity. Media
URIs stay in memory; the fallback retains only the normalized asset's SHA-256 hash.
Only a fresh, exact local target may supply a stopped/removed-session boundary.
The shared catalog budgets, engine, 85% policy and single writer are unchanged.
Local recovery precedes PMS safety polling. A pending Plex webhook cannot replace
a known supported local source without actual local Plex playback; other apps'
seek/buffering states still count as active. A paused/terminal old local source
cannot replace another current owner, and an inactive local session yields when
a different player starts. These bounds keep a seek from becoming a Plex hold
while preserving real handoffs back to Plex.
A retained IDLE sample from a supported provider does not block an exclusive local
Prime/Hotstar session when Cast reports no active application. The local
reader still checks competing sessions, exact identity, clocks and ad/seek state.
Active, paused, buffering and held provider samples keep their ownership guards.
When the Plex source's local ownership probe reports a different active Android
package, a fresh package-only result can enter the existing Prime/Hotstar/Sony local
reader despite a retained receiver label. Only that ownership-probe result uses
this path; ordinary Plex playback/terminal samples, stale reports and unknown
packages cannot use it. The adapter still supplies exclusive local identity/clock
proof or its normal hold. A package name never becomes a Trakt identity. Native
status records the Cast app name for source-selection diagnostics.
The shared catalog-outage guard recognizes these verified local source markers
as well as the established Cast-backed markers. An exact, fresh new content ID
can finish a qualified known prior viewing before the new Trakt match exists;
unknown new targets still cannot generate a start. Existing clock/session,
ad/nonseekable and two-observation boundaries remain in force.

Netflix refresh scheduling reads the original account sample separately from
identity acceptance. In the legacy route, a canonical bound successor can request
the existing 20-second cadence for the five-minute transition window; discarding
its unaccepted hint must not disable that budget. Scheduling never accepts an
episode, bypasses reader failure gates or reduces the three-bookmark proof.

When a Netflix seek occurs before acquisition finishes, the reset can reuse the
pending candidate ID only as a read/recheck hint. There must be no accepted item
or playing checkpoint, the original local session must match, and the last
correlated HTTP snapshot must be no older than 95 seconds with its bookmark
within the existing 90-second local-clock bound. Pre-reset snapshots and advancing
intervals cannot establish the new identity: ordinary proof restarts and requires
three fresh advancing publications. Stale/future, conflicting-session and
uncorrelated candidates keep the prior reset guard. This adds no account endpoint,
polling mode, title mapping or completion policy.

Netflix movie catalog matching keeps exact title/original-title/slug and year as
the fast path. A changed subtitle may use a complete, single-page prefix search
with exactly one same-year canonical candidate. Candidate comparison first
checks the punctuation-normalized main title after removing one bounded trailing
parenthetical qualifier, then uses the existing subtitle stem. It does not split
an acronym's colon when the full main titles already agree. This only nominates
a candidate; it never accepts identity by dropping a subtitle. A fixed public Netflix title
request must publish a Movie record for the exact signed Netflix ID and full
Netflix name. Its director and at least three distinct cast names must agree with
that canonical Trakt movie's credits. A prefix alone never accepts identity.
The public page has a 3 MB response cap and inherits the existing HTTPS redirect,
request-count and catalog-deadline bounds. It uses no account cookies or WebView;
images, trailers and other page resources are never requested. Only bounded
normalized names and typed provider/catalog IDs are retained as evidence.
The cached mapping revalidates that evidence without further catalog requests.
Ambiguity, missing pagination, wrong origin/ID/type, conflicting credits or changed
cached identity stays held. Playback proof, provider runtime, completion policy
and the sole native writer are unchanged. No manual title aliases are introduced.

Apple empty-discovery diagnostics summarize only the already-read shelf's first
40 items with bounded identity/runtime fields. They stay in private TV status,
exclude credentials and playback URLs, and never enter identity selection.
Numbered episode labels `NewSeason`, `NextSeason` and `NewEpisode` may enter the
same bounded candidate reads as `Continue`/`NextEpisode`. They cannot bypass the
signed event, canonical asset, runtime or device-local clock checks. Promotional
contexts remain excluded.

Apple's different-runtime autoplay fallback uses a recent canonical prior episode
only as a discovery reference. A verified unfinished mapping may restore the same
reference after a worker update; ended, conflicting or foreign mappings cannot.
A pending seek does not discard lookup context or accept progress.
The 30-minute bound matches the account
clock window. The prior must still appear in the account shelf. One numbered
catalog response, inspected within 40 rows, must contain that prior and one unique
same-season successor with matching series, asset and local runtime. The ordinary
signed event and local clock checks still accept or reject it. No new title or
watched progress is inferred from the catalog. Existing read cadence, failure
gates, 25-second/12-request budget and the shared completion writer remain in
control. Cold shows and equal-runtime or unlisted transitions are not covered.

After a seek hold expires, a different-runtime transition can capture a prior end
boundary only when both the frozen trusted content position and the last local
content position reach 85%. The stored asset/content offset remains conservative;
this never adds progress or coverage. Each checkpoint retains only the immediately
prior item's required fields. The same local session must change runtime within
30 seconds and restart near the beginning.
For at most 30 minutes, a fresh signed canonical different episode can resolve
that captured boundary through the ordinary two-sample engine handoff, including
a different show or season. The same session may restart near the beginning in
playing or paused state; the next title still requires independent signed and
canonical catalog proof. A paused zero-start clock of at most 30 seconds may use
its original local anchor only while this qualified handoff is retained. It does
not enable arbitrary paused-title acquisition or mark an ordinary pause watched.
Missing/conflicting proof, a below-threshold rewind or a session change keeps
completion guarded. A lookup
reference alone cannot complete a viewing. The existing account-read cadence,
25-second/12-request budget and single writer remain in control. This does not
eliminate the 120-second seek-retention expiry or
Apple account-publication delays.

Predecessor hints are a separate private request field; they never constrain the
ordinary shelf discovery of a newly published current item. A guarded same-item
timeline check keeps its verified current ID for account reads while progress
remains frozen. The existing 120-second seek-retention bound is unchanged. A
known typed episode/movie can reload its canonical detail and unique playable
directly after the reader process restarts, then validate the signed event. The
shelf is not required for that known identity. One asset revalidation is allowed;
failed evidence cannot seed the identity cache. These paths retain the same
request/deadline limits and introduce no additional writer or stored state.

- Implement a demonstrated need. Prefer a direct fix to another mode, abstraction, cache or retry branch.
- Remove superseded implementations, test-only production wrappers and unused commands. Keep historical evidence in docs/Git, outside runtime code.
- Preserve one completion policy and writer. Avoid provider copies of shared logic.
- Test the failure and rejected/conflicting cases. A successful HTTP write alone does not prove the correct episode or history entry.
- Distinguish implemented, automated-tested and live-verified behavior in `STATUS.md`. Do not describe the whole app as stable based only on a passing suite.
- Keep Java readable with four-space indentation; the existing source was formatted with Google Java Format 1.37.0 in AOSP mode. Avoid minified statements. No formatter binary belongs in the repository.
- Keep generated files, real account payloads, signed playback URLs and credentials out of source/fixtures/Git. Use public or synthetic minimized fixtures.

## Version policy

The owner requested **0.5.x** and **debuggable deployment** while reliability work continues. **Ask before changing to another minor version**, including 0.6 or 1.0. Patch releases may remain within 0.5.x. The manifest is the version source; the builder generates `BuildConfig.VERSION_NAME` for HTTP client headers. Never decrease Android's internal `versionCode` or uninstall the app just to lower its visible version.

## Tool entry points

Use `python3 -m …` from the root. Build/setup/status/monitor use the standard library. Only optional Cast observation and fixture generation need `tools/requirements.txt` in a local virtualenv.

| Module | Purpose |
| --- | --- |
| `tools.android.build` | Debug/default, explicit release, isolated native/reader APKs and standalone setup UI check |
| `tools.android.setup_sdk` | Pinned SDK setup; temporary download archives cleaned automatically |
| `tools.android.generate_cast_auth_fixtures` | Regenerate synthetic public auth vectors; temporary private keys are destroyed |
| `tools.setup.trakt` | Initial device authorization/config checks; blocks Mac refresh when Shield owns OAuth |
| `tools.setup.cast_pin` | Read the selected TV’s receiver fingerprint through its authorized ADB tunnel |
| `tools.setup.provision` | Explicit debug-only ADB bootstrap; optional one-time legacy state import |
| `tools.diagnostics.status` | Sanitized native status and action receipts |
| `tools.diagnostics.monitor` | Continuous read-only observations and native Trakt GET requests |
| `tools.diagnostics.build_metadata` | Build the temporary media metadata shell helper |
| `tools.diagnostics.read_metadata` | Read published metadata; strip URL/account credentials; remove remote helper |
| `tools.diagnostics.observe_cast` | Observe an existing Cast session without launching/control commands |

## Release gate

Before any stable release, finish provider live cases in `STATUS.md`, test process/network/account failures, verify durable completions and absence of duplicates, and exercise standby/restart. Run native/reader/tool suites, inspect the APK for test/credential leakage, preserve the signer and confirm the updated app resumes the same viewing. The published technical beta remains debuggable. Stable/non-debuggable distribution requires a separate maintainer decision. Current target/device permissions are for the personal Shield installation, not a claim of app-store readiness.

## Device portability

Computer tools require an explicit `--device` ADB serial or `--host` Cast address. No personal TV/server IP, username or title mapping belongs in runtime/setup defaults. Native loopback addresses and protocol ports describe services on the current TV, not a particular home network. Provider package names, endpoint origins and validated URI grammars remain explicit protocol contracts; replacing them with arbitrary user-controlled endpoints would weaken identity and account boundaries.

Receiver trust, Trakt/provider sessions and Plex bindings are enrolled per installation. Plex discovers local interface addresses rather than matching a Shield model name; its device header uses the actual Android model. Keep the existing application/package identity for update compatibility. The name “Shield Watch Sync” is branding, not a hardware identity check.

The opt-in `--setup-ui` build relocates runtime source and manifest authorities to
a separate test namespace inside ignored build output. Production source, package,
providers and Keystore aliases are unchanged. This standalone package is only for
fresh setup UI verification on an idle TV; stop and remove it before viewing so it
cannot become a second writer. See [the UI walkthrough](testing.md#isolated-first-time-setup-ui).

Only Shield Android 11 has live coverage today. Other Cast-enabled Android TV models, newer OS permission/background behavior and vendor WebView differences still need verification. A device without a local Cast receiver requires a different observer path; it is not supported by the present startup contract. Build-helper OS support is separate from APK/device portability.

See [test maintenance](testing.md) for scenario grouping and count-reporting rules.

## Apple resume anchors and Android users

Original media-session anchors are filtered by the Apple package UID resolved on the current device. Session and owner user fields must agree with that UID; another Android user's session is ignored. The UID split follows the platform's [AOSP UserHandle namespace](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android11-dev/core/java/android/os/UserHandle.java), rather than assuming user 0 or a particular TV/account. This remains a bounded DUMP fallback; OEM dump-format compatibility and a real secondary-user installation still need live verification.

## Shared resume and delivery boundaries

For non-Apple providers, the shared engine recognizes a natural PLAYING-to-PAUSED
endpoint without waiting for a successor. Identity, source, nonempty session and
runtime must agree, with no ad or lower-bound clock. Prior progress must already
qualify, and the new position must advance naturally to within half a second of
the actual runtime. The gap is at most 15 seconds, or 150 seconds for the existing
authenticated PMS coarse-clock path, with advancement bounded by elapsed time and
speed. A generic pause at 85%, 95% or 99%, a seek to the end or a repeated end card
cannot qualify through this route. Apple asset/content clocks use signed proof
instead. This adds no polling loop or network request.

Apple's local session terminal can reuse a signed, canonical, watched-qualified
checkpoint no older than 120 seconds if its session/runtime still agree and no
ordinary seek is pending. It reuses the last trusted progress; it cannot add
coverage or accept a new title. Only a removed/stopped local session invokes this
path. A near-end pause without terminal evidence still requires signed done proof.

Standalone PAUSED end-screen proof also admits an accepted numbered Watch Next
episode when a fresh signed DONE event agrees with its canonical identity and
original paused anchor. Two distinct local observations, unchanged session/runtime,
qualified frozen progress and absence of a pending seek remain required. A Watch
Next record alone cannot complete playback. Movies retain signed-account source
requirements. The existing bounded standby probe includes these qualified episodes.

During the first 60 seconds after a screen-off broadcast, the native worker may
observe a recent qualified Apple viewing at its normal five-second cadence. Only
an owned Apple IDLE result reaches the engine; its ordinary confirmation and
typed completion queue remain in control. Other providers retain the normal
standby cadence. The window does not extend itself, and adds no wake lock or
player controls. Deep-sleep/process-loss and fresh end-to-standby live cases
remain separate verification work.

Prime/Hotstar also inspect only a recent qualified saved local source during this
bounded standby window. A restart without the broadcast can use the recent source
time as the deadline. Exact source/mapping, duration, progress and freshness must
agree. Current stopped/removed metadata supplies the terminal; a pause or screen-off
alone cannot. Two terminal samples go through the existing engine and durable writer.
Stored Hotstar asset bindings may supply identity during buffering, but cannot
enroll a new supplied ID there or make buffering count as watching.

An Apple ordinary seek can rebind the same signed checkpoint to a fresh original
device anchor after advancing local frames. An accepted numbered Watch Next
episode can enter that same route only when its canonical identity, bookmark and
original event timestamp match the fresh signed checkpoint, whose asset/content
clock fields must remain valid. Signed-response freshness uses the current
observation; clock agreement uses the actual prior record, without changing its
timestamps. The route requires the retained session, unchanged runtime and signed
cursor/event identity, a post-boundary live anchor and the usual two confirmations.
This reuses the optional DUMP reader at its
20-second minimum and does not add HTTP requests. Missing/conflicting proof keeps
the existing bounded hold; a real pause still clears Now Playing. This is not a
cold-title discovery route or a replacement for the signed account reader.

A completed viewing may restart above 30 seconds only after a substantial backwards reset with coherent advancing source samples below 85%. Lingering terminal clocks stay held. Unfinished coverage is reusable only for the same typed canonical target and runtime/label timeline. Changed targets or editions get a new checkpoint.

Trakt 401 invalidates writer readiness for native preflight/refresh. A refresh failure before POST leaves the action pending; uncertain sent completions use history readback. Accepted stops remain uncertain until verified. Rate limiting persists one writer-wide deadline, while catalog Retry-After propagates through the bounded item gate. Plex's start-only lease refresh permits a 75-second authenticated PMS safety snapshot without creating coverage or terminal evidence. Optional PMS external-ID acquisition is bounded and skipped for known mappings.

Every stop reserves `sending`, attempt count, the effective history-only route and
a fresh submission timestamp before its POST. The original `watched_at` remains
separate, so a long queue delay cannot consume the acknowledgement window or move
historical playback to delivery time. History-only receipts need the exact typed
target, a unique new history ID and the same watched minute, accommodating Trakt
timestamp precision. Successful reconciliation always marks history verified.
Owned catalog repair uses `watched_at` for history-only receipts and submission
time for ordinary scrobbles. Each writer turn reconciles at most one early pause,
one uncertain action and submits at most two pending actions before yielding to
observation; existing retry/rate-limit gates still apply.

A failed PMS read retains the accepted checkpoint but emits no terminal or new
progress. Subsequent successful empty bound-session reads must pass the existing
confirmation window before the engine can finish that viewing. Confirmed other
players/account changes still discard obsolete ownership.

Cast framing preserves partial headers across read timeouts and applies one
absolute deadline to the frame header/body. An idle socket may wait for a new
frame; an incomplete frame closes into the existing reconnect backoff. Plex server
and Netflix account body loops enforce their request deadline and interruption,
in addition to body limits. Closing the Plex webhook receiver closes active and
queued accepted sockets before disposing its executor. No additional worker is
introduced by these changes.

Accepted-start verification normally allows four reads (six after a qualifying
reconciled completion). If the final ordinary read is the first 204, one persisted
reserve permits its required second confirmation. That exact older exhausted
checkpoint can reopen after an update; no other completed verification does.
A failed reserved read consumes it. Two absent GETs and a later fresh playing
source still own the start-only repair, with at most two repairs per viewing.
For PMS playback, a pending repair can wake one authenticated server read within
the existing thirty-second confirmation window. The confirmed GET timestamp
deduplicates that wakeup; normal webhook/safety cadence resumes afterward.

The follow-up cache pass rejects newly supplied Plex external-ID conflicts without requiring optional IDs to be repeated for a known item. Netflix same-ID continuity and cached matching still require canonical typed media fields and nonfuture account snapshots; conflicting type, movie year/title or episode coordinates cannot donate clock proof. Unknown remote Trakt player state defers pause/stop, keeping the action durable until it can preserve another player's session. OAuth's retry deadline applies at every authenticated HTTP entry. Prime/Sony local and Cast advertisement evidence is checked before accepting a terminal.

## Repository checks and optional hosted validation

Debug builds provide a bounded read-only retained-viewing diagnostic:

```sh
adb -s "$TV_DEVICE" shell dumpsys activity service dev.watchsync.shield/.SyncService --completion movie TRAKT_ID
```

Use `episode` for an episode target. This only queries an already-running service;
it does not start tracking. Output includes at most eight typed-target actions,
selected active/archived viewing fields and 128 selected events within a bounded
15-minute window. Vaults, cookies, raw account/provider payloads and action response
bodies are excluded. Invalid targets and non-debuggable builds disclose no trace.
Keep this personal diagnostic output in ignored captures, not public reports.

Follow [CONTRIBUTING.md](../CONTRIBUTING.md) and [SECURITY.md](../SECURITY.md).
Run `python3 -B -m tools.quality.check_repository` for tracked/publication paths,
blank account examples and local Markdown links. Gitleaks separately scans
reachable history; this lightweight check is not a general secret scanner.

Hosted validation is manual-only; pushes/PRs do not trigger jobs. It uses
read-only repository permissions and disposable hosted runners. It runs
computer-tool tests, repository checks, a pinned history secret scanner and builds
the debug application plus isolated test packages. The build and isolated native/Netflix
tests use one standard Ubuntu runner with an Android 11 emulator. No artifacts or
persistent caches are uploaded; all generated files disappear with the runner. No maintainer signing key, provider
session, real TV target or real-account request is configured. Apple reader tests
are compiled; their real runtime/provider validation remains separate. Private
evidence must never be uploaded by CI.

## Public beta signing

Public beta APKs use a distribution key separate from the local debug key. Generate
and back up that long-lived key and its password outside Git; never upload either
as a release asset. Existing TV installations keep their original signer, account
paths and Keystore aliases. Public APKs cannot replace differently signed local
builds in place. No uninstall or data reset is part of release packaging.

The builder accepts an existing explicit key and a private password file:

```sh
python3 -m tools.android.build --debug \
  --keystore /private/path/distribution.p12 \
  --key-alias YOUR_ALIAS \
  --keystore-password-file /private/path/password-file
```

All three signing options are required together. A missing custom key fails
without generating a replacement. The default build keeps the existing local
`android/private/debug.p12` behavior. Password contents stay out of process
arguments. Distribution signing is unavailable for isolated test APKs.

Before publishing, verify package/version/debuggability, signature, source/runtime
content and absence of tests, credentials or private evidence. Upload only the
reviewed APK (including MIT/third-party notices) and its SHA-256 checksum; keep generated output in ignored build
folders. Keep the current 0.5.x distribution clearly labelled Technical Beta and
describe outstanding live verification. GitHub's Latest release classification is
used for homepage discoverability. Publishing must not install or change the app
on a live TV.
