package dev.watchsync.shield;

import org.json.JSONObject;

/** Last-fallback selection and independent account/local identity proof. */
final class HotstarAccountTests {
    static final String HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String OTHER_HASH =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    static JSONObject point(double now, double position) throws Exception {
        return new JSONObject()
                .put("app", "JioHotstar")
                .put("state", "IDENTITY_HOLD")
                .put("reported_state", "PLAYING")
                .put("source", "native_hotstar_unresolved_local_asset")
                .put("hold_reason", "hotstar_asset_binding_required")
                .put("time", now)
                .put("session_id", "fixture-session")
                .put("duration", 2000)
                .put("position", position)
                .put("seek_available", true)
                .put("hotstar_asset_hash", HASH);
    }

    static JSONObject row(double now, double position) throws Exception {
        return new JSONObject()
                .put("episode_id", "87654321")
                .put("show_id", "12345678")
                .put("duration", 2000)
                .put("position", position)
                .put("event_at", now)
                .put("account_read_at", now);
    }

    static void check(boolean b, String message) {
        SelfTestRunner.check(b, message);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar account fallback requires a failed ordinary asset resolver",
                () -> {
                    double now = Store.now();
                    JSONObject p = point(now, 100);
                    check(
                            HotstarAccountBridge.eligible(p, HASH),
                            "Failed local asset is ineligible");
                    check(
                            !HotstarAccountBridge.eligible(p, ""),
                            "Account ran before ordinary lookup failed");
                    for (JSONObject bad :
                            new JSONObject[] {
                                point(now, 100).put("app", "Prime Video"),
                                point(now, 100).put("state", "PLAYING"),
                                point(now, 100).put("reported_state", "PAUSED"),
                                point(now, 100).put("ad_break", true),
                                point(now, 100).put("seek_available", false),
                                point(now, 100).put("hotstar_asset_hash", OTHER_HASH),
                                point(now, 100).put("hold_reason", "different_hold")
                            })
                        check(
                                !HotstarAccountBridge.eligible(bad, HASH),
                                "Earlier owner/identity guard bypassed");
                });
        r.test(
                "Hotstar account acquisition needs three distinct advancing correlated bookmarks",
                () -> {
                    HotstarAccountBridge.Proof proof = new HotstarAccountBridge.Proof();
                    check(
                            !proof.offer(row(1000, 100), point(1000, 100), "generation"),
                            "One read acquired identity");
                    for (int i = 0; i < 4; i++)
                        check(
                                !proof.offer(
                                        row(1000, 100),
                                        point(1000 + i * 5, 100 + i * 5),
                                        "generation"),
                                "Replayed event became new proof");
                    check(
                            !proof.offer(row(1060, 160), point(1060, 160), "generation"),
                            "Two reads acquired identity");
                    check(
                            proof.offer(row(1120, 220), point(1120, 220), "generation"),
                            "Coherent third read was rejected");
                });
        r.test(
                "Hotstar account proof resets across seek session asset profile and stale clocks",
                () -> {
                    for (JSONObject bad :
                            new JSONObject[] {
                                row(1060, 400),
                                row(900, 0),
                                row(1300, 160),
                                row(1060, 160).put("duration", 2100),
                                row(1060, 160).put("account_read_at", 800)
                            }) {
                        HotstarAccountBridge.Proof proof = new HotstarAccountBridge.Proof();
                        proof.offer(row(1000, 100), point(1000, 100), "generation");
                        check(
                                !proof.offer(bad, point(1060, 160), "generation")
                                        && proof.count == 0,
                                "Conflicting clock kept proof");
                    }
                    for (String boundary : new String[] {"session", "asset", "account"}) {
                        HotstarAccountBridge.Proof proof = new HotstarAccountBridge.Proof();
                        proof.offer(row(1000, 100), point(1000, 100), "generation");
                        proof.offer(row(1060, 160), point(1060, 160), "generation");
                        JSONObject p = point(1120, 220);
                        if (boundary.equals("session")) p.put("session_id", "other");
                        if (boundary.equals("asset")) p.put("hotstar_asset_hash", OTHER_HASH);
                        check(
                                !proof.offer(
                                                row(1120, 220),
                                                p,
                                                boundary.equals("account") ? "other" : "generation")
                                        && proof.count == 1,
                                "Boundary inherited prior proof");
                    }
                });
        r.test(
                "Hotstar verified account identity enrolls the existing durable local binding",
                () -> {
                    r.fresh();
                    HotstarIdentity identity =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("No repeated lookup");
                                    });
                    JSONObject supplied = HotstarIdentityTests.supplied(14, 1000, 30);
                    check(
                            identity.bindAccount(
                                    HotstarIdentityTests.ASSET14,
                                    HotstarIdentityTests.TITLE14,
                                    supplied,
                                    HotstarIdentityTests.metadata(14)),
                            "Account identity did not bind");
                    HotstarIdentity restarted =
                            new HotstarIdentity(
                                    r.db,
                                    id -> {
                                        throw new AssertionError("No Cast or account lookup");
                                    });
                    JSONObject recovered =
                            restarted.recover(
                                    HotstarIdentityTests.ASSET14,
                                    HotstarIdentityTests.TITLE14,
                                    HotstarIdentityTests.cast(14, 1060, 90));
                    check(
                            recovered != null
                                    && recovered
                                            .getString("episode_id")
                                            .equals(HotstarIdentityTests.E14),
                            "Saved account binding lost");
                    check(
                            restarted.recover(
                                            HotstarIdentityTests.ASSET13,
                                            HotstarIdentityTests.TITLE14,
                                            HotstarIdentityTests.cast(14, 1065, 95))
                                    == null,
                            "Binding spread to a different asset");
                });
    }
}
