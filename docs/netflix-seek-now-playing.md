# Netflix seek and transition recovery

Netflix identity combines signed exact account metadata and the local playback
clock. Legacy activity and movies require three distinct advancing correlated
bookmarks. Publication can take minutes; account metadata is not a device-specific
playback event stream.

## Bounded seek retention

A recent verified playing checkpoint may keep the same item in Trakt Now Playing
during a bounded same-session seek check. Trusted progress/coverage freeze and
completion is blocked until the new clock is verified. Repeated seeks cannot
extend the original deadline. A probable next-item reset needs new identity;
real pause/stop, another session/player, conflicting evidence or timeout clears
tracking. Trakt can also expire its own predicted Now Playing lease.

Successful proof refreshes progress through the shared start path. A private
checkpoint can preserve display continuity across a compatible worker restart
only within the existing clock/freshness bounds; it does not establish identity
or donate trusted progress by itself.

## Advancing proof and transitions

Repeated reads of one HTTP snapshot cannot count as new evidence or erase
previous proof merely through aging. Every distinct snapshot must pass clock,
session and typed-identity checks. Fresh correlated proof caps ordinary polling
backoff so the proof window cannot starve; error/rate-limit gates still apply.

When activity is stale, exact signed same-season successor metadata may establish
the next episode only after qualified prior progress, guarded prior identity,
three advancing publications and a fixed acquisition window. It cannot identify
an unrelated cold title from a hint. Confirmed boundaries can finalize the prior
qualified viewing before the new catalog resolves.

Selected seeks, resumes, movie/TV handoffs and repeated TV transitions have live
passes. Clean season changes, broader current-reader control/lifecycle modes,
concurrent profiles/devices and long outages remain in [STATUS.md](../STATUS.md).
See [testing](testing.md) for isolated proof/source/engine coverage.
