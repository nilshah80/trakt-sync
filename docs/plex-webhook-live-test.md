# Plex webhooks and polling

Link an owned Plex server and allow Watch Sync to bind its authenticated session
to the selected TV. Plex Media Server must remain reachable. If the account has
Plex Pass, **Plex playback events → Enable or repair Plex webhooks** configures
keyed delivery to the TV; see [setup](setup.md).

## Observation contract

Real playback callbacks wake/reconcile authenticated server-session reads. They
do not independently supply completion authority. The receiver validates the
keyed endpoint and event identity, bounds request bodies and journals accepted
events. Account/server/player conflicts, stale events and duplicates cannot
silently transfer ownership.

Healthy playback retains a 60-second server safety poll. Unconfirmed delivery
uses the bounded polling fallback; acquisition/event reconciliation can temporarily
check faster. Rounded terminal clocks have a bounded reconciliation window.
Turning off webhooks does not turn off authenticated session observation.

## Verification

Real play/pause/resume callbacks, TV seeking, natural completion and automatic
next-episode tracking have passed selected live cases, including matching Trakt
readbacks and no premature watched writes. This is not certification of missing,
delayed or reordered callbacks, extended outages or every movie/lifecycle variant.
Those remain in [STATUS.md](../STATUS.md).

Use [read-only diagnostics](../README.md#use-watch-sync), review every exported
field and keep server addresses, account identifiers, callback URLs/keys and
viewing receipts private. Resource samples from one viewing do not certify a
long-run CPU/memory budget.
