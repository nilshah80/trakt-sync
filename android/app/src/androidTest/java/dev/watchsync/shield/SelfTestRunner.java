package dev.watchsync.shield;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

/** Runs in the isolated test package UID; no network writes or playback controls. */
public final class SelfTestRunner extends Instrumentation {
    interface Test {
        void run() throws Exception;
    }

    int passed, failed;
    StringBuilder failures = new StringBuilder();
    String scope = "";
    String liveCastPin = "";

    public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args != null) {
            scope = args.getString("scope", "");
            liveCastPin = args.getString("live_cast_pin", "");
        }
        start();
    }

    void test(String name, Test test) {
        try {
            test.run();
            passed++;
        } catch (Throwable e) {
            failed++;
            failures.append(name)
                    .append(": ")
                    .append(e.getClass().getSimpleName())
                    .append(" ")
                    .append(e.getMessage())
                    .append('\n');
        }
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    Store db;
    Engine engine;
    String dbName;

    void fresh() throws Exception {
        if (db != null) {
            db.db.close();
            getTargetContext().deleteDatabase(dbName);
        }
        dbName = "selftest-" + UUID.randomUUID() + ".db";
        db = new Store(getTargetContext(), dbName);
        engine = new Engine(db);
    }

    JSONObject mapping(String id) throws Exception {
        return new JSONObject()
                .put("provider_id", id)
                .put("trakt_episode_id", id.equals("a") ? 1 : 2)
                .put("cast_title", "S1 E1 Test")
                .put("duration", 100);
    }

    JSONObject point(double time, double pos, String state, String id) throws Exception {
        return new JSONObject()
                .put("time", time)
                .put("position", pos)
                .put("duration", 100)
                .put("state", state)
                .put("provider_id", id)
                .put("title", "S1 E1 Test")
                .put("app", "JioHotstar")
                .put("speed", 1)
                .put("session_id", "1")
                .put("idle_reason", "FINISHED");
    }

    void send(double time, double pos, String state, String id) throws Exception {
        engine.observe(point(time, pos, state, id), mapping(id));
    }

    int actions(String action) throws Exception {
        return db.rows("SELECT count(*) AS count FROM outbox WHERE action=?", action)
                .getJSONObject(0)
                .getInt("count");
    }

    boolean pauseCleared(double progress, String action, Http.Reply watching) throws Exception {
        fresh();
        db.db.execSQL(
                "INSERT INTO"
                    + " outbox(id,viewing,action,episode_id,media_id,media_type,progress,status)"
                    + " VALUES(1,'fixture',?,1,1,'episode',?,'needs_review')",
                new Object[] {action, progress});
        Writer writer =
                new Writer(
                        db,
                        null,
                        (path, payload, authenticated) -> {
                            check(
                                    path.equals("/users/me/watching")
                                            && payload == null
                                            && authenticated,
                                    "Pause reconciliation attempted another API operation");
                            return watching;
                        });
        boolean cleared =
                writer.reconcileEarlyPause(
                        db.rows("SELECT * FROM outbox WHERE id=1").getJSONObject(0));
        JSONObject saved = db.rows("SELECT * FROM outbox WHERE id=1").getJSONObject(0);
        check(
                saved.getDouble("progress") == progress
                        && saved.getString("status")
                                .equals(cleared ? "pause_verified_cleared" : "needs_review"),
                "Pause reconciliation changed progress or failed to persist its outcome");
        return cleared;
    }

    void play() throws Exception {
        for (int i = 0; i <= 95; i += 5) send(i, i, "PLAYING", "a");
    }

    void netflix(double time, double pos, String state) throws Exception {
        engine.observe(
                point(time, pos, state, "netflix:12").put("app", "Netflix"), mapping("netflix:12"));
    }

    JSONObject seekHold(double time, boolean retain) throws Exception {
        return new JSONObject()
                .put("app", "Netflix")
                .put("state", "IDENTITY_HOLD")
                .put("time", time)
                .put("same_episode_seek_pending", true)
                .put("keep_current_now_playing", retain)
                .put("retained_provider_id", "netflix:12");
    }

    String fixture(String name) throws Exception {
        try (java.io.InputStream in = getTargetContext().getAssets().open(name)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] bytes = new byte[4096];
            int n;
            while ((n = in.read(bytes)) >= 0) b.write(bytes, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static final String PLEX_A = "plex://episode/5d9c1276ba6eb9001fc15589",
            PLEX_B = "plex://episode/5d9c1276ba6eb9001fc1558d";

    JSONObject hook(String event, String guid, double position) throws Exception {
        return new JSONObject()
                .put("event", event)
                .put("Server", new JSONObject().put("uuid", "fixture-server"))
                .put("Player", new JSONObject().put("uuid", "fixture-player"))
                .put("Account", new JSONObject().put("id", 1))
                .put(
                        "Metadata",
                        new JSONObject()
                                .put("type", "episode")
                                .put("guid", guid)
                                .put("duration", 100000)
                                .put("viewOffset", position * 1000));
    }

    JSONObject hookBinding() throws Exception {
        return new JSONObject()
                .put("server", "fixture-server")
                .put("player", "fixture-player")
                .put("account", "1");
    }

    final class PlexRig extends PlexAccount {
        JSONObject cfg, row;
        boolean absent, unavailable;
        int calls;

        PlexRig() throws Exception {
            super(getTargetContext());
            cfg =
                    new JSONObject()
                            .put("token", "fixture-only")
                            .put(
                                    "webhook",
                                    new JSONObject().put("enabled", true).put("registered", true))
                            .put("linked_at", 1)
                            .put("binding", hookBinding().put("connection_index", 0))
                            .put(
                                    "servers",
                                    new JSONArray()
                                            .put(
                                                    new JSONObject()
                                                            .put("id", "fixture-server")
                                                            .put(
                                                                    "bases",
                                                                    new JSONArray()
                                                                            .put(
                                                                                    "https://fixture.invalid"))));
            String ip = PlexServerSource.localAddresses().iterator().next();
            row =
                    new JSONObject()
                            .put("type", "episode")
                            .put("guid", PLEX_A)
                            .put("grandparentTitle", "Chuck")
                            .put("title", "Title")
                            .put("parentIndex", 3)
                            .put("index", 5)
                            .put("duration", 100000)
                            .put("viewOffset", 20000)
                            .put(
                                    "Player",
                                    new JSONObject()
                                            .put("platform", "Android")
                                            .put("address", ip)
                                            .put("machineIdentifier", "fixture-player")
                                            .put("state", "playing"));
        }

        JSONObject config() throws Exception {
            return new JSONObject(cfg.toString());
        }

        void patch(JSONObject changes, double generation) throws Exception {
            java.util.Iterator<String> it = changes.keys();
            while (it.hasNext()) {
                String key = it.next();
                cfg.put(key, changes.get(key));
            }
        }

        Http.Reply sessions(JSONObject server, int index) throws Exception {
            calls++;
            if (unavailable) throw new java.io.IOException("Synthetic PMS outage");
            return new Http.Reply(
                    200,
                    new JSONObject()
                            .put(
                                    "MediaContainer",
                                    new JSONObject()
                                            .put(
                                                    "Metadata",
                                                    absent
                                                            ? new JSONArray()
                                                            : new JSONArray().put(row)))
                            .toString(),
                    60);
        }
    }

    PlexServerSource rigSource(PlexRig rig, PlexWebhookJournal j) {
        try {
            db.put("plex_webhook_listener", new JSONObject().put("running", true));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return new PlexServerSource(getTargetContext(), db, j, rig) {
            String otherPlayer() {
                return "";
            }
        };
    }

    JSONObject plexMap(JSONObject point, long id) throws Exception {
        return new JSONObject()
                .put("provider_id", point.getString("provider_id"))
                .put("cast_title", point.getString("title"))
                .put("duration", point.getDouble("duration"))
                .put("trakt_episode_id", id);
    }

    int localRequest(int port, String path, String method, byte[] body) throws Exception {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            java.io.OutputStream out = socket.getOutputStream();
            out.write(
                    (method
                                    + " "
                                    + path
                                    + " HTTP/1.1\r\n"
                                    + "Host: localhost\r\n"
                                    + "Content-Type: application/json\r\n"
                                    + "Content-Length: "
                                    + body.length
                                    + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            String line = PlexWebhookHttp.line(socket.getInputStream(), 1024);
            return Integer.parseInt(line.split(" ")[1]);
        }
    }

    void appleTests() {
        AppleTVTests.run(this);
        AppleOwnershipTests.run(this);
        ApplePlayerLabelTests.run(this);
        AppleAccountTests.run(this);
        AppleResumeAnchorTests.run(this);
        AppleZeroStartTests.run(this);
        AppleMovieTests.run(this);
        AppleMovieRecordTests.run(this);
        AppleMovieEndTests.run(this);
        AppleEpisodeEndTests.run(this);
    }

    public void onStart() {
        if ("diagnostics".equals(scope)) {
            PlaybackDiagnosticsTests.run(this);
            finishTests();
            return;
        }
        if ("netflix".equals(scope)) {
            NetflixSourceTests.run(this);
            NetflixHistoryProofTests.run(this);
            NetflixMovieTests.run(this);
            NetflixMovieCreditsTests.run(this);
            finishTests();
            return;
        }
        if ("sony".equals(scope)) {
            SonySourceTests.run(this);
            SonyEpisodeOrderTests.run(this);
            LocalPlaybackTests.run(this);
            finishTests();
            return;
        }
        if ("prime-catalog".equals(scope)) {
            PrimeEpisodeMatchTests.run(this);
        PrimeParentTitleTests.run(this);
            PendingCatalogTests.run(this);
            PrimeMovieEditionTests.run(this);
            finishTests();
            return;
        }
        if ("now-playing".equals(scope)) {
            NowPlayingLeaseTests.run(this);
            NowPlayingVerifierTests.run(this);
            CompletionRecheckTests.run(this);
            finishTests();
            return;
        }
        if ("hotstar".equals(scope)) {
            HotstarTests.run(this);
            HotstarMovieTests.run(this);
            HotstarLocalMovieTests.run(this);
            HotstarIdentityTests.run(this);
            HotstarAccountTests.run(this);
            HotstarOrderTests.run(this);
            HotstarAnchorTests.run(this);
            finishTests();
            return;
        }
        if ("local-playback".equals(scope)) {
            LocalPlaybackTests.run(this);
            finishTests();
            return;
        }
        if ("pending-catalog".equals(scope)) {
            PendingCatalogTests.run(this);
            finishTests();
            return;
        }
        if ("setup-auth-live".equals(scope) || "setup-auth-reopen".equals(scope)) {
            LiveSetupTests.run(this, "setup-auth-reopen".equals(scope));
            finishTests();
            return;
        }
        if ("setup".equals(scope) || "setup-live".equals(scope)) {
            OnboardingTests.run(this);
            if ("setup-live".equals(scope)) OnboardingTests.liveCast(this);
            finishTests();
            return;
        }
        if ("lifecycle".equals(scope)) {
            LifecycleTests.run(this);
            finishTests();
            return;
        }
        if ("second".equals(scope)) {
            SecondPassTests.run(this);
            finishTests();
            return;
        }
        if (!"apple".equals(scope)) {
            SecondPassTests.run(this);
            ViewingResumeTests.run(this);
            CompletionPolicyTests.run(this);
            DeliveryReviewTests.run(this);
            PlexIdentityTests.run(this);
        }
        if ("apple".equals(scope)) {
            appleTests();
            finishTests();
            return;
        }

        if ("review".equals(scope)) {
            PendingCatalogTests.run(this);
            HotstarAssetCatalogTests.run(this);
            HotstarAssetBoundaryTests.run(this);
            VaultAccountTests.run(this);
            LifecycleTests.run(this);
            PersistenceTests.run(this);
            SonySourceTests.run(this);
            NetflixSourceTests.run(this);
            CompletionRecheckTests.run(this);
            HistoryCatalogRepairTests.run(this);
            finishTests();
            return;
        }

        test(
                "early FINISHED remains partial",
                () -> {
                    fresh();
                    for (int i = 0; i <= 30; i += 5) send(i, i, "PLAYING", "a");
                    send(31, 30, "IDLE", "a");
                    send(36, 30, "IDLE", "a");
                    check(
                            actions("stop") == 0 && !engine.active.optBoolean("completed"),
                            "Early stop marked watched");
                });
        test(
                "progress-based completion includes seeks per user policy",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 98, "PLAYING", "a");
                    send(15, 99, "IDLE", "a");
                    send(20, 99, "IDLE", "a");
                    check(
                            actions("stop") == 1 && engine.coverage() < 10,
                            "Progress policy or diagnostic coverage changed");
                });
        test(
                "qualified completion is written once",
                () -> {
                    fresh();
                    play();
                    send(96, 96, "IDLE", "a");
                    send(101, 96, "IDLE", "a");
                    send(106, 96, "IDLE", "a");
                    check(
                            actions("stop") == 1 && engine.active.optBoolean("completed"),
                            "Completion dedup failed");
                });
        test(
                "auto-next finalizes then starts",
                () -> {
                    fresh();
                    play();
                    send(100, 0, "PLAYING", "b");
                    send(105, 5, "PLAYING", "b");
                    check(
                            actions("stop") == 1
                                    && actions("start") == 2
                                    && engine.active
                                            .getJSONObject("mapping")
                                            .getString("provider_id")
                                            .equals("b"),
                            "Automatic next failed");
                });
        test(
                "pause/resume controls are deduplicated",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 10, "PAUSED", "a");
                    send(15, 10, "PAUSED", "a");
                    send(20, 10, "PLAYING", "a");
                    send(25, 15, "PLAYING", "a");
                    check(
                            actions("start") == 2
                                    && actions("pause") == 1
                                    && engine.coverage() == 10,
                            "Pause/resume failed");
                });
        test(
                "standby time adds no coverage",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 10, "PLAYING", "a");
                    double before = engine.coverage();
                    engine.standby();
                    engine = new Engine(db);
                    send(3610, 10, "PLAYING", "a");
                    check(
                            engine.coverage() == before && actions("stop") == 0,
                            "Standby counted as viewing");
                    send(3615, 15, "PLAYING", "a");
                    check(engine.coverage() == before + 5, "Resume failed to count real playback");
                });
        test(
                "unfinished viewing survives multi-day break",
                () -> {
                    fresh();
                    for (int i = 0; i <= 45; i += 5) send(i, i, "PLAYING", "a");
                    send(46, 45, "IDLE", "a");
                    send(51, 45, "IDLE", "a");
                    JSONObject prior = db.get("resume:a");
                    String viewing = prior.getString("viewing");
                    prior.put("ended_at", Store.now() - 172800);
                    db.put("resume:a", prior);
                    double before = engine.coverage();
                    engine = new Engine(db);
                    send(200000, 45, "PLAYING", "a");
                    send(200005, 50, "PLAYING", "a");
                    check(
                            engine.active.getString("viewing").equals(viewing)
                                    && engine.coverage() == before,
                            "Old unfinished coverage expired or gap counted");
                    send(200010, 55, "PLAYING", "a");
                    check(engine.coverage() == before + 5, "Multi-day resume failed");
                });
        test(
                "observer restart excludes missing interval",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 10, "PLAYING", "a");
                    engine = new Engine(db);
                    send(100, 90, "PLAYING", "a");
                    send(105, 95, "PLAYING", "a");
                    send(110, 96, "IDLE", "a");
                    send(115, 96, "IDLE", "a");
                    check(
                            actions("stop") == 1 && engine.coverage() < 20,
                            "Progress completion or restart-gap coverage wrong");
                });
        test(
                "buffering stale identity is ignored",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    JSONObject p = point(10, 0, "BUFFERING", "b").put("duration", 0);
                    engine.observe(p, null);
                    check(
                            engine.active
                                            .getJSONObject("mapping")
                                            .getString("provider_id")
                                            .equals("a")
                                    && actions("stop") == 0,
                            "Buffering switched identity");
                });
        test(
                "identity conflicts pause tracking",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    engine.observe(point(10, 10, "PLAYING", "a").put("title", "S3 E4 Wrong"), null);
                    check(
                            actions("pause") == 1 && actions("stop") == 0,
                            "Conflicting identity accepted");
                });
        test(
                "repeated intervals count once",
                () -> {
                    JSONArray x =
                            new JSONArray()
                                    .put(new JSONArray().put(0).put(20))
                                    .put(new JSONArray().put(5).put(15))
                                    .put(new JSONArray().put(20).put(30));
                    JSONArray result = Engine.merge(x);
                    check(
                            result.length() == 1 && result.getJSONArray(0).getDouble(1) == 30,
                            "Coverage double counted");
                });
        test(
                "Tracker public fixture exact identity",
                () -> {
                    JSONObject p =
                            HotstarCatalog.parsePublic(
                                    fixture("tracker_episode.html"), "1271336284");
                    check(
                            p.getString("series_name").equals("Tracker")
                                    && p.getInt("season") == 2
                                    && p.getInt("episode") == 19
                                    && p.getDouble("duration") == 2524,
                            "Tracker parse failed");
                });
        test(
                "Cupertino public fixture exact identity",
                () -> {
                    JSONObject p =
                            HotstarCatalog.parsePublic(
                                    fixture("cupertino_episode.html"), "1271722703");
                    check(
                            p.getString("series_name").equals("Cupertino")
                                    && p.getInt("season") == 1
                                    && p.getInt("episode") == 6,
                            "Cupertino parse failed");
                });
        test(
                "wrong canonical episode rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        HotstarCatalog.parsePublic(fixture("tracker_episode.html"), "999");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Wrong episode accepted");
                });
        test(
                "generic HTML rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        HotstarCatalog.parsePublic("<title>JioHotstar</title>", "999");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Missing metadata accepted");
                });
        test(
                "TLS redirect boundaries",
                () -> {
                    URL start = new URL("https://api.trakt.tv/users/me/watching");
                    check(
                            !Http.allowedRedirect(start, new URL("http://api.trakt.tv/"))
                                    && !Http.allowedRedirect(
                                            start, new URL("https://other.example/"))
                                    && Http.allowedRedirect(
                                            start, new URL("https://api.trakt.tv/new")),
                            "Credential redirect boundary failed");
                });
        test(
                "Cast playback controls prohibited",
                () -> {
                    boolean rejected = false;
                    try {
                        new CastClient("")
                                .send(
                                        "receiver-0",
                                        CastClient.MEDIA,
                                        new JSONObject().put("type", "PLAY"));
                    } catch (SecurityException e) {
                        rejected = true;
                    }
                    check(rejected, "Cast control command accepted");
                });
        test(
                "uncertain stop recovery",
                () -> {
                    fresh();
                    play();
                    send(100, 96, "IDLE", "a");
                    send(105, 96, "IDLE", "a");
                    db.db.execSQL("UPDATE outbox SET status='sending'");
                    db.recover();
                    check(
                            db.rows("SELECT status FROM outbox WHERE action='stop'")
                                    .getJSONObject(0)
                                    .getString("status")
                                    .equals("uncertain"),
                            "Uncertain history write could repeat");
                });
        test(
                "encrypted credential storage",
                () -> {
                    final File folder =
                            new File(getTargetContext().getFilesDir(), "vault-selftest");
                    folder.mkdirs();
                    Context wrapped =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return folder;
                                }
                            };
                    Vault v = new Vault(wrapped);
                    v.save(
                            new JSONObject()
                                    .put("access_token", "test-secret-never-log")
                                    .put("execute", false));
                    byte[] raw = Files.readAllBytes(new File(folder, "vault.bin").toPath());
                    check(
                            !new String(raw, StandardCharsets.ISO_8859_1)
                                    .contains("test-secret-never-log"),
                            "Plaintext credentials persisted");
                    check(
                            new Vault(wrapped)
                                    .get()
                                    .getString("access_token")
                                    .equals("test-secret-never-log"),
                            "Vault reload failed");
                    new File(folder, "vault.bin").delete();
                    folder.delete();
                });
        test(
                "reprovision preserves Shield-owned rotated credentials",
                () -> {
                    fresh();
                    final File folder =
                            new File(getTargetContext().getFilesDir(), "vault-rotation-selftest");
                    folder.mkdirs();
                    Context wrapped =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return folder;
                                }
                            };
                    Vault v = new Vault(wrapped);
                    JSONObject current =
                            new JSONObject()
                                    .put("client_id", "public-client-fixture")
                                    .put("access_token", "current-fixture-access")
                                    .put("refresh_token", "current-fixture-refresh")
                                    .put("created_at", 100)
                                    .put("expires_in", 200)
                                    .put("execute", true);
                    v.save(current);
                    JSONObject stale =
                            new JSONObject(current.toString())
                                    .put("access_token", "old-fixture-access")
                                    .put("refresh_token", "old-fixture-refresh")
                                    .put("cast_pin", new String(new char[64]).replace('\0', '0'))
                                    .put("username", "example-user");
                    Store.write(
                            new File(folder, "bootstrap.json"),
                            new JSONObject()
                                    .put("config", stale)
                                    .toString()
                                    .getBytes(StandardCharsets.UTF_8));
                    v.consume(wrapped, db);
                    check(
                            v.get().getString("refresh_token").equals("current-fixture-refresh")
                                    && !new File(folder, "bootstrap.json").exists(),
                            "Stale provisioning replaced native refresh token");
                    new File(folder, "vault.bin").delete();
                    folder.delete();
                });
        test(
                "state bootstrap is idempotent",
                () -> {
                    fresh();
                    JSONObject state =
                            new JSONObject()
                                    .put(
                                            "kv",
                                            new JSONObject()
                                                    .put(
                                                            "active",
                                                            new JSONObject().put("value", 1)))
                                    .put("mappings", new JSONArray());
                    db.importState(state);
                    state.getJSONObject("kv").getJSONObject("active").put("value", 2);
                    db.importState(state);
                    check(db.get("active").getInt("value") == 1, "Bootstrap overwrote live state");
                });
        test(
                "early pause 422 requires verified desired state",
                () -> {
                    Http.Reply empty = new Http.Reply(204, "", 60),
                            same = new Http.Reply(200, "{\"episode\":{\"ids\":{\"trakt\":1}}}", 60),
                            other =
                                    new Http.Reply(
                                            200, "{\"episode\":{\"ids\":{\"trakt\":2}}}", 60),
                            invalid = new Http.Reply(200, "{}", 60),
                            unauthorized = new Http.Reply(401, "{}", 60);
                    check(
                            pauseCleared(0.23, "pause", empty)
                                    && pauseCleared(0.23, "pause", other),
                            "Confirmed paused state not recognized");
                    check(
                            !pauseCleared(0.23, "pause", same)
                                    && !pauseCleared(0.23, "pause", invalid)
                                    && !pauseCleared(0.23, "pause", unauthorized)
                                    && !pauseCleared(0.23, "stop", empty),
                            "Unverified target state was dismissed");
                });
        test(
                "Sony ad clock never adds coverage or completes",
                () -> {
                    fresh();
                    JSONObject m = mapping("sony:a");
                    engine.observe(point(0, 70, "PLAYING", "sony:a").put("app", "Sony LIV"), m);
                    engine.observe(point(5, 75, "PLAYING", "sony:a").put("app", "Sony LIV"), m);
                    engine.observe(point(10, 80, "PLAYING", "sony:a").put("app", "Sony LIV"), m);
                    double before = engine.coverage();
                    for (int i = 0; i <= 30; i += 5)
                        engine.observe(
                                point(15 + i, i, "AD_HOLD", "sony:a")
                                        .put("app", "Sony LIV")
                                        .put("hold_reason", "ad_or_nonseekable"),
                                null);
                    check(
                            engine.coverage() == before
                                    && engine.active.getDouble("position") == 80
                                    && !engine.active.optBoolean("ended")
                                    && actions("stop") == 0
                                    && actions("pause") == 1,
                            "Ad changed programme coverage or completed it");
                    engine.observe(point(50, 80, "PLAYING", "sony:a").put("app", "Sony LIV"), m);
                    engine.observe(point(55, 85, "PLAYING", "sony:a").put("app", "Sony LIV"), m);
                    check(
                            engine.coverage() == before + 5 && actions("start") == 2,
                            "Programme did not resume after ad");
                });
        test(
                "Sony asset extraction strips URL secrets",
                () -> {
                    String stem =
                            SonySource.asset(
                                    "https://securetoken.sonyliv.com/DASH/abc/Show_Set_Adaalat_Ep0227_HD_std.mpd?token=secret");
                    check(
                            stem.equals("Show_Set_Adaalat_Ep0227")
                                    && !stem.contains("secret")
                                    && SonySource.asset(
                                                    "https://evil.example/Show_Set_Adaalat_Ep0227_HD.mpd")
                                            .isEmpty(),
                            "Unsafe Sony asset identity");
                });
        test(
                "Sony provider title variants and sprite identity",
                () -> {
                    check(
                            SonyCatalog.titleKey("K.D On The Dock")
                                    .equals(SonyCatalog.titleKey("K. D. In Dock")),
                            "Expected title variant rejected");
                    check(
                            !SonyCatalog.titleKey("K.D The Killer")
                                    .equals(SonyCatalog.titleKey("K. D. In Dock")),
                            "Different title matched");
                    JSONObject m =
                            new JSONObject()
                                    .put(
                                            "emfAttributes",
                                            new JSONObject()
                                                    .put(
                                                            "tv_sprite_image_url",
                                                            "https://sprite.sonyliv.com/Show_Set_Adaalat_Ep0227_HD_640.jpg"));
                    check(
                            SonyCatalog.assetMatches(m, "Show_Set_Adaalat_Ep0227")
                                    && !SonyCatalog.assetMatches(m, "Show_Set_Adaalat_Ep0228"),
                            "Different asset matched");
                });
        test(
                "Sony ad IDLE cannot terminate programme",
                () -> {
                    SonySource source = new SonySource(null);
                    source.programme =
                            point(1, 99, "PLAYING", "sony:a").put("series_title", "Show");
                    JSONObject idle = point(2, 100, "IDLE", "sony:a").put("title", "Show");
                    check(source.terminal(idle) != null, "Real terminal sample rejected");
                    source.held = true;
                    check(source.terminal(idle) == null, "Ad end terminated programme");
                    source.held = false;
                    check(
                            source.terminal(new JSONObject(idle.toString()).put("position", 0))
                                    == null,
                            "Reset ad clock terminated programme");
                });
        test(
                "explicit watched request retains true partial coverage and deduplicates",
                () -> {
                    fresh();
                    send(0, 94, "PLAYING", "a");
                    send(5, 95, "PLAYING", "a");
                    double before = engine.coverage();
                    engine.manualWatched(1);
                    engine.manualWatched(1);
                    check(
                            actions("stop") == 1
                                    && engine.coverage() == before
                                    && engine.progress() == 95
                                    && engine.active
                                            .optString("end_reason")
                                            .equals("explicit_user_mark_watched"),
                            "Manual completion changed evidence or duplicated stop");
                });
        test(
                "manual watched rejects mismatched episode",
                () -> {
                    fresh();
                    send(0, 94, "PLAYING", "a");
                    send(5, 95, "PLAYING", "a");
                    boolean rejected = false;
                    try {
                        engine.manualWatched(2);
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected && actions("stop") == 0, "Manual action wrote wrong episode");
                });
        test(
                "Netflix resumed late completes by progress without fabricated coverage",
                () -> {
                    fresh();
                    JSONObject m = mapping("netflix:a");
                    for (int i = 0; i < 4; i++)
                        engine.observe(
                                point(i * 5, 80 + i * 5, "PLAYING", "netflix:a")
                                        .put("app", "Netflix"),
                                m);
                    engine.observe(point(20, 96, "IDLE", "netflix:a").put("app", "Netflix"), m);
                    engine.observe(point(25, 96, "IDLE", "netflix:a").put("app", "Netflix"), m);
                    check(
                            actions("stop") == 1
                                    && engine.coverage() < 20
                                    && engine.active.optBoolean("completed"),
                            "Cross-device handoff completion failed");
                });
        test(
                "Netflix pause above ninety does not complete",
                () -> {
                    fresh();
                    JSONObject m = mapping("netflix:a");
                    engine.observe(point(0, 94, "PLAYING", "netflix:a").put("app", "Netflix"), m);
                    engine.observe(point(5, 95, "PLAYING", "netflix:a").put("app", "Netflix"), m);
                    engine.observe(point(10, 96, "PAUSED", "netflix:a").put("app", "Netflix"), m);
                    check(
                            actions("stop") == 0 && actions("pause") == 1,
                            "Pause created watched history");
                });
        test(
                "Netflix stale and reset identities are held",
                () -> {
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 1000)
                                    .put("metadata_bookmark_raw", 100)
                                    .put("account_activity_at", 1000000);
                    check(
                            NetflixSource.coherent(m, 110, 1100, 1090, 0, ""),
                            "Fresh coherent identity rejected");
                    check(
                            !NetflixSource.coherent(m, 110, 1200, 1000, 0, "")
                                    && !NetflixSource.coherent(m, 500, 1100, 1090, 0, "")
                                    && !NetflixSource.coherent(m, 110, 1100, 1090, 1095, "12"),
                            "Stale/reset/wrong clock accepted");
                });
        test(
                "Pause reconciliation at high progress requires readback proof",
                () -> {
                    check(
                            pauseCleared(95, "pause", new Http.Reply(204, "", 60)),
                            "Confirmed clear not recognized");
                    check(
                            !pauseCleared(
                                            95,
                                            "pause",
                                            new Http.Reply(
                                                    200,
                                                    "{\"episode\":{\"ids\":{\"trakt\":1}}}",
                                                    60))
                                    && !pauseCleared(-1, "pause", new Http.Reply(204, "", 60))
                                    && !pauseCleared(101, "pause", new Http.Reply(204, "", 60)),
                            "Live target or invalid progress incorrectly cleared");
                });
        test(
                "Netflix receiver label uses native clock and identity",
                () -> {
                    check(
                            SyncService.readNetflixSource(null)
                                    && SyncService.readNetflixSource(new JSONObject())
                                    && SyncService.readNetflixSource(
                                            new JSONObject().put("app", "Netflix"))
                                    && !SyncService.readNetflixSource(
                                            new JSONObject().put("app", "Sony LIV")),
                            "Receiver label prevented native Netflix observation");
                });
        test(
                "Another local player ends retained paused Netflix session",
                () -> {
                    check(
                            NetflixSource.otherPlaybackTakesOver(
                                            android.media.session.PlaybackState.STATE_PAUSED, true)
                                    && !NetflixSource.otherPlaybackTakesOver(
                                            android.media.session.PlaybackState.STATE_PAUSED, false)
                                    && !NetflixSource.otherPlaybackTakesOver(
                                            android.media.session.PlaybackState.STATE_PLAYING,
                                            true),
                            "Local handoff confused pause with end");
                });
        test(
                "Netflix currentEpisode hint requires local boundary or accepted continuity",
                () -> {
                    JSONObject h =
                            new JSONObject()
                                    .put("netflix_id", 13)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 2)
                                    .put("episode", 5)
                                    .put("metadata_duration_raw", 2446)
                                    .put("metadata_bookmark_raw", 172);
                    check(
                            !NetflixSource.eligibleHint(h, null, 180, 1100, 1090, 0, "12")
                                    && !NetflixSource.eligibleHint(
                                            h, null, 180, 1100, 1090, 1095, "13"),
                            "Account-only hint trusted without local item boundary");
                    check(
                            NetflixSource.eligibleHint(h, null, 180, 1100, 1090, 1095, "12")
                                    && NetflixSource.eligibleHint(h, h, 180, 1100, 1090, 0, ""),
                            "Verified boundary/continuity hint rejected");
                    check(
                            !NetflixSource.eligibleHint(h, null, 600, 1100, 1090, 1095, "12")
                                    && !NetflixSource.eligibleHint(
                                            h, null, 180, 1300, 1090, 1095, "12"),
                            "Wrong-clock/stale hint accepted");
                });
        test(
                "Prime public fixture exact GTI and runtime",
                () -> {
                    JSONObject m =
                            PrimeCatalog.parsePublic(
                                    fixture("prime_episode.html"),
                                    "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e");
                    check(
                            m.getString("series_name").equals("The Terminal List")
                                    && m.getInt("season") == 1
                                    && m.getInt("episode") == 5
                                    && m.getString("episode_name").equals("Disruption")
                                    && m.getDouble("duration") == 3203,
                            "Prime identity mismatch");
                });
        test(
                "Prime wrong GTI and malformed input rejected",
                () -> {
                    check(
                            !PrimeCatalog.validGti("https://other.example/id")
                                    && !PrimeCatalog.validGti("amzn1.dv.gti.../secret"),
                            "Unsafe GTI accepted");
                    boolean rejected = false;
                    try {
                        PrimeCatalog.parsePublic(
                                fixture("prime_episode.html"),
                                "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4f");
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Wrong Prime episode accepted");
                });
        test(
                "Prime conflicting episode sequence rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        PrimeCatalog.parsePublic(
                                fixture("prime_episode.html")
                                        .replace("\"sequenceNumber\": 5", "\"sequenceNumber\": 6"),
                                "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e");
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Conflicting sequence accepted");
                });
        test(
                "Prime unknown duration not fabricated",
                () -> {
                    boolean rejected = false;
                    try {
                        PrimeCatalog.parsePublic(
                                fixture("prime_episode.html")
                                        .replace("\"duration\": 3203", "\"duration\": -1"),
                                "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e");
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Missing runtime accepted");
                });
        test(
                "Prime long-lived local clock requires Cast agreement",
                () -> {
                    String id = "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e";
                    double position =
                            PlaybackClocks.project(
                                    120,
                                    android.media.session.PlaybackState.STATE_PLAYING,
                                    1,
                                    300000);
                    check(
                            position == 420
                                    && PrimeSource.coherent(id, id, 421, position)
                                    && !PrimeSource.coherent(id, id, 600, position)
                                    && !PrimeSource.coherent(id, "other", 421, position),
                            "Prime stale/mismatched clock accepted");
                    check(
                            PlaybackClocks.project(
                                            120,
                                            android.media.session.PlaybackState.STATE_PAUSED,
                                            1,
                                            300000)
                                    == 120,
                            "Paused clock advanced");
                });
        test(
                "Prime explicit ad and nonseekable holds",
                () -> {
                    check(
                            PrimeSource.adHold(new JSONObject().put("seek_available", false))
                                    && PrimeSource.adHold(
                                            new JSONObject()
                                                    .put("seek_available", true)
                                                    .put("ad_break", true))
                                    && !PrimeSource.adHold(
                                            new JSONObject().put("seek_available", true)),
                            "Prime hold signal ignored");
                });
        test(
                "Prime live runtime conflict rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        PrimeCatalog.enrich(
                                new JSONObject().put("reported_duration", 60),
                                new JSONObject()
                                        .put("duration", 3203)
                                        .put("cast_title", "S1 E5 Disruption"));
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Prime runtime mismatch accepted");
                });
        test(
                "Cast gap cannot replay stale Netflix identity over Prime",
                () -> {
                    check(
                            !SyncService.readNetflixSource(null, "Prime Video", "")
                                    && !SyncService.readNetflixSource(null, "JioHotstar", "")
                                    && SyncService.readNetflixSource(null, "Netflix", "")
                                    && SyncService.readNetflixSource(null, "", ""),
                            "Cast gap substituted an old Netflix item");
                });
        test(
                "Prime Cast gap alone is never playback completion",
                () -> {
                    String id = "amzn1.dv.gti.45a6d406-c79a-44cf-b71f-7e5ba85e8a4e";
                    check(
                            PrimeSource.localEnd(
                                            id,
                                            id,
                                            android.media.session.PlaybackState.STATE_STOPPED,
                                            false)
                                    && !PrimeSource.localEnd(
                                            id,
                                            id,
                                            android.media.session.PlaybackState.STATE_PLAYING,
                                            false)
                                    && !PrimeSource.localEnd(
                                            id,
                                            id,
                                            android.media.session.PlaybackState.STATE_PAUSED,
                                            false)
                                    && !PrimeSource.localEnd(
                                            id,
                                            id,
                                            android.media.session.PlaybackState.STATE_ERROR,
                                            false)
                                    && !PrimeSource.localEnd(
                                            id,
                                            "other",
                                            android.media.session.PlaybackState.STATE_STOPPED,
                                            false)
                                    && !PrimeSource.localEnd(
                                            id,
                                            id,
                                            android.media.session.PlaybackState.STATE_STOPPED,
                                            true),
                            "Unconfirmed or ad-held local state terminated Prime viewing");
                });
        test(
                "Prime stopped late join writes one watched event by progress",
                () -> {
                    fresh();
                    JSONObject m = mapping("prime:a");
                    engine.observe(point(0, 92, "PLAYING", "prime:a").put("app", "Prime Video"), m);
                    engine.observe(point(5, 93, "PLAYING", "prime:a").put("app", "Prime Video"), m);
                    engine.observe(point(10, 94, "IDLE", "prime:a").put("app", "Prime Video"), m);
                    engine.observe(point(15, 94, "IDLE", "prime:a").put("app", "Prime Video"), m);
                    engine.observe(point(20, 94, "IDLE", "prime:a").put("app", "Prime Video"), m);
                    check(
                            actions("stop") == 1
                                    && engine.coverage() < 10
                                    && engine.active.optBoolean("completed"),
                            "Prime completion duplicated or required local full coverage");
                });
        test(
                "HotstarCatalog retry backoff is bounded and clears on success",
                () -> {
                    RetryGate g = new RetryGate();
                    check(
                            g.allowed("a", 0)
                                    && g.failed("a", 0) == 60
                                    && !g.allowed("a", 59)
                                    && g.allowed("a", 60),
                            "Initial retry flood");
                    check(g.failed("a", 60) == 120, "Repeated failure did not back off");
                    for (int i = 0; i < 12; i++) g.failed("a", 200 + i);
                    check(!g.allowed("a", 300) && g.allowed("a", 1200), "Retry cap incorrect");
                    g.success("a");
                    check(g.allowed("a", 300), "Success did not clear backoff");
                    for (int i = 0; i < 200; i++) g.failed("key" + i, 0);
                    check(g.entries.size() == 128, "Retry memory unbounded");
                });
        test(
                "HotstarCatalog request budget blocks network before transmission",
                () -> {
                    boolean rejected = false;
                    Http.beginCatalog();
                    try {
                        Http.budget.get().remaining = 0;
                        Http.call("https://catalog.example.invalid/", null, null, 100);
                    } catch (IllegalStateException e) {
                        rejected = true;
                    } finally {
                        Http.endCatalog();
                    }
                    check(
                            rejected && Http.budget.get() == null,
                            "HotstarCatalog budget or cleanup failed");
                });
        test(
                "Playing forward and rewind refresh Trakt progress at most once per settled seek",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 40, "PLAYING", "a");
                    send(15, 45, "PLAYING", "a");
                    check(actions("start") == 1, "Seek sent too early");
                    send(20, 50, "PLAYING", "a");
                    check(actions("start") == 2, "Forward seek not synchronized");
                    send(25, 20, "PLAYING", "a");
                    send(30, 25, "PLAYING", "a");
                    send(35, 30, "PLAYING", "a");
                    check(
                            actions("start") == 3
                                    && engine.progress() == 30
                                    && engine.coverage() == 20,
                            "Rewind position/coverage incorrect");
                });
        test(
                "Continuous scrub bursts coalesce and paused seeking makes no extra writes",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 30, "PLAYING", "a");
                    send(15, 60, "PLAYING", "a");
                    send(20, 80, "PLAYING", "a");
                    check(actions("start") == 1, "Continuous scrubbing flooded starts");
                    send(25, 85, "PLAYING", "a");
                    check(actions("start") == 2, "Settled scrub not synchronized");
                    send(30, 85, "PAUSED", "a");
                    send(35, 40, "PAUSED", "a");
                    send(40, 20, "PAUSED", "a");
                    check(
                            actions("pause") == 1 && actions("start") == 2 && actions("stop") == 0,
                            "Paused seeks added requests or watched history");
                    send(45, 20, "PLAYING", "a");
                    check(actions("start") == 3, "Resume did not use rewound position");
                });
        test(
                "Netflix seeks recover same ID from three fresh advancing bookmarks",
                () -> {
                    NetflixSeekProof proof = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 1000)
                                    .put("metadata_bookmark_raw", 100)
                                    .put("account_activity_at", 1);
                    check(
                            !proof.observe(m, 110, 1110, 1110, 1100, "12", "token"),
                            "One account hint accepted seek");
                    m.put("metadata_bookmark_raw", 120);
                    check(
                            !proof.observe(m, 130, 1130, 1130, 1100, "12", "token"),
                            "Only one advancing interval accepted seek");
                    m.put("metadata_bookmark_raw", 140);
                    check(
                            proof.observe(m, 150, 1150, 1150, 1100, "12", "token"),
                            "Fresh correlated same-episode seek not recovered");
                });
        test(
                "Netflix frozen old episode, stale bookmarks and changed IDs cannot recover seek",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 1000)
                                    .put("metadata_bookmark_raw", 100);
                    check(!p.observe(m, 110, 1110, 1110, 1100, "12", "t"), "First hint trusted");
                    m.put("metadata_bookmark_raw", 120);
                    check(
                            !p.observe(m, 130, 1130, 1130, 1100, "12", "t")
                                    && !p.observe(m, 150, 1150, 1150, 1100, "12", "t")
                                    && !p.observe(m, 150, 1150, 1000, 1100, "12", "t"),
                            "Frozen/stale old episode reused");
                    m.put("netflix_id", 13);
                    check(
                            !p.observe(m, 130, 1130, 1130, 1100, "12", "t"),
                            "Different ID treated as a seek");
                });
        test(
                "Netflix unknown identity and paused refreshes back off",
                () -> {
                    check(
                            NetflixRefreshPolicy.interval(true, true, 0, 0, 0, false, 0) == 60
                                    && NetflixRefreshPolicy.interval(false, true, 0, 0, 0, false, 0)
                                            == 20
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 150, 0, 0, false, 0)
                                            == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 600, 0, 0, false, 0)
                                            == 120
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 1000, 0, 0, false, 0)
                                            == 300
                                    && NetflixRefreshPolicy.interval(
                                                    false, false, 0, 0, 0, false, 0)
                                            == 60,
                            "Netflix polling policy incorrect");
                    RetryGate gate = new RetryGate();
                    gate.failed("reader", 0, 900);
                    check(!gate.allowed("reader", 899), "Rejected sign-in still polled");
                });
        test(
                "Netflix known next-episode acquisition stays fast for five minutes",
                () -> {
                    check(
                            NetflixRefreshPolicy.interval(false, true, 175, 100, 275, true, 0) == 20
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 299, 100, 399, true, 0)
                                            == 20,
                            "Transition slowed before bounded window ended");
                });
        test(
                "Netflix transition refresh cannot extend its original deadline",
                () -> {
                    check(
                            NetflixRefreshPolicy.interval(false, true, 20, 100, 400, true, 0) == 20
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 180, 100, 410, true, 0)
                                            == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 310, 100, 410, true, 0)
                                            == 120,
                            "Expired transition bypassed ordinary backoff");
                });
        test(
                "Netflix transition refresh leaves known and paused budgets unchanged",
                () -> {
                    check(
                            NetflixRefreshPolicy.interval(true, true, 175, 100, 275, true, 0) == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, false, 175, 100, 275, true, 0)
                                            == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, false, 1000, 100, 1100, true, 0)
                                            == 300,
                            "Known or paused reads accelerated");
                });
        test(
                "Netflix transition refresh requires a detected local boundary",
                () -> {
                    check(
                            NetflixRefreshPolicy.interval(false, true, 175, 0, 275, true, 0) == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 175, 300, 275, true, 0)
                                            == 60
                                    && NetflixRefreshPolicy.interval(
                                                    false, true, 175, 100, 275, false, 0)
                                            == 60,
                            "Unbounded or unsupported transition refresh");
                });
        test(
                "Netflix next hint can budget reads without granting identity",
                () -> {
                    JSONObject hint =
                            new JSONObject()
                                    .put("netflix_id", 13)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 2)
                                    .put("episode", 9)
                                    .put("metadata_duration_raw", 2609)
                                    .put("metadata_bookmark_raw", -1);
                    check(
                            NetflixRefreshPolicy.nextHint(hint, "12", 200, 205)
                                    && !NetflixSource.coherent(hint, 69, 205, 200, 195, "12"),
                            "Missing bookmark granted identity or prevented bounded read");
                });
        test(
                "Netflix next refresh rejects stale and same-episode hints",
                () -> {
                    JSONObject hint =
                            new JSONObject()
                                    .put("netflix_id", 13)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 2)
                                    .put("episode", 9)
                                    .put("metadata_duration_raw", 2609);
                    check(
                            !NetflixRefreshPolicy.nextHint(hint, "13", 200, 205)
                                    && !NetflixRefreshPolicy.nextHint(hint, "", 200, 205)
                                    && !NetflixRefreshPolicy.nextHint(hint, "12", 100, 205)
                                    && !NetflixRefreshPolicy.nextHint(hint, "12", 210, 205),
                            "Stale/same/unbound hint accelerated reads");
                });
        test(
                "Netflix next refresh rejects incomplete episode identities",
                () -> {
                    JSONObject hint =
                            new JSONObject()
                                    .put("netflix_id", 13)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 2)
                                    .put("episode", 9)
                                    .put("metadata_duration_raw", 2609);
                    for (String field :
                            new String[] {
                                "netflix_id",
                                "metadata_exact_episode_id",
                                "season",
                                "episode",
                                "metadata_duration_raw"
                            }) {
                        JSONObject bad = new JSONObject(hint.toString());
                        bad.remove(field);
                        check(
                                !NetflixRefreshPolicy.nextHint(bad, "12", 200, 205),
                                "Incomplete hint accepted: " + field);
                    }
                    hint.put("hidden_episode_numbers", true);
                    check(
                            !NetflixRefreshPolicy.nextHint(hint, "12", 200, 205),
                            "Hidden numbering accelerated reads");
                });
        test(
                "Smoothed seek drift waits for normal playback then refreshes once",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    for (int i = 1; i <= 5; i++) send(5 + i * 5, 5 + i, "PLAYING", "a");
                    check(actions("start") == 1, "Unsettled smooth seek flooded refreshes");
                    send(35, 15, "PLAYING", "a");
                    send(40, 20, "PLAYING", "a");
                    check(
                            actions("start") == 2 && engine.progress() == 20,
                            "Cumulative clock drift failed to resynchronize");
                });
        test(
                "Gradual backwards clock motion is recovered without instantaneous jump",
                () -> {
                    fresh();
                    send(0, 0, "PLAYING", "a");
                    send(5, 5, "PLAYING", "a");
                    send(10, 3, "PLAYING", "a");
                    send(15, 1, "PLAYING", "a");
                    send(20, 0, "PLAYING", "a");
                    check(actions("start") == 1, "Rewind in motion sent repeated writes");
                    send(25, 5, "PLAYING", "a");
                    check(
                            actions("start") == 2 && actions("stop") == 0,
                            "Smoothed rewind lost position or marked watched");
                });
        test(
                "Plex published fixture resolves show season episode and exact duration",
                () -> {
                    JSONObject f = new JSONObject(fixture("plex_episode.json")),
                            c = f.getJSONObject("cast"),
                            m =
                                    PlexSource.parse(
                                            c.getString("provider_id"),
                                            c.getString("title"),
                                            c.getString("subtitle"),
                                            c.getDouble("duration"));
                    check(
                            m.getString("series_name").equals("Chuck")
                                    && m.getInt("season") == 3
                                    && m.getInt("episode") == 4
                                    && m.getString("episode_name")
                                            .equals("Chuck Versus Operation Awesome")
                                    && m.getDouble("duration") == 2580.608,
                            "Plex episode fixture mismatch");
                });
        test(
                "Plex equivalent bullet formatting preserves exact identity",
                () -> {
                    String id = "plex://episode/5d9c12763c3f87001f3bf8ad";
                    JSONObject a = PlexSource.parse(id, "Title", "S3 • E4 • Chuck • 43m", 2580.608),
                            b = PlexSource.parse(id, "Title", "S03 · E04 · Chuck · 43m", 2580.608);
                    check(PlexSource.identityAgrees(a, b), "Equivalent numbering rejected");
                });
        test(
                "Plex movie and credential-bearing identifiers cannot enter TV tracking",
                () -> {
                    check(
                            PlexSource.publicGuid("plex://movie/5d9c12763c3f87001f3bf8ad")
                                    && !PlexSource.episodeGuid(
                                            "plex://movie/5d9c12763c3f87001f3bf8ad")
                                    && !PlexSource.publicGuid(
                                            "https://server/library/metadata/1?X-Plex-Token=secret")
                                    && !PlexSource.publicGuid(
                                            "plex://episode/5d9c12763c3f87001f3bf8ad?token=secret"),
                            "Plex unsafe identifier accepted");
                });
        test(
                "Plex missing numbering specials and conflicting duration are held",
                () -> {
                    String id = "plex://episode/5d9c12763c3f87001f3bf8ad";
                    for (String label :
                            new String[] {
                                "Chuck",
                                "S0 • E4 • Chuck • 43m",
                                "S3 • E0 • Chuck • 43m",
                                "S3 • E4 • Chuck • 1m"
                            }) {
                        boolean rejected = false;
                        try {
                            PlexSource.parse(id, "Title", label, 2580.608);
                        } catch (IllegalArgumentException e) {
                            rejected = true;
                        }
                        check(rejected, "Unverified Plex numbering/runtime accepted");
                    }
                });
        test(
                "Plex native and Cast metadata disagreements are rejected",
                () -> {
                    String id = "plex://episode/5d9c12763c3f87001f3bf8ad";
                    JSONObject a = PlexSource.parse(id, "Title", "S3 • E4 • Chuck • 43m", 2580.608);
                    check(
                            !PlexSource.identityAgrees(
                                            a, new JSONObject(a.toString()).put("episode", 5))
                                    && !PlexSource.identityAgrees(
                                            a,
                                            new JSONObject(a.toString())
                                                    .put("series_name", "Different"))
                                    && !PlexSource.identityAgrees(
                                            a, new JSONObject(a.toString()).put("duration", 2600)),
                            "Plex conflicting feeds accepted");
                });
        test(
                "Plex playback clocks and pause state must agree",
                () -> {
                    check(
                            PlaybackClocks.clocksAgree(239.141, 238.488)
                                    && !PlaybackClocks.clocksAgree(239, 220)
                                    && PlaybackClocks.stateAgrees(
                                            "PLAYING",
                                            android.media.session.PlaybackState.STATE_PLAYING)
                                    && !PlaybackClocks.stateAgrees(
                                            "PLAYING",
                                            android.media.session.PlaybackState.STATE_PAUSED)
                                    && PlaybackClocks.stateAgrees(
                                            "PAUSED",
                                            android.media.session.PlaybackState.STATE_PAUSED),
                            "Plex clock/state conflict accepted");
                });
        test(
                "Plex GUID validates exact Trakt fixture and rejects same-title wrong ID",
                () -> {
                    JSONObject f = new JSONObject(fixture("plex_episode.json")),
                            c = f.getJSONObject("cast"),
                            m =
                                    PlexSource.parse(
                                            c.getString("provider_id"),
                                            c.getString("title"),
                                            c.getString("subtitle"),
                                            c.getDouble("duration")),
                            ep = f.getJSONObject("trakt_episode");
                    check(
                            (!PlexCatalog.matchMethod(m, ep, false).isEmpty()),
                            "Exact Plex GUID/Trakt episode rejected");
                    JSONObject wrong = new JSONObject(ep.toString());
                    wrong.getJSONObject("ids")
                            .getJSONObject("plex")
                            .put("guid", "000000000000000000000000");
                    check(
                            PlexCatalog.matchMethod(m, wrong, false).isEmpty()
                                    && PlexCatalog.matchMethod(
                                                    m,
                                                    new JSONObject(ep.toString()).put("number", 5),
                                                    false)
                                            .isEmpty()
                                    && (!PlexCatalog.matchMethod(
                                                    m,
                                                    new JSONObject(ep.toString())
                                                            .put("runtime", 90),
                                                    false)
                                            .isEmpty()),
                            "Wrong Plex identity accepted");
                });
        test(
                "Plex fallback requires valid local GUID even when Trakt omits Plex ID",
                () -> {
                    JSONObject ep = new JSONObject().put("ids", new JSONObject());
                    check(
                            PlexCatalog.guidAgrees("plex://episode/5d9c12763c3f87001f3bf8ad", ep)
                                    && !PlexCatalog.guidAgrees("invalid", ep),
                            "Plex unverified local GUID accepted");
                });
        test(
                "Plex terminal zero clock preserves last verified programme position",
                () -> {
                    JSONObject f = new JSONObject(fixture("plex_episode.json")),
                            c = f.getJSONObject("cast"),
                            m =
                                    PlexSource.parse(
                                            c.getString("provider_id"),
                                            c.getString("title"),
                                            c.getString("subtitle"),
                                            c.getDouble("duration"));
                    PlexSource source = new PlexSource(null);
                    source.remember(
                            new JSONObject(c.toString())
                                    .put("provider_id", "plex:5d9c12763c3f87001f3bf8ad")
                                    .put("plex_metadata", m)
                                    .put("position", 2500));
                    JSONObject terminal =
                            source.poll(
                                    new JSONObject(c.toString())
                                            .put("state", "IDLE")
                                            .put("position", 0));
                    check(
                            terminal.optString("state").equals("IDLE")
                                    && terminal.getDouble("position") == 2500,
                            "Plex terminal reset lost real position");
                    source.held = true;
                    check(
                            source.poll(new JSONObject(c.toString()).put("state", "IDLE"))
                                    .optString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Held/ad session completed Plex episode");
                });
        test(
                "Plex hold never stores raw stream URLs or token values",
                () -> {
                    JSONObject held =
                            new PlexSource(null)
                                    .hold(
                                            new JSONObject()
                                                    .put(
                                                            "provider_id",
                                                            "https://private.example/?X-Plex-Token=secret")
                                                    .put("time", 1),
                                            "unverified");
                    check(
                            !held.toString().contains("secret")
                                    && !held.toString().contains("private.example"),
                            "Plex capability leaked into status");
                });
        test(
                "Plex pause partial stop and resume retain unfinished viewing",
                () -> {
                    fresh();
                    JSONObject m = mapping("plex:a");
                    engine.observe(point(0, 20, "PLAYING", "plex:a").put("app", "Plex"), m);
                    engine.observe(point(5, 25, "PLAYING", "plex:a").put("app", "Plex"), m);
                    String viewing = engine.active.getString("viewing");
                    engine.observe(point(10, 25, "PAUSED", "plex:a").put("app", "Plex"), m);
                    engine.observe(point(15, 25, "PLAYING", "plex:a").put("app", "Plex"), m);
                    engine.observe(point(20, 30, "IDLE", "plex:a").put("app", "Plex"), m);
                    engine.observe(point(25, 30, "IDLE", "plex:a").put("app", "Plex"), m);
                    check(
                            actions("stop") == 0 && !engine.active.optBoolean("completed"),
                            "Partial Plex viewing marked watched");
                    engine.observe(point(30, 30, "PLAYING", "plex:a").put("app", "Plex"), m);
                    engine.observe(point(35, 35, "PLAYING", "plex:a").put("app", "Plex"), m);
                    check(
                            engine.active.getString("viewing").equals(viewing)
                                    && actions("start") == 3,
                            "Plex unfinished view not resumed");
                });
        test(
                "Plex next episode finalizes once and Jellyfin remains external",
                () -> {
                    fresh();
                    JSONObject a = mapping("plex:a").put("trakt_episode_id", 1),
                            b = mapping("plex:b").put("trakt_episode_id", 2);
                    engine.observe(point(0, 90, "PLAYING", "plex:a").put("app", "Plex"), a);
                    engine.observe(point(5, 95, "PLAYING", "plex:a").put("app", "Plex"), a);
                    engine.observe(point(10, 0, "PLAYING", "plex:b").put("app", "Plex"), b);
                    engine.observe(point(15, 5, "PLAYING", "plex:b").put("app", "Plex"), b);
                    check(
                            actions("stop") == 1
                                    && actions("start") == 2
                                    && !Engine.supported("Jellyfin")
                                    && !SyncService.readNetflixSource(null, "Plex", ""),
                            "Plex routing interfered with provider ownership");
                });
        test(
                "Plex server binding requires this Shield address and Android client",
                () -> {
                    java.util.Set<String> ips = new java.util.HashSet<>();
                    ips.add("192.0.2.67");
                    JSONObject p =
                            new JSONObject()
                                    .put("machineIdentifier", "shield-id")
                                    .put("address", "192.0.2.67")
                                    .put("platform", "Android");
                    check(
                            PlexServerSource.localPlayer(p, ips, "")
                                    && PlexServerSource.localPlayer(p, ips, "shield-id")
                                    && !PlexServerSource.localPlayer(p, ips, "other-id"),
                            "Wrong player binding accepted");
                    p.put("address", "192.0.2.68");
                    check(
                            !PlexServerSource.localPlayer(p, ips, "shield-id"),
                            "Other device accepted");
                    p.put("address", "192.0.2.67").put("platform", "iOS");
                    check(!PlexServerSource.localPlayer(p, ips, ""), "Non-Android player accepted");
                });
        test(
                "Plex server exact selection ignores other playback and rejects ambiguous sessions",
                () -> {
                    java.util.Set<String> ips = new java.util.HashSet<>();
                    ips.add("192.0.2.67");
                    JSONObject
                            player =
                                    new JSONObject()
                                            .put("machineIdentifier", "shield-id")
                                            .put("address", "192.0.2.67")
                                            .put("platform", "Android"),
                            a = new JSONObject().put("Player", player),
                            other =
                                    new JSONObject()
                                            .put(
                                                    "Player",
                                                    new JSONObject(player.toString())
                                                            .put("address", "192.0.2.68"));
                    check(
                            PlexServerSource.select(new JSONArray().put(other).put(a), ips, "") == a
                                    && PlexServerSource.select(
                                                    new JSONArray().put(other), ips, "shield-id")
                                            == null,
                            "Other player selected");
                    boolean rejected = false;
                    try {
                        PlexServerSource.select(new JSONArray().put(a).put(a), ips, "");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Ambiguous session selected");
                });
        test(
                "Plex server episode source is independent of missing Cast and redacts private"
                        + " data",
                () -> {
                    JSONObject raw =
                            new JSONObject()
                                    .put("type", "episode")
                                    .put("guid", "plex://episode/5d9c12763c3f87001f3bf8ad")
                                    .put("grandparentTitle", "Chuck")
                                    .put("title", "Chuck Versus Operation Awesome")
                                    .put("parentIndex", 3)
                                    .put("index", 4)
                                    .put("duration", 2580608)
                                    .put("viewOffset", 1200000)
                                    .put(
                                            "Player",
                                            new JSONObject()
                                                    .put("machineIdentifier", "private-player")
                                                    .put("state", "playing"))
                                    .put("Session", new JSONObject().put("id", "private-session"))
                                    .put(
                                            "Media",
                                            new JSONArray()
                                                    .put(
                                                            new JSONObject()
                                                                    .put(
                                                                            "key",
                                                                            "https://private/?X-Plex-Token=secret")));
                    JSONObject p = PlexServerSource.point(raw, "private-server", 100);
                    check(
                            p.getString("source").equals("native_plex_bound_server_session")
                                    && p.getDouble("position") == 1200
                                    && p.getJSONObject("plex_metadata").getInt("episode") == 4
                                    && !p.toString().contains("secret")
                                    && !p.toString().contains("private-"),
                            "Server source identity or privacy failed");
                    raw.getJSONObject("Player").put("state", "paused");
                    check(
                            PlexServerSource.point(raw, "server", 105)
                                    .getString("state")
                                    .equals("PAUSED"),
                            "Server pause lost");
                    raw.put("type", "movie");
                    boolean rejected = false;
                    try {
                        PlexServerSource.point(raw, "server", 105);
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Movie entered TV tracking");
                });
        test(
                "Plex server survives an empty Cast receiver but respects other providers",
                () -> {
                    check(
                            PlexServerSource.eligible(null, "", "")
                                    && PlexServerSource.eligible(null, "Plex", "")
                                    && PlexServerSource.eligible(
                                            new JSONObject()
                                                    .put("app", "Netflix")
                                                    .put("state", "IDLE"),
                                            "",
                                            "")
                                    && !PlexServerSource.eligible(
                                            new JSONObject()
                                                    .put("app", "Netflix")
                                                    .put("state", "PLAYING"),
                                            "",
                                            "")
                                    && !PlexServerSource.eligible(null, "JioHotstar", "")
                                    && !PlexServerSource.eligible(
                                            new JSONObject().put("app", "Jellyfin"), "", ""),
                            "Server source routing crossed provider ownership");
                });
        test(
                "Plex credentials require HTTPS origins without URL tokens",
                () -> {
                    check(
                            PlexAccount.safeBase("https://server.example:32400")
                                    && !PlexAccount.safeBase("http://server.example:32400")
                                    && !PlexAccount.safeBase("https://user:secret@server.example")
                                    && !PlexAccount.safeBase(
                                            "https://server.example/?X-Plex-Token=secret")
                                    && !PlexAccount.safeBase("https://server.example/arbitrary"),
                            "Unsafe server token origin accepted");
                });
        test(
                "Cast certificate failure leaves server fallback eligible and backs off",
                () -> {
                    CastClient c = new CastClient("fixture");
                    final int[] calls = {0};
                    CastClient.Poller broken =
                            () -> {
                                calls[0]++;
                                throw new javax.net.ssl.SSLHandshakeException(
                                        "Receiver pin mismatch");
                            };
                    check(
                            c.observe(broken, 100) == null
                                    && c.observationError.equals("receiver_pin_mismatch")
                                    && PlexServerSource.eligible(null, c.app, ""),
                            "Cast failure blocked independent source");
                    c.observe(broken, 101);
                    check(calls[0] == 1, "Cast retry flooded during backoff");
                    c.observe(broken, 105);
                    check(
                            calls[0] == 2 && c.retryAt == 115 && c.pin.equals("fixture"),
                            "Retry did not back off or pin was silently replaced");
                    JSONObject p = new JSONObject().put("app", "Plex");
                    check(
                            c.observe(() -> p, 115) == p
                                    && c.observationError.isEmpty()
                                    && c.failures == 0,
                            "Cast did not recover");
                });
        test(
                "Receiver pin maintenance preserves rotated account credentials",
                () -> {
                    fresh();
                    final File folder =
                            new File(getTargetContext().getFilesDir(), "pin-maintenance-selftest");
                    folder.mkdirs();
                    Context wrapped =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return folder;
                                }
                            };
                    Vault v = new Vault(wrapped);
                    v.save(
                            new JSONObject()
                                    .put("access_token", "fixture-access")
                                    .put("refresh_token", "fixture-rotated-refresh")
                                    .put("cast_pin", "old"));
                    String pin = new String(new char[64]).replace('\0', 'a');
                    Store.write(
                            new File(folder, "cast-pin.txt"), pin.getBytes(StandardCharsets.UTF_8));
                    check(
                            v.consume(wrapped, db)
                                    && v.get().getString("cast_pin").equals(pin)
                                    && v.get()
                                            .getString("refresh_token")
                                            .equals("fixture-rotated-refresh")
                                    && !new File(folder, "cast-pin.txt").exists(),
                            "Pin refresh changed credentials or retained bootstrap");
                    new File(folder, "vault.bin").delete();
                    folder.delete();
                });
        test(
                "Plex server heartbeat steps do not cause spurious progress writes",
                () -> {
                    fresh();
                    JSONObject m = mapping("plex:a");
                    for (int i = 0; i < 8; i++) {
                        double pos = i == 0 ? 0 : i % 2 == 1 ? i * 15 - 5 : i * 15;
                        engine.observe(
                                point(i * 15.01, pos, "PLAYING", "plex:a")
                                        .put("app", "Plex")
                                        .put("source", "native_plex_bound_server_session"),
                                m);
                    }
                    check(
                            actions("start") == 1 && !engine.active.optBoolean("seek_pending"),
                            "Coarse PMS bookmarks flooded starts");
                });
        test(
                "Plex rewind settles with coarse bookmarks and fifteen-second polling",
                () -> {
                    fresh();
                    JSONObject m = mapping("plex:a");
                    double[] times = {0, 15.01, 30.02, 45.03, 60.04},
                            positions = {40, 50, 10, 20, 40};
                    for (int i = 0; i < times.length; i++)
                        engine.observe(
                                point(times[i], positions[i], "PLAYING", "plex:a")
                                        .put("app", "Plex")
                                        .put("source", "native_plex_bound_server_session"),
                                m);
                    check(
                            actions("start") == 2
                                    && !engine.active.optBoolean("seek_pending")
                                    && actions("stop") == 0,
                            "PMS rewind never refreshed or produced watched history");
                });
        test(
                "Webhook normalization rejects foreign players accounts and servers",
                () -> {
                    JSONObject good = hook("media.play", PLEX_A, 20), binding = hookBinding();
                    check(
                            PlexWebhookJournal.normalize(good, binding, 100)
                                    .getString("guid")
                                    .equals(PLEX_A),
                            "Own player rejected");
                    for (String section : new String[] {"Server", "Player", "Account"}) {
                        JSONObject bad = new JSONObject(good.toString());
                        bad.getJSONObject(section)
                                .put(section.equals("Account") ? "id" : "uuid", "foreign");
                        boolean rejected = false;
                        try {
                            PlexWebhookJournal.normalize(bad, binding, 100);
                        } catch (SecurityException e) {
                            rejected = true;
                        }
                        check(rejected, "Foreign webhook accepted");
                    }
                });
        test(
                "Webhook inbox contains no tokens thumbnail or private URLs",
                () -> {
                    JSONObject raw = hook("media.play", PLEX_A, 20);
                    raw.put("secret", "private-token")
                            .put("thumb", "https://private/?token=private-token");
                    raw.getJSONObject("Metadata")
                            .put(
                                    "Media",
                                    new JSONArray()
                                            .put(new JSONObject().put("key", "private-token")));
                    JSONObject clean = PlexWebhookJournal.normalize(raw, hookBinding(), 100);
                    check(
                            !clean.toString().contains("private")
                                    && !clean.toString().contains("thumb"),
                            "Webhook leaked unrelated data");
                    check(
                            PlexWebhookJournal.normalize(
                                            hook("media.rate", PLEX_A, 20), hookBinding(), 100)
                                    == null,
                            "Unsupported event entered tracking");
                    raw = hook("media.play", PLEX_A, 20);
                    raw.getJSONObject("Metadata").put("type", "movie");
                    check(
                            PlexWebhookJournal.normalize(raw, hookBinding(), 100) == null,
                            "Movie entered TV tracking");
                });
        test(
                "Webhook duplicates persist across consumers without dropping pause resume pause",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    JSONObject p =
                            PlexWebhookJournal.normalize(
                                    hook("media.pause", PLEX_A, 20), hookBinding(), 100);
                    check(
                            j.append(p)
                                    && !j.append(new JSONObject(p.toString()).put("received", 101)),
                            "Consecutive duplicate accepted");
                    j.drain(101);
                    j = new PlexWebhookJournal(db);
                    check(
                            !j.append(new JSONObject(p.toString()).put("received", 102)),
                            "Restart forgot duplicate");
                    check(
                            j.append(
                                            PlexWebhookJournal.normalize(
                                                    hook("media.resume", PLEX_A, 20),
                                                    hookBinding(),
                                                    103))
                                    && j.append(new JSONObject(p.toString()).put("received", 104)),
                            "Real state cycle was dropped");
                    check(j.drain(104).length() == 2, "State cycle inbox invalid");
                });
        test(
                "Webhook queue and payload limits are bounded",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    for (int i = 0; i < 100; i++)
                        j.append(
                                PlexWebhookJournal.normalize(
                                        hook("media.play", PLEX_A, i), hookBinding(), 100 + i));
                    check(
                            j.status().getInt("pending_count") == 64
                                    && j.drain(199).length() == 64
                                    && !j.pending(200),
                            "Inbox unbounded or not drained");
                    boolean rejected = false;
                    try {
                        PlexWebhookHttp.payload(
                                new java.io.ByteArrayInputStream(new byte[0]),
                                PlexWebhookHttp.BODY_LIMIT + 1,
                                "application/json");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Oversized body accepted");
                });
        test(
                "Webhook multipart streams past thumbnail and extracts one payload",
                () -> {
                    String boundary = "fixtureBoundary";
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    b.write(
                            ("--"
                                            + boundary
                                            + "\r\n"
                                            + "Content-Disposition: form-data; name=\"thumb\";"
                                            + " filename=\"x.jpg\"\r\n"
                                            + "Content-Type: image/jpeg\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
                    b.write(new byte[65536]);
                    b.write(
                            ("\r\n--"
                                            + boundary
                                            + "\r\n"
                                            + "Content-Disposition: form-data;"
                                            + " name=\"payload\"\r\n\r\n"
                                            + hook("media.play", PLEX_A, 20).toString()
                                            + "\r\n--"
                                            + boundary
                                            + "--\r\n")
                                    .getBytes(StandardCharsets.UTF_8));
                    JSONObject parsed =
                            PlexWebhookHttp.payload(
                                    new java.io.ByteArrayInputStream(b.toByteArray()),
                                    b.size(),
                                    "multipart/form-data; boundary=\"" + boundary + "\"");
                    check(
                            parsed.getString("event").equals("media.play")
                                    && !parsed.toString().contains("thumb"),
                            "Multipart extraction failed");
                });
        test(
                "Webhook malformed and truncated multipart bodies are rejected",
                () -> {
                    boolean rejected = false;
                    byte[] body =
                            "--b\r\nContent-Disposition: form-data; name=\"payload\"\r\n\r\n{}"
                                    .getBytes(StandardCharsets.US_ASCII);
                    try {
                        PlexWebhookHttp.payload(
                                new java.io.ByteArrayInputStream(body),
                                body.length,
                                "multipart/form-data; boundary=b");
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Truncated payload accepted");
                });
        test(
                "Webhook completion needs stop or switch and matching episode",
                () -> {
                    JSONObject last = point(100, 80, "PLAYING", "plex:a").put("plex_guid", PLEX_A),
                            hint =
                                    PlexWebhookJournal.normalize(
                                            hook("media.scrobble", PLEX_A, 95), hookBinding(), 101);
                    check(
                            PlexWebhookJournal.boundary(hint, last, 102) == null,
                            "90 percent hint completed playback");
                    JSONObject stop =
                            PlexWebhookJournal.normalize(
                                    hook("media.stop", PLEX_A, 95), hookBinding(), 101);
                    check(
                            PlexWebhookJournal.boundary(stop, last, 102).getDouble("position")
                                    == 95,
                            "Confirmed boundary lost actual position");
                    check(
                            PlexWebhookJournal.boundary(
                                            stop,
                                            new JSONObject(last.toString())
                                                    .put("plex_guid", PLEX_B),
                                            102)
                                    == null,
                            "Delayed old stop affected new item");
                });
        test(
                "Webhook registration preserves other callbacks and supports API formats",
                () -> {
                    java.util.ArrayList<String> list =
                            PlexAccount.hookUrls(
                                    "[{\"url\":\"https://other.example/a\"},{\"url\":\"http://old.example/ours\"}]");
                    java.util.ArrayList<String> merged =
                            PlexAccount.mergeHooks(
                                    list, "http://new.example/ours", "http://old.example/ours");
                    check(
                            merged.size() == 2
                                    && merged.contains("https://other.example/a")
                                    && merged.contains("http://new.example/ours")
                                    && !merged.contains("http://old.example/ours"),
                            "Existing callback lost");
                    check(
                            PlexAccount.hookUrls(
                                                            "<MediaContainer><webhook"
                                                                + " url=\"https://example/a\"/></MediaContainer>")
                                                    .size()
                                            == 1
                                    && PlexAccount.hookUrls("{\"urls\":[]}").isEmpty(),
                            "Plex API response format unsupported");
                });
        test(
                "Webhook polling policy reduces steady and idle requests",
                () -> {
                    JSONObject p = point(1, 20, "PLAYING", "plex:a");
                    check(
                            PlexWebhookJournal.interval(true, p, 2) == 60
                                    && PlexWebhookJournal.interval(false, p, 2) == 15
                                    && PlexWebhookJournal.interval(true, p, 1) == 5
                                    && PlexWebhookJournal.interval(
                                                    true,
                                                    new JSONObject(p.toString())
                                                            .put("state", "PAUSED"),
                                                    2)
                                            == 180
                                    && PlexWebhookJournal.interval(true, null, 2) == 300,
                            "Adaptive cadence incorrect");
                });
        test(
                "Webhook primary source forces checks on events and sleeps between them",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    PlexServerSource source = rigSource(rig, j);
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.play", PLEX_A, 20), hookBinding(), Store.now()));
                    JSONObject a = source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(
                            rig.calls == 2
                                    && source.interval == 60
                                    && source.poll() == null
                                    && source.waiting
                                    && rig.calls == 2,
                            "Steady source kept polling");
                    rig.row.getJSONObject("Player").put("state", "paused");
                    rig.row.put("viewOffset", 30000);
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.pause", PLEX_A, 30), hookBinding(), Store.now()));
                    JSONObject paused = source.poll();
                    check(
                            paused.getString("state").equals("PAUSED")
                                    && paused.getDouble("position") == 30
                                    && source.interval == 180
                                    && rig.calls == 3,
                            "Pause did not trigger immediate reconciliation");
                });
        test(
                "Webhook stop after seek retains progress when session already vanished",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    PlexServerSource source = rigSource(rig, j);
                    JSONObject a = source.poll();
                    engine.observe(a, plexMap(a, 1));
                    source.nextAt = 0;
                    a = source.poll();
                    engine.observe(a, plexMap(a, 1));
                    rig.absent = true;
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.stop", PLEX_A, 95), hookBinding(), Store.now()));
                    JSONObject end = source.poll();
                    engine.observe(end, null);
                    engine.observe(source.poll(), null);
                    check(
                            actions("stop") == 1
                                    && engine.progress() == 95
                                    && engine.active.optBoolean("completed"),
                            "Stopped seek position did not complete exactly once");
                });
        test(
                "Webhook stop and next play in one batch finalize old viewing first",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    PlexServerSource source = rigSource(rig, j);
                    JSONObject a = source.poll();
                    engine.observe(a, plexMap(a, 1));
                    source.nextAt = 0;
                    a = source.poll();
                    engine.observe(a, plexMap(a, 1));
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.stop", PLEX_A, 95), hookBinding(), Store.now()));
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.play", PLEX_B, 1), hookBinding(), Store.now()));
                    rig.row.put("guid", PLEX_B).put("index", 6).put("viewOffset", 1000);
                    engine.observe(source.poll(), null);
                    engine.observe(source.poll(), null);
                    JSONObject b = source.poll();
                    engine.observe(b, plexMap(b, 2));
                    source.nextAt = 0;
                    b = source.poll();
                    engine.observe(b, plexMap(b, 2));
                    check(
                            actions("stop") == 1
                                    && engine.active
                                                    .getJSONObject("mapping")
                                                    .getLong("trakt_episode_id")
                                            == 2,
                            "Batched next transition lost boundary or new item");
                });
        test(
                "Webhook socket receiver authenticates accepts payload and reports malformed input",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    String secret = new String(new char[64]).replace('\0', 'a');
                    final int[] signals = {0};
                    PlexWebhookReceiver receiver =
                            new PlexWebhookReceiver(
                                    j, hookBinding(), secret, 0, () -> signals[0]++);
                    receiver.start();
                    try {
                        int port = receiver.server.getLocalPort();
                        check(
                                localRequest(port, "/plex/wrong", "POST", new byte[0]) == 403,
                                "Unauthenticated request accepted");
                        check(
                                localRequest(
                                                port,
                                                "/plex/" + secret + "/health",
                                                "GET",
                                                new byte[0])
                                        == 200,
                                "Health probe failed");
                        check(
                                localRequest(
                                                        port,
                                                        "/plex/" + secret,
                                                        "POST",
                                                        hook("media.play", PLEX_A, 20)
                                                                .toString()
                                                                .getBytes(StandardCharsets.UTF_8))
                                                == 202
                                        && j.pending(Store.now())
                                        && signals[0] == 1,
                                "Valid callback not delivered");
                        check(
                                localRequest(
                                                port,
                                                "/plex/" + secret,
                                                "POST",
                                                "{broken".getBytes(StandardCharsets.UTF_8))
                                        == 400,
                                "Malformed callback not rejected");
                        check(
                                !receiver.status().toString().contains(secret),
                                "Endpoint key leaked in diagnostics");
                    } finally {
                        receiver.close();
                    }
                });
        test(
                "Webhook source restart retains delivery confirmation and pending event",
                () -> {
                    fresh();
                    PlexWebhookJournal first = new PlexWebhookJournal(db);
                    first.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.play", PLEX_A, 20), hookBinding(), Store.now()));
                    first.confirmed(Store.now());
                    PlexWebhookJournal recovered = new PlexWebhookJournal(db);
                    check(
                            recovered.healthy() && recovered.pending(Store.now()),
                            "Persisted event state lost");
                    recovered.resetDelivery();
                    check(
                            !recovered.healthy() && !recovered.pending(Store.now()),
                            "Endpoint replacement retained stale delivery proof");
                });
        test(
                "Webhook chunked transfer decoding is bounded and validates truncation",
                () -> {
                    byte[] json =
                            hook("media.play", PLEX_A, 20)
                                    .toString()
                                    .getBytes(StandardCharsets.UTF_8);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    out.write(
                            (Integer.toHexString(json.length) + "\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
                    out.write(json);
                    out.write("\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    JSONObject raw =
                            PlexWebhookHttp.payload(
                                    new PlexWebhookHttp.Chunked(
                                            new java.io.ByteArrayInputStream(out.toByteArray())),
                                    -1,
                                    "application/json");
                    check(raw.getString("event").equals("media.play"), "Chunked event rejected");
                    boolean rejected = false;
                    try {
                        PlexWebhookHttp.payload(
                                new PlexWebhookHttp.Chunked(
                                        new java.io.ByteArrayInputStream(
                                                "ffffff\r\n".getBytes(StandardCharsets.US_ASCII))),
                                -1,
                                "application/json");
                    } catch (Exception e) {
                        rejected = true;
                    }
                    check(rejected, "Oversized chunk accepted");
                });
        test(
                "Webhook empty API list and listener failure preserve polling fallback",
                () -> {
                    check(
                            PlexAccount.hookUrls("{\"MediaContainer\":{\"size\":0}}").isEmpty(),
                            "Empty Plex list not recognized");
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    PlexServerSource source = rigSource(rig, j);
                    j.confirmed(Store.now());
                    db.put("plex_webhook_listener", new JSONObject().put("running", false));
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(
                            source.interval == 15 && !source.webhookHealthy(),
                            "Dead listener disabled polling recovery");
                });
        test(
                "Verified Netflix local handoff completes prior Prime without waiting for account"
                        + " identity",
                () -> {
                    fresh();
                    JSONObject m = mapping("prime:a");
                    engine.observe(point(0, 92, "PLAYING", "prime:a").put("app", "Prime Video"), m);
                    engine.observe(point(5, 93, "PLAYING", "prime:a").put("app", "Prime Video"), m);
                    JSONObject hold =
                            new JSONObject()
                                    .put("app", "Netflix")
                                    .put("state", "IDENTITY_HOLD")
                                    .put("time", 10)
                                    .put("local_playback_verified", false);
                    engine.observe(hold, null);
                    check(actions("stop") == 0, "Unverified identity completed Prime");
                    hold.put("local_playback_verified", true).put("time", 15);
                    engine.observe(hold, null);
                    check(actions("stop") == 0, "Single handoff sample completed Prime");
                    engine.observe(new JSONObject(hold.toString()).put("time", 20), null);
                    check(
                            actions("stop") == 1
                                    && engine.active.optBoolean("completed")
                                    && engine.progress() == 93,
                            "Known application boundary waited for new title");
                });
        test(
                "Netflix same-provider identity hold never completes current episode",
                () -> {
                    fresh();
                    JSONObject m = mapping("netflix:a");
                    engine.observe(point(0, 92, "PLAYING", "netflix:a").put("app", "Netflix"), m);
                    engine.observe(point(5, 93, "PLAYING", "netflix:a").put("app", "Netflix"), m);
                    for (int i = 0; i < 3; i++)
                        engine.observe(
                                new JSONObject()
                                        .put("app", "Netflix")
                                        .put("state", "IDENTITY_HOLD")
                                        .put("time", 10 + i * 5)
                                        .put("local_playback_verified", true),
                                null);
                    check(
                            actions("stop") == 0 && !engine.active.optBoolean("completed"),
                            "Same-provider seek hold completed Netflix");
                });
        test(
                "Missed webhook transition falls back until authenticated delivery returns",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    PlexServerSource source = rigSource(rig, j);
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.play", PLEX_A, 20), hookBinding(), Store.now()));
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(source.webhookHealthy(), "Initial delivery not confirmed");
                    rig.row.getJSONObject("Player").put("state", "paused");
                    source.nextAt = 0;
                    source.poll();
                    check(
                            !source.webhookHealthy() && source.interval == 30,
                            "Missing pause callback retained healthy mode");
                    rig.row.getJSONObject("Player").put("state", "playing");
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.resume", PLEX_A, 20), hookBinding(), Store.now()));
                    source.poll();
                    check(
                            source.webhookHealthy() && source.interval == 60,
                            "Authenticated delivery did not restore primary mode");
                });
        test(
                "Netflix seek proof tolerates coarse minute bookmarks between fresh reads",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 1000)
                                    .put("metadata_bookmark_raw", 100);
                    check(!p.observe(m, 110, 1110, 1110, 1100, "12", "t"), "One snapshot trusted");
                    check(
                            !p.observe(m, 130, 1130, 1130, 1100, "12", "t")
                                    && !p.observe(m, 150, 1150, 1150, 1100, "12", "t"),
                            "Frozen copies counted as advancing proof");
                    m.put("metadata_bookmark_raw", 160);
                    check(
                            !p.observe(m, 170, 1170, 1170, 1100, "12", "t"),
                            "Two distinct bookmarks trusted");
                    check(
                            !p.observe(m, 190, 1190, 1190, 1100, "12", "t"),
                            "Flat read counted as new proof");
                    m.put("metadata_bookmark_raw", 220);
                    check(
                            p.observe(m, 230, 1230, 1230, 1100, "12", "t"),
                            "Minute bookmark progression never recovered seek");
                });
        test(
                "Netflix permanently frozen minute bookmark cannot recover seek",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 1000)
                                    .put("metadata_bookmark_raw", 100);
                    for (int i = 0; i < 12; i++)
                        check(
                                !p.observe(
                                        m,
                                        110 + i * 20,
                                        1110 + i * 20,
                                        1110 + i * 20,
                                        1100,
                                        "12",
                                        "t"),
                                "Frozen account identity accepted");
                });
        test(
                "Netflix seek proof correlates irregular samples across the complete window",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1632);
                    check(!p.observe(m, 1654, 1110, 1110, 1100, "12", "t"), "One bookmark trusted");
                    m.put("metadata_bookmark_raw", 1692);
                    check(
                            !p.observe(m, 1699, 1155, 1155, 1100, "12", "t"),
                            "Two bookmarks trusted");
                    check(
                            !p.observe(m, 1719, 1175, 1175, 1100, "12", "t"),
                            "Repeated copy counted");
                    m.put("metadata_bookmark_raw", 1752);
                    check(
                            p.observe(m, 1779, 1235, 1235, 1100, "12", "t"),
                            "Observed 45/80-second sample intervals blocked correlated recovery");
                });
        test(
                "Netflix advancing unrelated account clock fails whole-window correlation",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1100);
                    check(
                            !p.observe(m, 1010, 1110, 1110, 1100, "12", "t"),
                            "Initial clock trusted");
                    m.put("metadata_bookmark_raw", 1105);
                    check(
                            !p.observe(m, 1070, 1170, 1170, 1100, "12", "t"),
                            "Short mismatch trusted");
                    m.put("metadata_bookmark_raw", 1110);
                    check(
                            !p.observe(m, 1130, 1230, 1230, 1100, "12", "t"),
                            "Different account progression accepted");
                });
        test(
                "Netflix repeated aging snapshot cannot erase proof before the next coherent"
                        + " update",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1000);
                    check(!p.observe(m, 1065, 1110, 1110, 1100, "12", "t"), "One update trusted");
                    m.put("metadata_bookmark_raw", 1060);
                    check(!p.observe(m, 1125, 1170, 1170, 1100, "12", "t"), "Two updates trusted");
                    check(
                            !p.observe(m, 1165, 1210, 1170, 1100, "12", "t"),
                            "Repeated cached snapshot counted");
                    m.put("metadata_bookmark_raw", 1120);
                    check(
                            p.observe(m, 1185, 1230, 1230, 1100, "12", "t"),
                            "Aging duplicate erased earlier coherent updates");
                });
        test(
                "Netflix retains its actual session token across controller snapshots and GC",
                () -> {
                    fresh();
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    android.media.session.MediaSession session =
                            new android.media.session.MediaSession(
                                    getTargetContext(), "watchsync-test-only");
                    try {
                        android.media.session.MediaSession.Token token = session.getSessionToken();
                        String id = source.sessionId(token);
                        java.lang.ref.WeakReference<android.media.session.MediaSession.Token>
                                retained = new java.lang.ref.WeakReference<>(token);
                        android.os.Parcel parcel = android.os.Parcel.obtain();
                        try {
                            token.writeToParcel(parcel, 0);
                            parcel.setDataPosition(0);
                            android.media.session.MediaSession.Token copy =
                                    android.media.session.MediaSession.Token.CREATOR
                                            .createFromParcel(parcel);
                            token = null;
                            System.gc();
                            check(
                                    retained.get() != null
                                            && source.retainedSession == retained.get(),
                                    "Session token not strongly retained");
                            check(
                                    id.equals(source.sessionId(copy)),
                                    "Same session changed identity after parcel/controller"
                                            + " recreation");
                        } finally {
                            parcel.recycle();
                        }
                    } finally {
                        session.release();
                    }
                });
        test(
                "Netflix a real new session changes the local identity",
                () -> {
                    fresh();
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    android.media.session.MediaSession
                            first =
                                    new android.media.session.MediaSession(
                                            getTargetContext(), "watchsync-test-a"),
                            second =
                                    new android.media.session.MediaSession(
                                            getTargetContext(), "watchsync-test-b");
                    try {
                        check(
                                !source.sessionId(first.getSessionToken())
                                        .equals(source.sessionId(second.getSessionToken())),
                                "Different session reused old identity");
                    } finally {
                        first.release();
                        second.release();
                    }
                });
        test(
                "Netflix identity hold restores a fresh proof boundary after worker restart",
                () -> {
                    fresh();
                    double now = Store.now();
                    db.put(
                            "active",
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("last_seen", now - 30)
                                    .put("position", 100)
                                    .put("ended", false));
                    db.put(
                            "last_source",
                            new JSONObject().put("app", "Netflix").put("state", "IDENTITY_HOLD"));
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    check(
                            source.resetAt >= now
                                    && source.identityWaitAt >= now
                                    && source.resetOldId.equals("12"),
                            "Restart lost pending same-episode identity fence");
                });
        test(
                "Netflix long live hold restores its bound identity without trusting an old"
                        + " unattended viewing",
                () -> {
                    fresh();
                    double now = Store.now();
                    db.put(
                            "active",
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("last_seen", now - 1800)
                                    .put("position", 100));
                    db.put(
                            "last_source",
                            new JSONObject()
                                    .put("app", "Netflix")
                                    .put("state", "IDENTITY_HOLD")
                                    .put("time", now - 5)
                                    .put(
                                            "seek_identity_proof",
                                            new JSONObject().put("expected_episode_id", "12")));
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    check(
                            source.resetAt >= now && source.resetOldId.equals("12"),
                            "Long ongoing hold lost known identity");
                    db.put(
                            "last_source",
                            new JSONObject()
                                    .put("app", "Netflix")
                                    .put("state", "IDENTITY_HOLD")
                                    .put("time", now - 300)
                                    .put(
                                            "seek_identity_proof",
                                            new JSONObject().put("expected_episode_id", "12")));
                    source = new NetflixSource(getTargetContext(), db);
                    check(
                            source.resetAt == 0 && source.resetOldId.isEmpty(),
                            "Old unattended source was restored as live");
                });
        test(
                "Netflix minute publication jitter matches captured 70 and 105 second intervals",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1580);
                    check(
                            !p.observe(m, 1585.962, 1150, 1150, 1143, "12", "t"),
                            "One update accepted");
                    m.put("metadata_bookmark_raw", 1640);
                    check(
                            !p.observe(m, 1655.964, 1220, 1220, 1143, "12", "t"),
                            "Two updates accepted");
                    m.put("metadata_bookmark_raw", 1700);
                    check(
                            p.observe(m, 1760.961, 1325, 1325, 1143, "12", "t"),
                            "A valid one-minute endpoint shift blocked captured playback");
                });
        test(
                "Netflix minute jitter allowance cannot accept a substantially slower account"
                        + " clock",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1080);
                    check(!p.observe(m, 1000, 1110, 1110, 1100, "12", "t"), "First sample trusted");
                    m.put("metadata_bookmark_raw", 1140);
                    check(!p.observe(m, 1120, 1230, 1230, 1100, "12", "t"), "Two samples trusted");
                    m.put("metadata_bookmark_raw", 1200);
                    check(
                            !p.observe(m, 1240, 1350, 1350, 1100, "12", "t"),
                            "Unrelated slow progression accepted");
                });
        test(
                "Netflix minute tick plus poll jitter does not fail at the floating point boundary",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1981);
                    check(
                            !p.observe(m, 1984.958, 1150, 1150, 1143, "12", "t"),
                            "First update accepted");
                    m.put("metadata_bookmark_raw", 2041);
                    check(
                            !p.observe(m, 2054.978, 1220, 1220, 1143, "12", "t"),
                            "Two updates accepted");
                    m.put("metadata_bookmark_raw", 2101);
                    check(
                            p.observe(m, 2164.960, 1330, 1330, 1143, "12", "t"),
                            "Captured 60.002 second tick/poll phase shift was rejected");
                });
        test(
                "Netflix short seek proof windows retain the strict correlation bound",
                () -> {
                    NetflixSeekProof p = new NetflixSeekProof();
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3600)
                                    .put("metadata_bookmark_raw", 1000);
                    check(
                            !p.observe(m, 1000, 1110, 1110, 1100, "12", "t"),
                            "First update accepted");
                    m.put("metadata_bookmark_raw", 1050);
                    check(!p.observe(m, 1035, 1145, 1145, 1100, "12", "t"), "Two updates accepted");
                    m.put("metadata_bookmark_raw", 1100);
                    check(
                            !p.observe(m, 1070, 1180, 1180, 1100, "12", "t"),
                            "Long-window allowance applied to a short window");
                });
        test(
                "Netflix stale different activity cannot replace the current episode when clocks"
                        + " coincide",
                () -> {
                    JSONObject old =
                            new JSONObject()
                                    .put("netflix_id", 11)
                                    .put("account_activity_at", 1000000);
                    check(
                            !NetflixSource.activityEligible(old, "12", 5000, 5100)
                                    && !NetflixSource.activityEligible(old, "12", 0, 5100),
                            "Old different episode accepted because its bookmark matched");
                    check(
                            NetflixSource.activityEligible(old, "11", 0, 5100),
                            "Known continuous identity unnecessarily lost");
                    old.put("account_activity_at", 5095000);
                    check(
                            NetflixSource.activityEligible(old, "12", 5090, 5100),
                            "Fresh real activity transition rejected");
                    old.put("account_activity_at", 6000000);
                    check(
                            !NetflixSource.activityEligible(old, "12", 5090, 5100),
                            "Future activity accepted");
                });
        test(
                "Netflix fresh exact hint restores only a recent unfinished viewing guard",
                () -> {
                    fresh();
                    double now = Store.now();
                    db.put(
                            "resume:netflix:12",
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("completed", false)
                                    .put("ended_at", now - 30));
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3000)
                                    .put("metadata_bookmark_raw", 2300);
                    source.restoreUnfinishedHint(m, 2310, now, now - 1);
                    check(
                            source.resetOldId.equals("12")
                                    && source.resetAt == now
                                    && source.accepted == null,
                            "Unfinished exact hint did not restore a guarded proof boundary");
                    db.put(
                            "resume:netflix:12",
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("completed", false)
                                    .put("ended_at", now - 172800));
                    source = new NetflixSource(getTargetContext(), db);
                    source.restoreUnfinishedHint(m, 2310, now, now - 1);
                    check(
                            source.resetOldId.equals("12")
                                    && source.accepted == null
                                    && source.seekProof.agreements == 0,
                            "Old unfinished context bypassed the fresh three-bookmark proof or"
                                    + " expired");
                });
        test(
                "Netflix unfinished hint rejects completed future and incoherent resume entries",
                () -> {
                    fresh();
                    double now = Store.now();
                    JSONObject prior =
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("completed", true)
                                    .put("ended_at", now - 30);
                    db.put("resume:netflix:12", prior);
                    JSONObject m =
                            new JSONObject()
                                    .put("netflix_id", 12)
                                    .put("metadata_exact_episode_id", true)
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("metadata_duration_raw", 3000)
                                    .put("metadata_bookmark_raw", 2300);
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    source.restoreUnfinishedHint(m, 2310, now, now - 1);
                    check(source.resetOldId.isEmpty(), "Completed item trusted as unfinished");
                    prior.put("completed", false).put("ended_at", now + 900);
                    db.put("resume:netflix:12", prior);
                    source.restoreUnfinishedHint(m, 2310, now, now - 1);
                    check(source.resetOldId.isEmpty(), "Future resume entry trusted");
                    prior.put("ended_at", now - 30);
                    db.put("resume:netflix:12", prior);
                    source.restoreUnfinishedHint(m, 2500, now, now - 1);
                    check(source.resetOldId.isEmpty(), "Incoherent hint trusted");
                });
        test(
                "Netflix pinned episode bookmark survives currentEpisode advancing during credits",
                () -> {
                    JSONObject
                            old =
                                    new JSONObject()
                                            .put("netflix_id", 12)
                                            .put("metadata_exact_episode_id", true)
                                            .put("season", 1)
                                            .put("episode", 1)
                                            .put("metadata_duration_raw", 3000)
                                            .put("metadata_bookmark_raw", 2700),
                            next =
                                    new JSONObject(old.toString())
                                            .put("netflix_id", 13)
                                            .put("metadata_bookmark_raw", -1);
                    check(
                            NetflixSource.seekCandidate(old, next, null, "12", 2720, 1200, 1199)
                                    == old,
                            "Known playing episode lost when currentEpisode advanced");
                    check(
                            NetflixSource.seekCandidate(old, next, null, "12", 2720, 1400, 1199)
                                    == null,
                            "Stale pinned bookmark was accepted");
                    check(
                            NetflixSource.seekCandidate(old, next, null, "14", 2720, 1200, 1199)
                                    == null,
                            "Wrong old ID accepted");
                });
        test(
                "Netflix recent playing viewing seeds a guarded restart without requiring a new"
                        + " seek",
                () -> {
                    fresh();
                    double now = Store.now();
                    db.put(
                            "active",
                            new JSONObject()
                                    .put(
                                            "mapping",
                                            new JSONObject().put("provider_id", "netflix:12"))
                                    .put("last_seen", now - 10)
                                    .put("position", 100));
                    db.put(
                            "last_source",
                            new JSONObject()
                                    .put("app", "Netflix")
                                    .put("state", "PLAYING")
                                    .put("time", now - 5));
                    NetflixSource source = new NetflixSource(getTargetContext(), db);
                    check(
                            source.resetAt >= now && source.resetOldId.equals("12"),
                            "Normal worker restart left same-ID metadata permanently ineligible");
                });
        test(
                "Netflix seek retains existing start without advancing trusted progress",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    double covered = engine.coverage();
                    engine.observe(seekHold(10, true), null);
                    engine.observe(seekHold(70, true), null);
                    check(
                            actions("pause") == 0
                                    && actions("start") == 1
                                    && engine.progress() == 45
                                    && engine.coverage() == covered
                                    && engine.active.optBoolean("netflix_seek_identity_pending"),
                            "Seek cleared Now Playing or advanced uncertain progress");
                });
        test(
                "Netflix confirmed retained seek refreshes start exactly once",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    engine.observe(seekHold(10, true), null);
                    netflix(130, 80, "PLAYING");
                    netflix(135, 85, "PLAYING");
                    check(
                            actions("pause") == 0
                                    && actions("start") == 2
                                    && !engine.active.optBoolean("netflix_seek_identity_pending")
                                    && engine.active.optDouble("last_control_position") == 80,
                            "Confirmed seek did not update existing Now Playing once");
                });
        test(
                "Netflix seek timeout clears existing Now Playing",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    engine.observe(seekHold(10, true), null);
                    engine.observe(seekHold(311, false), null);
                    check(
                            actions("pause") == 1
                                    && engine.active.optBoolean("netflix_seek_identity_pending"),
                            "Timed-out identity remained visible or became trusted");
                });
        test(
                "Netflix genuine pause after retained seek clears entry",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    engine.observe(seekHold(10, true), null);
                    netflix(130, 70, "PAUSED");
                    check(
                            actions("pause") == 1 && actions("start") == 1,
                            "Real pause kept Now Playing");
                });
        test(
                "Netflix cannot retain a previously paused entry",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    netflix(10, 45, "PAUSED");
                    engine.observe(seekHold(15, true), null);
                    check(
                            !engine.active.optBoolean("now_playing_seek_retained")
                                    && actions("start") == 1,
                            "Hold resurrected a paused entry");
                });
        test(
                "Netflix pending rewind cannot complete from old high progress",
                () -> {
                    fresh();
                    netflix(0, 90, "PLAYING");
                    netflix(5, 95, "PLAYING");
                    engine.observe(seekHold(10, true), null);
                    netflix(15, 95, "IDLE");
                    netflix(20, 95, "IDLE");
                    check(
                            actions("stop") == 0 && !engine.active.optBoolean("completed"),
                            "Unconfirmed old progress marked watched");
                });
        test(
                "Netflix different provider cannot inherit seek retention",
                () -> {
                    fresh();
                    send(0, 40, "PLAYING", "a");
                    send(5, 45, "PLAYING", "a");
                    engine.observe(seekHold(10, true), null);
                    check(
                            actions("pause") == 1
                                    && !engine.active.optBoolean("now_playing_seek_retained"),
                            "Netflix hold retained another provider");
                });
        test(
                "Netflix ordinary identity uncertainty still pauses",
                () -> {
                    fresh();
                    netflix(0, 40, "PLAYING");
                    netflix(5, 45, "PLAYING");
                    engine.observe(
                            seekHold(10, true).put("same_episode_seek_pending", false), null);
                    check(actions("pause") == 1, "Unrelated uncertainty kept Now Playing");
                });
        test(
                "Netflix retained checkpoint requires matching live session and recent identity",
                () -> {
                    JSONObject p = point(100, 40, "PLAYING", "netflix:12");
                    check(
                            NetflixSeekRetention.sameEpisodeSeek(p, "netflix:12", "1", 110),
                            "Recent session rejected");
                    check(
                            !NetflixSeekRetention.sameEpisodeSeek(p, "netflix:13", "1", 110)
                                    && !NetflixSeekRetention.sameEpisodeSeek(
                                            p, "netflix:12", "2", 110)
                                    && !NetflixSeekRetention.sameEpisodeSeek(
                                            p, "netflix:12", "1", 131),
                            "Changed or stale session retained");
                });
        test(
                "Netflix end-to-start reset is an episode boundary",
                () -> {
                    JSONObject p = point(100, 95, "PLAYING", "netflix:12");
                    check(
                            NetflixSeekRetention.episodeBoundary(p, 0)
                                    && !NetflixSeekRetention.episodeBoundary(p, 60),
                            "Next episode treated as same-episode seek");
                });
        test(
                "Netflix retention has five minute bound and requires live playback",
                () -> {
                    check(
                            NetflixSeekRetention.mayRetain(true, true, false, 100, 400)
                                    && !NetflixSeekRetention.mayRetain(true, true, false, 100, 401)
                                    && !NetflixSeekRetention.mayRetain(true, false, false, 100, 110)
                                    && !NetflixSeekRetention.mayRetain(
                                            false, true, false, 100, 110),
                            "Retention accepted timeout stop or unrelated hold");
                });
        test(
                "Netflix temporary seek pause is debounced but real pause clears",
                () -> {
                    JSONObject p = point(100, 40, "PLAYING", "netflix:12");
                    check(
                            NetflixSeekRetention.transientPause(105, 110, p)
                                    && !NetflixSeekRetention.transientPause(105, 112, p)
                                    && !NetflixSeekRetention.transientPause(125, 125, p),
                            "Pause debounce outlived grace or trusted stale state");
                });
        test(
                "Netflix recent restart checkpoint requires matching moving local clock",
                () -> {
                    JSONObject p = point(100, 40, "PLAYING", "netflix:12");
                    check(
                            NetflixSeekRetention.restartContinuous(p, 50, 110, true)
                                    && !NetflixSeekRetention.restartContinuous(p, 80, 110, true)
                                    && !NetflixSeekRetention.restartContinuous(p, 71, 131, true)
                                    && !NetflixSeekRetention.restartContinuous(p, 50, 110, false),
                            "Restart trusted an old changed or stopped clock");
                });
        test(
                "Netflix repeated seeks keep the original bounded retention window",
                () -> {
                    JSONObject p = point(100, 40, "PLAYING", "netflix:12");
                    check(
                            NetflixSeekRetention.continuesSeek(
                                    p, "netflix:12", "1", true, 110, 250),
                            "Second seek prematurely cleared existing retention");
                    check(
                            !NetflixSeekRetention.continuesSeek(
                                            p, "netflix:12", "2", true, 110, 250)
                                    && !NetflixSeekRetention.continuesSeek(
                                            p, "netflix:13", "1", true, 110, 250)
                                    && !NetflixSeekRetention.continuesSeek(
                                            p, "netflix:12", "1", true, 110, 411)
                                    && !NetflixSeekRetention.continuesSeek(
                                            p, "netflix:12", "1", false, 110, 250),
                            "Repeated seek extended timeout or crossed identity/session boundary");
                });
        test(
                "Netflix seek buffering retains only within the original window",
                () -> {
                    check(
                            NetflixSeekRetention.mayRetain(true, false, true, 100, 200)
                                    && !NetflixSeekRetention.mayRetain(true, false, true, 100, 401),
                            "Seek buffering cleared early or exceeded timeout");
                });
        test(
                "Plex diagnostic JSON reads only the webhook preference",
                () -> {
                    JSONObject body =
                            new JSONObject()
                                    .put(
                                            "MediaContainer",
                                            new JSONObject()
                                                    .put(
                                                            "Setting",
                                                            new JSONArray()
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "id",
                                                                                            "otherSecret")
                                                                                    .put(
                                                                                            "value",
                                                                                            "do-not-export"))
                                                                    .put(
                                                                            new JSONObject()
                                                                                    .put(
                                                                                            "id",
                                                                                            "webHooksEnabled")
                                                                                    .put(
                                                                                            "value",
                                                                                            "1"))));
                    check(
                            Boolean.TRUE.equals(PlexWebhookDiagnostic.enabled(body.toString())),
                            "Enabled preference missing");
                    body.getJSONObject("MediaContainer")
                            .getJSONArray("Setting")
                            .getJSONObject(1)
                            .put("value", false);
                    check(
                            Boolean.FALSE.equals(PlexWebhookDiagnostic.enabled(body.toString())),
                            "Disabled preference misread");
                });
        test(
                "Plex diagnostic supports XML settings without copying private values",
                () -> {
                    check(
                            Boolean.TRUE.equals(
                                    PlexWebhookDiagnostic.enabled(
                                            "<MediaContainer><Setting id=\"WebHooksEnabled\""
                                                    + " value=\"true\"/><Setting id=\"token\""
                                                    + " value=\"private\"/></MediaContainer>")),
                            "XML setting not read");
                });
        test(
                "Plex diagnostic missing or unknown values remain unknown",
                () -> {
                    check(
                            PlexWebhookDiagnostic.enabled("{\"MediaContainer\":{}} ") == null
                                    && PlexWebhookDiagnostic.bool("perhaps") == null,
                            "Missing setting fabricated");
                });
        test(
                "Plex diagnostic duplicate settings are rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        PlexWebhookDiagnostic.enabled(
                                "<MediaContainer><Setting id=\"WebHooksEnabled\""
                                        + " value=\"true\"/><Setting id=\"webHooksEnabled\""
                                        + " value=\"false\"/></MediaContainer>");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "Ambiguous settings accepted");
                });
        test(
                "Plex diagnostic entity declarations are rejected",
                () -> {
                    boolean rejected = false;
                    try {
                        PlexWebhookDiagnostic.enabled(
                                "<!DOCTYPE x [<!ENTITY token SYSTEM"
                                        + " 'file:///private'>]><MediaContainer/>");
                    } catch (IllegalArgumentException e) {
                        rejected = true;
                    }
                    check(rejected, "External entity declaration accepted");
                });
        test(
                "Plex diagnostic server status never copies account names or tokens",
                () -> {
                    JSONObject raw =
                            new JSONObject()
                                    .put(
                                            "MediaContainer",
                                            new JSONObject()
                                                    .put("platform", "MacOSX")
                                                    .put("version", "1.43")
                                                    .put("myPlexSubscription", true)
                                                    .put("myPlexSigninState", "ok")
                                                    .put("myPlexUsername", "private-name")
                                                    .put("token", "private-token")
                                                    .put("machineIdentifier", "private-id"));
                    JSONObject out = PlexWebhookDiagnostic.root(raw.toString());
                    check(
                            out.optBoolean("server_reports_plex_pass")
                                    && !out.toString().contains("private")
                                    && out.length() == 4,
                            "Private root fields escaped whitelist");
                });
        test(
                "Plex diagnostic cannot fetch arbitrary server paths",
                () -> {
                    boolean rejected = false;
                    try {
                        new PlexAccount(getTargetContext()).diagnostic(null, 0, "/library/all");
                    } catch (SecurityException e) {
                        rejected = true;
                    }
                    check(rejected, "Arbitrary diagnostic path allowed");
                });
        test(
                "Plex webhook rejection diagnostics expose booleans without identifiers",
                () -> {
                    JSONObject
                            b =
                                    new JSONObject()
                                            .put("server", "private-server")
                                            .put("player", "private-player")
                                            .put("account", "private-account"),
                            raw =
                                    new JSONObject()
                                            .put("event", "media.pause")
                                            .put(
                                                    "Server",
                                                    new JSONObject().put("uuid", "private-server"))
                                            .put(
                                                    "Player",
                                                    new JSONObject()
                                                            .put(
                                                                    "uuid",
                                                                    "private-different-player"))
                                            .put(
                                                    "Account",
                                                    new JSONObject().put("id", "private-account"))
                                            .put(
                                                    "Metadata",
                                                    new JSONObject().put("guid", "private-guid"));
                    JSONObject checks = PlexWebhookReceiver.identityChecks(raw, b);
                    check(
                            checks.optBoolean("server_matches")
                                    && !checks.optBoolean("player_matches")
                                    && checks.optBoolean("account_matches")
                                    && !checks.toString().contains("private"),
                            "Rejection reason leaked identifiers or hid player mismatch");
                });
        test(
                "Plex webhook diagnostics preserve missing and wrong owner rejection",
                () -> {
                    JSONObject
                            b =
                                    new JSONObject()
                                            .put("server", "s")
                                            .put("player", "p")
                                            .put("account", "1"),
                            raw =
                                    new JSONObject()
                                            .put("event", "media.pause")
                                            .put("Server", new JSONObject().put("uuid", "s"))
                                            .put("Player", new JSONObject().put("uuid", "p"))
                                            .put("Account", new JSONObject().put("id", 2));
                    JSONObject checks = PlexWebhookReceiver.identityChecks(raw, b);
                    check(
                            !checks.optBoolean("account_matches")
                                    && !checks.optBoolean("has_metadata"),
                            "Missing metadata or different owner reported as a match");
                });
        test(
                "Plex webhook supports authenticated owner cloud ID and documented local ID",
                () -> {
                    JSONObject b = hookBinding().put("owner_account_id", "12345678");
                    JSONObject raw = hook("media.pause", PLEX_A, 30);
                    raw.getJSONObject("Account").put("id", 12345678);
                    check(
                            PlexWebhookJournal.normalize(raw, b, 100) != null,
                            "Authenticated owner cloud ID rejected");
                    raw.getJSONObject("Account").put("id", 1);
                    check(
                            PlexWebhookJournal.normalize(raw, b, 100) != null,
                            "Documented local owner ID rejected");
                });
        test(
                "Plex authenticated owner binding still rejects other accounts",
                () -> {
                    JSONObject b = hookBinding().put("owner_account_id", "12345678"),
                            raw = hook("media.pause", PLEX_A, 30);
                    raw.getJSONObject("Account").put("id", 87654321);
                    boolean rejected = false;
                    try {
                        PlexWebhookJournal.normalize(raw, b, 100);
                    } catch (SecurityException e) {
                        rejected = true;
                    }
                    check(
                            rejected
                                    && !PlexWebhookReceiver.identityChecks(raw, b)
                                            .optBoolean("account_matches"),
                            "Owner binding accepted another account");
                });
        test(
                "Plex authenticated account ID parser requires exact positive identity",
                () -> {
                    check(
                            PlexAccount.ownerId("{\"id\":12345678,\"authToken\":\"private\"}")
                                    .equals("12345678"),
                            "Authenticated ID not parsed");
                    for (String body :
                            new String[] {
                                "{}",
                                "{\"id\":0}",
                                "{\"id\":-1}",
                                "{\"id\":1.5}",
                                "{\"id\":\"private\"}"
                            }) {
                        boolean rejected = false;
                        try {
                            PlexAccount.ownerId(body);
                        } catch (IllegalArgumentException e) {
                            rejected = true;
                        }
                        check(rejected, "Malformed account identity accepted");
                    }
                });
        test(
                "Plex authenticated owner cannot bypass server or player filtering",
                () -> {
                    JSONObject b = hookBinding().put("owner_account_id", "12345678"),
                            raw = hook("media.pause", PLEX_A, 30);
                    raw.getJSONObject("Account").put("id", 12345678);
                    raw.getJSONObject("Player").put("uuid", "other-player");
                    boolean rejected = false;
                    try {
                        PlexWebhookJournal.normalize(raw, b, 100);
                    } catch (SecurityException e) {
                        rejected = true;
                    }
                    check(rejected, "Owner account bypassed player binding");
                });
        test(
                "Plex delivery state can confirm transport without adopting callback metadata",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    PlexRig rig = new PlexRig();
                    rig.row.getJSONObject("Player").put("state", "paused");
                    PlexServerSource source = rigSource(rig, j);
                    JSONObject callback =
                            PlexWebhookJournal.normalize(
                                    hook("media.pause", PLEX_A, 95), hookBinding(), Store.now());
                    callback.put("duration", 150);
                    j.append(callback);
                    JSONObject p = source.poll();
                    check(
                            source.webhookHealthy()
                                    && p.optString("plex_guid").equals(PLEX_A)
                                    && p.optDouble("position") == 20
                                    && p.optDouble("duration") == 100,
                            "Delivery check adopted mismatched callback identity/progress");
                });
        test(
                "Plex mismatched playback state cannot confirm delivery",
                () -> {
                    JSONObject
                            e = new JSONObject().put("event", "media.resume").put("received", 100),
                            p = point(101, 20, "PAUSED", "plex:a");
                    check(
                            !PlexWebhookJournal.stateAgrees(e, p),
                            "Unconfirmed state enabled healthy cadence");
                });
        test(
                "Plex delivery state rejects stale or future received times",
                () -> {
                    JSONObject e =
                            new JSONObject().put("event", "media.pause").put("received", 100);
                    check(
                            !PlexWebhookJournal.stateAgrees(e, point(99, 20, "PAUSED", "plex:a"))
                                    && !PlexWebhookJournal.stateAgrees(
                                            e, point(221, 20, "PAUSED", "plex:a")),
                            "Stale/future event confirmed delivery");
                });
        test(
                "Plex delivery agreement cannot authorize a mismatched stop boundary",
                () -> {
                    JSONObject
                            e =
                                    new JSONObject()
                                            .put("event", "media.stop")
                                            .put("guid", PLEX_B)
                                            .put("position", 95)
                                            .put("received", 100),
                            p = point(101, 20, "PLAYING", "plex:a").put("plex_guid", PLEX_A);
                    check(
                            !PlexWebhookJournal.stateAgrees(e, p)
                                    && PlexWebhookJournal.boundary(e, p, 101) == null,
                            "Delivery check authorized a wrong completion");
                });
        test(
                "Plex early play callback retries missing PMS session promptly",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    j.confirmed(Store.now());
                    PlexRig rig = new PlexRig();
                    rig.absent = true;
                    PlexServerSource source = rigSource(rig, j);
                    j.append(
                            PlexWebhookJournal.normalize(
                                    hook("media.play", PLEX_A, 20), hookBinding(), Store.now()));
                    source.poll();
                    check(
                            source.interval == 5 && source.nextAt - Store.now() <= 5.1,
                            "Early play callback entered idle polling");
                    rig.absent = false;
                    source.nextAt = 0;
                    JSONObject p = source.poll();
                    check(
                            p.optString("state").equals("PLAYING")
                                    && source.acquisitionAt == 0
                                    && source.webhookHealthy(),
                            "Delayed PMS session failed to acquire");
                });
        test(
                "Plex local playback wakes acquisition even without a callback",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    j.confirmed(Store.now());
                    PlexRig rig = new PlexRig();
                    rig.absent = true;
                    PlexServerSource source = rigSource(rig, j);
                    source.linkedAt = 1;
                    source.localPlexPlaying = true;
                    source.nextAt = Store.now() + 300;
                    check(
                            source.poll() == null && source.nextAt - Store.now() <= 5.1,
                            "Local active player waited for idle timer");
                    source.nextAt = 0;
                    source.poll();
                    check(source.interval == 5, "Local acquisition did not retry");
                    source.acquisitionAt = Store.now() - 121;
                    source.nextAt = 0;
                    source.poll();
                    check(source.interval == 15, "Acquisition retry did not back off");
                });
        test(
                "Plex genuine idle preserves low request cadence",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    j.confirmed(Store.now());
                    PlexRig rig = new PlexRig();
                    rig.absent = true;
                    PlexServerSource source = rigSource(rig, j);
                    source.poll();
                    check(source.interval == 300, "Idle server was polled as active acquisition");
                });
        test(
                "Plex different episode play hint cannot confirm stale PMS item",
                () -> {
                    JSONObject
                            e =
                                    new JSONObject()
                                            .put("event", "media.play")
                                            .put("guid", PLEX_B)
                                            .put("received", 100),
                            p = point(101, 20, "PLAYING", "plex:a").put("plex_guid", PLEX_A);
                    check(
                            !PlexWebhookJournal.stateAgrees(e, p),
                            "New play callback confirmed the old episode");
                });
        test(
                "Plex lost resume uses local playback only to request authenticated state",
                () -> {
                    fresh();
                    PlexWebhookJournal j = new PlexWebhookJournal(db);
                    j.confirmed(Store.now());
                    PlexRig rig = new PlexRig();
                    rig.row.getJSONObject("Player").put("state", "paused");
                    PlexServerSource source = rigSource(rig, j);
                    source.poll();
                    source.nextAt = 0;
                    source.poll();
                    check(source.interval == 180, "Paused baseline cadence wrong");
                    rig.row.getJSONObject("Player").put("state", "playing");
                    source.localPlexPlaying = true;
                    check(
                            source.poll() == null && source.nextAt - Store.now() <= 5.1,
                            "Missing resume callback did not wake local acquisition");
                    source.nextAt = 0;
                    JSONObject p = source.poll();
                    check(
                            p.optString("state").equals("PLAYING")
                                    && !source.webhookHealthy()
                                    && source.interval == 15,
                            "Lost callback failed to enter authenticated polling fallback");
                });
        VaultAccountTests.run(this);
        OnboardingTests.run(this);
        LifecycleTests.run(this);
        PersistenceTests.run(this);
        SonySourceTests.run(this);
        NetflixSourceTests.run(this);
        CompletionRecheckTests.run(this);
        CastAuthTests.run(this, liveCastPin);
        AccountSessionStoreTests.run(this);
        appleTests();
        HotstarTests.run(this);
        HotstarIdentityTests.run(this);
        HotstarAccountTests.run(this);
        PendingCatalogTests.run(this);
        HotstarAssetCatalogTests.run(this);
        HotstarAssetBoundaryTests.run(this);
        HotstarOrderTests.run(this);
        HotstarAnchorTests.run(this);
        HistoryCatalogRepairTests.run(this);
        NetflixHistoryProofTests.run(this);
        NetflixMovieTests.run(this);
        NetflixMovieCreditsTests.run(this);
        PlaybackApplicationBoundaryTests.run(this);
        NowPlayingLeaseTests.run(this);
        NowPlayingVerifierTests.run(this);
        PlaybackDiagnosticsTests.run(this);
        PrimeTerminalTests.run(this);
        LocalPlaybackTests.run(this);
        MovieTests.run(this);
        PrimeMovieEditionTests.run(this);
        HotstarMovieTests.run(this);
        HotstarLocalMovieTests.run(this);
        PlexMovieTests.run(this);
        PlexSeriesLabelTests.run(this);
        PrimeEpisodeMatchTests.run(this);
        PrimeParentTitleTests.run(this);
        EpisodeMatchTests.run(this);
        PublicJsonLdTests.run(this);
        SonyEpisodeOrderTests.run(this);
        CatalogOutageTests.run(this);
        finishTests();
    }

    void finishTests() {
        try {
            if (db != null) {
                db.db.close();
                getTargetContext().deleteDatabase(dbName);
            }
        } catch (Exception ignored) {
        }
        Bundle result = new Bundle();
        result.putInt("passed", passed);
        result.putInt("failed", failed);
        result.putString("failures", failures.toString());
        result.putString(
                "stream",
                "Isolated native scenarios: "
                        + passed
                        + " passed, "
                        + failed
                        + " failed\n"
                        + failures);
        finish(failed == 0 ? -1 : 0, result);
    }
}
