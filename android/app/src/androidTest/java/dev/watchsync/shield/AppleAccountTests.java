package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic same-signature account event and device-clock correlation; no account requests. */
final class AppleAccountTests {
    static JSONObject metadata() throws Exception {
        return AppleTVTests.meta()
                .put("duration", 3577)
                .put("bookmark", 900)
                .put("content_bookmark", 854)
                .put("clock_offset", 46)
                .put("asset_duration", 3727)
                .put("engaged_at", 1000)
                .put("account_read_at", 1020)
                .put("account_event_bound", true)
                .put("reader_package", "dev.watchsync.shield");
    }

    static JSONObject local() throws Exception {
        return AppleTVTests.local(1020, 920, "PLAYING").put("duration", 3577);
    }

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple cold startup acquires from account proof with no Watch Next or UI",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    source.rows = new JSONArray();
                    check(
                            source.observeLocal(local(), new JSONArray().put(metadata()), null)
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Single snapshot bypassed confirmation");
                    JSONObject p =
                            source.observeLocal(
                                    local().put("time", 1025).put("position", 925),
                                    new JSONArray().put(metadata()),
                                    null);
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getDouble("position") == 879
                                    && p.getString("source")
                                            .equals(
                                                    "native_apple_tv_signed_account_and_mediasession"),
                            "Controls-free account startup failed");
                });
        r.test(
                "Apple account failure backoff is tied to a new reader result",
                () -> {
                    r.fresh();
                    AppleAccountBridge b = new AppleAccountBridge(r.getTargetContext(), r.db);
                    JSONObject d =
                            new JSONObject()
                                    .put("phase", "read_failed")
                                    .put("failure_reason", "network_read_failed")
                                    .put("updated_at_epoch_ms", 1000000);
                    b.acceptResult(d, 1000);
                    check(b.retryAt == 1060, "Initial network delay wrong");
                    b.acceptResult(d, 1030);
                    check(b.retryAt == 1060 && b.failures == 1, "Same failure extended backoff");
                    b.acceptResult(d.put("updated_at_epoch_ms", 1060000), 1060);
                    check(b.retryAt == 1180, "Repeated network failure did not back off");
                    b.acceptResult(
                            new JSONObject()
                                    .put("phase", "account_metadata")
                                    .put("updated_at_epoch_ms", 1080000),
                            1080);
                    check(b.retryAt == 0 && b.failures == 0, "Success did not clear backoff");
                });
        r.test(
                "Apple candidate validation uses bounded fast recovery then normal cadence",
                () -> {
                    r.fresh();
                    AppleAccountBridge b = new AppleAccountBridge(r.getTargetContext(), r.db);
                    b.beginRecovery(1000);
                    JSONObject d =
                            new JSONObject()
                                    .put("phase", "read_failed")
                                    .put("failure_reason", "event_asset_conflict")
                                    .put("updated_at_epoch_ms", 1000000);
                    b.acceptResult(d, 1000);
                    check(b.retryAt == 1020, "Validation disabled fast acquisition");
                    b.acceptResult(d, 1010);
                    check(b.retryAt == 1020, "Cached result slid acquisition deadline");
                    b.acceptResult(d.put("updated_at_epoch_ms", 1200000), 1200);
                    check(b.retryAt == 1260, "Validation remained in fast mode indefinitely");
                });
        r.test(
                "Apple saved session clears sign-in backoff",
                () -> {
                    r.fresh();
                    AppleAccountBridge b = new AppleAccountBridge(r.getTargetContext(), r.db);
                    b.acceptResult(
                            new JSONObject()
                                    .put("phase", "sign_in_required")
                                    .put("updated_at_epoch_ms", 1000000),
                            1000);
                    check(b.retryAt == 1900, "Sign-in backoff missing");
                    b.acceptResult(
                            new JSONObject()
                                    .put("phase", "session_saved")
                                    .put("updated_at_epoch_ms", 1010000),
                            1010);
                    check(b.retryAt == 0, "Fresh sign-in remained blocked");
                });
        r.test(
                "Native Trakt readback only exposes typed playback metadata",
                () -> {
                    JSONObject body =
                            new JSONObject()
                                    .put(
                                            "episode",
                                            new JSONObject()
                                                    .put("title", "Pilot")
                                                    .put("season", 1)
                                                    .put("number", 2)
                                                    .put("ids", new JSONObject().put("trakt", 12)))
                                    .put("show", new JSONObject().put("title", "Fixture Show"))
                                    .put("access_token", "private-value-never-log");
                    JSONObject d =
                            SyncService.watchingSummary(new Http.Reply(200, body.toString(), 60));
                    check(
                            d.getString("phase").equals("playing")
                                    && d.getLong("media_id") == 12
                                    && !d.toString().contains("private-value")
                                    && d.getBoolean("read_only"),
                            "Readback exposed response fields or wrong target");
                });
        r.test(
                "Native Trakt empty error and ambiguous readbacks never echo bodies",
                () -> {
                    check(
                            SyncService.watchingSummary(new Http.Reply(204, "", 60))
                                    .getString("phase")
                                    .equals("nothing_playing"),
                            "Empty readback incorrect");
                    JSONObject error =
                            SyncService.watchingSummary(
                                    new Http.Reply(401, "private-response-body", 60));
                    check(
                            error.getString("phase").equals("read_failed")
                                    && !error.toString().contains("private-response-body"),
                            "Error body exposed");
                    JSONObject both =
                            new JSONObject()
                                    .put(
                                            "episode",
                                            new JSONObject()
                                                    .put("ids", new JSONObject().put("trakt", 1)))
                                    .put(
                                            "movie",
                                            new JSONObject()
                                                    .put("ids", new JSONObject().put("trakt", 2)));
                    check(
                            SyncService.watchingSummary(new Http.Reply(200, both.toString(), 60))
                                    .getString("phase")
                                    .equals("invalid_metadata"),
                            "Ambiguous target accepted");
                });
        r.test(
                "Apple recovery has a fixed request and time budget",
                () -> {
                    r.fresh();
                    AppleAccountBridge b = new AppleAccountBridge(r.getTargetContext(), r.db);
                    b.beginRecovery(1000);
                    b.beginRecovery(1010);
                    check(
                            b.recoveryUntil == 1120 && b.interval(local(), 1010) == 20,
                            "Recovery deadline extended");
                    b.recoveryRequests = 6;
                    check(b.interval(local(), 1010) == 60, "Request cap ignored");
                    b.recoveryRequests = 0;
                    check(
                            b.interval(local(), 1120) == 60
                                    && b.interval(local().put("state", "PAUSED"), 1010) == 180,
                            "Timeout or paused cadence ignored");
                    b.recovered();
                    check(
                            b.interval(local(), 1010) == 60,
                            "Stable playback retained burst cadence");
                });
        r.test(
                "Apple uncertain seek suppresses Now Playing lease writes",
                () -> {
                    r.fresh();
                    JSONObject active =
                            new JSONObject()
                                    .put("state", "PLAYING")
                                    .put("last_action", "start")
                                    .put("last_seen", 1000)
                                    .put("duration", 1000)
                                    .put("position", 950)
                                    .put("apple_seek_identity_pending", true);
                    check(
                            !NowPlayingLease.eligible(active, "playing", true, 1000),
                            "Unverified Apple seek renewed lease");
                });
        r.test(
                "Apple unchanged event renews an already verified continuous long viewing",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata()),
                            now = local().put("time", 3000).put("position", 2900),
                            prior = local().put("time", 2995).put("position", 2895),
                            row = metadata().put("account_read_at", 3000);
                    check(
                            !AppleAccountBridge.clockAgrees(row, now)
                                    && AppleAccountBridge.continuesAccepted(p, prior, now, row),
                            "Continuous viewing required Apple to republish its event");
                    check(
                            !AppleAccountBridge.continuesAccepted(null, prior, now, row),
                            "Renewal bootstrapped an unverified episode");
                });
        r.test(
                "Apple renewal cannot cross a seek, restart or episode boundary",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata()),
                            prior = local().put("time", 2995).put("position", 2895),
                            now = local().put("time", 3000).put("position", 2900),
                            row = metadata().put("account_read_at", 3000);
                    check(
                            !AppleAccountBridge.continuesAccepted(
                                            p, prior, now.put("position", 2000), row)
                                    && !AppleAccountBridge.continuesAccepted(
                                            p,
                                            prior,
                                            now.put("position", 2900)
                                                    .put("session_id", "replacement"),
                                            row)
                                    && !AppleAccountBridge.continuesAccepted(
                                            p,
                                            prior,
                                            now.put("session_id", "synthetic-local-session")
                                                    .put("duration", 3600),
                                            row),
                            "Boundary accepted as continuity");
                });
        r.test(
                "Apple renewal needs fresh reads of the same canonical event",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata()),
                            now = local().put("time", 3000).put("position", 2900),
                            prior = local().put("time", 2995).put("position", 2895),
                            row = metadata().put("account_read_at", 3000);
                    check(
                            !AppleAccountBridge.continuesAccepted(
                                            p, prior, now, row.put("engaged_at", 1001))
                                    && !AppleAccountBridge.continuesAccepted(
                                            p,
                                            prior,
                                            now,
                                            row.put("engaged_at", 1000)
                                                    .put("account_read_at", 2800))
                                    && !AppleAccountBridge.continuesAccepted(
                                            p,
                                            prior,
                                            now,
                                            row.put("account_read_at", 3000)
                                                    .put("episode_id", AppleTVTests.OTHER)),
                            "Changed/stale account event renewed identity");
                });
        r.test(
                "Apple renewal preserves a known pause but rejects moving or unavailable proof",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata()),
                            prior =
                                    local().put("time", 2995)
                                            .put("position", 2900)
                                            .put("state", "PAUSED"),
                            now =
                                    local().put("time", 3000)
                                            .put("position", 2900)
                                            .put("state", "PAUSED"),
                            row = metadata().put("account_read_at", 3000);
                    check(
                            AppleAccountBridge.continuesAccepted(p, prior, now, row)
                                    && !AppleAccountBridge.continuesAccepted(
                                            p, prior, now.put("position", 2800), row)
                                    && !AppleAccountBridge.continuesAccepted(
                                            p,
                                            prior,
                                            now.put("position", 2900).put("state", "BUFFERING"),
                                            row),
                            "Pause continuity guard failed");
                });
        r.test(
                "Apple account event independently correlates with the live asset clock",
                () -> {
                    check(
                            AppleAccountBridge.clockAgrees(metadata(), local()),
                            "Coherent account event rejected");
                });
        r.test(
                "Apple account rows cannot use a wrong clock or runtime",
                () -> {
                    check(
                            !AppleAccountBridge.clockAgrees(
                                            metadata(), local().put("position", 930))
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata(), local().put("duration", 3600)),
                            "Conflicting clock/runtime accepted");
                });
        r.test(
                "Apple account read freshness cannot be manufactured by an old event",
                () -> {
                    check(
                            !AppleAccountBridge.clockAgrees(
                                            metadata().put("account_read_at", 800), local())
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata().put("account_read_at", 1023), local()),
                            "Stale/future read accepted");
                });
        r.test(
                "Apple account records require canonical identity and reader origin",
                () -> {
                    check(
                            !AppleAccountBridge.clockAgrees(
                                            metadata().put("episode_id", "bad"), local())
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata().put("reader_package", "other"), local())
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata().put("account_event_bound", false), local()),
                            "Unbound metadata accepted");
                });
        r.test(
                "Apple account cursor offsets must agree with both content and asset clocks",
                () -> {
                    check(
                            !AppleAccountBridge.clockAgrees(
                                            metadata().put("clock_offset", 45), local())
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata().put("asset_duration", 5000), local())
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata().put("content_bookmark", 4000), local()),
                            "Invalid content/asset clock accepted");
                });
        r.test(
                "Apple post-seek proof requires a new account event",
                () -> {
                    check(
                            !AppleAccountBridge.eligible(metadata(), local(), 1010)
                                    && AppleAccountBridge.eligible(
                                            metadata()
                                                    .put("engaged_at", 1015)
                                                    .put("bookmark", 915)
                                                    .put("content_bookmark", 869),
                                            local(),
                                            1010),
                            "Old event crossed seek boundary");
                });
        r.test(
                "Apple paused identity uses an actual stationary event",
                () -> {
                    check(
                            AppleAccountBridge.clockAgrees(
                                            metadata()
                                                    .put("bookmark", 920)
                                                    .put("content_bookmark", 874),
                                            local().put("state", "PAUSED"))
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata(), local().put("state", "PAUSED")),
                            "Paused record projected as playing");
                });
        r.test(
                "Apple account point uses content progress and preserves raw asset clock",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata());
                    check(
                            p.getDouble("position") == 874
                                    && p.getDouble("asset_position") == 920
                                    && p.getDouble("duration") == 3577
                                    && p.getString("source")
                                            .equals(
                                                    "native_apple_tv_signed_account_and_mediasession"),
                            "Content progress used asset offset or wrong runtime");
                });
        r.test(
                "Apple continuous account identity expires on a failed reader",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), metadata());
                    check(
                            AppleTVSource.mayRetain(
                                            p,
                                            local(),
                                            local().put("time", 1025).put("position", 925),
                                            new JSONArray())
                                    && !AppleTVSource.mayRetain(
                                            p,
                                            local().put("time", 1145).put("position", 1045),
                                            local().put("time", 1150).put("position", 1050),
                                            new JSONArray()),
                            "Expired account proof survived");
                });
        r.test(
                "Apple cached UI mapping cannot overwrite a fresh account proof",
                () -> {
                    JSONObject m = metadata(), p = local().put("apple_tv_metadata", m);
                    JSONObject mapping =
                            new JSONObject()
                                    .put("cast_title", "S2 E4 Test Episode")
                                    .put("apple_tv_metadata", ApplePlayerLabelTests.label());
                    AppleTVCatalog.enrichLabelPoint(p, mapping);
                    check(
                            p.getJSONObject("apple_tv_metadata").getDouble("account_read_at")
                                            == 1020
                                    && p.getJSONObject("apple_tv_metadata")
                                                    .getDouble("clock_offset")
                                            == 46,
                            "Cache overwrote live account timing");
                });
        r.test(
                "Apple loading and stopped states cannot bootstrap account identity",
                () -> {
                    check(
                            !AppleAccountBridge.clockAgrees(
                                            metadata(), local().put("state", "BUFFERING"))
                                    && !AppleAccountBridge.clockAgrees(
                                            metadata(), local().put("state", "IDLE")),
                            "Non-playing state bootstrapped");
                });
    }
}
