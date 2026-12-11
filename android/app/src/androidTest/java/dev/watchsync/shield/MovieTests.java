package dev.watchsync.shield;

import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.UUID;

/** Typed movie/episode persistence and writer regressions; no live credentials/network. */
final class MovieTests {
    static final String GTI = "amzn1.dv.gti.76f8df1c-40fb-4287-8a9b-5aa4f6d86010";

    static JSONObject mapping() throws Exception {
        return new JSONObject()
                .put("provider", "prime")
                .put("media_type", "movie")
                .put("provider_id", "prime:" + GTI)
                .put("prime_gti", GTI)
                .put("title", "Test Movie")
                .put("year", 2022)
                .put("cast_title", "Test Movie")
                .put("duration", 100)
                .put("trakt_movie_id", 1);
    }

    static JSONObject point(SelfTestRunner r, double time, double pos, String state)
            throws Exception {
        return r.point(time, pos, state, "prime:" + GTI)
                .put("app", "Prime Video")
                .put("title", "Test Movie")
                .put("prime_gti", GTI)
                .put("media_type", "movie")
                .put("source", "native_prime_matching_mediasession_and_pinned_cast");
    }

    static void play(SelfTestRunner r, double pos) throws Exception {
        r.fresh();
        r.engine.observe(point(r, 10, pos - 5, "PLAYING"), mapping());
        r.engine.observe(point(r, 15, pos, "PLAYING"), mapping());
    }

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static final class Fake implements Writer.Gateway {
        final MediaTarget target;
        JSONArray history = new JSONArray();
        JSONObject watching;
        boolean disconnectStop, wrongResponse;
        int posts, stops;
        String lastPost = "";
        JSONObject lastPayload;
        final ArrayList<String> paths = new ArrayList<>();

        Fake(MediaTarget target) throws Exception {
            this.target = target;
            watching = new JSONObject().put(target.type, target.reference());
        }

        void addHistory() throws Exception {
            double watchedAt = Store.now();
            if ("/sync/history".equals(lastPost))
                watchedAt =
                        java.time.Instant.parse(
                                                lastPayload
                                                        .getJSONArray(target.plural())
                                                        .getJSONObject(0)
                                                        .getString("watched_at"))
                                        .toEpochMilli()
                                / 1000.0;
            history.put(
                    new JSONObject()
                            .put("id", 987654)
                            .put(target.type, target.reference())
                            .put(
                                    "watched_at",
                                    java.time.Instant.ofEpochSecond(
                                                    (long) Math.floor(watchedAt / 60) * 60)
                                            .toString()));
        }

        public Http.Reply trakt(String path, JSONObject payload, boolean authenticated)
                throws Exception {
            paths.add(path);
            if (payload == null) {
                if (path.equals("/users/me/watching"))
                    return new Http.Reply(
                            watching == null ? 204 : 200,
                            watching == null ? "" : watching.toString(),
                            60);
                check(path.equals(target.historyPath()), "Wrong media history endpoint");
                return new Http.Reply(200, history.toString(), 60);
            }
            posts++;
            lastPost = path;
            lastPayload = new JSONObject(payload.toString());
            if (path.equals("/sync/history")) {
                check(
                        payload.has(target.plural())
                                && !payload.has(
                                        target.type.equals("movie") ? "episodes" : "movies"),
                        "Wrong typed history payload");
                addHistory();
                return new Http.Reply(201, "{}", 60);
            }
            check(target.matches(payload), "Wrong scrobble media type/ID");
            if (target.type.equals("movie"))
                check(
                        payload.getJSONObject("movie").getString("title").equals("Test Movie")
                                && payload.getJSONObject("movie").getInt("year") == 2022,
                        "Movie request lost durable title/year");
            String action = path.substring(path.lastIndexOf('/') + 1);
            if (action.equals("stop")) {
                stops++;
                addHistory();
                if (disconnectStop) {
                    disconnectStop = false;
                    throw new java.io.IOException("Synthetic disconnect after accepted stop");
                }
            }
            JSONObject result =
                    new JSONObject()
                            .put("action", action.equals("stop") ? "scrobble" : action)
                            .put("progress", payload.getDouble("progress"))
                            .put("id", action.equals("stop") ? 987654 : 0);
            result.put(
                    wrongResponse
                            ? (target.type.equals("movie") ? "episode" : "movie")
                            : target.type,
                    target.reference());
            if (action.equals("pause") || action.equals("stop")) watching = null;
            return new Http.Reply(201, result.toString(), 60);
        }
    }

    static Writer writer(SelfTestRunner r, Fake fake) throws Exception {
        Vault vault = new Vault(r.getTargetContext(), "movie-test-vault.bin", "movie-test-key");
        vault.save(new JSONObject().put("execute", true));
        return new Writer(r.db, vault, fake);
    }

    static JSONObject init(SelfTestRunner r) throws Exception {
        return PrimeCatalog.hydration(r.fixture("prime_movie.html"), GTI);
    }

    static String html(JSONObject init) throws Exception {
        return "<script id=\"dv-web-page-hydration-data\">"
                + new JSONObject().put("init", init).toString()
                + "</script>";
    }

    static JSONObject movieDetail(JSONObject init) throws Exception {
        return init.getJSONObject("preparations")
                .getJSONObject("body")
                .getJSONObject("btf")
                .getJSONObject("state")
                .getJSONObject("detail")
                .getJSONObject("detail")
                .getJSONObject(GTI);
    }

    static void rejected(String html) throws Exception {
        boolean failed = false;
        try {
            PrimeMovieCatalog.parsePublic(html, GTI);
        } catch (Exception expected) {
            failed = true;
        }
        check(failed, "Conflicting movie metadata accepted");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Prime exact public movie classification and actual edition duration",
                () -> {
                    JSONObject m =
                            PrimeMovieCatalog.parsePublic(r.fixture("prime_movie.html"), GTI);
                    check(
                            m.getString("title").equals("Karthikeya 2")
                                    && m.getInt("year") == 2022
                                    && m.getDouble("duration") == 8218
                                    && m.getString("media_type").equals("movie"),
                            "Movie metadata incorrect");
                });
        r.test(
                "Prime movie requires exact canonical identity",
                () -> {
                    JSONObject init = init(r);
                    init.put("path", "/detail/other");
                    rejected(html(init));
                });
        r.test(
                "Prime episodes and trailers cannot become movies",
                () -> {
                    JSONObject init = init(r);
                    movieDetail(init).put("titleType", "episode");
                    rejected(html(init));
                    init = init(r);
                    movieDetail(init).put("entityType", "Trailer");
                    rejected(html(init));
                });
        r.test(
                "Prime ads and invalid movie runtimes fail closed",
                () -> {
                    JSONObject init = init(r);
                    movieDetail(init).put("isAd", true);
                    rejected(html(init));
                    init = init(r);
                    movieDetail(init).put("duration", 0);
                    rejected(html(init));
                });
        r.test(
                "Prime movie year and title are mandatory",
                () -> {
                    JSONObject init = init(r);
                    movieDetail(init).put("releaseYear", 0);
                    rejected(html(init));
                    init = init(r);
                    movieDetail(init).put("title", "");
                    rejected(html(init));
                });
        r.test(
                "Movie Trakt match requires exact title year and positive ID",
                () -> {
                    JSONObject
                            meta =
                                    new JSONObject()
                                            .put("media_type", "movie")
                                            .put("title", "Test Movie")
                                            .put("year", 2022),
                            movie =
                                    new JSONObject(meta.toString())
                                            .put("ids", new JSONObject().put("trakt", 1));
                    check(
                            MovieMatch.matches(meta, movie)
                                    && !MovieMatch.matches(
                                            meta,
                                            new JSONObject(movie.toString()).put("year", 2021))
                                    && !MovieMatch.matches(
                                            meta,
                                            new JSONObject(movie.toString())
                                                    .put("title", "Test Movie 2")),
                            "Movie match guessed a remake/sequel");
                });
        r.test(
                "Movie and episode IDs are distinct even when numeric IDs match",
                () -> {
                    MediaTarget movie = new MediaTarget("movie", 1),
                            episode = new MediaTarget("episode", 1);
                    check(
                            movie.matches(new JSONObject().put("movie", movie.reference()))
                                    && !movie.matches(
                                            new JSONObject().put("episode", episode.reference()))
                                    && !episode.matches(
                                            new JSONObject().put("movie", movie.reference())),
                            "Media ID collision");
                });
        r.test(
                "Movie mappings cannot carry an episode ID",
                () -> {
                    boolean failed = false;
                    try {
                        MediaTarget.mapping(mapping().put("trakt_episode_id", 1));
                    } catch (IllegalArgumentException expected) {
                        failed = true;
                    }
                    check(failed, "Conflicting target accepted");
                });
        r.test(
                "Legacy episode rows remain readable and movie rows need explicit media ID",
                () -> {
                    check(
                            MediaTarget.item(new JSONObject().put("episode_id", 5)).id == 5,
                            "Legacy row rejected");
                    boolean failed = false;
                    try {
                        MediaTarget.item(
                                new JSONObject().put("media_type", "movie").put("episode_id", 5));
                    } catch (IllegalArgumentException expected) {
                        failed = true;
                    }
                    check(failed, "Movie borrowed a legacy episode ID");
                });
        r.test(
                "Old outbox migration preserves pending episode actions and baseline",
                () -> {
                    String name = "migration-" + UUID.randomUUID() + ".db";
                    SQLiteDatabase old = r.getTargetContext().openOrCreateDatabase(name, 0, null);
                    old.execSQL(
                            "CREATE TABLE outbox(id INTEGER PRIMARY KEY,viewing TEXT,action"
                                    + " TEXT,episode_id INTEGER,progress REAL,status TEXT DEFAULT"
                                    + " 'pending',attempts INTEGER DEFAULT 0,next_try REAL DEFAULT"
                                    + " 0,created REAL,baseline TEXT,response TEXT)");
                    old.execSQL(
                            "INSERT INTO"
                                + " outbox(viewing,action,episode_id,progress,status,created,baseline)"
                                + " VALUES('old','stop',1,95,'uncertain',1,'[123]')");
                    old.close();
                    Store migrated = new Store(r.getTargetContext(), name);
                    try {
                        JSONObject row = migrated.rows("SELECT * FROM outbox").getJSONObject(0);
                        MediaTarget target = MediaTarget.item(row);
                        check(
                                target.type.equals("episode")
                                        && target.id == 1
                                        && row.getString("baseline").equals("[123]")
                                        && row.getString("status").equals("uncertain"),
                                "Migration changed existing action");
                    } finally {
                        migrated.db.close();
                        r.getTargetContext().deleteDatabase(name);
                    }
                });
        r.test(
                "Movie start uses movie payload and typed durable outbox",
                () -> {
                    play(r, 20);
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    writer(r, f).tick();
                    JSONObject row =
                            r.db.rows("SELECT * FROM outbox ORDER BY id DESC LIMIT 1")
                                    .getJSONObject(0);
                    check(
                            row.isNull("episode_id")
                                    && row.getString("media_type").equals("movie")
                                    && row.getLong("media_id") == 1
                                    && row.getString("status").equals("sent")
                                    && f.lastPost.equals("/scrobble/start")
                                    && f.lastPayload.has("movie")
                                    && !f.lastPayload.has("episode"),
                            "Movie start was not typed");
                });
        r.test(
                "Movie partial stop clears Now Playing without watched history",
                () -> {
                    play(r, 40);
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    Writer w = writer(r, f);
                    w.tick();
                    r.engine.finish("application_changed");
                    w.tick();
                    check(
                            f.lastPost.equals("/scrobble/pause")
                                    && f.watching == null
                                    && f.history.length() == 0
                                    && r.actions("stop") == 0
                                    && !r.engine.active.optBoolean("completed"),
                            "Partial movie marked watched");
                });
        r.test(
                "Movie resumes the same unfinished viewing at true progress",
                () -> {
                    play(r, 40);
                    String viewing = r.engine.active.getString("viewing");
                    r.engine.finish("application_changed");
                    r.engine = new Engine(r.db);
                    r.engine.observe(point(r, 100, 40, "PLAYING"), mapping());
                    r.engine.observe(point(r, 105, 45, "PLAYING"), mapping());
                    check(
                            r.engine.active.getString("viewing").equals(viewing)
                                    && r.engine.progress() == 45
                                    && r.actions("stop") == 0
                                    && MediaTarget.mapping(r.engine.active.getJSONObject("mapping"))
                                            .type
                                            .equals("movie"),
                            "Movie resume lost context");
                });
        r.test(
                "Movie single FINISHED creates one verified watched write",
                () -> {
                    play(r, 95);
                    r.engine.observe(point(r, 20, 95, "IDLE"), null);
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    Writer w = writer(r, f);
                    w.tick();
                    r.engine.observe(point(r, 25, 95, "IDLE"), null);
                    w.tick();
                    JSONObject
                            stop =
                                    r.db.rows("SELECT * FROM outbox WHERE action='stop'")
                                            .getJSONObject(0),
                            proof = new JSONObject(stop.getString("response"));
                    check(
                            f.stops == 1
                                    && f.history.length() == 1
                                    && proof.getBoolean("history_verified")
                                    && proof.getLong("movie_id") == 1
                                    && stop.getString("status").equals("sent"),
                            "Movie completion duplicated or unverified");
                });
        r.test(
                "Movie pause does not clear another movie or episode with same number",
                () -> {
                    MediaTarget m = new MediaTarget("movie", 1);
                    check(
                            !Writer.targetCleared(
                                            m,
                                            new Http.Reply(
                                                    200,
                                                    new JSONObject()
                                                            .put("movie", m.reference())
                                                            .toString(),
                                                    60))
                                    && Writer.targetCleared(
                                            m,
                                            new Http.Reply(
                                                    200,
                                                    new JSONObject()
                                                            .put("episode", m.reference())
                                                            .toString(),
                                                    60)),
                            "Pause confused media namespaces");
                });
        r.test(
                "Wrong typed scrobble response is never accepted",
                () -> {
                    play(r, 20);
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    f.wrongResponse = true;
                    writer(r, f).tick();
                    check(
                            r.db.rows("SELECT status FROM outbox")
                                    .getJSONObject(0)
                                    .getString("status")
                                    .equals("needs_review"),
                            "Episode response accepted as movie");
                });
        r.test(
                "Movie history-only completion preserves another integration",
                () -> {
                    play(r, 95);
                    r.engine.finish("application_changed");
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    f.watching =
                            new JSONObject()
                                    .put("episode", new MediaTarget("episode", 1).reference());
                    writer(r, f).tick();
                    JSONObject stop =
                            r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
                    check(
                            f.lastPost.equals("/sync/history")
                                    && f.lastPayload.has("movies")
                                    && f.watching.has("episode")
                                    && stop.getString("status").equals("sent"),
                            "Movie completion overwrote another player");
                });
        r.test(
                "Uncertain movie stop is reconciled without a second write",
                () -> {
                    play(r, 95);
                    r.engine.finish("application_changed");
                    Fake f = new Fake(new MediaTarget("movie", 1));
                    f.disconnectStop = true;
                    Writer w = writer(r, f);
                    w.tick();
                    check(
                            r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                    .getJSONObject(0)
                                    .getString("status")
                                    .equals("uncertain"),
                            "Uncertain stop not retained");
                    r.db.db.execSQL("UPDATE outbox SET next_try=0 WHERE action='stop'");
                    w.tick();
                    check(
                            f.stops == 1
                                    && f.history.length() == 1
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("sent"),
                            "Movie stop retried or not reconciled");
                });
        r.test(
                "Existing TV writes retain episode payloads and verified history",
                () -> {
                    r.fresh();
                    r.play();
                    r.engine.finish("application_changed");
                    Fake f = new Fake(new MediaTarget("episode", 1));
                    writer(r, f).tick();
                    check(
                            f.lastPayload.has("episode")
                                    && !f.lastPayload.has("movie")
                                    && r.db.rows("SELECT status FROM outbox WHERE action='stop'")
                                            .getJSONObject(0)
                                            .getString("status")
                                            .equals("sent"),
                            "TV writer regressed");
                });
        r.test(
                "Movie runtime cache is separate from equal episode ID",
                () -> {
                    r.fresh();
                    r.db.put(
                            "trakt_runtime:1",
                            new JSONObject().put("at", Store.now()).put("seconds", 100));
                    r.db.put(
                            "trakt_runtime:movie:1",
                            new JSONObject().put("at", Store.now()).put("seconds", 8700));
                    NowPlayingLease lease =
                            new NowPlayingLease(
                                    r.db,
                                    (path, authenticated) -> {
                                        throw new AssertionError(
                                                "Cached movie runtime fetched again");
                                    });
                    check(
                            lease.runtime(mapping(), Store.now()) == 8700,
                            "Movie used episode runtime cache");
                });
        r.test(
                "Movie lease cannot overwrite another media type with the same ID",
                () -> {
                    MediaTarget m = new MediaTarget("movie", 1);
                    check(
                            NowPlayingLease.mayRefresh(
                                            new Http.Reply(
                                                    200,
                                                    new JSONObject()
                                                            .put("movie", m.reference())
                                                            .toString(),
                                                    60),
                                            m)
                                    && !NowPlayingLease.mayRefresh(
                                            new Http.Reply(
                                                    200,
                                                    new JSONObject()
                                                            .put("episode", m.reference())
                                                            .toString(),
                                                    60),
                                            m),
                            "Lease confused media namespaces");
                });
    }
}
