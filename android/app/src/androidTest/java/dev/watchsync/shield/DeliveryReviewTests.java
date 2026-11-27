package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

final class DeliveryReviewTests {
    static void run(SelfTestRunner r) {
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
                    } finally {
                        CastAuthTests.erase(context);
                    }
                });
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
