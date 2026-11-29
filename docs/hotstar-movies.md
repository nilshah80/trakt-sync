# JioHotstar movies

Movies use the existing native Trakt writer and shared viewing state; no separate
Hotstar sign-in, movie worker or maintained title map is required.

## Identity and progress

A canonical content ID, title, finite runtime and usable playback state must be
bound to the active local playback. The public catalog must explicitly classify
that exact ID as a Movie, with a release year. Missing TV numbering alone is not
movie classification. A legacy asset without canonical proof or an independently
learned binding remains held.

Shared movie matching requires a unique published title/original title/slug and
year plus matching full Trakt movie ID. Conflicting/ambiguous metadata is rejected.
Trakt runtime is informational. The public runtime must agree with live Cast;
the actual fractional source duration drives progress.

## Ads and completion

Ads/nonseekable signals and contradictory clocks hold progress. Typed movie
payloads/history are separate from episodes. Completion needs at least 85%
trusted provider progress plus an observed end/item/app boundary. Pauses and
partial stops retain unfinished state without a watched write. Observed coverage
is diagnostic, including when playback resumes after another device.

Selected resume/Now Playing and FINISHED completion cases passed live. Broader
movie controls, rewatch, lifecycle, legacy assets and lost-terminal/outage cases
remain in [STATUS.md](../STATUS.md). Premium ad-free playback does not certify all
ad formats. See [testing](testing.md) for isolated source/catalog/engine coverage.
