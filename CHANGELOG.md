# Changelog

Changes are grouped by user-visible behavior. App versions come from the Android
manifest; documentation and repository maintenance do not change the app version.

## Unreleased

No unreleased changes recorded.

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
