# Watch Sync status

Updated **1 January 2027**. Installed development build: **0.5.16, debuggable, versionCode 149**.
The published technical beta is **0.5.16**.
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

## Prime published parent-series titles in build 149

A verified local episode remained in `awaiting_catalog` because the public season
record used a marketing label while separately publishing the canonical parent
series title. Parsing ignored that parent and searched Trakt with the season
label. The parser now uses a typed nonempty parent title from the exact season
GTI; absent parent data retains the existing season-label rules. No generic word
stripping or manual title mapping is added. Canonical numbering, unique show
selection and missing/ambiguous episode guards remain intact.

Older unresolved metadata refreshes once to retain the public raw season/parent
proof. A pending viewing can adopt the corrected name only when the old name is
reproduced by that raw season label and GTI, season membership, numbered episode,
episode title and runtime still agree. Current-policy or unrelated renames stay
held. The existing viewing, progress and writer are retained.

The isolated parser/lookup/promotion regressions fail under the prior policy and
pass with the correction. Focused Prime catalog and full native suites pass.
The same-signer debuggable update is installed; encrypted account files and the
Prime player process are unchanged. The running pending episode acquired its
canonical Trakt target and the native start was accepted. Fresh settle checks
both matched with HTTP 200, no misses or repairs. The original pending viewing
UUID and accumulated progress/coverage were preserved through promotion, with
no manual history write or playback action. Standalone completion and subsequent
autoplay remain separate live verification items.

## Hotstar international local movies in build 148

A direct-TV movie remained in `hotstar_local_movie_id_unavailable` because its
international media path placed one content ID after `hotstarint/v3`, followed
by a 13-digit packaging timestamp. The movie parser recognized only the
asset-name layouts. It now accepts that exact single-ID grammar through the same
trusted-origin and known-storage-root checks. The packaging slot is not an
episode ID; two-ID episode paths remain excluded. Public Movie classification,
canonical ID/title/year/runtime checks and unique Trakt matching are unchanged.
No account read, stream request, title mapping or polling mode is added.

The isolated replay reproduces the old failure. Corrected acquisition/cache,
pause/resume, seek, partial/qualified standalone end, URI and mirrored-session
families pass, as does the full native suite. The same-signer update is installed
and the streaming process is unchanged. Provider/Plex encrypted sessions remain
unchanged; native Trakt account preflight passed. The main vault was rewritten
for a verified native receiver certificate renewal, without paired-ADB maintenance.
The running movie acquired its canonical target and its native Trakt start was
accepted. Both fresh Now Playing checks matched with HTTP 200, no misses or
repairs, while trusted progress advanced using the local runtime. Natural
completion and broader local-movie lifecycle cases remain separate live
verification items.

## Hotstar international version-suffix layout in build 147

A local episode remained in `hotstar_public_identity_unavailable` despite valid
canonical IDs in its media URI. The international namespace placed `v3` after
the two IDs, while the parser recognized that namespace only with `v3` before
them. The bounded two-ID grammar now accepts both observed layouts. Trusted
origins, anchored ID/version slots, distinct IDs and public canonical episode
checks remain unchanged; no account read, stream fetch or title mapping is added.

The captured layout reproduces the prior failure in the isolated package. The
corrected Hotstar and full native regression suites pass, including positive,
origin, malformed-path, suffix/query and mirrored-session families. The
same-signer debuggable update is installed; encrypted accounts and the streaming
player process were preserved. The running episode acquired its canonical target,
its native start was accepted, and both fresh Now Playing checks matched with
HTTP 200, no misses or repairs. Trusted provider progress continued without player
controls or account fallback. Completion and subsequent autoplay on this layout
remain separate live verification items.

## Hotstar series aliases in build 146

A canonical local episode stayed in catalog backoff when the provider used an
official alternate series title. For a single complete search result with a
different title, the resolver checks the show's Trakt aliases and requires the
exact numbered episode title. The isolated Hotstar and full native suites passed.
The same-signer Shield update acquired the ongoing episode and Trakt accepted
the start while the streaming process continued.

## Hotstar Disney episode paths in build 145

A newly started series remained in `hotstar_public_identity_unavailable` even
though its local media URI supplied canonical show and episode IDs. Its path
used the provider's `disney` namespace; the two-ID parser accepted only `hotstar`
and `world`, so neither the public resolver nor the legacy asset fallback could
identify it. This was an app parser omission, separate from a Mac diagnostic
connection problem.

The existing two-ID parser now permits that observed namespace. Trusted HTTPS
authorities, anchored ID/version positions, canonical public episode and local
label/runtime checks remain unchanged. The synthetic URI and local-mirror tables
cover Disney alongside the previous layouts; neighboring unsupported namespaces,
changed slots/versions and query/suffix substitution remain rejected. Focused
Hotstar, full native regression and repository checks pass.

The same-signer debuggable update is deployed, with encrypted accounts and the
streaming player process unchanged. The affected premiere acquired before its
finish, received an accepted Trakt start, and its qualified completion passed
history verification during the successor handoff. No manual watched
mark or title mapping was required. The successor acquired automatically and its
native start was accepted and both fresh Now Playing checks matched with HTTP
200, no misses or repairs. Broader standalone end-screen and duplicate/live-mirror
cases remain separate verification items.

## Hotstar duplicate controllers after resume in build 144

A resumed viewing disappeared from Now Playing because Hotstar published two
active controllers. Both initially carried the same canonical asset and closely
synchronized advancing clocks, then one became a stale NONE controller. The
unconditional multiple-session guard froze trusted progress below the watched
threshold and paused Trakt. The viewing finished before the correction was
deployed; it has no automatic watched receipt and needs a manual mark. No
historical completion was replayed.

Hotstar-only selection now recognizes strictly synchronized canonical mirrors,
keeps the retained controller stable, and prefers a live/paused controller over
a retired one. Exact identity/metadata/action checks, bounded fresh clocks, ad and
seek guards remain required for live mirrors. Genuinely conflicting live sessions
remain held; other providers keep the previous ambiguity policy.

Focused local-playback, Hotstar and full native regression groups pass. The same-signer
debuggable update is deployed with native tracking enabled, encrypted accounts
and the streaming app process preserved. A different current provider accepted
its native start after the update and passed both fresh Now Playing checks with
HTTP 200 and no misses or repairs. Fresh Hotstar duplicate/resume recovery and
completion on this build remain pending live verification.

A later return to Hotstar passed live selection with a retired NONE controller
still present beside the active player. The new opaque TV asset initially needed
its own account binding: three advancing account/local clock samples enrolled it,
then ordinary public/canonical matching accepted the viewing. Both fresh Trakt
Now Playing checks matched with HTTP 200, no misses or repairs. The saved asset
binding is reused normally. This verifies retired-controller handoff and account
enrollment, without controls or another update; simultaneous live-mirror resume
and completion on this build remain open.

## JioHotstar local movie identity in build 143

Direct-TV movie playback could remain in an identity hold because the local
source required a numbered episode title before inspecting its canonical media
path. The captured movie used the provider's single-ID movie layout, distinct
from the existing two-ID episode layouts.

The local source now nominates that movie ID through the shared trusted-origin,
anchored-path parser. The existing resolver still requires the public canonical
Movie/WebSite records, explicit Movie classification, matching title/runtime,
release year and a unique canonical Trakt movie. It retains the local runtime
and existing source, engine, writer, cache and end guards. No account read, extra
polling, title mapping or stream fetch is added. Opaque movie assets remain held;
the legacy account/binding fallbacks still cover TV episodes only.

The prior rejection reproduces in the isolated package. Focused Hotstar and full
native regression groups pass, including typed local movie acquisition/cache,
pause/resume, seeks, partial versus qualified standalone stops and URI/ad/clock
guards. Repository checks pass. The same-signer debuggable update is deployed;
all encrypted account files and the streaming player process were preserved.
The running movie acquired automatically and its native Trakt start was accepted.
Both fresh live Now Playing settle checks matched the canonical movie with
HTTP 200 and no misses or repairs; trusted progress continued using the local
provider runtime. A natural completion
and the broader local-movie control/rewatch/standby cases remain separate live
verification items.

## Netflix parenthetical movie titles in build 142

A Netflix movie had accepted signed identity and local clock proof but remained
held at canonical catalog matching. Its parenthetical alternate subtitle and
main-title colon punctuation produced different subtitle stems, even though the
public provider and canonical movie credits agreed.

The existing credit fallback now compares normalized main titles after removing
one bounded trailing parenthetical qualifier, before comparing subtitle stems.
This only nominates a candidate. Complete unique same-year search, exact signed
and public Netflix ID/full name, a shared director and at least three shared cast
names remain required. Cached proof is revalidated normally. No title mapping,
extra endpoint, request or polling loop is added.

The prior failure reproduces in the isolated package. The focused Netflix source,
identity, catalog, cache and control scenarios pass, including malformed titles,
ambiguous results and conflicting credit evidence. Repository checks pass. The
same-signer debuggable update is installed; native tracking remains enabled and
the streaming player process was preserved. After automatic account reacquisition,
the affected movie matched through published credits with its Netflix runtime
unchanged. The native writer accepted its start and both fresh Now Playing settle
checks matched the canonical movie with HTTP 200, no misses or repairs. A complete
viewing of this newly resolved title remains a separate live check.

## Netflix end-screen routing in build 141

A qualified Netflix movie stayed unfinished on its end screen until another title
started. Retained native events showed that a Plex missing-session fallback had
replaced the Netflix end signal, followed by the post-play clock reset. The
eventual item boundary delivered the old completion; changing the watched
threshold would not correct that routing failure.

An unfinished Netflix owner can now read its local end behind an inactive Cast
receiver. Unrelated Plex server/webhook probes and Apple ownership holds cannot
replace the owner's terminal before the engine consumes it. Plex's own terminal
still goes through server verification, and ordinary acquisition resumes after
completion. Existing two-observation end confirmation, account identity and
progress rules are unchanged. No extra polling loop or network request is added.

The isolated movie regression fails under the previous route and passes with the
correction, including end-screen completion without another episode/app switch,
ownership conflicts and subsequent Plex acquisition. Native regression groups,
computer-tool checks and repository checks pass. A bounded debug-only read-only
completion trace also has synthetic privacy/limit/mutation coverage; real evidence
stays in ignored captures.

The same-signer update is deployed, with native tracking enabled and the streaming
player process preserved. The current movie automatically reacquired its signed
identity, resumed advancing progress and received an accepted Trakt start. Both
fresh native settle checks matched with HTTP 200 and no repair. Existing account
readiness was
preserved without sign-in or a data reset. Isolated test packages and intermediate
build output were removed after verification; the current signed APK remains
ignored. A subsequent resumed movie finished through its own local Netflix end
signal, with no unresolved seek. The native writer delivered its qualified stop
and verified history before the next movie's clock reset, independently of an
item/app boundary. This passes one live standalone finish on build 141; broader
end-screen, seek, rewatch and standby variants remain open. No historical
completion was replayed during this investigation.

## Prime paused end screen followed by standby in build 139

A completed episode could remain a paused viewing until another episode started.
Its trusted progress was above the watched threshold, but Prime retained a paused
session short of the public catalog runtime. The existing standby probe accepted
only stopped/removed sessions, so standby did not supply a completion boundary.

That same bounded probe now accepts a previously paused exact-local Prime session
when two fresh standby observations retain its identity, session and trusted clock.
The current raw position must also meet the unchanged 85% rule; a rewind below it
cannot reuse older qualified progress. Ads/nonseekable playback, changed sessions,
conflicting identity/runtime, stale/future observations and active playback remain
held. Unknown local runtime can retain the verified provider runtime. Ordinary
pause while the TV is on remains unfinished. No extra permission, polling loop,
duration adjustment or historical replay is introduced.

The isolated regression reproduced the prior failure. Grouped episode/movie,
known/unknown-runtime and safety cases pass, alongside the full native suite,
computer-tool tests and repository checks. The same-signer debuggable update is
deployed. All encrypted account files and the current player process were
preserved, progress continued and the native writer accepted the current viewing's
start. Both fresh native settle checks matched the current canonical episode with
HTTP 200. No new action was sent for the already completed historical viewing.

The actual finished-screen followed by standby sequence still needs a live test.
The TV was not put into standby or operated during deployment. End screens left
on with only a paused clock remain a separate detection limitation.

## Prime same-name series and numbered candidates in build 138

An alternate episode title remained awaiting catalog because an exact-name search
also found a different series, although that series had no requested canonical
season/episode. The resolver counted both series before applying its title fallback.

Prime now fetches the canonical numbered episode for every exact-name candidate
before matching. Only explicit episode HTTP 404 excludes a candidate. A single
remaining candidate may use the existing alternate-title rule; multiple available
episodes and failed/rate-limited reads retain the ambiguity/error hold. No title
mapping, extra endpoint, polling loop or completion-policy change is introduced.

The isolated table reproduced the old rejection and passes for missing episodes,
ambiguous remakes, unavailable candidates and existing saved pending identities.
Focused Prime, full native, computer-tool and repository checks pass. The
same-signer debuggable update is deployed. The streaming-player process and
provider account files were preserved; native receiver-certificate renewal updated
the shared vault while account readiness remained intact. The existing pending
viewing promoted with its earlier progress/coverage and received an accepted
native Trakt start. A fresh diagnostic readback and both ordinary native settle
checks matched the canonical episode with HTTP 200. Playback continued beyond
90% on the provider runtime without repeating catalog requests.

A subsequent unchanged-build natural autoplay transition delivered a verified
watched entry for the recovered pending viewing and automatically tracked its
successor. Fresh diagnostic readback and both native settle checks matched the
successor without repair. Completion used the item-change boundary; standalone
end-screen verification remains separate. Playback stayed untouched and native
tracking remained enabled.

Broader ambiguous catalogs, real network failures and the outstanding movie,
ad-supported and completion/lifecycle checks remain separate verification.

## Sony LIV packaged-runtime drift in build 137

An exact Sony asset was held because its public catalog runtime exceeded the
packaged player's runtime by just over four seconds. The prior two-second lookup
limit rejected it before the existing canonical episode/order verification.

The lookup now permits up to five seconds in either direction, with finite,
positive runtimes bounded to one day. Exact asset, series and episode agreement
and canonical Trakt verification remain required. Public metadata retains its
catalog runtime; viewing progress retains the local player runtime. Ad holds,
cached-viewing continuity and completion evidence are unchanged.

The isolated provider replay reproduced the prior rejection. Corrected Sony
acquisition/order/ad/routing checks, the full native suite, computer-tool tests
and repository checks pass. Build 137 is deployed with the original signer and
debuggable enabled. The streaming-player process and all encrypted account files
were preserved; native tracking restarted and resolved the episode using the
existing bracketing order proof. A fresh diagnostic Trakt readback and both
ordinary native settle checks matched the canonical episode with HTTP 200.
Progress advanced on the local runtime without additional catalog requests.

Broader local ad-cycle, standalone-end, completion/autoplay and lifecycle cases
remain pending; this correction does not certify those paths.

## Netflix movie catalog subtitles in build 136

A provider-specific movie subtitle could differ from Trakt's theatrical name,
original title and published slugs even after Netflix identity/clock proof passed.
Exact name/year matching remains the fast path. A bounded fallback now requires a
complete unique same-year title-prefix search, the exact public Netflix Movie ID
and full provider title, a matching director and at least three distinct shared
cast names from canonical Trakt credits. A prefix or fuzzy search result alone
cannot accept a movie. The proof is cached and revalidated with the mapping;
normal playback does not repeat the public-page or credit requests.

The prior resolver rejection was reproduced in isolated tests. The Netflix scope,
full native suite, computer-tool and repository checks pass, including ambiguity,
pagination, origin/ID/type, conflicting credits and altered-cache rejections.
Build 136 is deployed with the original signer, visible version 0.5.16 and
debuggable enabled. The live fallback resolved the playing movie and a fresh Trakt
Now Playing check matched its canonical movie ID. The Netflix player process and
native account readiness were preserved; no controls, UI launch, reset or manual
title mapping was used. Only one bounded public Netflix page was needed and the
saved mapping handled subsequent observations without repeating it.

This verifies acquisition through the new fallback. It does not close the pending
movie control, standalone-end, rewatch, account/network or lifecycle cases below.

## Netflix acquisition-seek correction

A seek before final Netflix identity acceptance could retain an earlier title's
reset ID. The current movie's activity then predated that reset, so advancing
bookmarks remained held. The reset now rechecks only a fresh pending candidate
correlated with the same local session. Established playback retains its existing
guard; no hint can accept identity, extend Now Playing or mark anything watched.
Three fresh post-reset advancing publications remain required.

The source/clock replay reproduces the previous failure for movies and numbered
episodes. The corrected full isolated native suite and computer-tool checks pass;
stale/future data, wrong sessions, divergent clocks and established checkpoints
retain their rejection/ownership rules. Build 135 is deployed with the original
signer. The streaming player's process continued, native tracking restarted, and
the live movie acquired with a fresh matching Trakt Now Playing check. Existing
accounts remained usable; native receiver-trust renewal and Netflix cookie
rotation updated their encrypted files without a reset or sign-in.

A fresh live seek before initial acquisition, plus broader movie control,
standalone-end, rewatch and lifecycle cases, remain pending. This live acquisition
pass does not close those cases or the Apple end-screen follow-up below.

A later unchanged-build movie resume passed two matching Now Playing checks and
fresh readback, then automatically delivered a verified watched entry after
qualified progress. Its recorded completion trigger was the handoff to another
service (`item_changed`), so standalone Netflix end-screen completion remains open.
No controls, manual watched mark or recovery write was used.

## Apple credits/end-screen follow-up

A live credits pause/resume followed by a natural asset endpoint remained held;
completion was queued only after a different service started. History delivery
then verified successfully. This is a confirmed standalone-end failure, not a
Trakt delivery retry or a passing end-screen test.

Source now retains the frozen episode reference when another clock boundary
arrives before identity is reacquired. Previously an empty acquisition erased
that reference, so the reader lost its exact known-item request and searched a
shelf that no longer listed the finished episode. The existing signed-DONE,
session/runtime, original-anchor, freshness and 30-minute end guards remain;
the reference cannot accept progress or complete an ordinary pause.

The isolated source/engine replay fails before this correction and passes after
it, including missing/stale DONE, changed-session and partial-viewing rejection.
The Apple regression group passes. **The correction is deployed in build 134;
a fresh standalone live end-screen test remains pending.** The same-signer update
preserved all five encrypted account files and the streaming player's process
and playback state. Native tracking restarted automatically on the same episode,
the local Cast observer reconnected and a fresh Trakt check matched. Existing
diagnostic permissions were preserved; no controls, UI launch or reset was used.

## Completion-delay and repository review

Implemented in build 132:

- Shared natural PAUSED endpoint recognition for non-Apple providers, without
  waiting for another episode. Identity/session/runtime and natural advancement
  must agree at the actual provider endpoint; an ordinary near-end pause is not
  sufficient. Ads and uncertain clocks stay held.
- Standalone Apple signed-DONE completion for accepted numbered Watch Next
  episodes, including the bounded standby probe. Fresh canonical signed proof,
  the original local anchor and two confirmations are required. Movies retain
  signed-account requirements; no progress or title is invented.
- Plex checkpoint retention across a failed server read. Failure itself cannot
  complete playback; later successful empty-session confirmations can resolve it.
- Fresh submission/recovery windows for all queued stops, durable history-only
  routing, verified reconciliation receipts and minute-precision watched-time
  matching. Original watched time and another integration's Now Playing remain
  protected. Writer batches yield to observation instead of draining a backlog.
- Fragmented Cast frame handling and bounded reads, server/account body deadlines,
  accepted-socket cleanup and stricter Netflix sign-in resource origins. Duplicate
  Plex diagnostic HTTP code and an unused Netflix sign-in flag were removed.

Review scope: every maintained runtime, test and computer-tool source file has
been read in full, including the remaining test-file lines from the follow-up.
Supporting configuration/resources were also reviewed. The test follow-up fixes
obsolete Netflix-movie rewatch exclusion, bounded worker-exit cleanup, a colliding
Apple successor fixture ID and an unintended real-host budget-test destination;
an unused fixture local was removed. No partial source-file reads remain.
Counterfactual regressions
reproduced the demonstrated completion/delivery failures on prior behavior.
All native, Apple/Netflix/Hotstar reader and computer-tool regression groups pass.
Repository/link checks, APK isolation and original-signer verification pass.
Build 132 is deployed in place: tracking restarted enabled/ready, all five
encrypted account files are unchanged and the streaming-player process continued
with an advancing content clock. A subsequent Sony LIV ad hold/resume passed and
a fresh Trakt GET confirmed the continuing episode. Test packages and temporary
review binaries were removed. These checks do not count as fresh live completion
verification of the new paths.

Still pending live: fresh standalone PAUSED endpoints with no successor, Apple
Watch Next plus signed DONE in hidden-controls/standby cases, and interrupted Plex
reads followed by a natural end. The six-service lifecycle matrix below remains
open. A provider that publishes neither a usable endpoint nor terminal proof can
still delay completion; API outages or ambiguous history can also delay delivery.
Source review and synthetic passes are not a stable-release certification.

The full test-file follow-up also exposed a shutdown race: a stop notification
could arrive before the worker entered its timed wait. Source now rechecks the
stopped flag under the signal monitor before waiting. A deterministic isolated
regression reproduces the old delay. This guard is included in the same-signer
build 133 update.
The corrected full isolated suite passes, including strict setup/lifecycle
cleanup. Computer-tool, repository and source-structure checks also pass.

## Terminal routing in build 133

A retained adapter could emit a missing-session ad/identity hold and replace the
current provider's terminal sample. Completion then remained open until another
verified item or application supplied a boundary. Local routing now preserves the
owner's terminal when another adapter supplies only a hold. The owner's own holds
still take precedence, and verified new playback can take over normally. No
duration, progress, identity or ad qualification rule changed.

The grouped real routing/engine replay fails on the previous behavior and passes
for qualified and partial Prime/Hotstar viewings without a successor. It verifies
one completion, frozen trusted evidence, normal new acquisition and same-provider
hold protection. The full isolated native suite passes. Build 133 was installed
with the original signer; all five encrypted account files and the running Prime
player process were preserved, and native tracking resumed the same episode.
A fresh real standalone provider end remains pending live verification.
The later Prime run verified watched history and automatic next-episode tracking
on build 133. Autoplay started the successor, and the recorded completion trigger
was `item_changed`; this does not verify completion on an unchanged end screen.
That separate check remains open. Continuous read-only monitoring continues with
normal autoplay unchanged and native tracking enabled.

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
| JioHotstar | Regular numbered TV; explicitly classified movies; optional final account fallback for legacy TV assets | Core controls, standby/resume, TV completion/transitions, numbering corrections; rich-Cast and cold account-based asset enrollment, local-only bound-asset resume and known-item completion with an unidentified successor; native account sign-in and advancing metadata correlated to local playback; Cast movie resume/Now Playing and FINISHED completion; local canonical movie identity/Now Playing | Account-enrolled viewing completion/autoplay and restart variants; relink/expiry/rate-limit lifecycle; live cold unique-search acquisition; search-index omissions/ambiguity; broader cold starts/rewatches, movie controls/lifecycle and lost-terminal/outage variants |
| Netflix | Regular numbered TV; explicitly classified movies | TV identity, controls, partial stops, later resume, completion and repeated same-season transitions; movie identity/Now Playing, below-threshold partial stops, later resumes, movie↔TV handoffs and standalone qualifying local-session-end completion before a successor | Broader seeks/pause/buffering/lifecycle on current reader modes; clean season-boundary autoplay, long outages, expiry/revocation and concurrent profiles/devices; movie ordinary control timing, broader natural end-screen, rewatch and restart/standby variants |
| Prime Video | Regular TV; movies with explicit original-edition fallback; durable pending-catalog TV completions | Exact GTI identity, pause/resume, seeking, partial stop/later resume, standby/wake, TV completion/rewatch/transitions; movie identity/Now Playing, partial clearing and translated-edition matching | Live missing-catalog completion and later delivery; one-shot/seek-near-end completion; movie full controls/completion/rewatch/lifecycle; broader editions and ad-supported playback; profile filtering is not implemented |
| Plex | Regular TV and movies through a linked owned server | Bound sessions, real playback webhooks, 60-second safety reads and polling fallback; TV controls, seeking, natural completion and automatic transitions; movie identity/Now Playing and partial handoff | Lost/delayed/reordered real callbacks, extended outage/standby and rounded terminal clocks; movie controls/later resume/completion/rewatch; managed-user filtering is not implemented |
| Sony LIV | Regular TV through local or matching Cast metadata, with absolute-order proof and ad holds | Automatic episode matching, repeated Cast ad holds/resumes excluding ad coverage, qualified TV rewatch on exit; local-only numbered episode acquisition after a non-seekable hold with two matching Trakt checks | Full local ad-cycle/completion/autoplay checks, standalone end card, other/missing ad signals, larger cold catalogs, broader order/lifecycle; movies are not implemented |
| Apple TV | Regular TV; signed canonical movies | Earlier identity/control cases, warm recovery, saved-position resume behind retained Cast and automatic IDLE completion; new-season acquisition and a fast same-season completion/autoplay with signed evidence and the existing diagnostic grant; successor pause/resume; movie identity/Now Playing and qualified app-handoff completion | Standalone hidden-controls PAUSED end-screen completion; repeated autoplay and pause/resume on the latest correction, broader cold/new-show acquisition including without optional grants, unassisted seek/restart recovery, ordinary-pause safety, isolated movie resume, standalone movie end/rewatch and account/lifecycle variants |

Jellyfin remains an external integration; Watch Sync ignores its playback.
Use one TV writer per Trakt account. Simultaneous-device/profile discrimination
is not guaranteed. All six services have live coverage **only in India**, on
**NVIDIA Shield / Android 11**. Other regions and Cast-enabled TVs are unverified;
devices without a local Cast receiver are unsupported.

## Apple Watch Next seek recovery

A live seek expired the two-minute Now Playing retention while the signed
account bookmark lagged behind the device clock. The existing seek-anchor route
accepted only signed-account source points, excluding a viewing acquired through
Watch Next even when a fresh signed response could corroborate that checkpoint.

That route now also admits an accepted numbered Watch Next episode only when its
canonical identity, bookmark and original event timestamp match a fresh signed
checkpoint with valid asset/content clocks. A current same-session seek anchor,
unchanged runtime and advancing local frames still provide the post-seek proof;
the normal two-sample source confirmation and shared writer remain in control.
Signed response freshness is checked at the current observation, separately from
clock agreement at the actual recorded checkpoint. No timestamp is rewritten.
Missing/conflicting evidence keeps the existing bounded hold. Pauses still clear
Now Playing; pending seeks cannot authorize completion. No extra network reads,
controls, timer extension or device-specific configuration were added.

The extended source/engine replay failed on the earlier source guard. Corrected
forward/reverse and repeated-seek tables pass for both signed and Watch Next
origins, including calibrated event timestamps, with no pause/stop actions.
Conflicting/stale/session/runtime/cursor cases and the shared native/tool
regressions pass. The same-signer debuggable update is deployed with all encrypted
account files and the streaming-player process preserved. Native tracking
restarted enabled in standby without waking the TV. A fresh live seek-only pass
on this update remains pending; user pause/resume recovery before deployment does
not verify it. A separate qualified-viewing completion correction and explicitly
requested recovery are described below.

## Apple completion at a paused new-item boundary

A qualified episode was followed by a different show's new playback clock paused
near the beginning. Existing source handoff checks expected a playing same-season
successor, so they could not resolve the old viewing's held end boundary.

The source now captures the same bounded, conservative qualified checkpoint when
the same local session changes runtime and restarts near the beginning in either
playing or paused state. Completion still needs a fresh independently verified
signed identity and canonical Trakt match for a different episode. It does not
guess the next title from the previous show, and it cannot add old progress or
coverage. A signed zero-start event can corroborate a paused clock of at most
30 seconds against its original local anchor only while that qualified handoff
is retained. The normal two-source/engine confirmations and existing thirty-minute
proof bound remain in control. Ordinary pauses, partial viewings, conflicting or
stale evidence and same-runtime resets cannot authorize this completion. A paused
next episode does not start Trakt Now Playing.

The replay reproduced the earlier failure and passes for signed/Watch Next prior
viewings, including a pending seek. Rejection tables and the shared native/tool
regressions pass. An explicitly owner-requested qualified episode was recovered
through the existing native writer and its watched history was verified; this is
separate from a fresh automatic handoff pass on the update. The same-signer
debuggable update is deployed; all encrypted account files and the streaming-player
process were preserved. Native tracking restarted enabled and ready in standby
without waking the TV, and the requested recovery's history receipt remained
verified without a second stop. A fresh unattended live handoff on this correction
remains pending, as do the standalone end-card and broader lifecycle cases.

## Sony LIV without Cast playback

Sony LIV published an advancing local media session while the Cast receiver had
no active application. The adapter required Cast metadata and never entered
catalog resolution. A second independent guard rejected the provider's current
manifest CDN authority before it could extract the existing episode asset stem.

The correction adds Sony to the shared exclusive-local-player route, including
fresh package handoffs reported by the Plex ownership probe. It reads the raw
published content position, series label and bundle, strips the media URL, then
uses the existing public asset/catalog/order verification and shared writer.
The explicitly observed HTTPS CDN is allowed; unrelated CDN hosts, misleading
authorities, credentials, unusual ports and encoded/malformed filenames are not.
No account, manual mapping, clock projection or additional polling loop is added.

Ad flags and missing seek capability hold progress before terminal handling.
An explicit local stopped state may reuse only a recent, unheld matching
asset/session/series/runtime checkpoint, with no increase in progress. Missing
session data alone stays held. Ordinary pauses and conflicting/competing sources
cannot create watched history.

The CDN regression reproduced the previous rejection. Grouped isolated cases
passed for local acquisition/routing, URL removal, ad/non-seekable holds,
resume/pause and qualified terminals, alongside the full shared native and
computer-tool regressions. The same-signer debuggable update is deployed; all
encrypted account files and the running streaming-player process were preserved.
The native source held an initially non-seekable interval, then independently
matched the numbered episode and received an accepted Trakt start after content
playback became seekable. Both initial and settled authenticated Now Playing
checks matched without a repair while the local content clock continued advancing.
A complete new local ad cycle and local completion/autoplay remain separate live
verification.

## Prime season-year selection

A verified first-season episode stayed awaiting catalog because Prime's season
release year differed from Trakt's original series year. The adapter incorrectly
used that storefront year to filter exact-name show candidates, preventing the
existing canonical-numbering fallback from matching alternate episode titles.

Prime TV now keeps the value as informational `season_release_year` and uses the
shared exact-name candidate selector. Canonical GTI/season membership, episode
coordinates and unique-match guards remain in force. Same-name remakes cannot use
the alternate-title fallback to choose a series when both expose the requested
canonical episode. Movie year matching is unchanged.
Old pending TV metadata can resolve without refetching or retaining its misleading
series-year field, and promotion uses the existing viewing and delivery state.

The isolated regression reproduced the failure. Focused cases passed for fresh
and saved pending identities, ambiguous remakes and movie/canonical safeguards.
The full shared regressions and repository checks passed. The same-signer update
is deployed; all encrypted account files and the active streaming-player process
were preserved. The existing pending viewing promoted to the correct canonical
episode with its progress/coverage intact and passed authenticated Trakt Now
Playing readback, including two matching initial/settled checks without a repair.
Completion and broader distribution/remake variants remain
separate live verification.

## Accepted-start Now Playing recovery

A live Plex successor was identified correctly, received its play webhook and had
an accepted Trakt start. A later Trakt GET returned no current item. The verifier
had spent its final ordinary read detecting that absence, leaving no second GET
to authorize its existing guarded repair. The prior episode's watched history
was already verified; identity, webhook delivery and authorization were ready.

The verifier now reserves exactly one additional confirmation when the last
ordinary read is the first missing result. This also resumes that precise exhausted
checkpoint after an update. It retains two absent GETs, a later fresh playing
source, existing retry/rate-limit gates and the two-repair limit. Failed or foreign
readbacks, paused/held/ended playback and exhausted reservations stay closed.
Plex can request one authenticated session snapshot after confirmed absence,
then returns to its normal cadence; it does not wait sixty seconds for evidence
whose repair window is thirty seconds. No clock projection, progress, coverage or
history is manufactured.

An isolated regression reproduced the old refusal; focused and shared checks
cover the reserve, worker updates, bounded failures, other remote players and
one-shot PMS scheduling. The same-signer update is deployed; encrypted account
files, the streaming-player process and unfinished viewing were preserved. Native
startup resubmitted the same viewing's current position, followed by two matching
Trakt checks including the settled read. The specific reserved repair did not
trigger in that recovery because startup supplied a new accepted start. A fresh
live disappearance after deployment remains pending verification of that path.
The unchanged build subsequently completed that viewing with verified watched
history, acquired its successor automatically and passed both initial and settled
Trakt checks without another repair or player action. This verifies a selected
Plex completion/autoplay cycle; broader outage and callback variants remain open.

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
variants remain open. Selected Hotstar acquisition evidence is recorded below.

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

## Ended-source handoff blocking local acquisition

A live Prime playback failure occurred before catalog matching: Android published
an exclusive playing session with agreeing content IDs, and Cast had no active
application. A retained Netflix IDLE sample could block local recovery; the later
Plex ownership probe returned only the actual Android package, which could not
enter the catalog resolver. The isolated handoff regression reproduced that
selection failure on the earlier implementation.

An ended supported-provider sample can now yield to the existing exclusive local
Prime/Hotstar reader only when Cast reports no application. Active/paused/buffering
or held owners, other Cast applications and same-app Cast terminal signals remain
protected. Exact identity, competing-player, clock and ad guards are unchanged.
The grouped focused and full isolated native regressions and computer-tool checks
passed. The same-signer debuggable correction is deployed, preserving encrypted
account files and the active Plex player process. Plex resumed the same episode
on Trakt and a fresh readback matched. That viewing then completed with verified
history; its automatic successor passed two matching Now Playing checks. Fresh
Prime live acquisition after this correction remains pending; source-selection
tests do not establish every service-transition combination.

## Retained Plex receiver and reported local player

Review confirmed another unhandled code path: a retained Plex receiver label can
block the initial local fallback, while Plex's own local ownership probe correctly
reports an active Prime/Hotstar Android package. That package previously remained
unsupported instead of entering its provider adapter. The empty-receiver change
above does not cover this path. A later independent Cast snapshot cannot prove
the native observer's earlier cached app name; diagnostics now record that value.

The fresh package-only result from the existing Plex ownership probe now passes
through the existing Prime/Hotstar reader. A package alone supplies no media
identity: exclusive local metadata, exact identity, clock, ad and conflict guards
still apply. Normal Plex playback/terminal data, stale/future reports, unknown
packages and absent local proof cannot bypass those guards. Ordinary receiver
eligibility is unchanged. The grouped counterfactual reproduced the unsupported
package, and the corrected focused/full native and computer-tool checks passed.
The same-signer debuggable update is deployed with encrypted account files and
the Plex player process unchanged; the current Plex viewing passed two matching
Trakt checks after recovery. Live retained-receiver Prime/Hotstar acquisition
remains pending.

## Hotstar canonical CDN storage prefix

A live local session exposed canonical show/episode IDs behind the known
`/gsvod1/movies-prod-origin1/videos/` storage layout. The anchored URI parser
rejected that extra root before public identity lookup, producing a generic
identity hold despite a usable canonical path. The existing grouped path contract
reproduced the failure with a synthetic prefixed URI.

Only that known storage root is normalized before the existing anchored path
patterns. HTTPS origin, canonical ID slots, public show/episode proof, local labels
and runtime checks remain unchanged. Arbitrary, nested and encoded prefixes,
untrusted origins and asset/query substitutions stay rejected. Focused provider,
full native and computer-tool regressions passed. Live canonical acquisition
passed; the season-order correction below then confirmed the correct Trakt target.
Natural completion after these corrections passed history verification. Broader
canonical-path acquisition and transition variants remain pending.

## Hotstar conjunction spelling and season order

Live catalog verification found a provider title containing `&` at a different
Trakt episode number, where the canonical title used `and`. Dropping the ampersand
prevented exact title discovery and allowed the older numbered-slot fallback.
Shared name normalization now preserves the conjunction as `and`, and Hotstar
matching-policy version 3 rechecks older fallback mappings before caching them.

The grouped regressions reproduce the title and old-cache failure, require a
unique complete-season title, reject ambiguous equivalent names, and exercise the
existing two-sample live correction without a stop for the superseded target.
Focused Hotstar/order/anchor, full native and computer-tool checks passed. The
same-signer debuggable update preserved encrypted accounts and the active player
process. The live viewing was retargeted without queuing completion for the
superseded episode, and two fresh Trakt checks matched the corrected target.
Natural completion passed history verification on the corrected target. The next
legacy asset remained held when its canonical identity was unavailable; this is
separate from the canonical-path and numbering corrections.

## Hotstar Cast asset-binding verification

Rich Cast identity acquired an otherwise unresolved legacy episode and passed
authenticated Trakt Now Playing checks. A simultaneous local Hotstar session
published the same legacy asset, label and runtime. Playback resumed with the TV
remote and remained tracked, but rich Cast metadata was still available, so that
resume alone does not establish local-only fallback acquisition.

Current-source diagnostics now expose a binding confirmation and asset hash only
after the existing enrollment call saves or verifies the matching binding. No
stream URI, account payload, new polling or matching rule is added. Conflicting
or ambiguous local evidence clears stale confirmation fields. The grouped
counterfactual reproduced missing/stale diagnostics. Corrected focused/full native,
computer-tool, repository and APK checks passed. The same-signer debuggable update
preserved all encrypted account files and the streaming-player process. Its fresh
worker confirmed the saved binding for the previously unresolved asset, and the
TV-remote resume passed authenticated Trakt checks. A subsequent fresh worker
also recovered a learned asset during local-only playback with no active Cast
application and passed two matching Trakt checks. Full device restart and broader
asset variants remain separate live cases. The historical
`hotstar_identity` section records the last recovery attempt; current-source
binding confirmation reports enrollment independently.

The enrolled viewing subsequently completed with verified Trakt history, and its
successor acquired a canonical identity, confirmed its own asset binding and
passed two matching Now Playing checks. Rich receiver metadata remained available;
this does not establish a general cold legacy-asset solution.

A separate read-only signed-in website check found the current canonical episode
in Continue Watching. Its remaining time decreased and rendered progress advanced
across two refreshes while TV playback continued untouched. This verifies one
account-feed identity/progress source. The display was coarse; the later native
request and precise-clock verification are recorded below. No browser session was
exported to the TV and no browser video was started.

## Native Hotstar account fallback

Implemented: optional on-TV first-party sign-in, a separate encrypted provider
vault, a private metadata bridge and a background reader making one fixed Continue
Watching request. The reader runs no WebView and has no player/DRM/Trakt endpoint.
It is last in the resolver order: canonical receiver/URI identity, saved asset
bindings and guarded global Trakt matching retain priority. Working earlier paths
do not poll the account. Unknown local TV assets need three independently advancing
fresh account bookmarks, local clock/duration agreement, a unique canonical ID and
matching public provider metadata before durable asset enrollment. Ads, pauses,
ambiguous candidates, stale/future events and session/asset changes stay guarded.
Reads use a one-minute floor, bounded response/time limits and failure/rate-limit
backoff. Relinking and forgetting fence late reader credential updates.

Automated: isolated account request/parser/security families, focused Hotstar
acquisition/storage guards, the native regression and computer-tool checks passed.
The same-signer debuggable 0.5.16 update is deployed. All existing encrypted
account files and the active streaming-player process were preserved; native
tracking resumed on the same canonical target with authenticated Trakt readback.
The earlier identity path remains active and schedules no routine account read.

Live: on-TV sign-in captured the selected session. The initial metadata check
exposed a response-envelope/deeplink mismatch; the corrected native client reused
that encrypted session without another sign-in. One fixed request returned five
canonical episode bookmarks in about 38 KB and under half a second. Three distinct
publications advanced position and timestamp together, with the projected current
bookmark agreeing with the local player within one second on every sample.
The fixed relative deeplink and observed response/card shapes have isolated reader
regressions. Explicit debug-only setup checks supplied this metadata proof; the
working bound-asset path did not invoke the account fallback.

The first unbound successor exposed a startup profile-selection response and
omitted provider metadata context. The reader now preserves that encrypted
context, obtains it through at most one fixed metadata bootstrap when absent and
reads the direct Continue Watching slug GET afterward. At most two requests share
the read budget; ordinary polls use one. Selected household/profile headers and
refreshed cookie/header tokens stay together, and conflicting response profiles
are rejected. No profile-change request is made. Safe native diagnostics then
located a transport failure in Android's gzip decoder; the reader now requests
uncompressed metadata. The speculative cookie-token recovery path was removed
after diagnostics showed the saved values already agreed.
Fixed-request/parser/session regressions passed, and same-signer updates preserved
the streaming-player process and all encrypted accounts. Live cold acquisition
passed: three distinct advancing metadata publications enrolled an unknown legacy
asset, the public catalog independently confirmed its canonical identity and Trakt
accepted the correct episode start with authenticated Now Playing readback. No
Cast identity, another sign-in, manual mapping or player action was used. Normal
tracking then used the saved local binding and stopped scheduling account reads.
Two matching settled checks and a separate native Trakt readback confirmed the
new target, with no repair required.
The preceding bound-asset viewing also completed with verified history.

The provider's registered-device list increased from six to seven entries, adding
one Web Browser while the TV entry remained present. This confirms an additional
registered login, not a simultaneous video stream or the provider's stream-limit
behavior. No browser video was started. Existing encrypted accounts and the active
streaming-player process survived the updates.

Still pending: the newly account-enrolled viewing's completion/autoplay and restart
variants, plus account expiry/relink/rate-limit lifecycle. The selected cold
acquisition does not certify those paths. Native tracking and the read-only Mac
monitor remain running; development sent no player controls.

## Standby completion and Apple seek recovery

Prime and JioHotstar now have a bounded local terminal check during standby.
A recent, watched-qualified saved source must still match the unfinished canonical
viewing, duration and trusted progress. Two local stopped/removed-session samples
use that existing progress through the shared engine. A recent checkpoint can
restore this check after a worker restart even when the screen-off broadcast was
missed. The check runs at five-second intervals for at most one minute; ordinary
pauses, active playback, ads, competing players and expired/conflicting evidence
cannot mark watched. It adds no network polling or playback controls.

JioHotstar's already enrolled asset identity can survive the buffering route used
by a stopped local session. That route cannot enroll an unknown asset or count
buffering as progress. Source replay covers enrollment persistence without Cast,
restart, unknown-asset rejection and URI removal. A fresh local-only saved-position
resume using an independently enrolled asset passed two authenticated Trakt checks
after a real handoff from another app, without controls or manual mapping. This is
selected warm acquisition evidence; unknown assets, broader autoplay and an
end-to-standby viewing remain live verification work.

Apple seek recovery can corroborate the existing signed checkpoint with a fresh
device-local seek anchor, unchanged session/runtime and advancing local frames.
The normal two-sample confirmation updates the current position without clearing
Now Playing or waiting for the remote bookmark to move. Conflicting signed IDs,
changed cursors, stale anchors, real pauses and new sessions remain guarded.
This path uses the existing optional diagnostic grant; without that proof, the
120-second hold and ordinary signed-bookmark recovery still apply. No controls
are opened, no pause/resume is sent and account-read budgets are unchanged.
Fresh live forward/rewind and ordinary-pause checks on this correction remain
pending, as do broader cold acquisition, standalone end cards and account failures.
The full isolated native suite and computer-tool checks passed. These are
automated passes, separate from the fresh live cases above.
The same-signer debuggable update is deployed. Encrypted account files and the
active streaming-player process were preserved. Native tracking resumed without
controls, and an authenticated Trakt GET confirmed the current target. This is
update-recovery evidence, not a fresh provider-specific end/seek pass.

## Apple signed zero-start acquisition

A live start from the beginning exposed two conservative startup guards: the
original clock settled across an initial boundary, and the padding allowance
still assumed the previous 90% watched policy. A later original device state can
now reaffirm the same signed start origin after that boundary. It must still
agree with the current local clock and the unique fresh canonical account event.
Old anchors, shifted origins from real seeks, stale evidence and ambiguous targets
remain held. No identity comes from the user's reference title or prior show.

The padding upper bound now follows the shared 85% policy, capped at 900 seconds.
Progress still subtracts the entire possible padding plus clock tolerance; it
cannot count padding as content or raise the conservative progress estimate.
Grouped synthetic source replays reproduce the old acquisition failure, pass with
the correction, reject unsafe proof and check that minimum progress never exceeds
content across padding placement and clock jitter. The full isolated native and
computer checks passed.

The same-signer debuggable correction is deployed. Encrypted account files and the
active Apple player process were preserved. The native worker acquired the live
episode and Trakt accepted its start without opening controls or pause/resume.
Two matching Trakt Now Playing checks then passed without a repair. The subsequent
qualified completion passed history verification, followed by automatic acquisition
of a different show and two matching Now Playing checks. That following episode
also completed through an observed IDLE terminal with verified history after the
next same-signer update. This does not establish the standalone PAUSED end-screen
path or close the broader Apple lifecycle cases.

## Prime TV awaiting a Trakt catalog entry

Implemented and automated-tested: a locally playing numbered Prime episode can
retain its independently verified public GTI/season identity and trusted progress
without a Trakt ID. The shared engine applies the existing pause, seek, ad, resume
and 85%-plus-boundary rules. It emits no Trakt playback controls until a canonical
target exists. Qualified ends enter a durable per-viewing catalog queue.

The native owner retries one due item at a time, with increasing delays and a
bounded catalog request budget. Fresh provider identity and the normal canonical
resolver must agree before history is queued. Delivery uses the original watched
time and history-only writes, preserving current Now Playing, including an active
rewatch of the same target. Verified history acknowledgement removes the retained
completion; conflicts remain held for review. No manual mappings or fabricated
Trakt IDs are used.

Grouped isolated checks passed for missing-to-present catalog resolution,
restart/resume, real-end versus partial/pause/ad guards, shadow mode, rate limits,
provider conflicts, atomic rollback, duplicate prevention, interrupted writes and
original timestamps. The full native and computer-tool regressions passed. The
same-signer debuggable update is deployed; encrypted account files and the active
player process were unchanged, and current playback passed two matching Trakt
checks after update recovery. Live missing-catalog completion followed by later
delivery remains pending. This path currently covers Prime TV episodes only;
other providers and movies are separate work.

Live admission passed: an automatic transition history-verified the known prior
episode, then acquired the independently verified Prime successor without a
Trakt target and retained its advancing progress in `awaiting_catalog` state.
No successor playback action or fabricated target was emitted while unresolved.
When the real catalog entry became available during playback, normal retry
resolved it, preserved the retained progress and automatically started the correct
Trakt Now Playing entry. This does not yet verify a qualified unresolved end,
restart with that completion or later historical delivery.

A follow-up regression reproduced a long-held outbox item exhausting its readback
window before a newly submitted history entry became visible. Deferred history
submissions now atomically reserve the existing crash-recovery state and start a
fresh bounded acknowledgement window, retaining the original watched time.
Delayed-visibility and synthetic process-loss cases passed without a repeat POST;
the full native regression passed again. The same-signer correction is deployed
with accounts and the active player process unchanged; the current Prime viewing
passed two matching Trakt checks after recovery.

## Hotstar opaque assets and global matching

Implemented and deployed: two fresh observations of a different unbound playable
asset, numbered episode and runtime can finish a known watched-qualified local
viewing. This does not identify or start the unknown successor, raise progress or
add coverage. A live natural transition reproduced the missing completion; the
same-signer correction then delivered and history-verified the known prior item
without a manual mark. The unknown successor remained held.

The owner-approved episode fallback now requires a complete single-page global
Trakt search, one exact full episode-title plus season/episode candidate, and
canonical parent/episode verification. Accepted mappings are cached per normalized
asset hash, with a stable canonical episode key across renditions. No prior-show
guess or manual title mapping is used. Missing/truncated pagination, ambiguity,
conflicting metadata and search misses stay held. Provider duration drives progress;
Trakt runtime and release date do not veto this match. Movies are outside this path.

Automated grouped replays passed for unique cold matching/cache use, actual
source/engine pause/resume/terminal behavior, incomplete/ambiguous/conflicting
searches, unsafe cached proof, rendition changes and completed-viewing preservation
when canonical provider identity later becomes available. The full isolated native
suite and computer checks passed. Same-signer deployment preserved encrypted
accounts and the active player process; the native writer remains enabled/ready.

Live global acquisition remains unverified: observed canonical episode records
existed on Trakt but were absent from its search results. The fallback correctly stayed held;
a unique canonical record found using prior context is not independent current
identity proof. Search-index omissions remain an acquisition limitation, and an
unidentified episode cannot produce a completion. Broader autoplay and end-to-
standby checks remain pending. Personal details and receipts stay in ignored captures.

A user-shown-controls probe found seek-bar/control events but no show or episode
identity in Hotstar's captured accessibility tree/events. No persistent Hotstar UI
reader was added. A usable controls-based identity fallback is not established.

A later live handoff to another show supplying canonical Hotstar IDs passed on
the unchanged build: saved-position acquisition, watched-qualified completion
with a verified history receipt, and automatic successor tracking with two
matching Now Playing checks. This verifies the canonical local path and separates
the opaque-asset/search limitation from Trakt account or general delivery failures.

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

The typed completion outbox requires a resolved Trakt ID. Verified Prime TV
episodes can first retain qualified end evidence in the separate durable catalog
queue described above. Other unresolved provider items and movies stay held and
are retried while they remain the observed playback; historical unresolved
completion retention is not implemented for those paths. Known-ID completions
retain the existing durable outage/reconciliation behavior.

Recorded live cases include boot/Cast renewal, standby/resume, source handoffs,
qualified completion and recovery from bounded provider/API outages. These do not
certify every terminal state, account mode, device or interruption.

## Code review status

| ID | Area | Review result | Remaining work |
| --- | --- | --- | --- |
| CR-01 | JioHotstar identity | Reviewed; canonical/asset-binding and guarded global unique-episode matching regression-tested | Real rich-Cast enrollment/restart, cold unique-search acquisition and search-index omissions |
| CR-02 | Apple ownership/start/seek/resume | Reviewed; ownership release, optional records, Android-user anchors and signed standalone Watch Next terminal guards regression-tested | Hidden-controls end/start/handoff/seek/lifecycle cases listed above |
| CR-03 | Shared rewatch/resume | Reviewed; typed target/timeline and backward-reset guards tested | Real resumed rewatches across supported TV/movie paths |
| CR-04 | Trakt/auth/outbox | Reviewed; 401/429, bounded delivery batches, delayed submission windows, history-only routing and uncertain-history receipts tested; fresh on-TV authorization/UI passed | Real expiry/revocation, interrupted/ambiguous writes and revoked-account reconnection |
| CR-05 | Netflix ownership/recovery | Reviewed; advancing proof, freshness, typed movies and saved-position recovery tested | Broader lifecycle, season boundaries and simultaneous-profile/device discrimination |
| CR-06 | Plex | Reviewed; server binding, callback/socket disposal, GUID conflicts, outage checkpoint retention and safety polling tested | Real callback/outage/movie/lifecycle matrix |
| CR-07 | Sony LIV | Reviewed; bounded catalog cache, order anchors and ad guards tested | Cold large catalogs, other ad formats and standalone terminal/autoplay |
| CR-08 | Prime and shared HTTP/storage | Reviewed; GTI/edition/runtime, ad precedence, retry/storage boundaries tested | Real ad-supported/movie/outage/storage-interruption cases |
| CR-09 | Test maintenance | Every test file read in full; scenario overlap, registration, isolation, rewatch coverage, worker cleanup and fixture corrections reviewed and regression-tested | No outstanding file reads; refactor large runner sections only when a focused change needs it |
| PORT-01 | Other TVs / Android versions | Pending live verification | Permissions, background startup, WebView sign-in, receiver and lifecycle compatibility |
| PORT-02 | Other regions/locales | Pending live verification | Storefronts, catalogs, account feeds, title matching and playback behavior |

See [review notes](docs/code-review.md) for technical findings and
[testing](docs/testing.md) for reproduction and maintenance guidance.

## Remaining release work

- Live-verify Prime TV pending-catalog completion, restart and later history delivery.
  Extend admission to other providers/media only when an independently verified
  identity and a demonstrated missing-catalog case justify it.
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

- [v0.5.16 Technical Beta](https://github.com/nilshah80/trakt-sync/releases/tag/v0.5.16)
  publishes the current playback/identity/completion fixes and optional Hotstar
  account fallback, with a debuggable APK and SHA-256 checksum. The distribution
  signer matches v0.5.15, and runtime/resources match the tested local build.
  Packaging and publication leave the installed TV and its accounts untouched.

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
