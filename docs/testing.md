# Testing and coverage

Automated scenarios protect supported inputs and failure boundaries; raw counts do not certify live provider behavior. [STATUS.md](../STATUS.md) separates implementation, automated validation and live verification.

## Keep the suite useful

- Keep one named scenario for a distinct behavior or failure. Use a table inside it for equivalent hosts, paths, invalid values and clock variants.
- Protect against a wrong identity, wrong watched entry, duplicate write, account leakage or broken recovery. Avoid asserting private implementation details merely to increase counts.
- Remove tests for deleted code. A fallback needs a demonstrated purpose, bounded behavior and positive/conflicting evidence coverage.
- Reproduce a demonstrated bug before changing its behavior, then exercise the corrected and rejected cases. Run affected suites and shared behavior checks; rerun other suites when their dependencies change.
- Fixture data belongs under `androidTest`, never in the live APK. Synthetic IDs, titles and addresses describe test inputs; production must not embed per-user values or title mappings.

The full-file review restored Netflix movies to the shared completed-rewatch
table. Service/setup fixtures now require bounded worker exit before deleting
storage or resetting setup mode; a timeout must fail rather than silently permit
later fixture mutation. Positive Apple successor fixtures use distinct series and
episode IDs. The request-budget rejection check uses a reserved `.invalid` host so
a broken guard cannot contact a provider. The stricter cleanup also exposed the
worker's missed-shutdown wait: a deterministic replay stops a service object
before its wait and requires prompt return, without starting any Android service
or contacting a provider. `-e scope lifecycle` runs that replay and the existing
isolated lifecycle scenarios; each remains registered once in the full suite.
The optional live setup checks remain opt-in and never run in the default suite.

## Run isolated native tests

`-e scope netflix` runs the existing Netflix source, history-clock and movie
families, including alternate-subtitle credit verification. They remain registered
once in the full suite. Synthetic public-page and canonical-credit gateways
reproduce the prior exact-title rejection, then verify unique typed resolution,
cached proof reuse and unchanged provider runtime without account or playback
access. Tables reject ambiguous/truncated/unknown pagination, changed year/IDs,
fewer than three distinct cast matches, wrong director, failed requests and altered
saved proof. Public JSON-LD cases reject foreign origins, credentials, ports,
queries, encoded paths, wrong IDs/types, duplicate movie records and missing or
duplicated credits. Public pages and personalized payloads are not fixtures.

The same credits group reproduces parenthetical alternate subtitles combined with
initialism/colon punctuation in the main title. Candidate discovery compares the
main title before subtitle stems; matching still needs the existing exact ID,
year, complete unique search, director and three cast names. Nested/unbalanced
parentheses and unrelated main titles stay rejected. Cached proof makes no
network request; uncached resolution retains the same four catalog reads.

The end-routing replay recreates a qualified Netflix movie followed by two local
end observations while another Cast receiver is retained. The previous routing
loses that end to Plex fallback; corrected acquisition and webhook policies let
the existing engine complete it without a successor or fabricated progress.
Tables retain active-player, pause/seek and foreign/ended-owner guards, Plex's
own terminal verification and later Plex acquisition. The full suite also runs
the bounded typed-target diagnostic against synthetic private markers and other
media, verifying projection, limits and absence of playback writes.

Onboarding scenarios group device-code response validation, polling/429/expiry/
denial/cancellation, account-only retry after token issuance, same-account vault
updates, explicit first-use Cast proof and stopped-worker setup ownership. All
OAuth traffic in these tests uses synthetic gateways. The optional `scope=setup-live`
instrumentation additionally authenticates the real same-device Cast receiver in
a fresh isolated vault, without a copied pin, accounts, controls or Trakt writes.
It does not perform real user authorization or certify fresh Apple playback
without privileged diagnostic grants. Never clear the installed app to test setup.

The separate, opt-in `scope=setup-auth-live` check uses a fresh isolated UID and a
privately supplied `files/setup-client-id.txt` containing only the selected Client
ID. It enrolls the local receiver, requests a real Trakt device code, waits for
phone approval and saves the verified grant through the stopped worker. Read
`files/setup-proof.json` for the activation URL/code and aggregate result; access
and refresh tokens never leave the test UID. `scope=setup-auth-reopen` verifies
Keystore-backed persistence and the account with a GET in a new test process.
Neither check starts observation or writes playback/history. They never run in
the default suite or CI. Remove the isolated package after recording sanitized
results; do not revoke the shared app connection or reset the live app.

These background checks exercise the native authorization/enrollment path. The
separate UI walkthrough below covers remote navigation and Android permission
screens; it must run while the TV is idle.

### Accepted-start and missing-session recovery

Netflix acquisition replay covers a seek after two correlated publications while
the old reset ID still belongs to an earlier title. Both a movie and a numbered
episode must retain only the fresh pending recheck ID, reject the pre-reset read
and require three new advancing publications. The regression fails against the
previous reset selection. Grouped cases reject missing/stale/future evidence,
different or empty sessions, divergent clocks and cleared proof; an accepted item
or playing checkpoint keeps its established reset ID. Selecting a hint alone
cannot enqueue playback or history. The existing legacy activity guards still
reject an unrelated new item whose activity predates the boundary.

`-e scope now-playing` runs the existing lease, accepted-start verifier and late
completion-recheck families in the isolated main test package. They remain
registered once in the full suite. The last-read regression recreates a persisted
checkpoint with one missing result at the ordinary budget limit; it must obtain
one reserved GET, then require a later fresh source before the existing writer can
queue a start. Network/rate-limit failures consume the reserve, and another remote
player or local pause cannot be overwritten. The Plex cadence case verifies one
authenticated source read and rejection of repeated, stale or future wakeups.
These are synthetic gateways; live accepted-start/readback and playback continuity
remain separate verification.

### Prime catalog selection

`-e scope prime-catalog` runs Prime episode matching, durable pending-catalog and
movie-edition families in the isolated test UID. They remain registered once in
the full suite. The season-year regression uses synthetic series metadata to
reproduce a later distribution year excluding the original show, then checks
fresh and saved pending lookups and refusal to pick among same-name remakes.
The provider runtime and existing canonical episode proof remain authoritative;
no live titles or manual mappings are embedded in these cases.

The same table covers another exact-name series whose requested episode returns
404: the remaining canonical numbered episode can use the alternate-title rule.
The earlier resolver rejection is reproduced before the correction. A second
available episode remains ambiguous, and a 503 cannot eliminate a candidate or
save a partial canonical mapping. All lookups use synthetic gateways.

### Local playback and Prime standby

The local-playback scope groups Hotstar mirror and retired-controller selection
checks. Canonical episode/movie mirrors and settled playback/paused/stopped
states are accepted only with matching metadata/actions and bounded clock skew.
Different content, packages, origins, IDs, duration, state, speed, ad/seek flags,
missing fields and stale/future timing remain held. Selection tables preserve
the retained controller across ordering changes and keep a live player ahead of
a retired one without bypassing conflicting live playback. The shell metadata
diagnostic reports numeric session groups to distinguish equal tokens without
printing their capability values. A fresh live duplicate/resume test remains
separate from these synthetic checks.

`-e scope local-playback` also covers Prime paused end-screen/standby completion.
The old rejection is reproduced, then a grouped episode/movie replay verifies two
fresh matching standby observations, known/unknown local runtime, unchanged real
progress/coverage, ordinary-pause safety and completed-viewing restart deduplication.
Conflicting or empty sessions, identity/runtime changes, rewinds, ads/nonseekable
states, active playback, stale/future observations, partial progress and expired
standby evidence remain held. These synthetic checks do not replace a live
end-screen followed by standby test.

### Sony LIV local acquisition

`-e scope sony` runs the existing Sony source/order and shared local-routing
families in the isolated test UID. The CDN regression first reproduces the old
rejection, then checks the explicit provider host against foreign authorities,
credentials, ports, encoded paths and malformed manifest names. Grouped local
replays cover package handoff, raw clocks without projection, URI removal,
ad/non-seekable holds, resumption, pause safety and qualified stopped-state
completion. Conflicting assets, sessions, labels, runtimes and stale/ad evidence
cannot supply a terminal. The shared routing tables include Sony alongside
Prime/Hotstar while retaining competing-player and Cast-owner guards.
These synthetic passes do not certify every real ad format, end screen or
autoplay/lifecycle case; live results remain separate in `STATUS.md`.

The Sony catalog replay reproduces rejection of an exact public asset when its
packaged player runtime differs by just over four seconds. Grouped checks cover
both directions and the five-second boundary while preserving the public runtime
in metadata. Larger differences, invalid runtime bounds and conflicting asset,
series or episode numbers remain rejected. Existing order proofs and ad holds
remain in the same isolated scope.

### Isolated first-time setup UI

`python3 -m tools.android.build --setup-ui` builds a standalone
`dev.watchsync.shield.tests.setup` app from the runtime source. Only its namespace,
provider authorities and test label change inside ignored build output. It has its
own UID, accounts and grants, no instrumentation, and cannot use the installed
app's private providers. Never distribute this APK or reset the installed app for
setup testing.

While the TV is idle, install that APK and walk through the normal app UI: verify
missing setup is blocked, enable notification access through Android Settings,
enroll the receiver, reach the Client ID field with D-pad navigation, enter the ID
with the TV/phone keyboard and approve the real device code on a phone. If the
direct notification-access intent is absent, follow the app's normal Settings
fallback. Do not grant permissions or provision tokens with ADB. ADB may automate
remote buttons/text and read sanitized diagnostics during this check.

Check idle Start/Stop, zero playback actions and persisted setup after reopening.
Keep the test tracker enabled only during the idle startup check, then stop and
uninstall it before normal viewing. Confirm the installed app's encrypted account
files and permission remain unchanged. Keep raw UI dumps/screenshots and account
receipts private; retain only necessary aggregate evidence in ignored captures.


Set `TV_DEVICE` from `adb devices -l`, as described in the [README](../README.md#connect-to-your-tv). The test package has its own UID, database and synthetic gateways; never instrument the live app UID.

```sh
python3 -m tools.android.build --tests-only
adb -s "$TV_DEVICE" install --no-incremental -r android/app/build/tests/watchsync-isolated-tests.apk
adb -s "$TV_DEVICE" shell am instrument -w dev.watchsync.shield.tests/dev.watchsync.shield.SelfTestRunner
adb -s "$TV_DEVICE" uninstall dev.watchsync.shield.tests
```

`-e scope review` runs the shared-runtime review subset; `-e scope apple` runs the Apple TV/movie ownership, account-correlation, seek/resume and end cases. `-e scope second` runs the follow-up cache/freshness/OAuth/remote-state/ad-terminal families. These scopes are included in the full run and must not be added again when reporting totals.

The Apple ownership replay tables exercise repeated forward/reverse seeks from
signed and Watch Next-acquired viewings without controls or pause/resume. The
Watch Next regression fails against the signed-source-only anchor guard. Its
record is corroborated against a fresh signed checkpoint, including original
timestamps with HTTPS Date calibration, before the existing live-anchor/two-frame
proof can restore trusted progress. Rejection tables retain stale/future reader,
different cursor/bookmark/timestamp, missing content cursor and session/runtime/
identity conflict checks. Pure clock matching never replaces current signed
response freshness. A user-assisted recovery is separate from a live seek-only
pass on the deployed update.

The episode-end replay also covers a watched-qualified signed/Watch Next viewing
followed by a different show paused near zero, including an existing pending seek.
It first fails on the playing/same-season handoff assumptions. A signed zero event
must bind the new paused clock to its original local anchor before the canonical
new item can finish the frozen prior viewing. The paused successor emits no start;
old progress/coverage are unchanged and completion queues once. Partial/ordinary
pause, session, clock, stale-event, origin and ambiguity variants remain rejected.

### Standalone completion and delivery review

Grouped engine replays cover a natural PAUSED provider endpoint across non-Apple
services without starting a successor. Ordinary 99% pauses, seeks, changed
identity/session/runtime, ad and lower-bound clocks remain unfinished; lingering
end cards queue no duplicate. Apple uses a separate real source/engine replay:
an accepted Watch Next episode needs fresh signed DONE proof and two local
confirmations before its frozen qualified progress can finish. Missing/stale DONE,
conflicting identity/anchors, seeks and ordinary pauses remain held. The bounded
standby probe admits the same qualified evidence, without waking the TV.

A further Apple replay pauses in credits beyond the content-duration cap, resumes
on the clamped Android clock, then reaches a signed paused end. It fails before
the reference-retention correction: the second boundary erases the known-item
checkpoint. After correction, qualified completion queues once without changing
frozen progress/coverage. Missing or stale DONE, another session and partial
viewings still cannot complete. This synthetic pass is separate from deployment
and the next live standalone end-screen check.

Plex replay covers qualified playback, a failed server read, then confirmed empty
sessions. The read failure cannot complete anything or erase the accepted
checkpoint. Writer replays cover delayed ordinary/history-only stops, persisted
dynamic routing, crash reconciliation, verified receipts, minute-precision watched
timestamps, owned history repair and bounded backlog batches. They protect another
integration's Now Playing and the original watched time. Endpoint, Apple source,
Plex outage and delivery cases failed against their previous behavior before the
corrections were accepted.

Synthetic Cast frames exercise a header fragmented across socket timeouts and an
expired frame deadline. Local socket fixtures verify that callback shutdown closes
both active and queued connections. Reader origin tables reject credentials and
non-default resource ports. These checks use no live account credentials, receiver
commands or playback controls. Real standalone end screens, network loss and
provider publication delay remain separate live checks in `STATUS.md`.

`-e scope local-playback` runs local acquisition, source handoffs and terminal
guards. The grouped ended-source regression reproduces an old Netflix IDLE sample
blocking exclusive Prime playback without a Cast owner. It also covers other
supported terminal owners and Hotstar, while rejecting nonterminal sources and
different Cast owners. The Plex-reported-player family exercises the guarded
package handoff into the existing adapter, with normal Plex data, stale/future
reports, unknown packages, absent metadata and competing-session holds. It does
not relax ordinary receiver eligibility. These families remain included once in
the full suite. Capture the native `cast_observer.app` field when diagnosing a
retained receiver; an independent later Cast snapshot does not establish the
earlier value used by the worker.

The routing/engine replay also retains a current Prime/Hotstar terminal while
another adapter reports an ad/identity hold. It fails on the prior selector and
checks qualified versus partial ends without a successor, unchanged trusted
progress/coverage and one watched action. Own-provider holds remain effective;
fresh acquisition and existing verified-player takeover stay available.

`-e scope hotstar` runs the canonical path, source clock and public identity
families. The grouped URI contract includes the bounded CDN storage root, the
existing direct/alternate layouts, untrusted authorities, unknown/nested/encoded
prefixes and attempts to substitute asset/query IDs. These cases remain included
once in the full suite.

The Hotstar order suite pairs matching and conflicting official series aliases
with matching and conflicting numbered episode titles. Only agreement on both
identities permits an alias match.

Prime parent-title tests use a synthetic marketing season label and published
parent on the existing public-schema fixture. They reproduce the prior parsing
and lookup failure, check malformed or foreign parent records, and promote a
legacy pending viewing without changing its UUID, progress, coverage or completion
count. The canonical cache adds no further read. Unrelated legacy names,
conflicting parent proof and current-policy renames retain their holds. These
families run once in the focused Prime catalog scope and once in the full suite.

The canonical URI tables include the Disney two-ID episode namespace in the
positive, origin, ID-slot/version and query/suffix families. The local mirror
table includes that layout too. Neighboring unsupported namespaces remain
rejected. Inputs stay synthetic; public provider IDs and viewing receipts remain
private evidence, not fixtures.

The same URI, origin, suffix/query and mirror families include the international
layout with `v3` after the two IDs, with and without the known storage root.
Invalid version placement, unknown namespaces, extra segments and malformed or
reused IDs remain negative inputs. The positive and suffix/query groups reproduce
the prior parser failure; no real provider IDs or viewing payloads are fixtures.

The focused Hotstar scope also covers asset-binding, season-order and anchor
families. Conjunction
variants exercise title precedence over a different numbered slot, old fallback
cache revalidation, ambiguous normalized titles and a live engine correction that
never queues completion for the superseded target.

Asset-binding diagnostics report a hash and confirmation only after canonical
Cast identity and matching local playback successfully save or verify the asset
binding. Conflicting/ambiguous local sessions clear stale confirmation fields.
The existing enrollment, persistence and wrong-asset regressions remain in this
scope and once in the full suite. A diagnostic confirmation is separate from
live acquisition through the local-only fallback; rich Cast metadata may remain
available after playback is started with the TV remote.

### Hotstar local movies

The Hotstar scope also includes movie catalog and local movie replays. Synthetic
single-ID media paths must reach public Movie classification and a typed canonical
Trakt movie through the existing resolver. Cached identity makes no network read;
provider runtime remains authoritative. Pause/resume, seek, below-threshold stop
and qualified standalone stop cases use the shared engine/outbox. Untrusted or
embedded origins/paths, changed versions/ID slots, encoded IDs, ad/nonseekable
playback and invalid clocks/sessions remain held. The former episode-title guard
fails the local movie acquisition replay. These tests do not certify every legacy
movie asset or a live natural finish on the installed build.

The same local movie families cover the international single-ID path before its
13-digit packaging timestamp, the known storage root and query/asset suffix
substitution. The old parser fails acquisition and lifecycle replay for that
layout. Malformed/encoded content IDs, wrong versions/namespaces, extra segments,
packaging slots of another length and ordinary episode paths stay held. Inputs
remain synthetic; the movie type, canonical cache and shared engine/writer remain
part of each replay rather than a parser-only assertion.

### Hotstar account fallback

Hotstar account fallback families cover last-resolver eligibility, three distinct
advancing account/local clocks, replay/seek/session/asset/account boundaries,
durable enrollment and encrypted session replacement. The isolated reader package
checks its fixed metadata GET and narrowly allowed bootstrap POST, canonical CW parsing, clock bounds, origin and
header safety, selected-profile cookie/header continuity, token rotation and
blocked media requests. Conflicting profile cookies and profile-selection pages
remain held; response context cannot change the selected profile or inject header
values. It never uses live credentials:

```sh
python3 -m tools.android.build --reader-tests hotstar
adb -s "$TV_DEVICE" install --no-incremental -r android/app/build/tests-hotstar/watchsync-isolated-tests.apk
adb -s "$TV_DEVICE" shell am instrument -w -r dev.watchsync.shield.tests.hotstar/dev.watchsync.hotstar.AccountClientTests
adb -s "$TV_DEVICE" uninstall dev.watchsync.shield.tests.hotstar
```

Native account sign-in, device-list changes and fresh local-only playback are
separate live cases. Website feed proof does not certify the native request or
asset acquisition.

For an authorized metadata recheck while playback continues, a debuggable build
supports the existing DUMP-protected service action below. It respects the private
provider's persisted request floor and does not start tracking if disabled:

```sh
adb -s "$TV_DEVICE" shell am start-foreground-service \
  -n dev.watchsync.shield/.SyncService -a dev.watchsync.CHECK_HOTSTAR_ACCOUNT
```

Compare only `files/accounts/hotstar/status.json` with the current native source:
canonical episode ID, advancing provider timestamps/positions, provider runtime
and projected local-clock agreement. Never export `session.bin`. A working saved
asset must not schedule routine account reads. Successful diagnostic requests
verify authentication/parser/clock behavior separately from cold enrollment;
the latter must exercise ordinary resolver failure and three distinct advancing
publications without seeding an asset binding.

### Pending-catalog completion checks

`-e scope pending-catalog` runs the grouped Prime TV pending-catalog families;
they are also included once in the full/review suites. Synthetic gateways change
an episode from absent to canonical without contacting real accounts. Checks cover
no playback writes before resolution, partial resume and restart, qualified ends,
pause/ad/shadow rejection, bounded retries and rate limits, immutable provider
identity, atomic enqueue rollback, original watched timestamps and preservation
of current Now Playing, including a same-episode rewatch. Delivery cases exercise
existing/ambiguous history, missing targets and an interrupted POST followed by
history reconciliation without a duplicate write. Long-held rows receive a fresh
submission acknowledgement window; delayed visibility and synthetic process loss
after acceptance remain uncertain until readback, preserving the original date.

These automated results do not verify real catalog publication timing. A live
verified Prime episode must finish while its Trakt entry is missing, survive a
restart if applicable, then deliver one history entry with the original watched
time when that entry appears. Keep the provider evidence and receipts private.

## Account-reader and computer-tool tests

```sh
python3 -m tools.android.build --reader-tests apple
adb -s "$TV_DEVICE" install --no-incremental -r android/app/build/tests-apple/watchsync-isolated-tests.apk
adb -s "$TV_DEVICE" shell am instrument -w dev.watchsync.shield.tests.apple/dev.watchsync.apple.AccountClientTests
adb -s "$TV_DEVICE" uninstall dev.watchsync.shield.tests.apple

python3 -m tools.android.build --reader-tests netflix
adb -s "$TV_DEVICE" install --no-incremental -r android/app/build/tests-netflix/watchsync-isolated-tests.apk
adb -s "$TV_DEVICE" shell am instrument -w dev.watchsync.shield.tests.netflix/dev.watchsync.netflix.AccountClientTests
adb -s "$TV_DEVICE" uninstall dev.watchsync.shield.tests.netflix

python3 -m unittest discover -s tools/tests -v
```

Reader tests use synthetic sessions and fixtures. Tool tests mock ADB/network calls. Running these checks must not pause, seek, launch a player or send real-account Trakt writes. Temporary test apps and build output can be removed after recording the result privately.

## Live verification

Standby source replays cover recent qualified Prime/Hotstar checkpoints restored
after a worker restart, two stopped/removed-session observations, preserved
progress/coverage and duplicate suppression. Partial/stale/held/advertisement,
ordinary paused/playing/buffering, competing and expired-window cases are rejected.
Hotstar additionally replays a persisted independently enrolled asset through the
local-only route and rejects an unknown successor without a catalog guess.

Opaque-asset boundaries replay a qualified known item followed by two fresh
different-asset/number/runtime observations. The prior item completes without
identifying the successor; partial, conflicting, stale, ad and paused evidence
cannot complete it. Completion remains durable across engine restarts.

Global Hotstar matching uses synthetic grouped scenarios for cold unique search
and canonical verification, per-asset caching, pause/resume and stopped-session
completion. Rejections cover missing/incomplete pagination, multiple candidates,
conflicting parent/episode IDs, title/coordinate changes, untrusted origins, ads,
stale clocks and changed cached proof. Trakt runtime is deliberately different
from provider duration. Rendition and provider-ID route changes preserve one
viewing and its completed guard. No test performs real account writes or seeds
an identity from a prior show. Live acquisition and later completion/autoplay
must be recorded separately.

Apple ownership replay exercises repeated forward/backward seeks through the real
source and shared engine while the signed bookmark stays unchanged. Fresh original
anchors and two advancing confirmations restore the same target without a pause
or controls. Rejection cases include pre-seek/stale anchors, clock disagreement,
paused or changed sessions, runtime/cursor conflicts and stale account evidence.
These synthetic passes do not certify a fresh natural end-to-standby or unassisted
Apple seek on a particular installation; those remain live checks in STATUS.md.

Signed zero-start replay also covers an original state published after a startup
clock boundary, while the canonical start event remains unchanged. The old guard
fails this source-level acquisition; the correction still requires two samples.
Grouped rejection cases retain old-anchor, actual forward/rewind, stale-read,
event-lag and excessive-padding holds. Padding bounds follow the shared watched
fraction and preserve a lower estimate for every tested prefix/suffix placement
and clock jitter. These checks do not replace live end-screen/handoff verification.

Missing-Cast regressions route local Prime/Hotstar ownership returned by the Plex
probe without replacing another active receiver or bypassing an existing Cast
hold. They exercise exact local IDs, missing Prime runtime filled by its catalog,
raw clocks, ads/nonseekable/competing evidence, Hotstar canonical-path rejection,
URI removal, pause safety and qualified local completion through the shared
engine. Prime acquisition and one qualified completion/successor transition have
fresh live evidence on this path. A Hotstar local-only bound-asset resume after
handoff passed two matching Trakt checks. Broader Hotstar acquisition, controls/seeks,
ads, standalone end cards and lifecycle cases remain separate from older
Cast-backed passes.

Ownership replay covers local playing, paused, buffering and held states before
PMS safety/webhook selection. It rejects takeover by queued callbacks without
actual local Plex playback, preserves an explicitly active Plex receiver, and
keeps stale paused/terminal local sessions from reclaiming current Plex ownership.
Other-player seek/buffering states retain conflict protection. A user-confirmed
rewind passed without a pause/stop and with two matching Trakt checks after the
correction. A separate user-confirmed pause/resume with rewind cleared/restored
the same episode above the watched threshold without queueing completion on pause;
the later qualifying transition passed history verification. A user-confirmed
forward/intro skip also refreshed the same target without pause/stop and passed
two matching Trakt checks. Broader control/lifecycle variants and cross-service
handoffs remain separate live checks.

Local-source outage replay covers Prime without reported runtime/title and
Hotstar with its verified canonical ID. Two matching source observations may
finish only the known qualified prior target; they cannot change its progress or
coverage or start an unresolved item. Partial progress, ads, nonseekable playback,
same-item resets and unknown source markers remain rejected. The positive cases
fail against the previous Cast-only source whitelist. This synthetic replay does
not establish a live provider/API outage pass for the new paths.

Use the native observer and sanitized diagnostic receipts to verify the exact current item, accepted start, matching Trakt readbacks and eventual history entry. Keep real OAuth refresh and writes on the TV. Do not infer completion from an HTTP success alone, or certify another Android TV model from a Shield-only fixture run.

Live coverage still needs provider control/lifecycle, real account expiry, ads, outages, interruption during writes and cross-device/profile cases listed in [STATUS.md](../STATUS.md). Test counts should support those decisions, not replace them.

Netflix movie scenarios use synthetic classified movie IDs, title/year and source clocks. The native groups cover three advancing publications versus frozen/conflicting evidence, seek/restart retention, typed/cache/catalog bounds, partial stops and qualifying completion through the shared engine, and unresolved-catalog boundaries. Reader scenarios cover exact movie runtime/bookmark parsing and rejection of mismatched IDs/extras. These automated groups do not certify live movie controls, completion, rewatch or account/lifecycle behavior.

## Optional hosted validation

The hosted workflow runs only through **Actions → Manual validation → Run workflow**,
or an explicit `gh workflow run ci.yml --ref YOUR_BRANCH`. Pushes and pull requests
do not start it, and passing hosted status is not a mandatory merge gate. Run
appropriate local checks before deploying changes.

When requested, the workflow runs computer-tool tests and repository checks, scans reachable Git history
for secrets, and compiles the debug app and isolated native/account-reader APKs.
The build and isolated native/Netflix tests run on one standard public Ubuntu
runner with a disposable Android 11 emulator. Raw instrumentation counts and exit
results are checked. No artifact/cache uploads, larger runners or private-repository
jobs are used; generated APKs and keys disappear with the runner. Apple-reader instrumentation
is compiled; its execution remains a separate check. No CI test authenticates with
providers or Trakt.
Run relevant isolated tests on an explicitly selected test device for runtime
changes; do not use the live app UID. Live credentials and viewing evidence never
belong in a CI job, public issue or test fixture.

```sh
python3 -B -m unittest discover -s tools/tests -v
python3 -B -m tools.quality.check_repository
```

Review [privacy](privacy.md) and [contribution guidance](../CONTRIBUTING.md) before
sharing diagnostic evidence.

Netflix season-transition regressions cover a canonical finale-to-premiere link,
three advancing local-correlated publications and rejection of missing, duplicate,
gapped, hidden, expired or conflicting evidence. A canonical successor can be identified after a below-threshold prior viewing; the shared engine must start the successor while leaving the prior unwatched. The reader derives the
link from already-fetched series metadata; series titles and numeric adjacency
alone do not establish a season boundary.

The legacy Netflix refresh regression reproduces the discarded successor hint at
the actual adapter scheduling boundary. It checks the bounded faster cadence,
rejection of unrelated/stale/future/conflicting hints and paused/expired budgets,
while the existing successor tests retain all three advancing publications before
identity acceptance. The new positive case fails with the earlier scheduling
decision. Apple empty-discovery diagnostics are checked for their item bound and
exclusion of private payload fields.
Apple new-season discovery is replayed through the synthetic reader gateway,
including successful signed events, missing events and excluded promotional
contexts. The positive new-season case fails with the previous shelf filter.
Apple terminal-loss regressions replay a qualified playback, an unresolved end
clock transition, standby and local session removal through the adapter/engine.
They require one typed stop at the unchanged trusted position and reject ordinary
seeks, partial/stale/future checkpoints, ads and session/runtime conflicts. Separate
guards cover the bounded screen-off window, its second terminal confirmation and
refusal to finish another provider/target or an ordinary paused frame. These do
not substitute for a fresh physical end-to-standby test.

Apple successor regression uses a shelf containing only the prior episode and a
canonical numbered catalog containing its successor. Removing the fallback loses
the successor; the corrected reader still rejects missing events and conflicting
series, numbering, assets, types and runtimes. Native cases guard the recent
reference and update recovery from a verified unfinished mapping,
including pending-seek lookup, expiry, ended and foreign/conflicting-target rejection. These
automated cases do not establish live handoff latency or cold-show acquisition.

The post-seek end-boundary replay expires retention, observes a local near-end
frame and a different-runtime reset, then requires two independently signed
canonical successor samples through the real adapter/engine flow. It preserves
the conservative content offset and never raises the frozen progress or coverage.
Grouped rejection cases cover partial rewinds, stale/future or reused boundaries,
session/runtime/target conflicts and unsigned or nonadjacent episodes. A pending
checkpoint also excludes older nested handoff data and unused source payloads.
This keeps repeated handoffs bounded. A pending
seek can nominate a lookup after partial progress; that reference cannot authorize
watched history. These cases do not certify uninterrupted seek recovery.

The already-published-successor case fails when a prior-ID hint is reused as an
exact current-ID filter. The corrected request keeps those fields separate and
avoids a catalog request when normal discovery succeeds. Known-ID cases replay a
reader restart with an empty shelf for both episodes and movies, cache hits and
one asset revalidation. Conflicting IDs/types/assets, duplicate playables and
missing signed events remain rejected. A native timeline-boundary replay keeps
the current read ID while progress is unaccepted and drops retention at the
existing deadline. Live pause/resume checks remain distinct from these replays.

The hosted workflow intentionally uses only standard public-repository compute,
which [GitHub lists as free](https://docs.github.com/en/billing/concepts/product-billing/github-actions).
It skips private/internal repositories and uses no artifact/cache storage or larger
runners. Review these constraints and current pricing before changing the workflow.
The local SDK bootstrap remains macOS-specific; hosted Linux uses official SDK
manager packages directly.

Shared watched-policy regression groups check 84.99%, 85% and a higher qualifying
position across implemented provider/media paths. They require an item/end boundary
and confirm that pause alone cannot complete. Requested recent-history recovery
is tested for exact target, bounded age, ambiguity, idempotence and preservation
of the current viewing's pending controls. Old partial/outage fixtures now sit
below 85%; the boundary-positive assertion remains explicit.
