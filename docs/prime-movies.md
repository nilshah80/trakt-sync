# Prime Video movies

Prime movies use the same native engine, account authorization, outbox and Trakt
writer as TV episodes. No separate Prime password or movie writer is needed.

## Classification and matching

The source requires the exact local GTI and usable playback state/clock. The
public Prime page must classify that canonical target as a Movie, with an explicit
title, release year and finite positive runtime. Missing episode numbers alone
cannot turn an item into a movie.

Shared matching accepts one unique published title/original title/slug and year,
then verifies the full Trakt movie ID. Conflicting IDs, types or ambiguous results
hold tracking. Mappings are automatic and cached; there is no per-title mapping file.

## Alternate editions

When ordinary matching fails, the playing page may establish an explicit
**Original version** relationship in its variant carousel. Recommendations,
similar names and alternate-audio labels alone are insufficient. The linked page
must independently identify the same canonical movie/year and one unique Trakt
movie. Conflicting originals or unsupported schema remain held.

The mapping retains the playing GTI, label and edition runtime. The original
page proves identity only; its duration and Trakt's duration do not replace the
playing edition's timeline. This matters for edited/dubbed versions.

## Progress and delivery

Typed movie mappings/payloads/history keep numeric movie and episode IDs separate.
Pause/partial stop does not mark watched. At least 85% trusted provider progress
plus an observed end/item/app boundary qualifies completion, using the shared
uncertain-write/history reconciliation rules. Ads and contradictory clocks hold
progress and terminal acceptance.

First-time edition resolution uses bounded catalog requests; cached steady
playback adds no edition-discovery polling. Broader editions, ads, controls and
full movie completion/rewatch remain live work in [STATUS.md](../STATUS.md).
See [testing](testing.md) for synthetic resolver/engine coverage.
