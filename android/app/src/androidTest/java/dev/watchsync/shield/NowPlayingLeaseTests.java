package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;

final class NowPlayingLeaseTests {
    static final class Fake implements NowPlayingLease.Gateway {
        int catalogCalls, watchingCalls;
        Http.Reply catalog, watching = new Http.Reply(204, "", 60);

        Fake() throws Exception {
            catalog =
                    new Http.Reply(
                            200,
                            new JSONObject()
                                    .put("runtime", 40)
                                    .put("season", 1)
                                    .put("number", 8)
                                    .put("ids", new JSONObject().put("trakt", 1))
                                    .toString(),
                            60);
        }

        public Http.Reply get(String path, boolean authenticated) {
            if (path.equals("/users/me/watching")) {
                watchingCalls++;
                return watching;
            }
            catalogCalls++;
            return catalog;
        }
    }

    static void check(boolean value, String reason) {
        SelfTestRunner.check(value, reason);
    }

    static void setup(SelfTestRunner r, double seconds, double accepted, double postedProgress)
            throws Exception {
        r.fresh();
        double now = Store.now();
        String viewing = "lease-fixture-" + UUID.randomUUID();
        JSONObject mapping =
                new JSONObject()
                        .put("provider_id", "lease-fixture")
                        .put("trakt_episode_id", 1)
                        .put("show_trakt_id", 1)
                        .put("season", 1)
                        .put("episode", 8)
                        .put("cast_title", "S1 E8 Test")
                        .put("duration", seconds);
        r.engine.active =
                new JSONObject()
                        .put("viewing", viewing)
                        .put("mapping", mapping)
                        .put("duration", seconds)
                        .put("position", seconds * .76)
                        .put("state", "PLAYING")
                        .put("last_seen", now)
                        .put("last_action", "start")
                        .put("last_control_source_time", accepted)
                        .put("last_control_position", seconds * postedProgress / 100)
                        .put("intervals", new JSONArray());
        r.db.put("active", r.engine.active);
        r.db.db.execSQL(
                "INSERT INTO outbox(viewing,action,episode_id,progress,status,created,response) VALUES(?,?,?,?,?,?,?)",
                new Object[] {
                    viewing,
                    "start",
                    1,
                    postedProgress,
                    "sent",
                    accepted,
                    new JSONObject().put("accepted_at", accepted).toString()
                });
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Lease refresh recognizes 69-minute playback against 40-minute catalog",
                () -> {
                    check(
                            NowPlayingLease.mismatch(4164.558, 2400)
                                    && !NowPlayingLease.mismatch(2415, 2400)
                                    && !NowPlayingLease.mismatch(2400, 4164.558),
                            "Runtime mismatch policy wrong");
                });
        r.test(
                "Lease refresh schedules before server remaining runtime expires",
                () -> {
                    double due = NowPlayingLease.dueAt(1000, 50, 2400);
                    check(due > 1000 && due < 2200 && due >= 1015, "Invalid expiry schedule");
                });
        r.test(
                "Lease refresh never submits fabricated near-end progress",
                () -> {
                    check(
                            Double.isInfinite(NowPlayingLease.dueAt(1000, 100, 2400))
                                    && Double.isInfinite(NowPlayingLease.dueAt(1000, 99.9, 2400)),
                            "Sub-second lease caused a request flood");
                });
        r.test(
                "Expired lease queues a start at actual Shield progress only",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    double before = r.engine.progress();
                    check(lease.tick(r.engine, "playing", true), "Expired lease was not renewed");
                    JSONObject queued =
                            r.db.rows("SELECT action,progress FROM outbox WHERE status='pending'")
                                    .getJSONObject(0);
                    check(
                            queued.getString("action").equals("start")
                                    && Math.abs(queued.getDouble("progress") - before) < .0001
                                    && r.engine.active.getDouble("duration") == 4164.558
                                    && r.actions("stop") == 0
                                    && before < 90,
                            "Runtime refresh changed completion/progress");
                });
        r.test(
                "Pending lease renewal suppresses duplicate queue and network reads",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    lease.tick(r.engine, "playing", true);
                    for (int i = 0; i < 5; i++)
                        check(!lease.tick(r.engine, "playing", true), "Duplicate renewal queued");
                    check(
                            r.actions("start") == 2 && f.catalogCalls == 1 && f.watchingCalls == 1,
                            "Renewal flooded API");
                });
        r.test(
                "Recent native start requires no watching poll",
                () -> {
                    setup(r, 4164.558, Store.now(), 76);
                    Fake f = new Fake();
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    for (int i = 0; i < 5; i++)
                        check(!lease.tick(r.engine, "playing", true), "Fresh start renewed early");
                    check(
                            f.catalogCalls == 1 && f.watchingCalls == 0,
                            "Fresh start polled repeatedly");
                });
        r.test(
                "Matching runtimes cause no heartbeat or watching request",
                () -> {
                    setup(r, 2400, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && f.watchingCalls == 0
                                    && r.actions("start") == 1,
                            "Normal runtime gained a heartbeat");
                });
        r.test(
                "Paused source cannot be resurrected by lease refresh",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    r.engine.active.put("state", "PAUSED");
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "paused", true)
                                    && f.catalogCalls == 0,
                            "Paused source refreshed");
                });
        r.test(
                "Identity hold skips refresh without network",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "identity_hold", true)
                                    && f.catalogCalls == 0,
                            "Held identity refreshed");
                });
        r.test(
                "Seek proof and pending seek suppress lease refresh",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    r.engine.active.put("seek_pending", true);
                    check(!lease.tick(r.engine, "playing", true), "Unsettled seek renewed");
                    r.engine
                            .active
                            .put("seek_pending", false)
                            .put("netflix_seek_identity_pending", true);
                    check(
                            !lease.tick(r.engine, "playing", true) && f.catalogCalls == 0,
                            "Unverified Netflix seek renewed");
                });
        r.test(
                "Standby/shadow mode suppresses all lease requests",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", false)
                                    && f.catalogCalls == 0,
                            "Disabled writer refreshed");
                });
        r.test(
                "Ended viewing cannot be restarted by lease refresh",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    r.engine.active.put("ended", true);
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && f.catalogCalls == 0,
                            "Ended viewing renewed");
                });
        r.test(
                "Stale playback cannot trigger lease refresh",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    r.engine.active.put("last_seen", Store.now() - 20);
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && f.catalogCalls == 0,
                            "Stale playback renewed");
                });
        r.test(
                "Another integration's newer Now Playing is preserved",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.watching =
                            new Http.Reply(
                                    200,
                                    new JSONObject()
                                            .put(
                                                    "episode",
                                                    new JSONObject()
                                                            .put(
                                                                    "ids",
                                                                    new JSONObject()
                                                                            .put("trakt", 2)))
                                            .toString(),
                                    60);
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    check(
                            !lease.tick(r.engine, "playing", true)
                                    && !lease.tick(r.engine, "playing", true)
                                    && f.watchingCalls == 1
                                    && r.actions("start") == 1,
                            "Another item was overwritten or polled repeatedly");
                });
        r.test(
                "Malformed watching response does not break normal tracking",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.watching = new Http.Reply(200, "{broken", 60);
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && r.actions("start") == 1,
                            "Malformed response triggered a write");
                });
        r.test(
                "Rate-limited watching read backs off without a write",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.watching = new Http.Reply(429, "{}", 1800);
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    check(
                            !lease.tick(r.engine, "playing", true)
                                    && lease.retryAt >= Store.now() + 1799
                                    && !lease.tick(r.engine, "playing", true)
                                    && f.watchingCalls == 1,
                            "Rate limit ignored");
                });
        r.test(
                "Runtime read failure has bounded retry and no progress mutation",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.catalog = new Http.Reply(503, "{}", 60);
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    check(
                            !lease.tick(r.engine, "playing", true)
                                    && !lease.tick(r.engine, "playing", true)
                                    && f.catalogCalls == 1
                                    && r.actions("start") == 1,
                            "Failed runtime read looped");
                });
        r.test(
                "Runtime catalog rate limits retain the server retry interval",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.catalog = new Http.Reply(429, "{}", 1800);
                    NowPlayingLease lease = new NowPlayingLease(r.db, f);
                    check(
                            !lease.tick(r.engine, "playing", true)
                                    && lease.retryAt >= Store.now() + 1799
                                    && !lease.tick(r.engine, "playing", true)
                                    && f.catalogCalls == 1
                                    && f.watchingCalls == 0,
                            "Runtime retry interval ignored");
                });
        r.test(
                "Runtime catalog identity mismatch is rejected",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    Fake f = new Fake();
                    f.catalog =
                            new Http.Reply(
                                    200,
                                    new JSONObject()
                                            .put("runtime", 40)
                                            .put("season", 1)
                                            .put("number", 8)
                                            .put("ids", new JSONObject().put("trakt", 2))
                                            .toString(),
                                    60);
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && f.watchingCalls == 0,
                            "Other episode runtime accepted");
                });
        r.test(
                "Per-viewing lease refresh budget prevents unbounded requests",
                () -> {
                    setup(r, 4164.558, Store.now() - 2400, 31);
                    r.db.put(
                            "lease_budget:" + r.engine.active.getString("viewing"),
                            new JSONObject().put("refreshes", 20));
                    Fake f = new Fake();
                    check(
                            !new NowPlayingLease(r.db, f).tick(r.engine, "playing", true)
                                    && f.watchingCalls == 0
                                    && r.actions("start") == 1,
                            "Refresh budget exceeded");
                });
        r.test(
                "Cached episode runtime survives a lease-worker restart",
                () -> {
                    setup(r, 4164.558, Store.now(), 76);
                    Fake f = new Fake();
                    new NowPlayingLease(r.db, f).tick(r.engine, "playing", true);
                    new NowPlayingLease(r.db, f).tick(r.engine, "playing", true);
                    check(
                            f.catalogCalls == 1 && f.watchingCalls == 0,
                            "Restart refetched cached runtime");
                });
    }
}
