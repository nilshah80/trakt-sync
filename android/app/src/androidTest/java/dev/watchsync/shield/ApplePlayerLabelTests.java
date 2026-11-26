package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

final class ApplePlayerLabelTests {
    static JSONObject label() throws Exception {
        return ApplePlayerLabel.parse("S1, E1 · Lazarus, Come Forth!, Nocturne")
                .put("player_label_verified", true)
                .put("origin_package", AppleTVSource.PACKAGE)
                .put("label_observations", 2)
                .put("duration", 3746);
    }

    static JSONObject local() throws Exception {
        return new JSONObject()
                .put("app", "Apple TV")
                .put("time", 1100)
                .put("state", "PLAYING")
                .put("position", 900)
                .put("duration", 3746)
                .put("session_id", "apple-test");
    }

    static JSONObject observation() throws Exception {
        return new JSONObject()
                .put("at", 1099.5)
                .put("first_at", 1098)
                .put("duration", 3746)
                .put("session_id", "apple-test")
                .put("metadata", label());
    }

    static JSONObject canonical() throws Exception {
        return new JSONObject(label().toString())
                .put("episode_id", "umc.cmc.aaaaaaaaaaaa")
                .put("series_id", "umc.cmc.bbbbbbbbbbbb")
                .put("bookmark", 1200)
                .put("engaged_at", 1050);
    }

    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple startup capture binds before tracking status exists",
                () -> {
                    ApplePlayerLabel.Buffer b = new ApplePlayerLabel.Buffer();
                    Object token = new Object();
                    b.offer(label(), token, 0, 1098);
                    b.offer(label(), token, 0, 1099.5);
                    JSONObject o = b.bind(token, local());
                    check(
                            ApplePlayerLabel.fresh(o, local(), 0),
                            "Startup depended on worker status or early runtime");
                });
        r.test(
                "Apple startup heading survives fading only briefly",
                () -> {
                    ApplePlayerLabel.Buffer b = new ApplePlayerLabel.Buffer();
                    Object token = new Object();
                    b.offer(label(), token, 3746, 1098);
                    b.offer(label(), token, 3746, 1099.5);
                    check(
                            b.bind(token, local().put("time", 1110)) != null
                                    && b.bind(token, local().put("time", 1120)) == null,
                            "Faded heading expired early or survived timeout");
                });
        r.test(
                "Apple captured heading cannot transfer to a different actual token",
                () -> {
                    ApplePlayerLabel.Buffer b = new ApplePlayerLabel.Buffer();
                    Object token = new Object();
                    b.offer(label(), token, 3746, 1098);
                    b.offer(label(), token, 3746, 1099.5);
                    check(
                            b.bind(new Object(), local()) == null
                                    && b.bind(token, local().put("duration", 3800)) == null,
                            "Different session/runtime inherited heading");
                });
        r.test(
                "Apple startup token binding survives Android parcel reconstruction",
                () -> {
                    android.media.session.MediaSession session =
                            new android.media.session.MediaSession(
                                    r.getTargetContext(), "inactive-apple-heading-token");
                    android.os.Parcel parcel = android.os.Parcel.obtain();
                    try {
                        android.media.session.MediaSession.Token token = session.getSessionToken();
                        ApplePlayerLabel.Buffer b = new ApplePlayerLabel.Buffer();
                        b.offer(label(), token, 3746, 1098);
                        b.offer(label(), token, 3746, 1099.5);
                        token.writeToParcel(parcel, 0);
                        parcel.setDataPosition(0);
                        check(
                                b.bind(
                                                android.media.session.MediaSession.Token.CREATOR
                                                        .createFromParcel(parcel),
                                                local())
                                        != null,
                                "Equivalent live token lost heading proof");
                    } finally {
                        parcel.recycle();
                        session.release();
                    }
                });
        r.test(
                "Apple single frame and changed heading require confirmation",
                () -> {
                    ApplePlayerLabel.Buffer b = new ApplePlayerLabel.Buffer();
                    Object token = new Object();
                    b.offer(label(), token, 3746, 1098);
                    check(b.bind(token, local()) == null, "Single frame established identity");
                    b.offer(
                            label().put("player_heading", "S1, E2 · Next, Nocturne"),
                            token,
                            3746,
                            1099.5);
                    check(b.bind(token, local()) == null, "Changed heading inherited samples");
                });
        r.test(
                "Apple pre-seek first heading frame cannot be rebound",
                () -> {
                    check(
                            !ApplePlayerLabel.fresh(
                                    observation().put("at", 1100).put("first_at", 1098),
                                    local(),
                                    1099.5),
                            "Old sequence crossed seek boundary");
                });
        r.test(
                "Apple UI-only identity publishes without a bookmark timestamp",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    source.report("verified_local_episode", local(), label());
                    JSONObject status = r.db.get("apple_tv_status");
                    check(
                            status.getString("phase").equals("verified_local_episode")
                                    && !status.has("bookmark_age_seconds")
                                    && status.getDouble("duration") == 3746,
                            "UI-only status required an absent bookmark");
                });
        r.test(
                "Apple canonical status keeps a real bookmark age",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    source.report("verified_local_episode", local(), canonical());
                    JSONObject status = r.db.get("apple_tv_status");
                    check(
                            Double.isFinite(status.getDouble("bookmark_age_seconds"))
                                    && status.getString("episode_id")
                                            .equals("umc.cmc.aaaaaaaaaaaa"),
                            "Canonical diagnostic lost real bookmark age");
                });
        r.test(
                "Apple explicit player heading parses episode punctuation",
                () -> {
                    JSONObject m = label();
                    check(
                            m.getString("series_name").equals("Nocturne")
                                    && m.getString("episode_name").equals("Lazarus, Come Forth!")
                                    && m.getInt("season") == 1
                                    && m.getInt("episode") == 1,
                            "Player heading parse failed");
                });
        r.test(
                "Apple bare titles and unnumbered labels cannot bootstrap",
                () -> {
                    check(
                            ApplePlayerLabel.parse("Nocturne") == null
                                    && ApplePlayerLabel.parse("S0, E1 · Pilot, Example") == null
                                    && ApplePlayerLabel.parse("S1, E0 · Pilot, Example") == null
                                    && ApplePlayerLabel.parse("S1, E1 · Nocturne") == null,
                            "Weak label accepted");
                });
        r.test(
                "Apple UI proof needs two separated observations",
                () -> {
                    JSONObject o = observation();
                    check(
                            ApplePlayerLabel.fresh(o, local(), 1090),
                            "Fresh explicit label rejected");
                    o.put("first_at", 1099.4);
                    check(!ApplePlayerLabel.fresh(o, local(), 1090), "One frame accepted");
                });
        r.test(
                "Apple stale or future UI proof is rejected",
                () -> {
                    check(
                            !ApplePlayerLabel.fresh(
                                            observation().put("at", 1070).put("first_at", 1068),
                                            local(),
                                            0)
                                    && !ApplePlayerLabel.fresh(
                                            observation().put("at", 1103), local(), 0),
                            "Stale/future heading accepted");
                });
        r.test(
                "Apple UI proof is bound to session and duration",
                () -> {
                    check(
                            !ApplePlayerLabel.fresh(
                                            observation(), local().put("session_id", "other"), 0)
                                    && !ApplePlayerLabel.fresh(
                                            observation(), local().put("duration", 3800), 0),
                            "Different player accepted");
                });
        r.test(
                "Apple label before a seek cannot establish the new clock",
                () -> {
                    check(
                            !ApplePlayerLabel.fresh(observation(), local(), 1101),
                            "Pre-boundary heading reused");
                });
        r.test(
                "Apple buffering cannot bootstrap from a UI heading",
                () -> {
                    check(
                            !ApplePlayerLabel.fresh(
                                    observation(), local().put("state", "BUFFERING"), 0),
                            "Buffering label accepted");
                });
        r.test(
                "Apple labels from another package are rejected",
                () -> {
                    JSONObject o = observation();
                    o.getJSONObject("metadata").put("origin_package", "com.other");
                    check(!ApplePlayerLabel.fresh(o, local(), 0), "Other package accepted");
                });
        r.test(
                "Apple UI proof cannot be created by a single sample flag",
                () -> {
                    JSONObject o = observation();
                    o.getJSONObject("metadata").put("label_observations", 1);
                    check(!ApplePlayerLabel.fresh(o, local(), 0), "Unconfirmed heading accepted");
                });
        r.test(
                "Apple header mismatch cannot inherit verified fields",
                () -> {
                    JSONObject m = label().put("episode", 2);
                    check(!ApplePlayerLabel.verifiedMetadata(m), "Changed numbering accepted");
                });
        r.test(
                "Apple UI heading joins canonical local IDs despite a stale bookmark",
                () -> {
                    JSONObject meta =
                            ApplePlayerLabel.metadata(
                                    observation(), new JSONArray().put(canonical()), 3746);
                    check(
                            meta.getString("episode_id").equals("umc.cmc.aaaaaaaaaaaa")
                                    && ApplePlayerLabel.verifiedMetadata(meta)
                                    && !AppleTVSource.clockAgrees(canonical(), local()),
                            "Canonical heading join lost proof");
                });
        r.test(
                "Apple live heading can identify a first show before Watch Next publishes",
                () -> {
                    JSONObject meta =
                            ApplePlayerLabel.metadata(observation(), new JSONArray(), 3746);
                    check(
                            ApplePlayerLabel.verifiedMetadata(meta)
                                    && !meta.has("episode_id")
                                    && ApplePlayerLabel.key(meta).startsWith("apple_tv:label:"),
                            "Missing record prevented explicit heading");
                });
        r.test(
                "Apple comma interpretations require catalog disambiguation",
                () -> {
                    JSONArray candidates = ApplePlayerLabel.variants(label());
                    check(
                            candidates.length() == 2
                                    && ApplePlayerLabel.key(candidates.getJSONObject(0))
                                            .equals(
                                                    ApplePlayerLabel.key(
                                                            candidates.getJSONObject(1))),
                            "Heading variants changed identity key");
                });
        r.test(
                "Apple excessive heading ambiguity fails closed",
                () -> {
                    JSONObject m =
                            ApplePlayerLabel.parse("S1, E1 · A, B, C, D, E, Show")
                                    .put("player_label_verified", true)
                                    .put("origin_package", AppleTVSource.PACKAGE)
                                    .put("label_observations", 2);
                    check(
                            ApplePlayerLabel.variants(m).length() == 0,
                            "Unbounded catalog candidates");
                });
        r.test(
                "Apple UI-only metadata still needs exact Trakt episode title",
                () -> {
                    JSONObject e =
                            new JSONObject()
                                    .put("season", 1)
                                    .put("number", 1)
                                    .put("title", "Lazarus, Come Forth!")
                                    .put("ids", new JSONObject().put("trakt", 1));
                    check(
                            (!AppleTVCatalog.matchMethod(label(), e, false).isEmpty())
                                    && !(!AppleTVCatalog.matchMethod(
                                                    label(),
                                                    new JSONObject(e.toString())
                                                            .put("title", "Another"),
                                                    false)
                                            .isEmpty()),
                            "UI bypassed exact match");
                });
        r.test(
                "Apple trusted label retains identity when controls fade",
                () -> {
                    JSONObject m = label(), p = local().put("apple_tv_metadata", m);
                    check(
                            AppleTVSource.mayRetain(
                                    p,
                                    local(),
                                    local().put("time", 1105).put("position", 905),
                                    new JSONArray()),
                            "Controls fading lost accepted identity");
                });
        r.test(
                "Apple label identity cannot survive an unproved seek",
                () -> {
                    JSONObject p = local().put("apple_tv_metadata", label());
                    check(
                            !AppleTVSource.mayRetain(
                                    p,
                                    local(),
                                    local().put("time", 1105).put("position", 500),
                                    new JSONArray()),
                            "Seek retained unproved progress");
                });
        r.test(
                "Apple later Watch Next IDs preserve a label provider identity",
                () -> {
                    r.fresh();
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = source.point(local(), label());
                    source.programme = p;
                    JSONObject next =
                            source.point(
                                    local().put("time", 1105).put("position", 905), canonical());
                    check(
                            p.getString("provider_id").equals(next.getString("provider_id")),
                            "Metadata enrichment caused a false item switch");
                });
        r.test(
                "Apple cached label mapping survives canonical record enrichment",
                () -> {
                    r.fresh();
                    String key = ApplePlayerLabel.key(label());
                    JSONObject m =
                            new JSONObject()
                                    .put("provider_id", key)
                                    .put("apple_tv_metadata", label())
                                    .put("show", "Nocturne")
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("episode_name", "Lazarus, Come Forth!")
                                    .put("cast_title", "S1 E1 Lazarus, Come Forth!")
                                    .put("duration", 3746)
                                    .put("trakt_episode_id", 1);
                    r.db.mapping(m);
                    JSONObject canonical = canonical();
                    canonical.remove("player_label_verified");
                    canonical.remove("origin_package");
                    canonical.remove("label_observations");
                    canonical.remove("player_heading");
                    JSONObject p =
                            local().put("provider_id", key)
                                    .put("title", m.getString("cast_title"))
                                    .put("apple_tv_metadata", canonical);
                    check(
                            new AppleTVCatalog(r.db, new Http(null))
                                    .resolve(p)
                                    .getString("provider_id")
                                    .equals(key),
                            "Canonical IDs split the cached viewing");
                });
    }
}
