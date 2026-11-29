package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic PMS/catalog/webhook/writer regressions in the isolated test UID. */
final class PlexMovieTests {
    static final String GUID = "plex://movie/5d9c1276ba6eb9001fc15589";

    static void check(boolean ok, String message) {
        SelfTestRunner.check(ok, message);
    }

    static JSONObject raw() throws Exception {
        return new JSONObject()
                .put("type", "movie")
                .put("guid", GUID)
                .put("title", "Test Movie")
                .put("year", 2022)
                .put("duration", 100000)
                .put("viewOffset", 20000)
                .put(
                        "Player",
                        new JSONObject()
                                .put("machineIdentifier", "private-player")
                                .put("state", "playing"))
                .put("Session", new JSONObject().put("id", "private-session"));
    }

    static JSONObject point(double at, double pos, String state) throws Exception {
        JSONObject row = raw().put("viewOffset", pos * 1000);
        row.getJSONObject("Player").put("state", state.toLowerCase(java.util.Locale.ROOT));
        return PlexServerSource.point(row, "private-server", at);
    }

    static JSONObject movie() throws Exception {
        return new JSONObject()
                .put("title", "Test Movie")
                .put("year", 2022)
                .put("runtime", 90)
                .put(
                        "ids",
                        new JSONObject()
                                .put("trakt", 1)
                                .put("slug", "test-movie-2022")
                                .put(
                                        "plex",
                                        new JSONObject()
                                                .put(
                                                        "guid",
                                                        GUID.substring("plex://movie/".length()))));
    }

    static Http.Reply reply(JSONObject value) {
        return new Http.Reply(200, value.toString(), 60);
    }

    static JSONObject mapping(SelfTestRunner r) throws Exception {
        return new PlexMovieCatalog(
                        r.db,
                        (String path) ->
                                path.startsWith("/search/movie?")
                                        ? new Http.Reply(
                                                200,
                                                new JSONArray()
                                                        .put(new JSONObject().put("movie", movie()))
                                                        .toString(),
                                                60)
                                        : reply(movie()))
                .resolve(point(10, 20, "PLAYING"));
    }

    static void reject(JSONObject row) throws Exception {
        boolean bad = false;
        try {
            PlexServerSource.point(row, "server", 100);
        } catch (IllegalArgumentException e) {
            bad = true;
        }
        check(bad, "Unsafe PMS movie accepted");
    }

    static JSONObject hook(SelfTestRunner r, String event, double pos) throws Exception {
        JSONObject value = r.hook(event, GUID, pos);
        value.getJSONObject("Metadata").put("type", "movie");
        return value;
    }

    static void run(SelfTestRunner r) {
        for (String app : CatalogOutageTests.APPS)
            r.test(
                    app + " completion survives unresolved Plex movie catalog",
                    () -> {
                        double at = CatalogOutageTests.prepare(r, app, 95);
                        r.engine.observe(
                                SyncService.guardCatalog(point(at - 10, 0, "PLAYING"), null), null);
                        check(r.actions("stop") == 0, "One movie frame ended prior viewing");
                        r.engine.observe(
                                SyncService.guardCatalog(point(at - 5, 5, "PLAYING"), null), null);
                        check(
                                r.actions("stop") == 1
                                        && r.actions("start") == 1
                                        && r.engine.active.optBoolean("completed")
                                        && r.engine.progress() == 95,
                                "Movie catalog outage blocked known completion or started unknown movie");
                    });
        r.test(
                "Unresolved Plex movie preserves a partial previous viewing",
                () -> {
                    double at = CatalogOutageTests.prepare(r, "Plex", 84.99);
                    r.engine.observe(
                            SyncService.guardCatalog(point(at - 10, 0, "PLAYING"), null), null);
                    r.engine.observe(
                            SyncService.guardCatalog(point(at - 5, 5, "PLAYING"), null), null);
                    check(
                            r.actions("stop") == 0
                                    && r.engine.active.optBoolean("ended")
                                    && !r.engine.active.optBoolean("completed")
                                    && r.actions("start") == 1,
                            "Unknown movie watched a partial previous episode");
                });
        r.test(
                "Plex movie outage boundary requires bound matching movie metadata",
                () -> {
                    for (int mode = 0; mode < 4; mode++) {
                        double at = CatalogOutageTests.prepare(r, "Plex", 95);
                        JSONObject p = point(at - 10, 0, "PLAYING");
                        if (mode == 0)
                            p.put("source", "native_plex_matching_mediasession_and_pinned_cast");
                        if (mode == 1) p.put("media_type", "episode");
                        if (mode == 2) p.getJSONObject("plex_metadata").put("year", 0);
                        if (mode == 3) p.put("provider_id", "plex:wrong");
                        r.engine.observe(SyncService.guardCatalog(p, null), null);
                        r.engine.observe(
                                SyncService.guardCatalog(
                                        new JSONObject(p.toString()).put("time", at - 5), null),
                                null);
                        check(r.actions("stop") == 0, "Unverified movie ended previous viewing");
                    }
                });
        r.test(
                "Plex movie to unresolved next movie preserves typed completed target",
                () -> {
                    r.fresh();
                    double at = Store.now();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(at - 20, 90, "PLAYING"), m);
                    r.engine.observe(point(at - 15, 95, "PLAYING"), m);
                    JSONObject row =
                            raw().put("guid", "plex://movie/000000000000000000000002")
                                    .put("viewOffset", 0);
                    r.engine.observe(
                            SyncService.guardCatalog(
                                    PlexServerSource.point(row, "server", at - 10), null),
                            null);
                    row.put("viewOffset", 5000);
                    r.engine.observe(
                            SyncService.guardCatalog(
                                    PlexServerSource.point(row, "server", at - 5), null),
                            null);
                    JSONObject stop =
                            r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
                    check(
                            stop.getString("media_type").equals("movie")
                                    && stop.getLong("media_id") == 1
                                    && stop.isNull("episode_id")
                                    && r.actions("start") == 1,
                            "Movie boundary lost typed target or wrote unknown movie");
                });
        r.test(
                "Plex server movie source has explicit type year runtime and separate namespace",
                () -> {
                    JSONObject p = point(100, 20, "PLAYING"), m = p.getJSONObject("plex_metadata");
                    check(
                            p.getString("media_type").equals("movie")
                                    && p.getString("provider_id")
                                            .equals("plex:movie:5d9c1276ba6eb9001fc15589")
                                    && m.getInt("year") == 2022
                                    && p.getDouble("duration") == 100
                                    && p.getDouble("position") == 20
                                    && !m.has("episode"),
                            "Movie source lost typed identity");
                });
        r.test(
                "Plex movie source discards private server session token and stream data",
                () -> {
                    JSONObject row =
                            raw().put(
                                            "Media",
                                            new JSONArray()
                                                    .put(
                                                            new JSONObject()
                                                                    .put(
                                                                            "key",
                                                                            "https://private.invalid/?X-Plex-Token=secret")))
                                    .put("token", "secret");
                    String value = PlexServerSource.point(row, "private-server", 100).toString();
                    check(
                            !value.contains("secret")
                                    && !value.contains("private-")
                                    && !value.contains("https://"),
                            "Private PMS fields retained");
                });
        r.test(
                "Plex movie rejects episode GUID clip trailer and missing classification",
                () -> {
                    reject(raw().put("guid", SelfTestRunner.PLEX_A));
                    reject(raw().put("type", "clip"));
                    reject(raw().put("type", "trailer"));
                    JSONObject x = raw();
                    x.remove("type");
                    reject(x);
                });
        r.test(
                "Plex movie rejects missing structured titles years and invalid runtime",
                () -> {
                    reject(raw().put("title", JSONObject.NULL));
                    reject(raw().put("title", new JSONObject().put("text", "Test Movie")));
                    reject(raw().put("title", " "));
                    reject(raw().put("year", 2022.5));
                    reject(raw().put("year", 0));
                    reject(raw().put("duration", 0));
                    reject(raw().put("duration", 43200001));
                });
        r.test(
                "Plex movie rejects impossible positions and unknown player states",
                () -> {
                    reject(raw().put("viewOffset", -1));
                    reject(raw().put("viewOffset", 103000));
                    JSONObject x = raw();
                    x.getJSONObject("Player").put("state", "unknown");
                    reject(x);
                });
        r.test(
                "Plex movie and TV GUID namespaces cannot collide",
                () -> {
                    check(
                            !PlexSource.providerId(GUID)
                                            .equals(PlexSource.providerId(SelfTestRunner.PLEX_A))
                                    && PlexSource.providerId(SelfTestRunner.PLEX_A)
                                            .equals("plex:5d9c1276ba6eb9001fc15589"),
                            "Existing episode namespace changed or movie collided");
                });
        r.test(
                "Plex movie published GUID confirms localized title but conflicting GUID rejects",
                () -> {
                    JSONObject m = point(10, 20, "PLAYING").getJSONObject("plex_metadata"),
                            trakt = movie().put("title", "Published Alternative");
                    check(
                            PlexMovieCatalog.method(m, trakt)
                                    .equals("exact_published_plex_guid_year"),
                            "Canonical Plex match rejected");
                    trakt.getJSONObject("ids")
                            .getJSONObject("plex")
                            .put("guid", "000000000000000000000000");
                    check(
                            PlexMovieCatalog.method(m, trakt).isEmpty(),
                            "Conflicting published GUID accepted");
                });
        r.test(
                "Plex movie fallback requires exact published name alias and year",
                () -> {
                    JSONObject m = point(10, 20, "PLAYING").getJSONObject("plex_metadata"),
                            trakt = movie();
                    trakt.getJSONObject("ids").remove("plex");
                    check(
                            PlexMovieCatalog.method(m, trakt).equals("exact_title_year"),
                            "Exact fallback lost");
                    check(
                            PlexMovieCatalog.method(
                                                    m,
                                                    new JSONObject(trakt.toString())
                                                            .put("year", 2021))
                                            .isEmpty()
                                    && PlexMovieCatalog.method(
                                                    m,
                                                    new JSONObject(trakt.toString())
                                                            .put("title", "Unrelated")
                                                            .put(
                                                                    "ids",
                                                                    new JSONObject()
                                                                            .put("trakt", 1)))
                                            .isEmpty(),
                            "Wrong remake or guessed name accepted");
                });
        r.test(
                "Plex movie GUID matches full published URL only for its own media type",
                () -> {
                    JSONObject trakt = movie();
                    trakt.getJSONObject("ids").getJSONObject("plex").put("guid", GUID);
                    check(
                            PlexCatalog.guidAgrees(GUID, trakt)
                                    && !PlexCatalog.guidAgrees(SelfTestRunner.PLEX_A, trakt),
                            "Typed published GUID confused movie and episode");
                });
        r.test(
                "Plex movie resolver caches typed target and actual PMS runtime",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    check(
                            MediaTarget.mapping(m).type.equals("movie")
                                    && m.getLong("trakt_movie_id") == 1
                                    && !m.has("trakt_episode_id")
                                    && m.getDouble("duration") == 100
                                    && r.db.get("trakt_runtime:movie:1").getDouble("seconds")
                                            == 5400
                                    && PlexCatalog.verify(m).getInt("year") == 2022,
                            "Movie mapping or runtime cache invalid");
                });
        r.test(
                "Plex movie cache makes no further catalog requests",
                () -> {
                    r.fresh();
                    mapping(r);
                    JSONObject m =
                            new PlexMovieCatalog(
                                            r.db,
                                            (String path) -> {
                                                throw new AssertionError("Repeated catalog lookup");
                                            })
                                    .resolve(point(20, 30, "PLAYING"));
                    check(m.getLong("trakt_movie_id") == 1, "Cache missed");
                });
        r.test(
                "Plex movie cache rejects changed local title year GUID and duration",
                () -> {
                    r.fresh();
                    mapping(r);
                    for (JSONObject row :
                            new JSONObject[] {
                                raw().put("title", "Another Movie"),
                                raw().put("year", 2023),
                                raw().put("duration", 105000)
                            }) {
                        boolean bad = false;
                        try {
                            new PlexMovieCatalog(
                                            r.db,
                                            (String path) -> {
                                                throw new AssertionError(
                                                        "Conflicting cache fetched");
                                            })
                                    .resolve(PlexServerSource.point(row, "server", 20));
                        } catch (IllegalArgumentException e) {
                            bad = true;
                        }
                        check(bad, "Changed local identity accepted");
                    }
                });
        r.test(
                "Plex movie saved mapping rejects target type ID and GUID tampering",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                new JSONObject(m.toString()).put("media_type", "episode"),
                                new JSONObject(m.toString()).put("trakt_movie_id", 2),
                                new JSONObject(m.toString())
                                        .put("plex_guid", SelfTestRunner.PLEX_A),
                                new JSONObject(m.toString()).put("provider_id", "plex:other")
                            }) {
                        boolean failed = false;
                        try {
                            PlexMovieCatalog.verify(bad);
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(failed, "Bad saved target accepted");
                    }
                });
        r.test(
                "Plex movie resolver rejects ambiguity and never guesses an episode hit",
                () -> {
                    r.fresh();
                    JSONObject other = movie();
                    other.getJSONObject("ids").put("trakt", 2);
                    PlexMovieCatalog c =
                            new PlexMovieCatalog(
                                    r.db,
                                    (String path) ->
                                            new Http.Reply(
                                                    200,
                                                    new JSONArray()
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("movie", movie()))
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("movie", other))
                                                            .put(
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "episode",
                                                                                    movie()))
                                                            .toString(),
                                                    60));
                    check(
                            c.resolve(point(10, 20, "PLAYING")) == null
                                    && r.db.rows("SELECT * FROM mappings").length() == 0,
                            "Ambiguous movie mapped");
                });
        r.test(
                "Plex movie duplicate hits with the same Trakt ID do not cause ambiguity",
                () -> {
                    r.fresh();
                    PlexMovieCatalog c =
                            new PlexMovieCatalog(
                                    r.db,
                                    (String path) ->
                                            path.startsWith("/search/movie?")
                                                    ? new Http.Reply(
                                                            200,
                                                            new JSONArray()
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "movie",
                                                                                            movie()))
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "movie",
                                                                                            movie()))
                                                                    .toString(),
                                                            60)
                                                    : reply(movie()));
                    check(
                            c.resolve(point(10, 20, "PLAYING")).getLong("trakt_movie_id") == 1,
                            "Duplicate exact ID blocked");
                });
        r.test(
                "Plex movie truncated search API failures and conflicting full detail fail closed",
                () -> {
                    for (int mode = 0; mode < 3; mode++) {
                        r.fresh();
                        final int which = mode;
                        PlexMovieCatalog c =
                                new PlexMovieCatalog(
                                        r.db,
                                        (String path) -> {
                                            if (path.startsWith("/search/movie?")) {
                                                if (which == 1) return new Http.Reply(503, "", 60);
                                                JSONArray a = new JSONArray();
                                                for (int i = 0; i < (which == 0 ? 100 : 1); i++)
                                                    a.put(new JSONObject().put("movie", movie()));
                                                return new Http.Reply(200, a.toString(), 60);
                                            }
                                            return reply(movie().put("year", 2021));
                                        });
                        boolean failed = false;
                        try {
                            c.resolve(point(10, 20, "PLAYING"));
                        } catch (Exception e) {
                            failed = true;
                        }
                        check(
                                failed && r.db.rows("SELECT * FROM mappings").length() == 0,
                                "Unsafe catalog response mapped");
                    }
                });
        r.test(
                "Plex movie rejects unbound local Cast metadata and mismatched live type",
                () -> {
                    r.fresh();
                    for (JSONObject p :
                            new JSONObject[] {
                                point(10, 20, "PLAYING")
                                        .put(
                                                "source",
                                                "native_plex_matching_mediasession_and_pinned_cast"),
                                point(10, 20, "PLAYING").put("media_type", "episode"),
                                point(10, 20, "PLAYING").put("provider_id", "plex:wrong"),
                                point(10, 20, "PLAYING").put("ad_break", true)
                            }) {
                        boolean bad = false;
                        try {
                            new PlexMovieCatalog(
                                            r.db,
                                            (String path) -> {
                                                throw new AssertionError(
                                                        "Invalid source fetched catalog");
                                            })
                                    .resolve(p);
                        } catch (IllegalArgumentException e) {
                            bad = true;
                        }
                        check(bad, "Unbound movie source accepted");
                    }
                });
        r.test(
                "Plex movie callbacks retain strict account server and player binding",
                () -> {
                    r.fresh();
                    JSONObject e =
                            PlexWebhookJournal.normalize(
                                    hook(r, "media.play", 20), r.hookBinding(), 100);
                    check(e != null && e.getString("guid").equals(GUID), "Movie hook ignored");
                    JSONObject raw = hook(r, "media.pause", 20);
                    raw.getJSONObject("Account").put("id", 999);
                    boolean rejected = false;
                    try {
                        PlexWebhookJournal.normalize(raw, r.hookBinding(), 100);
                    } catch (SecurityException ex) {
                        rejected = true;
                    }
                    check(rejected, "Other account movie accepted");
                });
        r.test(
                "Plex webhook movie classification cannot masquerade as TV or clip",
                () -> {
                    JSONObject a = hook(r, "media.play", 20);
                    a.getJSONObject("Metadata").put("type", "episode");
                    check(
                            PlexWebhookJournal.normalize(a, r.hookBinding(), 100) == null,
                            "Movie GUID entered TV hook");
                    a.getJSONObject("Metadata").put("type", "clip");
                    check(
                            PlexWebhookJournal.normalize(a, r.hookBinding(), 100) == null,
                            "Clip entered movie hooks");
                });
        r.test(
                "Plex movie webhook pause and resume preserve reconciliation cadence",
                () -> {
                    r.fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(r.db);
                    SelfTestRunner.PlexRig rig = r.new PlexRig();
                    rig.row
                            .put("type", "movie")
                            .put("guid", GUID)
                            .put("title", "Test Movie")
                            .put("year", 2022);
                    PlexServerSource source = r.rigSource(rig, j);
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook(r, "media.play", 20), r.hookBinding(), Store.now()));
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(
                            source.webhookHealthy() && source.interval == 60,
                            "Movie play did not confirm webhook mode");
                    rig.row.getJSONObject("Player").put("state", "paused");
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook(r, "media.pause", 20), r.hookBinding(), Store.now()));
                    check(
                            source.poll().getString("state").equals("PAUSED")
                                    && source.interval == 180,
                            "Movie pause did not reconcile");
                });
        r.test(
                "Plex movie missing webhook retains authenticated polling fallback",
                () -> {
                    r.fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(r.db);
                    SelfTestRunner.PlexRig rig = r.new PlexRig();
                    rig.row
                            .put("type", "movie")
                            .put("guid", GUID)
                            .put("title", "Test Movie")
                            .put("year", 2022);
                    PlexServerSource source = r.rigSource(rig, j);
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(
                            !source.webhookHealthy() && source.interval == 15,
                            "Movie fallback disabled");
                });
        r.test(
                "Plex movie partial stop uses movie pause without history",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(10, 20, "PLAYING"), m);
                    r.engine.observe(point(15, 25, "PLAYING"), m);
                    MovieTests.Fake f = new MovieTests.Fake(new MediaTarget("movie", 1));
                    Writer w = MovieTests.writer(r, f);
                    w.tick();
                    r.engine.finish("application_changed");
                    w.tick();
                    check(
                            r.actions("stop") == 0
                                    && !r.engine.active.optBoolean("completed")
                                    && f.lastPost.equals("/scrobble/pause")
                                    && f.history.length() == 0,
                            "Partial Plex movie watched or wrong media payload");
                });
        r.test(
                "Plex movie resumes saved partial progress after native restart",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(10, 40, "PLAYING"), m);
                    r.engine.observe(point(15, 45, "PLAYING"), m);
                    String viewing = r.engine.active.getString("viewing");
                    r.engine.finish("application_changed");
                    r.engine = new Engine(r.db);
                    r.engine.observe(point(100, 45, "PLAYING"), m);
                    r.engine.observe(point(105, 50, "PLAYING"), m);
                    check(
                            viewing.equals(r.engine.active.getString("viewing"))
                                    && r.engine.progress() == 50
                                    && r.actions("stop") == 0,
                            "Plex movie partial resume lost");
                });
        r.test(
                "Plex movie completion after seeking writes one verified typed history",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(r);
                    r.engine.observe(point(10, 20, "PLAYING"), m);
                    r.engine.observe(point(15, 25, "PLAYING"), m);
                    r.engine.observe(point(20, 95, "PLAYING"), m);
                    r.engine.observe(point(25, 96, "IDLE"), null);
                    r.engine.observe(point(30, 96, "IDLE"), null);
                    MovieTests.Fake f = new MovieTests.Fake(new MediaTarget("movie", 1));
                    Writer w = MovieTests.writer(r, f);
                    w.tick();
                    w.tick();
                    check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.coverage() < 10
                                    && f.history.length() == 1
                                    && f.lastPayload.has("movie")
                                    && !f.lastPayload.has("episode"),
                            "Plex movie completion duplicated or used observed coverage/TV payload");
                });
        r.test(
                "Plex movie server disappearance uses a bound movie webhook terminal",
                () -> {
                    r.fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(r.db);
                    SelfTestRunner.PlexRig rig = r.new PlexRig();
                    rig.row
                            .put("type", "movie")
                            .put("guid", GUID)
                            .put("title", "Test Movie")
                            .put("year", 2022);
                    PlexServerSource source = r.rigSource(rig, j);
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    rig.absent = true;
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook(r, "media.stop", 95), r.hookBinding(), Store.now()));
                    JSONObject end = source.poll();
                    check(
                            end.getString("media_type").equals("movie")
                                    && end.getString("state").equals("IDLE")
                                    && end.getDouble("position") == 95
                                    && end.getString("plex_guid").equals(GUID),
                            "Movie terminal lost identity/progress");
                });
    }
}
