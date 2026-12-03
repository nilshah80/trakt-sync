# Prime episode identity

Prime uses the [shared episode matcher](episode-matching.md). A canonical local
GTI must resolve to a regular public episode with consistent show, season,
sequence and season membership. A season-label suffix is stripped only when it
agrees with independently parsed numbering.

A unique verified show and canonical numbering can resolve different published
episode titles. Trakt runtime and release dates are informational; provider
runtime drives progress. Conflicting identities/order and ambiguous results
remain held. No manual alias map or additional recurring search is required.

When Cast has no active application, one exclusive local Prime MediaSession can
supply the exact GTI and its published clock. Missing local runtime is filled by
the same exact public catalog record. Conflicting IDs, competing local players,
ads, nonseekable playback and clocks beyond that runtime remain held. The fallback
does not project an old update timestamp into additional watched progress.

TV controls and qualified handoff/completion cases have selected live passes;
standalone/seek-near-end variants, ads and broader catalogs remain in
[STATUS.md](../STATUS.md). Movie edition handling is described in
[Prime movies](prime-movies.md).
