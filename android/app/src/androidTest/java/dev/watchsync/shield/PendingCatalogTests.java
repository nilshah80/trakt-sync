package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** Missing-record recovery uses synthetic catalogs and an isolated, mocked writer. */
final class PendingCatalogTests {
    static final String GTI = "amzn1.dv.gti.11111111-1111-4111-8111-111111111111";
    static final String SEASON = "amzn1.dv.gti.22222222-2222-4222-8222-222222222222";

    static void check(boolean value, String why) {
        SelfTestRunner.check(value, why);
    }

    static JSONObject metadata() throws Exception {
        return new JSONObject()
                .put("gti", GTI)
                .put("season_gti", SEASON)
                .put("series_name", "Example Series")
                .put("season_title", "Example Series")
                .put("season", 3)
                .put("episode", 2)
                .put("episode_name", "Second")
                .put("duration", 100)
                .put("year", 0)
                .put("playback_url", "https://example.invalid/never-retain?signature=secret");
    }

    static final class Gateway implements PrimeCatalog.Gateway {
        JSONObject data = metadata();
        boolean ready, limited, unavailable;
        int titles, reads;

        Gateway() throws Exception {}

        public JSONObject title(String id) throws Exception {
            check(GTI.equals(id), "Wrong pending provider identity fetched");
            titles++;
            if (unavailable) throw new java.io.IOException("Synthetic provider outage");
            return new JSONObject(data.toString());
        }

        public Http.Reply trakt(String path) throws Exception {
            reads++;
            if (limited) {
                Http.budget.get().retryAfter = 3600;
                return new Http.Reply(429, "{}", 3600);
            }
            if (path.startsWith("/search/show?"))
                return new Http.Reply(
                        200,
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put(
                                                        "show",
                                                        new JSONObject()
                                                                .put("title", "Example Series")
                                                                .put("year", 2020)
                                                                .put(
                                                                        "ids",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "trakt",
                                                                                        1234))))
                                .toString(),
                        60);
            check(
                    path.equals("/shows/1234/seasons/3/episodes/2?extended=full"),
                    "Wrong episode requested");
            return ready
                    ? new Http.Reply(
                            200,
                            new JSONObject()
                                    .put("season", 3)
                                    .put("number", 2)
                                    .put("title", data.getString("episode_name"))
                                    .put("runtime", 40)
                                    .put("ids", new JSONObject().put("trakt", 4567))
                                    .toString(),
                            60)
                    : new Http.Reply(404, "{}", 60);
        }
    }

    static JSONObject raw(double at, double pos, int state) throws Exception {
        return LocalPlaybackTests.row()
                .put("time", at)
                .put("package", "com.amazon.amazonvideo.livingroom")
                .put("media_id", GTI)
                .put("alexa_id", GTI)
                .put("raw_position", pos)
                .put("projected_position", pos)
                .put("state_code", state);
    }

    static JSONObject observe(
            SelfTestRunner r,
            PrimeSource source,
            PrimeCatalog catalog,
            double at,
            double pos,
            int state,
            boolean resolve)
            throws Exception {
        JSONObject p = source.local(raw(at, pos, state));
        JSONObject m = resolve ? catalog.resolve(p) : catalog.cachedPlayback(p);
        if (m != null) source.remember(p);
        r.engine.observe(p, m);
        return m;
    }

    static PrimeCatalog completed(SelfTestRunner r, Gateway gateway) throws Exception {
        r.fresh();
        double now = Store.now() - 15;
        PrimeSource source = new PrimeSource(null);
        PrimeCatalog catalog = new PrimeCatalog(r.db, gateway);
        observe(r, source, catalog, now, 85, 3, true);
        observe(r, source, catalog, now + 5, 90, 3, false);
        for (int i = 0; i < 2; i++) {
            r.engine.observe(source.local(raw(now + 10 + i * 5, 90, 1)), null);
            if (i == 0)
                check(
                        r.db.rows("SELECT * FROM catalog_completions").length() == 0,
                        "One local stop sample completed a pending viewing");
        }
        check(
                r.engine.active.optBoolean("completed")
                        && r.actions("stop") == 0
                        && r.db.rows("SELECT * FROM catalog_completions").length() == 1,
                "Qualified unresolved end was not retained without a Trakt write");
        return catalog;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Pending catalog rejects unsupported unverified identities and corrupted durable"
                    + " evidence",
                () -> {
                    for (String invalid :
                            new String[] {"movie", "extra", "root", "number", "runtime", "title"}) {
                        JSONObject p = metadata();
                        if ("movie".equals(invalid) || "extra".equals(invalid))
                            p.put("media_type", invalid);
                        if ("root".equals(invalid)) p.remove("season_gti");
                        if ("number".equals(invalid)) p.put("episode", 0);
                        if ("runtime".equals(invalid)) p.put("duration", 0);
                        if ("title".equals(invalid)) p.put("episode_name", "");
                        boolean rejected = false;
                        try {
                            PendingCatalog.provisional(p);
                        } catch (Exception expected) {
                            rejected = true;
                        }
                        check(
                                rejected,
                                "Unverified provider data became pending identity: " + invalid);
                    }
                    Gateway g = new Gateway();
                    PrimeCatalog c = completed(r, g);
                    r.db.db.execSQL("UPDATE catalog_completions SET value='{}'");
                    new PendingCatalog(r.db, c).tick(r.engine, Store.now() + 61);
                    check(
                            g.titles == 1
                                    && r.actions("stop") == 0
                                    && "needs_review"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status")),
                            "Corrupted deferred evidence reached resolution or history");
                });
        r.test(
                "Pending Prime identity caches provider proof and preserves partial resume without"
                    + " Trakt IDs",
                () -> {
                    r.fresh();
                    Gateway g = new Gateway();
                    PrimeCatalog c = new PrimeCatalog(r.db, g);
                    PrimeSource s = new PrimeSource(null);
                    double at = Store.now() - 20;
                    JSONObject m = observe(r, s, c, at, 30, 3, true);
                    check(
                            PendingCatalog.verified(m)
                                    && !MediaTarget.available(m)
                                    && !m.has("trakt_episode_id")
                                    && !m.toString().contains("signature=secret"),
                            "Unresolved target was invented or private URLs retained");
                    observe(r, s, c, at + 5, 35, 3, false);
                    String viewing = r.engine.active.getString("viewing");
                    check(
                            g.titles == 1
                                    && g.reads == 2
                                    && r.actions("start") == 0
                                    && !NowPlayingLease.eligible(
                                            r.engine.active, "playing", true, Store.now()),
                            "Pending observation polled or claimed Trakt Now Playing");
                    r.engine.standby();
                    r.engine = new Engine(r.db);
                    observe(r, s, c, at + 10, 40, 3, false);
                    check(
                            viewing.equals(r.engine.active.getString("viewing")),
                            "Restart split pending viewing");
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(s.local(raw(at + 15 + i * 5, 40, 1)), null);
                    check(
                            !r.engine.active.optBoolean("completed")
                                    && r.db.rows("SELECT * FROM catalog_completions").length() == 0,
                            "Partial stop became deferred watched history");
                    observe(r, new PrimeSource(null), c, Store.now(), 0, 3, false);
                    observe(r, new PrimeSource(null), c, Store.now() + 5, 5, 3, false);
                    check(
                            viewing.equals(r.engine.active.getString("viewing")),
                            "Pending partial resume discarded its viewing");
                });
        r.test(
                "Pending Prime uses shared pause ad seek and duplicate completion boundaries",
                () -> {
                    Gateway g = new Gateway();
                    PrimeCatalog c = completed(r, g);
                    r.engine = new Engine(r.db);
                    JSONObject stopped =
                            LocalPlaybackTests.row()
                                    .put("time", Store.now())
                                    .put("app", "Prime Video")
                                    .put("state", "IDLE")
                                    .put("provider_id", "prime:" + GTI)
                                    .put("title", "S3 E2 Second")
                                    .put("position", 90)
                                    .put("duration", 100);
                    r.engine.observe(stopped, null);
                    r.engine.observe(stopped, null);
                    check(
                            r.db.rows("SELECT * FROM catalog_completions").length() == 1
                                    && r.actions("stop") == 0,
                            "Replayed end duplicated or submitted unresolved completion");
                    for (String invalid :
                            new String[] {"ad", "nonseekable", "paused", "partial", "shadow"}) {
                        r.fresh();
                        g = new Gateway();
                        c = new PrimeCatalog(r.db, g);
                        PrimeSource s = new PrimeSource(null);
                        double now = Store.now() - 10;
                        observe(r, s, c, now, 80, 3, true);
                        observe(r, s, c, now + 5, 85, 3, false);
                        if ("shadow".equals(invalid)) r.engine.catalogWritesAllowed = false;
                        JSONObject p = raw(Store.now(), 85, 2);
                        if ("ad".equals(invalid)) p.put("ad_break", true);
                        if ("nonseekable".equals(invalid)) p.put("seek_available", false);
                        if ("partial".equals(invalid)) {
                            r.engine.active.put("position", 84);
                            p.put("raw_position", 84);
                        }
                        r.engine.observe(s.local(p), c.cachedPlayback(s.local(p)));
                        if ("shadow".equals(invalid)) {
                            for (int i = 0; i < 2; i++)
                                r.engine.observe(s.local(raw(Store.now() + i * 5, 85, 1)), null);
                            check(
                                    "shadow"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status")),
                                    "Shadow completion became deliverable");
                        } else
                            check(
                                    r.db.rows("SELECT * FROM catalog_completions").length() == 0,
                                    "Pause/ad/partial became watched: " + invalid);
                    }
                });
        r.test(
                "Pending catalog promotion while playing preserves viewing and sends only a"
                    + " canonical start",
                () -> {
                    r.fresh();
                    Gateway g = new Gateway();
                    PrimeCatalog c = new PrimeCatalog(r.db, g);
                    PrimeSource s = new PrimeSource(null);
                    double now = Store.now() - 15;
                    observe(r, s, c, now, 30, 3, true);
                    observe(r, s, c, now + 5, 35, 3, false);
                    String viewing = r.engine.active.getString("viewing");
                    g.ready = true;
                    c.resolve(s.local(raw(now + 10, 40, 3)));
                    int reads = g.reads;
                    JSONObject m = observe(r, s, c, now + 10, 40, 3, false);
                    check(
                            MediaTarget.available(m)
                                    && viewing.equals(r.engine.active.getString("viewing"))
                                    && r.actions("start") == 1
                                    && r.actions("stop") == 0
                                    && g.reads == reads,
                            "Canonical resolution restarted or completed a pending viewing");
                });
        r.test(
                "Deferred catalog resolution survives restart and writes original watched time"
                    + " without touching current playback",
                () -> {
                    Gateway g = new Gateway();
                    PrimeCatalog c = completed(r, g);
                    JSONObject record =
                            r.db.rows("SELECT * FROM catalog_completions").getJSONObject(0);
                    String oldViewing = record.getString("viewing");
                    JSONObject value = new JSONObject(record.getString("value"));
                    double ended = value.getDouble("ended_at") - 86400;
                    value.put("ended_at", ended)
                            .put("started_at", value.getDouble("started_at") - 86400);
                    r.db.db.execSQL(
                            "UPDATE catalog_completions SET value=? WHERE viewing=?",
                            new Object[] {value.toString(), oldViewing});
                    r.engine = new Engine(r.db);
                    g.ready = true;
                    PrimeSource s = new PrimeSource(null);
                    double now = Store.now() - 10;
                    observe(r, s, c, now, 0, 3, true);
                    observe(r, s, c, now + 5, 5, 3, true);
                    String current = r.engine.active.getString("viewing");
                    check(!current.equals(oldViewing), "Actual rewatch did not start separately");
                    r.db.db.execSQL("UPDATE outbox SET status='sent' WHERE action='start'");
                    PendingCatalog pending = new PendingCatalog(r.db, c);
                    pending.tick(r.engine, Store.now() + 61);
                    JSONObject stop =
                            r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
                    check(
                            stop.getInt("history_only") == 1
                                    && stop.getDouble("watched_at") == ended
                                    && stop.getDouble("created") > ended + 80000
                                    && current.equals(r.engine.active.getString("viewing")),
                            "Deferred mapping changed current playback or lost its historical"
                                + " timestamp");
                    Context ctx = CastAuthTests.folder(r, "pending-catalog-writer");
                    CastAuthTests.erase(ctx);
                    ctx.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(ctx);
                        vault.save(new JSONObject().put("execute", true));
                        int[] posts = {0};
                        String[] stamp = {""};
                        Writer writer =
                                new Writer(
                                        r.db,
                                        vault,
                                        (path, payload, auth) -> {
                                            if (payload == null) {
                                                check(
                                                        path.equals(
                                                                "/users/me/history/episodes/4567?limit=100"),
                                                        "Deferred history consulted or controlled"
                                                            + " current Now Playing");
                                                JSONArray rows = new JSONArray();
                                                if (posts[0] > 0)
                                                    rows.put(
                                                            new JSONObject()
                                                                    .put("id", 99)
                                                                    .put("watched_at", stamp[0])
                                                                    .put(
                                                                            "episode",
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "ids",
                                                                                            new JSONObject()
                                                                                                    .put(
                                                                                                            "trakt",
                                                                                                            4567))));
                                                return new Http.Reply(200, rows.toString(), 60);
                                            }
                                            check(
                                                    path.equals("/sync/history"),
                                                    "Deferred completion sent playback controls");
                                            posts[0]++;
                                            stamp[0] =
                                                    payload.getJSONArray("episodes")
                                                            .getJSONObject(0)
                                                            .getString("watched_at");
                                            check(
                                                    Math.abs(
                                                                    java.time.Instant.parse(
                                                                                                    stamp[
                                                                                                            0])
                                                                                            .toEpochMilli()
                                                                                    / 1000.0
                                                                            - ended)
                                                            < .002,
                                                    "Old completion was dated at retry time");
                                            return new Http.Reply(
                                                    201,
                                                    "{\"added\":{\"episodes\":1},\"not_found\":{\"episodes\":[]}}",
                                                    60);
                                        });
                        writer.tick();
                        writer.tick();
                        pending.tick(r.engine, Store.now() + 10000);
                        stop =
                                r.db.rows("SELECT * FROM outbox WHERE action='stop'")
                                        .getJSONObject(0);
                        check(
                                posts[0] == 1
                                        && "sent".equals(stop.getString("status"))
                                        && new JSONObject(stop.getString("response"))
                                                .getBoolean("history_verified")
                                        && current.equals(r.engine.active.getString("viewing"))
                                        && r.actions("pause") == 0,
                                "Deferred completion duplicated history or changed the current"
                                    + " same-episode rewatch");
                    } finally {
                        CastAuthTests.erase(ctx);
                    }
                });
        r.test(
                "Pending catalog retries are durable bounded and distinguish conflicts from"
                    + " unavailable metadata",
                () -> {
                    Gateway g = new Gateway();
                    PrimeCatalog c = completed(r, g);
                    JSONObject copy =
                            new JSONObject(r.engine.active.toString())
                                    .put("viewing", java.util.UUID.randomUUID().toString());
                    PendingCatalog.completed(r.db, copy, true);
                    double now = Store.now() + 61;
                    PendingCatalog p = new PendingCatalog(r.db, c);
                    p.tick(r.engine, now);
                    int calls = g.titles + g.reads;
                    new PendingCatalog(r.db, c).tick(new Engine(r.db), now + 1);
                    check(
                            calls == g.titles + g.reads
                                    && r.db.rows(
                                                            "SELECT * FROM catalog_completions"
                                                                + " WHERE attempts=1")
                                                    .length()
                                            == 1,
                            "Restart bypassed the global retry cadence");
                    g.limited = true;
                    p.tick(r.engine, now + 61);
                    calls = g.titles + g.reads;
                    p.tick(r.engine, now + 200);
                    check(
                            calls == g.titles + g.reads
                                    && r.db.get("pending_catalog_cadence").getDouble("next_at")
                                            >= now + 3600,
                            "Rate limiting did not hold all pending work");
                    Gateway offline = new Gateway();
                    c = completed(r, offline);
                    offline.unavailable = true;
                    new PendingCatalog(r.db, c).tick(r.engine, Store.now() + 61);
                    check(
                            "pending"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status"))
                                    && r.actions("stop") == 0,
                            "Transient metadata outage discarded a deferred completion");
                    Gateway changed = new Gateway();
                    c = completed(r, changed);
                    changed.data.put("episode", 3);
                    changed.ready = true;
                    new PendingCatalog(r.db, c).tick(r.engine, Store.now() + 61);
                    check(
                            r.actions("stop") == 0
                                    && "needs_review"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status")),
                            "Changed provider membership authorized old history");
                    Gateway renamed = new Gateway();
                    c = completed(r, renamed);
                    renamed.ready = true;
                    renamed.data.put("episode_name", "Updated title").put("duration", 105);
                    new PendingCatalog(r.db, c).tick(r.engine, Store.now() + 61);
                    JSONObject item =
                            r.db.rows("SELECT * FROM outbox WHERE action='stop'").getJSONObject(0);
                    check(
                            item.getDouble("progress") == 90 && item.getInt("history_only") == 1,
                            "Later metadata changed the original viewing's qualification");
                });
        r.test(
                "Deferred catalog outbox transfer rolls back atomically after an interrupted"
                    + " resolution",
                () -> {
                    Gateway g = new Gateway();
                    PrimeCatalog c = completed(r, g);
                    g.ready = true;
                    r.db.db.execSQL(
                            "CREATE TRIGGER interrupt_catalog_transfer AFTER INSERT ON outbox BEGIN"
                                + " SELECT RAISE(ABORT,'synthetic transfer failure'); END");
                    PendingCatalog p = new PendingCatalog(r.db, c);
                    double now = Store.now() + 61;
                    p.tick(r.engine, now);
                    check(
                            r.actions("stop") == 0
                                    && PendingCatalog.verified(
                                            r.engine.active.getJSONObject("mapping"))
                                    && "pending"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status")),
                            "Interrupted transfer consumed completion or changed the active"
                                + " checkpoint");
                    r.db.db.execSQL("DROP TRIGGER interrupt_catalog_transfer");
                    p.tick(new Engine(r.db), now + 901);
                    check(
                            r.actions("stop") == 1
                                    && "queued"
                                            .equals(
                                                    r.db.rows(
                                                                    "SELECT status FROM"
                                                                        + " catalog_completions")
                                                            .getJSONObject(0)
                                                            .getString("status")),
                            "Rolled-back completion failed to recover exactly once");
                });
        r.test(
                "Deferred history handles existing plays missing writes interrupted writes and"
                    + " timestamp ambiguity",
                () -> {
                    for (String mode :
                            new String[] {
                                "existing", "ambiguous", "not_found", "disconnect", "wrong_time",
                                "delayed", "crash"
                            }) {
                        r.fresh();
                        boolean delayedReadback =
                                "delayed".equals(mode) || "crash".equals(mode);
                        double ended = Store.now() - 86400;
                        r.db.db.execSQL(
                                "INSERT INTO"
                                    + " outbox(viewing,action,episode_id,media_id,progress,created,watched_at,history_only)"
                                    + " VALUES('history-fixture','stop',4567,4567,90,?,?,1)",
                                new Object[] {
                                    Store.now() - (delayedReadback ? 1800 : 0),
                                    ended
                                });
                        r.db.db.execSQL(
                                "INSERT INTO catalog_completions(viewing,provider_id,value,status)"
                                    + " VALUES('history-fixture',?,'{}','queued')",
                                new Object[] {"prime:" + GTI});
                        Context ctx = CastAuthTests.folder(r, "pending-delivery-" + mode);
                        CastAuthTests.erase(ctx);
                        ctx.getFilesDir().mkdirs();
                        try {
                            Vault vault = new Vault(ctx);
                            vault.save(new JSONObject().put("execute", true));
                            int[] posts = {0};
                            boolean[] accepted = {
                                "existing".equals(mode)
                                        || "ambiguous".equals(mode)
                                        || "wrong_time".equals(mode)
                            };
                            boolean[] visible = {!delayedReadback};
                            String stamp =
                                    java.time.Instant.ofEpochMilli((long) (ended * 1000))
                                            .toString();
                            Writer writer =
                                    new Writer(
                                            r.db,
                                            vault,
                                            (path, payload, auth) -> {
                                                check(
                                                        auth,
                                                        "History recovery used an unauthenticated"
                                                            + " account operation");
                                                if (payload == null) {
                                                    check(
                                                            path.equals(
                                                                    "/users/me/history/episodes/4567?limit=100"),
                                                            "History retry touched playback state");
                                                    JSONArray rows = new JSONArray();
                                                    if (accepted[0] && visible[0]) {
                                                        String at =
                                                                "wrong_time".equals(mode)
                                                                        ? java.time.Instant
                                                                                .ofEpochMilli(
                                                                                        (long)
                                                                                                ((ended
                                                                                                                + 600)
                                                                                                        * 1000))
                                                                                .toString()
                                                                        : stamp;
                                                        rows.put(
                                                                new JSONObject()
                                                                        .put("id", 77)
                                                                        .put("watched_at", at)
                                                                        .put(
                                                                                "episode",
                                                                                new JSONObject()
                                                                                        .put(
                                                                                                "ids",
                                                                                                new JSONObject()
                                                                                                        .put(
                                                                                                                "trakt",
                                                                                                                4567))));
                                                        if ("ambiguous".equals(mode))
                                                            rows.put(
                                                                    new JSONObject(
                                                                                    rows.getJSONObject(
                                                                                                    0)
                                                                                            .toString())
                                                                            .put("id", 78));
                                                    }
                                                    return new Http.Reply(200, rows.toString(), 60);
                                                }
                                                check(
                                                        path.equals("/sync/history"),
                                                        "Deferred history sent a scrobble control");
                                                posts[0]++;
                                                if (delayedReadback) {
                                                    JSONObject reserved =
                                                            r.db.rows("SELECT * FROM outbox")
                                                                    .getJSONObject(0);
                                                    check(
                                                            "sending".equals(
                                                                            reserved.getString(
                                                                                    "status"))
                                                                    && Store.now()
                                                                                    - reserved
                                                                                            .getDouble(
                                                                                                    "created")
                                                                            < 5,
                                                            "Delayed submission did not reserve a"
                                                                + " fresh durable reconciliation"
                                                                + " window");
                                                }
                                                if ("not_found".equals(mode) && posts[0] == 1)
                                                    return new Http.Reply(
                                                            201,
                                                            "{\"added\":{\"episodes\":0},\"not_found\":{\"episodes\":[{\"ids\":{\"trakt\":4567}}]}}",
                                                            60);
                                                accepted[0] = true;
                                                if ("crash".equals(mode))
                                                    throw new AssertionError(
                                                            "Synthetic process loss after"
                                                                + " acceptance");
                                                if ("disconnect".equals(mode))
                                                    throw new java.io.IOException(
                                                            "Synthetic disconnect after"
                                                                + " acceptance");
                                                return new Http.Reply(
                                                        200, "{\"added\":{\"episodes\":1}}", 60);
                                            });
                            if ("wrong_time".equals(mode)) {
                                r.db.db.execSQL(
                                        "UPDATE outbox SET"
                                            + " status='uncertain',baseline='[]',created=?",
                                        new Object[] {Store.now() - 180});
                                writer.reconcile(
                                        r.db.rows("SELECT * FROM outbox").getJSONObject(0));
                            } else {
                                try {
                                    writer.tick();
                                    check(!"crash".equals(mode), "Process loss was not simulated");
                                } catch (AssertionError lost) {
                                    if (!"crash".equals(mode)
                                            || !"Synthetic process loss after acceptance"
                                                    .equals(lost.getMessage())) throw lost;
                                }
                                if (delayedReadback) {
                                    r.db.recover();
                                    writer.reconcile(
                                            r.db.rows("SELECT * FROM outbox").getJSONObject(0));
                                    check(
                                            "uncertain"
                                                    .equals(
                                                            r.db.rows("SELECT status FROM outbox")
                                                                    .getJSONObject(0)
                                                                    .getString("status")),
                                            "Old enqueue time exhausted the new submission's"
                                                + " readback window");
                                    visible[0] = true;
                                    writer.reconcile(
                                            r.db.rows("SELECT * FROM outbox").getJSONObject(0));
                                }
                                if ("not_found".equals(mode)) {
                                    check(
                                            "pending"
                                                    .equals(
                                                            r.db.rows("SELECT status FROM outbox")
                                                                    .getJSONObject(0)
                                                                    .getString("status")),
                                            "Explicitly missing history target was reported"
                                                + " delivered");
                                    r.db.db.execSQL("UPDATE outbox SET next_try=0");
                                    writer.tick();
                                }
                                if ("disconnect".equals(mode)) {
                                    r.db.recover();
                                    writer.reconcile(
                                            r.db.rows("SELECT * FROM outbox").getJSONObject(0));
                                }
                            }
                            String state =
                                    r.db.rows("SELECT status FROM outbox")
                                            .getJSONObject(0)
                                            .getString("status");
                            boolean review = "ambiguous".equals(mode) || "wrong_time".equals(mode);
                            check(
                                    state.equals(review ? "needs_review" : "sent"),
                                    "Incorrect deferred delivery outcome: " + mode);
                            check(
                                    posts[0]
                                            == ("not_found".equals(mode)
                                                    ? 2
                                                    : ("disconnect".equals(mode)
                                                                    || "delayed".equals(mode)
                                                                    || "crash".equals(mode))
                                                            ? 1
                                                            : 0),
                                    "History was repeated without definitive rejection: " + mode);
                            check(
                                    r.db.rows("SELECT * FROM catalog_completions").length()
                                            == (review ? 1 : 0),
                                    "Deferred proof was lost before delivery or retained after"
                                        + " verification");
                        } finally {
                            CastAuthTests.erase(ctx);
                        }
                    }
                });
    }
}
