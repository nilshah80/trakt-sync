package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic Netflix movie identity, clocks, catalog and shared delivery; no live APIs. */
final class NetflixMovieTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject meta(double bookmark) throws Exception {
        return new JSONObject()
                .put("content_type", "movie")
                .put("metadata_exact_movie_id", true)
                .put("netflix_id", 12)
                .put("title", "Test Movie")
                .put("year", 2026)
                .put("metadata_duration_raw", 7200)
                .put("metadata_bookmark_raw", bookmark)
                .put("account_activity_at", 1000000);
    }

    static JSONObject point(double time, double position, String state) throws Exception {
        return new JSONObject()
                .put("app", "Netflix")
                .put("media_type", "movie")
                .put("provider_id", "netflix:12")
                .put("title", "Test Movie")
                .put("year", 2026)
                .put("source", "native_netflix_mediasession_and_signed_account_metadata")
                .put("netflix_metadata", meta(position).put("legacy_progress_correlated", true))
                .put("duration", 7200)
                .put("position", position)
                .put("time", time)
                .put("state", state)
                .put("session_id", "local-token")
                .put("speed", 1)
                .put("idle_reason", "LOCAL_STATE_1");
    }

    static JSONObject movie(long id) throws Exception {
        return new JSONObject()
                .put("title", "Test Movie")
                .put("year", 2026)
                .put("runtime", 100)
                .put("ids", new JSONObject().put("trakt", id));
    }

    static JSONObject mapping(SelfTestRunner r) throws Exception {
        return new NetflixMovieCatalog(
                        r.db,
                        (String path) ->
                                new Http.Reply(
                                        200,
                                        path.startsWith("/search/")
                                                ? new JSONArray()
                                                        .put(
                                                                new JSONObject()
                                                                        .put("movie", movie(1)))
                                                        .toString()
                                                : movie(1).toString(),
                                        60))
                .resolve(point(Store.now(), 1000, "PLAYING"));
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Netflix movie requires three distinct local-correlated publications",
                () -> {
                    NetflixHistoryProof proof = new NetflixHistoryProof();
                    for (int t = 60; t <= 180; t += 60) {
                        check(
                                proof.observe(
                                                meta(t),
                                                null,
                                                true,
                                                t,
                                                1000 + t,
                                                1000 + t,
                                                0,
                                                "",
                                                "local-token")
                                        == (t == 180),
                                "Movie acquired early or failed advancing proof");
                    }
                    proof = new NetflixHistoryProof();
                    for (int t = 60; t <= 180; t += 60)
                        check(
                                !proof.observe(
                                        meta(60),
                                        null,
                                        true,
                                        t,
                                        1000 + t,
                                        1000 + t,
                                        0,
                                        "",
                                        "local-token"),
                                "Frozen account movie acquired");
                });
        r.test(
                "Netflix movie canonical conflicts cannot share clock proof",
                () -> {
                    for (JSONObject conflict :
                            new JSONObject[] {
                                meta(120).put("year", 2025),
                                meta(120).put("title", "Another Movie"),
                                NetflixHistoryProofTests.meta(120)
                            }) {
                        NetflixHistoryProof proof = new NetflixHistoryProof();
                        proof.correlate(meta(60), true, 60, 1060, 1060, 1000, "local-token");
                        check(
                                !proof.correlate(
                                        conflict, true, 120, 1120, 1120, 1000, "local-token"),
                                "Conflicting metadata completed proof");
                        check(
                                !proof.correlate(
                                        meta(180), true, 180, 1180, 1180, 1000, "local-token"),
                                "Conflicting identity donated an advancing interval");
                    }
                });
        r.test(
                "Netflix movie rejects missing mixed and unbounded metadata",
                () -> {
                    for (JSONObject bad :
                            new JSONObject[] {
                                meta(60).put("metadata_exact_movie_id", false),
                                meta(60).put("metadata_exact_episode_id", true),
                                meta(60).put("content_type", "trailer"),
                                meta(60).put("season", 1),
                                meta(60).put("episode", 1),
                                meta(60).put("title", ""),
                                meta(60).put("year", 0),
                                meta(60).put("netflix_id", 0),
                                meta(60).put("metadata_duration_raw", -1),
                                meta(60).put("metadata_duration_raw", 86401)
                            }) {
                        check(
                                !NetflixSource.movieIdentity(bad)
                                        && !NetflixSource.episodeIdentity(bad),
                                "Malformed movie became an episode/movie");
                    }
                    check(
                            !NetflixSource.coherent(meta(-1), 60, 1060, 1060, 0, "")
                                    && !NetflixSource.coherent(meta(60), 60, 1200, 1060, 0, "")
                                    && !NetflixSource.coherent(meta(60), 60, 1060, 1070, 0, ""),
                            "Missing stale or future movie clock acquired");
                });
        r.test(
                "Netflix movie seek and worker resume reuse bounded clock validation",
                () -> {
                    for (int position : new int[] {500, 1500}) {
                        NetflixSeekProof proof = new NetflixSeekProof();
                        for (int elapsed = 10; elapsed <= 130; elapsed += 60) {
                            double at = 2000 + elapsed, pos = position + elapsed;
                            check(
                                    proof.observe(meta(pos), pos, at, at, 2000, "12", "local-token")
                                            == (elapsed == 130),
                                    "Movie seek did not require three correlated reads");
                        }
                    }
                    JSONObject checkpoint = point(2000, 1000, "PLAYING");
                    check(
                            NetflixSeekRetention.restartContinuous(checkpoint, 1005, 2005, true)
                                    && NetflixSeekRetention.sameEpisodeSeek(
                                            checkpoint, "netflix:12", "local-token", 2005)
                                    && !NetflixSeekRetention.sameEpisodeSeek(
                                            checkpoint, "netflix:13", "local-token", 2005),
                            "Movie restart/seek borrowed a different item");
                });
        r.test(
                "Netflix movie catalog is uniquely typed and provider runtime stays authoritative",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    check(
                            "movie".equals(MediaTarget.mapping(m).type)
                                    && m.getLong("trakt_movie_id") == 1
                                    && !m.has("trakt_episode_id")
                                    && NetflixMovieCatalog.verify(m).getLong("netflix_id") == 12
                                    && m.getDouble("duration") == 7200
                                    && r.db.get("trakt_runtime:movie:1").getDouble("seconds")
                                            == 6000,
                            "Movie used an episode target or Trakt runtime veto");
                    JSONObject reused =
                            new NetflixMovieCatalog(
                                            r.db,
                                            (String path) -> {
                                                throw new AssertionError(
                                                        "Matching movie cache made a network"
                                                            + " request");
                                            })
                                    .resolve(point(Store.now(), 1200, "PLAYING"));
                    check(reused.getLong("trakt_movie_id") == 1, "Movie cache changed target");
                });
        r.test(
                "Netflix movie catalog rejects ambiguity and conflicting saved identities",
                () -> {
                    r.fresh();
                    NetflixMovieCatalog catalog =
                            new NetflixMovieCatalog(
                                    r.db,
                                    (String path) ->
                                            new Http.Reply(
                                                    200,
                                                    new JSONArray()
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("movie", movie(1)))
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("movie", movie(2)))
                                                            .toString(),
                                                    60));
                    check(
                            catalog.resolve(point(Store.now(), 100, "PLAYING")) == null,
                            "Ambiguous movie catalog selected an arbitrary target");
                    JSONObject m = mapping(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(m.toString()).put("trakt_episode_id", 1),
                                new JSONObject(m.toString()).put("media_type", "episode"),
                                new JSONObject(m.toString()).put("duration", 7100),
                                new JSONObject(m.toString()).put("provider_id", "netflix:13"),
                                new JSONObject(m.toString()).put("year", 2025)
                            }) {
                        boolean rejected = false;
                        try {
                            NetflixMovieCatalog.verify(bad);
                        } catch (Exception expected) {
                            rejected = true;
                        }
                        check(rejected, "Saved movie conflict was accepted");
                    }
                });
        r.test(
                "Netflix movie partial stop resume pause and completion use the shared typed"
                    + " outbox",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    double at = Store.now();
                    r.engine.observe(point(at, 1000, "PLAYING"), m);
                    r.engine.observe(point(at + 5, 1005, "PLAYING"), m);
                    r.engine.observe(point(at + 10, 1005, "PAUSED"), m);
                    check(
                            r.actions("pause") > 0 && r.actions("stop") == 0,
                            "Ordinary movie pause completed the viewing");
                    r.engine.observe(point(at + 15, 1005, "PLAYING"), m);
                    r.engine.observe(point(at + 20, 1010, "PLAYING"), m);
                    r.engine.observe(point(at + 25, 1010, "IDLE"), m);
                    r.engine.observe(point(at + 30, 1010, "IDLE"), m);
                    check(r.actions("stop") == 0, "Partial movie stop became watched");
                    r.engine = new Engine(r.db);
                    for (int i = 0; i < 6; i++)
                        r.engine.observe(point(at + 120 + i * 5, 6480 + i * 5, "PLAYING"), m);
                    for (int i = 0; i < 4; i++)
                        r.engine.observe(point(at + 150 + i * 5, 6505, "IDLE"), m);
                    check(
                            r.actions("stop") == 1,
                            "Qualifying movie completion missing or duplicated");
                    JSONArray rows = r.db.rows("SELECT * FROM outbox");
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.getJSONObject(i);
                        JSONObject payload =
                                MediaTarget.item(row).payload(row.getDouble("progress"));
                        check(
                                payload.has("movie")
                                        && !payload.has("episode")
                                        && row.optLong("media_id") == 1
                                        && row.isNull("episode_id"),
                                "Movie action borrowed an episode payload");
                    }
                });
        r.test(
                "Netflix movie identity can finish the prior item during a catalog outage",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    double at = Store.now();
                    r.engine.observe(point(at - 15, 6500, "PLAYING"), m);
                    r.engine.observe(point(at - 10, 6505, "PLAYING"), m);
                    for (int i = 0; i < 3; i++) {
                        JSONObject next =
                                point(at + i * 5, 30 + i * 5, "PLAYING")
                                        .put("provider_id", "netflix:13");
                        next.getJSONObject("netflix_metadata").put("netflix_id", 13);
                        r.engine.observe(SyncService.guardCatalog(next, null), null);
                    }
                    check(r.actions("stop") == 1, "Catalog outage lost the prior movie completion");
                });
    }
}
