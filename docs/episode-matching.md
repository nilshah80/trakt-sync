# Shared TV episode matching

All six TV adapters use shared episode matching after establishing that a regular
canonical provider episode belongs to the current playback. Movie matching is
separate and requires explicit movie classification/title/year evidence.

## Match order

1. Agreeing published external episode IDs, where available, with consistent
   canonical numbering. Contradictory overlapping IDs reject a match.
2. Exact episode title and numbering among uniquely matched show candidates.
3. Alternate-title fallback: independently verified provider identity, a unique
   exact show or established series binding, positive canonical season/episode
   numbers, and that same Trakt season/episode.

Release dates and Trakt runtime are informational. They do not veto qualified
canonical identity/numbering. Provider runtime must remain finite/positive and
agree with the appropriate playback feeds; it drives progress. Conflicting IDs,
unknown seasons, hidden/wrong numbering and ambiguous candidates remain held.
Trailers, extras and specials cannot obtain regular-TV identity from this fallback.

Mappings record provenance and reuse already-fetched metadata; no maintained title
map or additional recurring lookup is introduced. Provider/Trakt ordering errors
still need investigation rather than a guessed alias.

## Provider boundaries

Sony absolute-order recovery needs the current canonical public asset, a bounded
complete range, unique absolute numbering and multiple exact-title anchors that
bracket the target in one season. Bundle indexes do not supply a TV season.
Contradictory anchors, duplicate IDs or incomplete ranges reject proof.

Prime canonical season labels may end in an anchored `S2`, `S02` or `Season 2`.
That suffix is removed only when it agrees with independently parsed season
numbering. Embedded numbers and conflicting suffixes cannot change identity.

Isolated tests cover primary/fallback, ambiguity, chronology/runtime differences,
order anchors and rejected content. Live scope is in [STATUS.md](../STATUS.md).
