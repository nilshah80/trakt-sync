package dev.watchsync.shield;

import org.json.JSONObject;

/** No live account/API/player access. */
final class NetflixHistoryProofTests {
    static JSONObject meta(double bookmark) throws Exception {
        return new JSONObject()
                .put("netflix_id", 12)
                .put("metadata_exact_episode_id", true)
                .put("season", 1)
                .put("episode", 6)
                .put("metadata_duration_raw", 2700)
                .put("metadata_bookmark_raw", bookmark)
                .put("account_activity_at", 1000000);
    }

    static void check(boolean b, String why) {
        SelfTestRunner.check(b, why);
    }

    static boolean sample(NetflixHistoryProof p, int seconds) throws Exception {
        return p.observe(
                meta(seconds),
                null,
                true,
                seconds,
                1000 + seconds,
                1000 + seconds,
                0,
                "",
                "local-token");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Netflix cold saved-position resume correlates activity within the local timeline",
                () -> {
                    NetflixHistoryProof proof = new NetflixHistoryProof();
                    for (int position = 1200; position <= 1320; position += 60) {
                        double now = 1000 + position;
                        boolean verified =
                                proof.observe(
                                        meta(position).put("account_activity_at", 1300000),
                                        null,
                                        true,
                                        position,
                                        now,
                                        now,
                                        0,
                                        "",
                                        "local-token");
                        check(
                                verified == (position == 1320),
                                "Saved-position resume was rejected or accepted without proof");
                    }
                });
        r.test(
                "Netflix cold resume rejects activity outside the local timeline",
                () -> {
                    for (double activity : new double[] {0, 879000, 3000000}) {
                        NetflixHistoryProof proof = new NetflixHistoryProof();
                        for (int position = 1200; position <= 1320; position += 60) {
                            double now = 1000 + position;
                            check(
                                    !proof.observe(
                                            meta(position).put("account_activity_at", activity),
                                            null,
                                            true,
                                            position,
                                            now,
                                            now,
                                            0,
                                            "",
                                            "local-token"),
                                    "Absent, pre-timeline or future activity identified playback");
                        }
                    }
                });
        r.test(
                "Netflix long-wait polling lets fresh advancing proof finish",
                () -> {
                    NetflixHistoryProof proof = new NetflixHistoryProof();
                    double readAt = 2000, lastRefresh = 2000;
                    JSONObject latest = meta(600);
                    boolean verified = false;
                    for (int elapsed = 0; elapsed <= 360; elapsed += 5) {
                        double now = 2000 + elapsed;
                        double interval =
                                NetflixRefreshPolicy.interval(
                                        false,
                                        true,
                                        1000 + elapsed,
                                        0,
                                        now,
                                        false,
                                        proof.clock.readAt);
                        if (now - lastRefresh >= interval) {
                            readAt = lastRefresh = now;
                            latest = meta(600 + elapsed);
                        }
                        verified =
                                proof.correlate(
                                        latest,
                                        true,
                                        600 + elapsed,
                                        now,
                                        readAt,
                                        1000,
                                        "local-token");
                        if (verified) break;
                    }
                    check(verified, "Polling outlived the proof window and starved acquisition");
                });
        r.test(
                "Netflix proof refresh remains bounded by freshness and playback",
                () -> {
                    for (double readAt : new double[] {0, 1904, 2001})
                        check(
                                NetflixRefreshPolicy.interval(
                                                false, true, 1000, 0, 2000, false, readAt)
                                        == 300,
                                "Absent, stale or future proof accelerated reads");
                    check(
                            NetflixRefreshPolicy.interval(false, false, 1000, 0, 2000, false, 1990)
                                    == 300,
                            "Paused proof accelerated reads");
                    check(
                            NetflixRefreshPolicy.interval(true, true, 1000, 0, 2000, false, 1990)
                                    == 60,
                            "Known playback budget changed");
                });
        r.test(
                "Netflix legacy proof survives aging duplicate snapshots between minute bookmarks",
                () -> {
                    NetflixHistoryProof proof = new NetflixHistoryProof();
                    for (int mark = 60; mark <= 180; mark += 60) {
                        double read = 1000 + mark, position = mark + 60;
                        boolean verified =
                                proof.observe(
                                        meta(mark),
                                        null,
                                        true,
                                        position,
                                        read,
                                        read,
                                        0,
                                        "",
                                        "local-token");
                        check(
                                verified == (mark == 180),
                                "Three advancing bookmarks were lost or accepted too early");
                        if (mark < 180) {
                            for (int age : new int[] {5, 20, 35, 50})
                                check(
                                        !proof.observe(
                                                meta(mark),
                                                null,
                                                true,
                                                position + age,
                                                read + age,
                                                read,
                                                0,
                                                "",
                                                "local-token"),
                                        "Repeated read became fresh proof");
                        }
                    }
                });
        r.test(
                "Netflix legacy distinct incoherent snapshots still reset advancing proof",
                () -> {
                    NetflixHistoryProof proof = new NetflixHistoryProof();
                    check(
                            !proof.observe(
                                    meta(60), null, true, 120, 1060, 1060, 0, "", "local-token"),
                            "Initial snapshot accepted");
                    check(
                            !proof.observe(
                                    meta(120), null, true, 180, 1120, 1120, 0, "", "local-token"),
                            "Only two snapshots accepted");
                    check(
                            !proof.observe(
                                    meta(120), null, true, 240, 1180, 1180, 0, "", "local-token"),
                            "New incoherent snapshot accepted");
                    check(
                            !proof.observe(
                                    meta(180), null, true, 240, 1185, 1185, 0, "", "local-token"),
                            "Incoherent sample did not reset proof");
                });
        r.test(
                "Netflix metadata bridge recognizes only the two approved activity routes",
                () -> {
                    check(
                            NetflixHistoryProof.supported(NetflixHistoryProof.PAGE)
                                    && NetflixHistoryProof.supported(NetflixHistoryProof.LEGACY)
                                    && !NetflixHistoryProof.supported("Netflix other account data")
                                    && !NetflixHistoryProof.supported(""),
                            "Unapproved account route accepted");
                });
        r.test(
                "Netflix legacy activity needs three advancing coherent bookmark snapshots",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(
                            !sample(p, 60) && !sample(p, 120) && sample(p, 180),
                            "Single activity/title guess accepted or real progress refused");
                });
        r.test(
                "Netflix legacy fresh HTTP reads with a frozen bookmark cannot identify playback",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    for (int t = 60; t <= 140; t += 20)
                        check(
                                !p.observe(
                                        meta(60),
                                        null,
                                        true,
                                        t,
                                        1000 + t,
                                        1000 + t,
                                        0,
                                        "",
                                        "local-token"),
                                "Fresh HTTP timestamps substituted for advancing bookmarks");
                });
        r.test(
                "Netflix legacy duplicate snapshots and token changes never accumulate proof",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(!sample(p, 60), "First frame accepted");
                    for (int i = 0; i < 4; i++)
                        check(
                                !p.observe(
                                        meta(60),
                                        null,
                                        true,
                                        60 + i,
                                        1060 + i,
                                        1060,
                                        0,
                                        "",
                                        "local-token"),
                                "One snapshot counted repeatedly");
                    check(
                            !p.observe(
                                    meta(120),
                                    null,
                                    true,
                                    120,
                                    1120,
                                    1120,
                                    0,
                                    "",
                                    "replacement-token"),
                            "Different player borrowed proof");
                });
        r.test(
                "Netflix legacy stale activity with an unrelated clock cannot identify the episode",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    for (int t = 60; t <= 180; t += 60)
                        check(
                                !p.observe(
                                        meta(t).put("account_activity_at", 1),
                                        null,
                                        true,
                                        t,
                                        5000 + t,
                                        5000 + t,
                                        0,
                                        "",
                                        "local-token"),
                                "Old account activity guessed current playback");
                });
        r.test(
                "Netflix legacy cold worker can correlate an older initial event to the live start"
                        + " origin",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(
                            !sample(p, 900) && !sample(p, 960) && sample(p, 1020),
                            "Known live origin was replaced by a ten-minute account-age veto");
                });
        r.test(
                "Netflix legacy proof rejects missing bookmarks hidden numbering and different"
                        + " clocks",
                () -> {
                    for (JSONObject m :
                            new JSONObject[] {
                                meta(-1),
                                meta(10).put("hidden_episode_numbers", true),
                                meta(10).put("metadata_exact_episode_id", false),
                                meta(10).put("season", 0),
                                meta(10).put("metadata_duration_raw", 0),
                                meta(500)
                            }) {
                        NetflixHistoryProof p = new NetflixHistoryProof();
                        check(
                                !p.observe(m, null, true, 10, 1010, 1010, 0, "", "local-token"),
                                "Invalid account metadata gained legacy proof");
                    }
                });
        r.test(
                "Netflix legacy paused stale future and pre-boundary reads cannot identify"
                        + " playback",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(
                            !p.observe(meta(60), null, false, 60, 1060, 1060, 0, "", "local-token")
                                    && !p.observe(
                                            meta(60),
                                            null,
                                            true,
                                            60,
                                            1060,
                                            900,
                                            0,
                                            "",
                                            "local-token")
                                    && !p.observe(
                                            meta(60),
                                            null,
                                            true,
                                            60,
                                            1060,
                                            1070,
                                            0,
                                            "",
                                            "local-token")
                                    && !p.observe(
                                            meta(60),
                                            null,
                                            true,
                                            60,
                                            1060,
                                            1060,
                                            1070,
                                            "",
                                            "local-token"),
                            "Unbound or stale snapshot accepted");
                });
        r.test(
                "Netflix legacy episode changes restart correlated proof",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(!sample(p, 60) && !sample(p, 120), "Too few samples accepted");
                    check(
                            !p.observe(
                                    meta(180).put("netflix_id", 13),
                                    null,
                                    true,
                                    180,
                                    1180,
                                    1180,
                                    0,
                                    "",
                                    "local-token"),
                            "New episode borrowed old bookmarks");
                });
        r.test(
                "Netflix legacy continuity of an already verified identity uses normal downstream"
                        + " freshness checks",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(
                            p.observe(
                                    meta(120),
                                    meta(60),
                                    true,
                                    120,
                                    1120,
                                    1120,
                                    0,
                                    "12",
                                    "local-token"),
                            "Verified playing identity reacquired three snapshots on every"
                                    + " refresh");
                });
        r.test(
                "Netflix legacy same-episode seek requires fresh correlated snapshots after the"
                        + " reset",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    check(
                            !p.observe(
                                            meta(600),
                                            null,
                                            true,
                                            600,
                                            3000,
                                            3000,
                                            2990,
                                            "12",
                                            "local-token")
                                    && !p.observe(
                                            meta(660),
                                            null,
                                            true,
                                            660,
                                            3060,
                                            3060,
                                            2990,
                                            "12",
                                            "local-token")
                                    && p.observe(
                                            meta(720),
                                            null,
                                            true,
                                            720,
                                            3120,
                                            3120,
                                            2990,
                                            "12",
                                            "local-token"),
                            "Known seek used stale activity as an identity guess or could not"
                                    + " recover");
                });
        r.test(
                "Netflix legacy new episode cannot reuse activity from before a local reset",
                () -> {
                    NetflixHistoryProof p = new NetflixHistoryProof();
                    for (int t = 60; t <= 180; t += 60)
                        check(
                                !p.observe(
                                        meta(t).put("netflix_id", 13),
                                        null,
                                        true,
                                        t,
                                        2000 + t,
                                        2000 + t,
                                        2000,
                                        "12",
                                        "local-token"),
                                "New episode borrowed earlier activity despite reset");
                });
    }
}
