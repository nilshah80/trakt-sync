package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

final class DeliveryReviewTests {
    static void run(SelfTestRunner r) {
        r.test(
                "Plex receiver disposal closes active and queued connections",
                () -> {
                    r.fresh();
                    PlexWebhookReceiver receiver =
                            new PlexWebhookReceiver(
                                    new PlexWebhookJournal(r.db),
                                    r.hookBinding(),
                                    new String(new char[64]).replace('\0', 'a'),
                                    0,
                                    () -> {});
                    java.util.ArrayList<java.net.Socket> clients = new java.util.ArrayList<>();
                    receiver.start();
                    try {
                        for (int i = 0; i < 3; i++) {
                            java.net.Socket client =
                                    new java.net.Socket(
                                            "127.0.0.1", receiver.server.getLocalPort());
                            client.setSoTimeout(1000);
                            clients.add(client);
                        }
                        long deadline = android.os.SystemClock.elapsedRealtime() + 1000;
                        while (receiver.sockets.size() < 3
                                && android.os.SystemClock.elapsedRealtime() < deadline)
                            android.os.SystemClock.sleep(10);
                        SelfTestRunner.check(
                                receiver.sockets.size() == 3,
                                "Receiver fixture did not accept its connections");
                        receiver.close();
                        for (java.net.Socket client : clients) {
                            try {
                                SelfTestRunner.check(
                                        client.getInputStream().read() < 0,
                                        "Disposed receiver retained a queued connection");
                            } catch (java.net.SocketTimeoutException timeout) {
                                throw new AssertionError("Disposed connection stayed open");
                            } catch (java.net.SocketException closed) {
                            }
                        }
                    } finally {
                        receiver.close();
                        for (java.net.Socket client : clients) client.close();
                    }
                });
        r.test(
                "Deferred history accepts server minute precision but rejects other minutes",
                () -> {
                    JSONObject item =
                            new JSONObject().put("history_only", 1).put("watched_at", 1893456059.8);
                    SelfTestRunner.check(
                            Writer.sameWatchedAt(
                                            item,
                                            new JSONObject()
                                                    .put("watched_at", "2030-01-01T00:00:00Z"))
                                    && !Writer.sameWatchedAt(
                                            item,
                                            new JSONObject()
                                                    .put("watched_at", "2030-01-01T00:01:00Z"))
                                    && !Writer.sameWatchedAt(item, new JSONObject()),
                            "History minute verification lost its timestamp boundary");
                });
        r.test(
                "A due completion backlog yields before draining the whole queue",
                () -> {
                    r.fresh();
                    Context context = CastAuthTests.folder(r, "writer-backlog");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        vault.save(new JSONObject().put("execute", true));
                        for (int i = 0; i < 20; i++)
                            r.db.db.execSQL(
                                    "INSERT INTO"
                                        + " outbox(viewing,action,episode_id,progress,created,baseline)"
                                        + " VALUES(?,'stop',1,99,?,'[]')",
                                    new Object[] {"offline-" + i, Store.now()});
                        int[] posts = {0};
                        new Writer(
                                        r.db,
                                        vault,
                                        (path, payload, auth) -> {
                                            if (payload != null) {
                                                posts[0]++;
                                                return new Http.Reply(503, "{}", 60);
                                            }
                                            return new Http.Reply(
                                                    path.contains("/history/") ? 200 : 204,
                                                    path.contains("/history/") ? "[]" : "",
                                                    60);
                                        })
                                .tick();
                        SelfTestRunner.check(
                                posts[0] == 2
                                        && r.db.rows("SELECT id FROM outbox WHERE status='pending'")
                                                        .length()
                                                == 18,
                                "Backlog monopolized the playback observation worker");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        r.test(
                "Plex completion survives a server outage without a successor",
                () -> {
                    r.fresh();
                    SelfTestRunner.PlexRig rig = r.new PlexRig();
                    rig.row.put("viewOffset", 99000);
                    PlexServerSource source = r.rigSource(rig, new PlexWebhookJournal(r.db));
                    JSONObject playing = source.poll();
                    r.engine.observe(playing, r.plexMap(playing, 1));
                    source.nextAt = 0;
                    playing = source.poll();
                    r.engine.observe(playing, r.plexMap(playing, 1));
                    rig.unavailable = true;
                    source.nextAt = 0;
                    JSONObject gap = source.poll();
                    r.engine.observe(gap, null);
                    SelfTestRunner.check(
                            r.actions("stop") == 0, "An outage alone completed Plex playback");
                    rig.unavailable = false;
                    rig.absent = true;
                    for (int i = 0; i < 3; i++) {
                        source.nextAt = 0;
                        r.engine.observe(source.poll(), null);
                    }
                    SelfTestRunner.check(
                            r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && r.engine.progress() == 99,
                            "Recovered empty PMS sessions lost the qualified completion");
                });
        r.test(
                "HTTP Retry-After accepts seconds and an absolute HTTP date",
                () -> {
                    SelfTestRunner.check(
                            Http.retrySeconds("1200", 0) == 1200
                                    && Http.retrySeconds(
                                                    "Tue, 01 Jan 2030 00:20:00 GMT", 1893456000)
                                            == 1200
                                    && Http.retrySeconds(null, 0) == 60
                                    && Http.retrySeconds("invalid", 0) == 60,
                            "Rate-limit deadline lost or malformed value accepted");
                });
        r.test(
                "Accepted stop remains reconcilable if interrupted before history readback",
                () -> {
                    r.fresh();
                    Context context = CastAuthTests.folder(r, "delivery-interruption");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        vault.save(new JSONObject().put("execute", true));
                        r.db.db.execSQL(
                                "INSERT INTO"
                                    + " outbox(viewing,action,episode_id,progress,created,baseline)"
                                    + " VALUES('test','stop',1,95,?,'[]')",
                                new Object[] {Store.now()});
                        try {
                            new Writer(
                                            r.db,
                                            vault,
                                            (path, payload, auth) -> {
                                                if (path.contains("/history/"))
                                                    throw new AssertionError(
                                                            "Synthetic process interruption");
                                                if (payload == null)
                                                    return new Http.Reply(204, "", 60);
                                                return new Http.Reply(
                                                        201,
                                                        "{\"id\":99,\"action\":\"scrobble\",\"episode\":{\"ids\":{\"trakt\":1}}}",
                                                        60);
                                            })
                                    .tick();
                        } catch (AssertionError interrupted) {
                            SelfTestRunner.check(
                                    interrupted
                                            .getMessage()
                                            .equals("Synthetic process interruption"),
                                    "Unexpected failure");
                        }
                        r.db.recover();
                        JSONObject item = r.db.rows("SELECT * FROM outbox").getJSONObject(0);
                        SelfTestRunner.check(
                                "uncertain".equals(item.getString("status")),
                                "Unverified history prematurely final");
                        new Writer(
                                        r.db,
                                        vault,
                                        (path, payload, auth) -> {
                                            SelfTestRunner.check(
                                                    payload == null, "Recovery repeated the stop");
                                            return new Http.Reply(
                                                    200,
                                                    "[{\"id\":99,\"episode\":{\"ids\":{\"trakt\":1}}}]",
                                                    60);
                                        })
                                .reconcile(item);
                        SelfTestRunner.check(
                                "sent"
                                        .equals(
                                                r.db.rows("SELECT status FROM outbox")
                                                        .getJSONObject(0)
                                                        .getString("status")),
                                "Interrupted completion could not be reconciled");
                        SelfTestRunner.check(
                                new JSONObject(
                                                r.db.rows("SELECT response FROM outbox")
                                                        .getJSONObject(0)
                                                        .getString("response"))
                                        .optBoolean("history_verified"),
                                "Reconciled completion lost its verified-history receipt");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        for (boolean otherPlayer : new boolean[] {false, true}) {
            r.test(
                    "Offline completion gets a submission readback window, other player="
                            + otherPlayer,
                    () -> {
                        r.fresh();
                        Context context = CastAuthTests.folder(r, "delayed-completion");
                        CastAuthTests.erase(context);
                        context.getFilesDir().mkdirs();
                        try {
                            Vault vault = new Vault(context);
                            vault.save(new JSONObject().put("execute", true));
                            double ended = Store.now() - 3600;
                            r.db.db.execSQL(
                                    "INSERT INTO outbox(viewing,action,episode_id,progress,created)"
                                            + " VALUES('offline','stop',1,99,?)",
                                    new Object[] {ended});
                            int[] writes = {0};
                            Writer writer =
                                    new Writer(
                                            r.db,
                                            vault,
                                            (path, payload, auth) -> {
                                                if (payload == null)
                                                    return new Http.Reply(
                                                            path.contains("/history/")
                                                                    ? 200
                                                                    : otherPlayer ? 200 : 204,
                                                            path.contains("/history/")
                                                                    ? "[]"
                                                                    : otherPlayer
                                                                            ? "{\"episode\":{\"ids\":{\"trakt\":2}}}"
                                                                            : "",
                                                            60);
                                                writes[0]++;
                                                if (otherPlayer) {
                                                    double sentAt =
                                                            java.time.Instant.parse(
                                                                                    payload.getJSONArray(
                                                                                                    "episodes")
                                                                                            .getJSONObject(
                                                                                                    0)
                                                                                            .getString(
                                                                                                    "watched_at"))
                                                                            .toEpochMilli()
                                                                    / 1000.0;
                                                    SelfTestRunner.check(
                                                            path.equals("/sync/history")
                                                                    && Math.abs(sentAt - ended)
                                                                            < .01,
                                                            "Delayed history lost the actual end"
                                                                    + " time");
                                                    return new Http.Reply(
                                                            201,
                                                            "{\"added\":{\"episodes\":1}}",
                                                            60);
                                                }
                                                return new Http.Reply(
                                                        201,
                                                        "{\"id\":99,\"action\":\"scrobble\",\"episode\":{\"ids\":{\"trakt\":1}}}",
                                                        60);
                                            });
                            writer.tick();
                            JSONObject item = r.db.rows("SELECT * FROM outbox").getJSONObject(0);
                            writer.reconcile(item);
                            JSONObject after = r.db.rows("SELECT * FROM outbox").getJSONObject(0);
                            SelfTestRunner.check(
                                    "uncertain".equals(after.getString("status"))
                                            && Math.abs(after.getDouble("created") - Store.now())
                                                    < 5
                                            && Math.abs(after.getDouble("watched_at") - ended) < .01
                                            && writes[0] == 1,
                                    "Queued age prematurely abandoned a submitted completion");
                        } finally {
                            CastAuthTests.erase(context);
                        }
                    });
        }
        r.test(
                "Sony soft title variants cannot choose a season on their own",
                () -> {
                    JSONObject meta =
                            new JSONObject()
                                    .put("content_id", 1)
                                    .put("asset_stem", "Show_Synthetic_Ep1")
                                    .put("episode", 1)
                                    .put("duration", 3000)
                                    .put("episode_name", "In Love");
                    JSONObject episode =
                            new JSONObject()
                                    .put("season", 2)
                                    .put("number", 1)
                                    .put("title", "On Love")
                                    .put("ids", new JSONObject().put("trakt", 1));
                    SelfTestRunner.check(
                            SonyCatalog.matchMethod(meta, episode, true).isEmpty(),
                            "Soft title variant selected an unverified season");
                    episode.put("title", "In Love");
                    SelfTestRunner.check(
                            SonyCatalog.matchMethod(meta, episode, true)
                                    .equals("exact_title_across_seasons"),
                            "Exact title lost its independent route");
                });
        for (int code : new int[] {401, 409, 422, 429, 503}) {
            r.test(
                    "Trakt stop HTTP " + code + " preserves safe delivery state",
                    () -> {
                        r.fresh();
                        Context context = CastAuthTests.folder(r, "delivery-review");
                        CastAuthTests.erase(context);
                        context.getFilesDir().mkdirs();
                        try {
                            Vault vault = new Vault(context);
                            vault.save(new JSONObject().put("execute", true));
                            r.db.db.execSQL(
                                    "INSERT INTO outbox(viewing,action,episode_id,progress,created)"
                                            + " VALUES('test','stop',1,95,?)",
                                    new Object[] {Store.now()});
                            int[] writes = {0};
                            Writer writer =
                                    new Writer(
                                            r.db,
                                            vault,
                                            (path, payload, auth) -> {
                                                if (payload == null)
                                                    return path.contains("/history/")
                                                            ? new Http.Reply(200, "[]", 60)
                                                            : new Http.Reply(204, "", 60);
                                                writes[0]++;
                                                return new Http.Reply(code, "{}", 1200);
                                            });
                            writer.tick();
                            JSONObject row = r.db.rows("SELECT * FROM outbox").getJSONObject(0);
                            String expected =
                                    code == 409
                                            ? "duplicate"
                                            : code == 422
                                                    ? "needs_review"
                                                    : code >= 500 ? "uncertain" : "pending";
                            SelfTestRunner.check(
                                    expected.equals(row.getString("status")),
                                    "Wrong delivery outcome");
                            if (code == 429)
                                SelfTestRunner.check(
                                        row.getDouble("next_try") >= Store.now() + 1195,
                                        "Server retry delay shortened");
                            writer.tick();
                            SelfTestRunner.check(
                                    writes[0] == 1,
                                    "Rejected or ambiguous completion blindly repeated");
                            if (code == 429) {
                                r.db.db.execSQL(
                                        "INSERT INTO"
                                            + " outbox(viewing,action,episode_id,progress,created)"
                                            + " VALUES('next','start',2,5,?)",
                                        new Object[] {Store.now()});
                                writer =
                                        new Writer(
                                                r.db,
                                                vault,
                                                (path, payload, auth) -> {
                                                    if (payload != null) writes[0]++;
                                                    return new Http.Reply(204, "", 60);
                                                });
                                writer.tick();
                                SelfTestRunner.check(
                                        writes[0] == 1,
                                        "Another item bypassed durable writer backoff");
                            }
                            if (code == 401) {
                                r.db.db.execSQL("UPDATE outbox SET next_try=0");
                                new Writer(
                                                r.db,
                                                vault,
                                                (path, payload, auth) -> {
                                                    if (path.contains("/history/"))
                                                        return new Http.Reply(
                                                                200,
                                                                payload == null && writes[0] > 1
                                                                        ? "[{\"id\":99,\"episode\":{\"ids\":{\"trakt\":1}}}]"
                                                                        : "[]",
                                                                60);
                                                    if (payload == null)
                                                        return new Http.Reply(204, "", 60);
                                                    writes[0]++;
                                                    return new Http.Reply(
                                                            201,
                                                            "{\"id\":99,\"action\":\"scrobble\",\"episode\":{\"ids\":{\"trakt\":1}}}",
                                                            60);
                                                })
                                        .tick();
                                SelfTestRunner.check(
                                        "sent"
                                                .equals(
                                                        r.db.rows("SELECT status FROM outbox")
                                                                .getJSONObject(0)
                                                                .getString("status")),
                                        "Recovered authorization did not release the durable stop");
                            }
                        } finally {
                            CastAuthTests.erase(context);
                        }
                    });
        }
        r.test(
                "OAuth failure before a POST is not an ambiguous watched write",
                () -> {
                    r.fresh();
                    Context context = CastAuthTests.folder(r, "delivery-refresh");
                    CastAuthTests.erase(context);
                    context.getFilesDir().mkdirs();
                    try {
                        Vault vault = new Vault(context);
                        vault.save(new JSONObject().put("execute", true));
                        r.db.db.execSQL(
                                "INSERT INTO"
                                    + " outbox(viewing,action,episode_id,progress,created,baseline)"
                                    + " VALUES('test','stop',1,95,?,'[]')",
                                new Object[] {Store.now()});
                        new Writer(
                                        r.db,
                                        vault,
                                        (path, payload, auth) -> {
                                            if (payload == null) return new Http.Reply(204, "", 60);
                                            throw new Http.AuthorizationUnavailable(
                                                    new java.io.IOException(
                                                            "Synthetic refresh unavailable"));
                                        })
                                .tick();
                        SelfTestRunner.check(
                                "pending"
                                        .equals(
                                                r.db.rows("SELECT status FROM outbox")
                                                        .getJSONObject(0)
                                                        .getString("status")),
                                "Unsent completion was abandoned as ambiguous");
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
        r.test(
                "Plex lease accepts only bounded authenticated safety snapshots",
                () -> {
                    NowPlayingLeaseTests.setup(r, 4000, Store.now() - 300, 75);
                    JSONObject active =
                            r.engine
                                    .active
                                    .put("source", "native_plex_bound_server_session")
                                    .put("last_seen", Store.now() - 60);
                    SelfTestRunner.check(
                            NowPlayingLease.eligible(active, "playing", true, Store.now()),
                            "PMS lease window missed");
                    for (String source : new String[] {"", "native_hotstar_pinned_cast"})
                        SelfTestRunner.check(
                                !NowPlayingLease.eligible(
                                        new JSONObject(active.toString()).put("source", source),
                                        "playing",
                                        true,
                                        Store.now()),
                                "PMS tolerance leaked to another source");
                    active.put("last_seen", Store.now() - 76);
                    SelfTestRunner.check(
                            !NowPlayingLease.eligible(active, "playing", true, Store.now()),
                            "Stale PMS snapshot renewed");
                });
        r.test(
                "Large Sony cold catalog makes progress across fixed request budgets",
                () -> {
                    r.fresh();
                    int[] calls = {0};
                    SonyCatalog catalog =
                            new SonyCatalog(r.db, null) {
                                @Override
                                JSONObject get(String path) throws Exception {
                                    Http.Budget b = Http.budget.get();
                                    if (b != null && b.remaining-- <= 0)
                                        throw new IllegalStateException("Fixture request budget");
                                    calls[0]++;
                                    JSONArray rows = new JSONArray();
                                    if (!path.contains("filter_parentId"))
                                        rows.put(
                                                new JSONObject()
                                                        .put(
                                                                "metadata",
                                                                new JSONObject()
                                                                        .put(
                                                                                "objectSubtype",
                                                                                "SHOW")
                                                                        .put(
                                                                                "title",
                                                                                "Synthetic Serial")
                                                                        .put("contentId", 1)));
                                    else if (path.contains("BUNDLE"))
                                        rows.put(
                                                new JSONObject()
                                                        .put(
                                                                "metadata",
                                                                new JSONObject()
                                                                        .put("contentId", 2)
                                                                        .put("season", 1)));
                                    else {
                                        int from =
                                                Integer.parseInt(
                                                        path.split("from=")[1].split("&")[0]);
                                        for (int i = from + 1; i <= Math.min(600, from + 15); i++)
                                            rows.put(
                                                    new JSONObject()
                                                            .put(
                                                                    "metadata",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "objectSubtype",
                                                                                    "EPISODE")
                                                                            .put(
                                                                                    "contentId",
                                                                                    1000 + i)
                                                                            .put(
                                                                                    "title",
                                                                                    "Synthetic"
                                                                                        + " Serial")
                                                                            .put("episodeNumber", i)
                                                                            .put(
                                                                                    "episodeTitle",
                                                                                    "Chapter " + i)
                                                                            .put("duration", 3000)
                                                                            .put("season", 1)
                                                                            .put("seasonNumber", 1)
                                                                            .put("year", 2020)
                                                                            .put(
                                                                                    "emfAttributes",
                                                                                    new JSONObject()
                                                                                            .put(
                                                                                                    "tv_sprite_image_url",
                                                                                                    "https://example.invalid/Show_Synthetic_Ep"
                                                                                                            + i
                                                                                                            + "_sprite.jpg"))));
                                    }
                                    return new JSONObject()
                                            .put("records", rows)
                                            .put("total", path.contains("BUNDLE") ? 1 : 600);
                                }
                            };
                    JSONObject
                            p =
                                    new JSONObject()
                                            .put("series_title", "Synthetic Serial")
                                            .put("asset_stem", "Show_Synthetic_Ep599")
                                            .put("duration", 3000)
                                            .put("sony_bundle", "1"),
                            result = null;
                    for (int attempt = 0; attempt < 5 && result == null; attempt++) {
                        Http.beginCatalog();
                        try {
                            result = catalog.provider(p);
                        } catch (IllegalStateException expected) {
                            SelfTestRunner.check(
                                    expected.getMessage().equals("Fixture request budget"),
                                    "Unexpected failure");
                        } finally {
                            Http.endCatalog();
                        }
                    }
                    SelfTestRunner.check(
                            result != null
                                    && result.optInt("episode") == 599
                                    && calls[0] < 50
                                    && catalog.pages.size() == 40,
                            "Cold pagination restarted or exceeded bounded cache");
                });
    }
}
