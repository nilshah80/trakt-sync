# Apple TV player-heading fallback

The integrated signed [account reader](streaming-accounts.md) is the primary
controls-free identity path. Local Watch Next records and passive player headings
are optional corroboration. They cannot manufacture identity when the account
or local clock contradicts them. Watch Sync never opens controls.

## Passive label access

The optional accessibility service reads non-editable Apple TV player headings
bound to a unique local MediaSession. It excludes editable/password nodes, takes
no screenshots, sends no controls/gestures/global actions and makes no network
requests. Android grants broad UI-reading capability; the implementation filters
the package and accepts only playback headings.

A structured season/episode heading must appear with the expected player labels
in two separated observations, bound to the same token/runtime. Traversal and
event-following are bounded. Pending observations expire and cannot cross an
unproved seek or replacement session. Once accepted, continuous playback can
retain parsed identity after controls naturally fade.

Parsed identity may join a matching canonical local record or use a stable
heading-derived provider key. Bounded catalog interpretations must produce exactly
one episode; ambiguity and conflicting numbering remain held. Arbitrary screen
text and notification contents are not retained by this reader.

## Startup, seek and end behavior

Startup capture can bind the actual local token before worker status appears.
Ordinary same-session seeks can retain Now Playing for at most 120 seconds while
trusted progress freezes; pause/stop, ads, identity conflict, a changed timeline
or timeout clears it. Repeated seeks cannot extend the deadline. Near-end resets
need fresh next-item proof rather than old labels.

The signed account path can recover without visible controls when its ownership,
identity and clock checks pass. Optional labels do not guarantee fully automatic
acquisition when all independent metadata is stale. Hidden-controls cold/new-show,
seek/restart, PAUSED end-screen, next-episode and movie lifecycle variants remain
live work in [STATUS.md](../STATUS.md).
