package dev.watchsync.shield;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;

import org.json.JSONObject;

public class SyncService extends Service {
    static final String CHANNEL = "watchsync-tracking";
    static volatile SyncService instance;
    static final String SETUP = "dev.watchsync.SETUP";

    interface SetupWork {
        void run(Vault vault, Store store) throws Exception;
    }

    interface SetupDone {
        void done(Exception error);
    }

    static final class SetupRequest {
        final SetupWork work;
        final SetupDone done;

        SetupRequest(SetupWork w, SetupDone d) {
            work = w;
            done = d;
        }
    }

    private static final java.util.concurrent.ConcurrentLinkedQueue<SetupRequest> setupRequests =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    static void setup(Context context, SetupWork work, SetupDone done) {
        SetupRequest request = new SetupRequest(work, done);
        setupRequests.add(request);
        try {
            context.startForegroundService(new Intent(context, SyncService.class).setAction(SETUP));
        } catch (Exception failure) {
            if (setupRequests.remove(request)) finishSetup(request, failure);
        }
    }

    static void finishSetup(SetupRequest request, Exception error) {
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> request.done.done(error));
    }

    boolean applySetup() {
        boolean changed = false;
        SetupRequest request;
        while ((request = setupRequests.poll()) != null) {
            Exception failure = null;
            try {
                request.work.run(vault, store);
                changed = true;
            } catch (Exception error) {
                failure = error;
            }
            finishSetup(request, failure);
        }
        return changed;
    }

    void failSetup(Exception error) {
        SetupRequest request;
        while ((request = setupRequests.poll()) != null) {
            finishSetup(request, error);
        }
    }

    static void wakeMetadata() {
        SyncService current = instance;
        if (current != null)
            synchronized (current.signal) {
                current.signal.notifyAll();
            }
    }

    // Service.onDestroy does not join an outgoing worker. A replacement may be
    // created while its last network request is still running.
    static final Object WORKER_OWNER = new Object();
    final Object signal = new Object();
    volatile boolean stopped, configurationChanged, powerTransition, checkTraktNowPlaying;
    volatile boolean importConfiguration, configurePlexWebhooks, checkPlexWebhooks;
    volatile boolean checkHotstarAccount;
    volatile long manualEpisodeId, historyRepairStopId;
    volatile double screenOffAt;
    Store store;
    Vault vault;
    Thread worker;
    PlexWebhooks webhooks;
    final BroadcastReceiver power =
            new BroadcastReceiver() {
                public void onReceive(Context c, Intent i) {
                    screenOffAt = Intent.ACTION_SCREEN_OFF.equals(i.getAction()) ? Store.now() : 0;
                    powerTransition = true;
                    synchronized (signal) {
                        signal.notifyAll();
                    }
                }
            };

    public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.createNotificationChannel(
                new NotificationChannel(
                        CHANNEL, "Watch tracking", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification("Starting watch tracking"));
        registerReceiver(power, new IntentFilter(Intent.ACTION_SCREEN_ON));
        registerReceiver(power, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!getSharedPreferences("tracking-control", MODE_PRIVATE).getBoolean("enabled", true)
                && (intent == null || !SETUP.equals(intent.getAction()))) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (intent != null && "dev.watchsync.CONFIGURE_PLEX_WEBHOOKS".equals(intent.getAction()))
            configurePlexWebhooks = true;
        if (intent != null && "dev.watchsync.CHECK_PLEX_WEBHOOKS".equals(intent.getAction()))
            checkPlexWebhooks = true;
        if (intent != null && "dev.watchsync.CHECK_TRAKT_NOW_PLAYING".equals(intent.getAction()))
            checkTraktNowPlaying = true;
        if (intent != null
                && "dev.watchsync.CHECK_HOTSTAR_ACCOUNT".equals(intent.getAction())
                && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)
                        != 0) checkHotstarAccount = true;
        if (intent != null && "dev.watchsync.MARK_WATCHED".equals(intent.getAction()))
            manualEpisodeId = intent.getLongExtra("episode_id", 0);
        if (intent != null
                && "dev.watchsync.REPAIR_HOTSTAR_HISTORY".equals(intent.getAction())
                && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)
                        != 0) historyRepairStopId = intent.getLongExtra("stop_id", 0);
        // Debug-only recovery probe, protected by the service's signature DUMP permission.
        if (intent != null
                && "dev.watchsync.TEST_RESTART".equals(intent.getAction())
                && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)
                        != 0) {
            new android.os.Handler()
                    .postDelayed(
                            new Runnable() {
                                public void run() {
                                    Process.killProcess(Process.myPid());
                                }
                            },
                            300);
            return START_STICKY;
        }
        importConfiguration = true;
        if (worker == null) {
            worker =
                    new Thread(
                            new Runnable() {
                                public void run() {
                                    runWorker();
                                }
                            },
                            "ShieldWatchSync");
            worker.start();
        }
        synchronized (signal) {
            signal.notifyAll();
        }
        return START_STICKY;
    }

    void runWorker() {
        synchronized (WORKER_OWNER) {
            if (stopped) return;
            try {
                // Load credentials and recover the outbox only after the previous
                // generation has finished; it may just have rotated its token.
                store = new Store(this, "watchsync.db");
                vault = new Vault(this);
                store.recover();
                consumeConfiguration();
                webhooks =
                        new PlexWebhooks(
                                this,
                                store,
                                () -> {
                                    synchronized (signal) {
                                        signal.notifyAll();
                                    }
                                });
                if (!stopped) loop();
            } catch (Exception failure) {
                failSetup(failure);
                android.util.Log.e(
                        "WatchSync", "Worker failed: " + failure.getClass().getSimpleName());
                stopSelf();
            } finally {
                if (webhooks != null) webhooks.close();
                if (store != null) store.db.close();
            }
        }
    }

    boolean consumeConfiguration() {
        if (!importConfiguration) return false;
        importConfiguration = false;
        try {
            boolean changed = vault.consume(this, store);
            if (changed) configurationChanged = true;
            return changed;
        } catch (Exception failure) {
            android.util.Log.e(
                    "WatchSync", "Provisioning failed: " + failure.getClass().getSimpleName());
            return false;
        }
    }

    Notification notification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending =
                PendingIntent.getActivity(
                        this,
                        0,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("Shield Watch Sync")
                .setContentText(text)
                .setSmallIcon(R.drawable.icon)
                .setContentIntent(pending)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    void waitFor(long millis) {
        synchronized (signal) {
            if (stopped) return;
            try {
                signal.wait(millis);
            } catch (InterruptedException ignored) {
            }
        }
    }

    static boolean readNetflixSource(JSONObject point) {
        return point == null
                || point.optString("app").isEmpty()
                || "Netflix".equals(point.optString("app"));
    }

    static boolean readNetflixSource(JSONObject point, String receiverApp, String owner) {
        if ("Netflix".equals(owner) && (point == null || "IDLE".equals(point.optString("state"))))
            return true;
        return readNetflixSource(point)
                && (point != null || receiverApp.isEmpty() || "Netflix".equals(receiverApp));
    }

    static boolean readAppleSource(JSONObject point, String receiverApp) {
        if (point != null && AppleTVSource.PACKAGE.equals(point.optString("app"))) return true;
        for (String app : new String[] {point == null ? "" : point.optString("app"), receiverApp})
            if ("Jellyfin".equals(app) || Engine.supported(app) && !"Apple TV".equals(app))
                return false;
        return true;
    }

    static JSONObject watchingSummary(Http.Reply reply) throws Exception {
        JSONObject out =
                new JSONObject()
                        .put("at", Store.now())
                        .put("http_status", reply.code)
                        .put("read_only", true);
        if (reply.code != 200)
            return out.put("phase", reply.code == 204 ? "nothing_playing" : "read_failed");
        JSONObject body = reply.object();
        if (!MediaTarget.known(body)) return out.put("phase", "invalid_metadata");
        String type = body.optJSONObject("movie") != null ? "movie" : "episode";
        JSONObject item = body.getJSONObject(type);
        out.put("phase", "playing")
                .put("media_type", type)
                .put("media_id", item.getJSONObject("ids").getLong("trakt"))
                .put("title", item.optString("title"));
        if ("episode".equals(type))
            out.put("season", item.optInt("season"))
                    .put("episode", item.optInt("number"))
                    .put(
                            "show",
                            body.optJSONObject("show") == null
                                    ? ""
                                    : body.getJSONObject("show").optString("title"));
        return out;
    }

    static JSONObject guardCatalog(JSONObject point, JSONObject mapping) throws Exception {
        if (point == null
                || mapping != null
                || !Engine.supported(point.optString("app"))
                || !("PLAYING".equals(point.optString("state"))
                        || "PAUSED".equals(point.optString("state")))) return point;
        String reason =
                "Prime Video".equals(point.optString("app"))
                        ? "prime_catalog_unresolved"
                        : "JioHotstar".equals(point.optString("app"))
                                ? "hotstar_catalog_unresolved"
                                : "catalog_unresolved";
        return new JSONObject(point.toString())
                .put("reported_state", point.getString("state"))
                .put("state", "IDENTITY_HOLD")
                .put("catalog_pending", true)
                .put("hold_reason", reason);
    }

    void loop() {
        Engine engine = null;
        CastClient cast = null;
        Http http = new Http(vault);
        HotstarCatalog catalog = new HotstarCatalog(store, http);
        SonyCatalog sonyCatalog = new SonyCatalog(store, http);
        SonySource sonySource = new SonySource(this);
        HotstarSource hotstarSource = new HotstarSource(this, store, catalog);
        NetflixSource netflixSource = new NetflixSource(this, store);
        NetflixCatalog netflixCatalog = new NetflixCatalog(store, http);
        PrimeSource primeSource = new PrimeSource(this);
        PrimeCatalog primeCatalog = new PrimeCatalog(store, http);
        PlexSource plexSource = new PlexSource(this);
        PlexCatalog plexCatalog = new PlexCatalog(store, http);
        PlexServerSource plexServer = new PlexServerSource(this, store, webhooks.journal);
        AppleTVSource appleSource =
                new AppleTVSource(
                        this,
                        store,
                        () -> {
                            synchronized (signal) {
                                signal.notifyAll();
                            }
                        });
        AppleTVCatalog appleCatalog = new AppleTVCatalog(store, http);
        Writer writer = new Writer(store, vault, http);
        PendingCatalog pendingCatalog = new PendingCatalog(store, primeCatalog);
        HistoryCatalogRepair historyRepair =
                new HistoryCatalogRepair(
                        store,
                        point -> catalog.resolve(point),
                        (path, payload, auth) -> http.trakt(path, payload, auth));
        NowPlayingLease lease =
                new NowPlayingLease(
                        store, (path, authenticated) -> http.trakt(path, null, authenticated));
        RetryGate catalogRetries = new RetryGate();
        int loopFailures = 0;
        long errorDelay = 0;
        boolean checked = false, lastExecute = false, lastInteractive = false;
        double lastFresh = Store.now(), lastStatus = 0, nextPreflight = 0;
        String lastError = "", phase = "starting";
        JSONObject preflight = null;
        NowPlayingVerifier watchingVerifier =
                new NowPlayingVerifier(store, () -> http.trakt("/users/me/watching", null, true));
        PlaybackApplicationBoundary applicationBoundary = new PlaybackApplicationBoundary(this);
        try {
            engine = new Engine(store);
            engine.catalogWritesAllowed = vault.execute();
            engine.recoverPrimeFinished();
            engine.forceControl();
        } catch (Exception e) {
            android.util.Log.e("WatchSync", "State load failed");
            stopSelf();
            return;
        }
        while (!stopped) {
            long began = android.os.SystemClock.elapsedRealtime();
            boolean interactive = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
            try {
                if (consumeConfiguration()) {
                    engine = new Engine(store);
                    engine.recoverPrimeFinished();
                }
                if (applySetup()) {
                    configurationChanged = true;
                    http.authenticationFailed = false;
                    http.refreshRequested = false;
                    http.authenticationRetryAt = 0;
                }
                // Setup may run while tracking is disabled. Do not observe playback,
                // configure webhooks, refresh accounts or send any queued Trakt writes.
                if (!getSharedPreferences("tracking-control", MODE_PRIVATE)
                        .getBoolean("enabled", true)) {
                    publish(engine, "stopped", interactive, false, null, "", null);
                    waitFor(15000);
                    continue;
                }
                if (configurePlexWebhooks) {
                    configurePlexWebhooks = false;
                    webhooks.configure();
                }
                if (checkPlexWebhooks) {
                    checkPlexWebhooks = false;
                    webhooks.diagnose();
                }
                if (checkHotstarAccount) {
                    checkHotstarAccount = false;
                    try {
                        getContentResolver().call(HotstarAccountBridge.URI, "refresh", null, null);
                    } catch (RuntimeException unavailable) {
                        store.event("hotstar_account_check_unavailable", new JSONObject());
                    }
                }
                webhooks.ensure();
                JSONObject config = vault.get();
                boolean ready = !config.optString("access_token").isEmpty(),
                        execute = vault.execute();
                engine.catalogWritesAllowed = execute;
                if (!ready) {
                    phase = "setup_required";
                    publish(engine, phase, interactive, false, null, "", null);
                    waitFor(15000);
                    continue;
                }
                // Screen broadcasts can arrive immediately before CPU suspension. Process
                // the transition even if execution resumes only after the screen is on.
                if (powerTransition) {
                    powerTransition = false;
                    engine.standby();
                    plexServer.invalidate();
                    appleSource.dirty = true;
                    if (cast != null) cast.close();
                }
                if (configurationChanged) {
                    configurationChanged = false;
                    checked = false;
                    nextPreflight = 0;
                    if (execute != lastExecute) engine.forceControl();
                    if (cast != null) cast.close();
                    cast = null;
                }
                if (cast == null) cast = new CastClient(vault, store);
                if (http.authenticationFailed && checked) {
                    checked = false;
                    nextPreflight = Math.max(Store.now() + 60, http.authenticationRetryAt);
                    preflight =
                            preflightFailure(
                                    401,
                                    new IllegalStateException(
                                            "Trakt authentication must be verified again"),
                                    nextPreflight);
                    store.put("native_preflight", preflight);
                }
                if (!checked && Store.now() >= nextPreflight) {
                    int accountCode = 0;
                    try {
                        Http.Reply account = http.trakt("/users/settings", null, true);
                        accountCode = account.code;
                        if (account.code != 200
                                || !account.object()
                                        .getJSONObject("user")
                                        .getString("username")
                                        .equals(config.getString("username")))
                            throw new IllegalStateException(
                                    "Account verification failed, HTTP " + account.code);
                        JSONObject receiver = cast.observe();
                        boolean connected = cast.socket != null && cast.socket.isConnected();
                        preflight =
                                new JSONObject()
                                        .put("at", Store.now())
                                        .put("ready", true)
                                        .put("app_uid", Process.myUid())
                                        .put("cast_loopback_connected", connected)
                                        .put("cast_status_response_received", receiver != null)
                                        .put("trakt_account_http", account.code)
                                        .put("credentials_encrypted", true)
                                        .put("writer_enabled", execute);
                        if (engine.active != null
                                && !engine.active.optBoolean("ended")
                                && !PendingCatalog.verified(
                                        engine.active.getJSONObject("mapping"))) {
                            JSONObject m = engine.active.getJSONObject("mapping"), publicMeta;
                            if ("netflix".equals(m.optString("provider")))
                                publicMeta =
                                        "movie".equals(m.optString("media_type"))
                                                ? NetflixMovieCatalog.verify(m)
                                                : m.getJSONObject("netflix_metadata");
                            else if ("plex".equals(m.optString("provider")))
                                publicMeta = PlexCatalog.verify(m);
                            else if ("apple_tv".equals(m.optString("provider")))
                                publicMeta = AppleTVCatalog.verify(m);
                            else if ("prime".equals(m.optString("provider")))
                                publicMeta = primeCatalog.verify(m);
                            else if ("sonyliv".equals(m.optString("provider")))
                                publicMeta = sonyCatalog.verify(m);
                            else publicMeta = catalog.verify(m);
                            MediaTarget target = MediaTarget.mapping(m);
                            Http.Reply episode =
                                    http.trakt(
                                            "movie".equals(target.type)
                                                    ? "/movies/" + target.id
                                                    : EpisodeCoordinates.path(m),
                                            null,
                                            false);
                            if (episode.code != 200
                                    || episode.object().getJSONObject("ids").getLong("trakt")
                                            != target.id)
                                throw new IllegalStateException(
                                        "Native Trakt identity preflight failed");
                            if ("plex".equals(m.optString("provider"))
                                    && !PlexCatalog.identityAgrees(
                                            m.getJSONObject("plex_metadata"), episode.object()))
                                throw new IllegalStateException(
                                        "Saved Plex and Trakt GUID conflict");
                            preflight
                                    .put("public_catalog_verified", true)
                                    .put("catalog", publicMeta)
                                    .put("trakt_" + target.type + "_http", episode.code);
                        }
                        checked = true;
                        lastExecute = execute;
                        store.put("native_preflight", preflight);
                        store.event("native_preflight", preflight);
                        lastError = "";
                    } catch (Exception e) {
                        // Keep observing and durably queueing known completions while
                        // startup network verification retries. Writes still require it.
                        checked = false;
                        nextPreflight = Math.max(Store.now() + 60, http.authenticationRetryAt);
                        preflight = preflightFailure(accountCode, e, nextPreflight);
                        store.put("native_preflight", preflight);
                    }
                }
                if (checkTraktNowPlaying) {
                    checkTraktNowPlaying = false;
                    try {
                        store.put(
                                "trakt_readback",
                                watchingSummary(http.trakt("/users/me/watching", null, true)));
                    } catch (Exception e) {
                        store.put(
                                "trakt_readback",
                                new JSONObject()
                                        .put("at", Store.now())
                                        .put("phase", "read_failed")
                                        .put("read_only", true));
                    }
                }
                if (manualEpisodeId > 0) {
                    long target = manualEpisodeId;
                    manualEpisodeId = 0;
                    engine.manualWatched(target);
                }
                if (!interactive) {
                    JSONObject saved = store.get("last_source");
                    if (LocalPlayback.mayProbeStandby(
                            engine.active, saved, screenOffAt, Store.now())) {
                        JSONObject end =
                                "Prime Video".equals(saved.optString("app"))
                                        ? primeSource.standby(engine.active, saved, Store.now())
                                        : hotstarSource.standby(engine.active, saved, Store.now());
                        if (end != null) {
                            store.put("last_source", end);
                            engine.observe(end, engine.active.getJSONObject("mapping"));
                        }
                    }
                    if (ApplePlaybackEnd.mayProbeStandby(engine.active, screenOffAt, Store.now())) {
                        JSONObject appleEnd = appleSource.poll(null);
                        if (ApplePlaybackEnd.ownedTerminal(engine.active, appleEnd)) {
                            engine.observe(appleEnd, engine.active.getJSONObject("mapping"));
                            store.put("last_source", appleEnd);
                        }
                    }
                    engine.standby();
                    cast.close();
                    phase = "standby";
                    if (lastInteractive)
                        store.event(
                                "screen_off",
                                new JSONObject()
                                        .put("coverage", engine.coverage())
                                        .put(
                                                "position",
                                                engine.active == null
                                                        ? 0
                                                        : engine.active.optDouble("position")));
                } else {
                    if (!lastInteractive) {
                        engine.previous = null;
                        store.event("screen_on", new JSONObject().put("at", Store.now()));
                    }
                    String localOwner =
                            engine.active == null || engine.active.optBoolean("ended")
                                    ? ""
                                    : CatalogBoundary.app(engine.active.getJSONObject("mapping"));
                    JSONObject point = cast.observe();
                    boolean serverPlex = false;
                    if (readNetflixSource(point, cast.app, localOwner)) {
                        JSONObject netflix = netflixSource.poll();
                        if (netflix != null) point = netflix;
                    }
                    if (point != null && "JioHotstar".equals(point.optString("app")))
                        point = hotstarSource.poll(point);
                    if (point != null && "Sony LIV".equals(point.optString("app")))
                        point = sonySource.poll(point);
                    if (point != null && "Prime Video".equals(point.optString("app")))
                        point = primeSource.poll(point);
                    point =
                            LocalPlayback.prefer(
                                    point,
                                    cast.app,
                                    localOwner,
                                    primeSource::pollLocal,
                                    hotstarSource::pollLocal,
                                    sonySource::pollLocal);
                    boolean explicitApple =
                            point != null && "Apple TV".equals(point.optString("app"));
                    serverPlex =
                            !explicitApple
                                    && (PlexServerSource.eligible(point, cast.app, localOwner)
                                            || (webhooks.journal.pending(Store.now())
                                                    && plexServer.otherPlayer().isEmpty()
                                                    && PlexServerSource.webhookEligible(
                                                            point,
                                                            plexServer.localPlexPlaying,
                                                            localOwner)))
                                    && plexServer.enabled();
                    if (serverPlex) {
                        point = plexServer.poll();
                        JSONObject reported = point;
                        point =
                                LocalPlayback.reportedPlayer(
                                        reported,
                                        localOwner,
                                        primeSource::pollLocal,
                                        hotstarSource::pollLocal,
                                        sonySource::pollLocal);
                        if (point != reported) serverPlex = false;
                        if (point != null && "com.netflix.ninja".equals(point.optString("app"))) {
                            point = netflixSource.poll();
                            serverPlex = false;
                        }
                    } else if (point != null && "Plex".equals(point.optString("app")))
                        point = plexSource.poll(point);
                    else if (point == null && "Plex".equals(cast.app))
                        point = plexSource.whenCastMissing();
                    if (serverPlex
                            && point != null
                            && "Plex".equals(point.optString("app"))
                            && "PLAYING".equals(point.optString("state")))
                        appleSource.releaseOwnership();
                    if (explicitApple) point = appleSource.poll(point);
                    else if (readAppleSource(point, cast.app)
                            || !serverPlex && appleSource.ownsLocalPlayback()) {
                        JSONObject localApple = appleSource.poll(null);
                        if (LocalPlayback.maySelect(localApple, localOwner, point)) {
                            point = localApple;
                            serverPlex = false;
                        }
                    }
                    if (!((PowerManager) getSystemService(POWER_SERVICE)).isInteractive()) {
                        interactive = false;
                        engine.standby();
                        cast.close();
                        phase = "standby";
                    } else if (point != null) {
                        lastFresh = Store.now();
                        JSONObject mapping = null;
                        if (Engine.supported(point.optString("app"))
                                && ("PLAYING".equals(point.optString("state"))
                                        || "PAUSED".equals(point.optString("state"))
                                        || HotstarAssetCatalog.eligible(point))
                                && (point.optDouble("duration", 0) > 0
                                        || "Prime Video".equals(point.optString("app")))) {
                            String resolutionKey =
                                    point.optString("app")
                                            + "|"
                                            + point.optString(
                                                    "provider_id",
                                                    point.optString("hotstar_asset_hash"));
                            if (catalogRetries.allowed(resolutionKey, Store.now())) {
                                int retryAfter = 0;
                                Http.beginCatalog();
                                try {
                                    String app = point.optString("app");
                                    if ("Apple TV".equals(app))
                                        mapping = appleCatalog.resolve(point);
                                    else if ("Plex".equals(app))
                                        mapping = plexCatalog.resolve(point);
                                    else if ("Prime Video".equals(app))
                                        mapping = primeCatalog.resolve(point);
                                    else if ("Netflix".equals(app))
                                        mapping = netflixCatalog.resolve(point);
                                    else if ("Sony LIV".equals(app))
                                        mapping = sonyCatalog.resolve(point);
                                    else mapping = catalog.resolve(point);
                                } catch (Exception e) {
                                    store.review(
                                            point,
                                            "Catalog temporarily unavailable: "
                                                    + e.getClass().getSimpleName()
                                                    + ": "
                                                    + e.getMessage());
                                } finally {
                                    retryAfter = Http.catalogRetryAfter();
                                    Http.endCatalog();
                                }
                                if (mapping == null && HotstarAssetCatalog.eligible(point))
                                    hotstarSource.catalogUnresolved(point);
                                if (mapping == null || PendingCatalog.unresolved(mapping)) {
                                    double delay =
                                            catalogRetries.failed(
                                                    resolutionKey,
                                                    Store.now(),
                                                    Math.max(60, retryAfter));
                                    store.event(
                                            "catalog_backoff",
                                            new JSONObject()
                                                    .put("provider", point.optString("app"))
                                                    .put("retry_seconds", delay));
                                } else catalogRetries.success(resolutionKey);
                            }
                        }
                        if (mapping == null && HotstarAssetCatalog.eligible(point)) {
                            JSONObject recovered = hotstarSource.accountFallback(point);
                            if (recovered != null) point = recovered;
                        }
                        if (mapping == null && "Prime Video".equals(point.optString("app")))
                            mapping = primeCatalog.cachedPlayback(point);
                        if (mapping != null && "JioHotstar".equals(point.optString("app")))
                            hotstarSource.remember(point, mapping);
                        if (mapping != null && "Prime Video".equals(point.optString("app")))
                            primeSource.remember(point);
                        if (mapping != null && "Plex".equals(point.optString("app")) && !serverPlex)
                            plexSource.remember(point);
                        point = guardCatalog(point, mapping);
                        point = applicationBoundary.poll(engine.active, point);
                        store.put("last_source", point);
                        engine.observe(point, mapping);
                        phase =
                                PendingCatalog.verified(mapping)
                                        ? "awaiting_catalog"
                                        : Engine.supported(point.optString("app"))
                                                ? point.optString("state")
                                                        .toLowerCase(java.util.Locale.ROOT)
                                                : "waiting_for_supported_playback";
                        lastError = "";
                    } else if (!(serverPlex && plexServer.waiting)) {
                        engine.gap(Store.now() - lastFresh);
                        phase = "waiting_for_cast";
                        if (Store.now() - lastFresh > 30 && Store.now() - cast.connectedAt > 30)
                            cast.close();
                    }
                }
                watchingVerifier.tick(engine, phase, interactive && execute && checked);
                if (watchingVerifier.state != null
                        && watchingVerifier.state.has("repair_source_time")
                        && engine.active != null
                        && "native_plex_bound_server_session"
                                .equals(engine.active.optString("source")))
                    plexServer.confirmAfter(
                            watchingVerifier.state.getDouble("checked_at"), Store.now());
                lease.tick(engine, phase, interactive && execute && checked);
                if (checked) {
                    writer.tick();
                    if (execute) {
                        pendingCatalog.tick(engine);
                        if (historyRepairStopId > 0) {
                            long repair = historyRepairStopId;
                            historyRepairStopId = 0;
                            historyRepair.request(repair);
                        }
                        historyRepair.tick(engine);
                    }
                }
                lastInteractive = interactive;
                loopFailures = 0;
                errorDelay = 0;
                if (Store.now() - lastStatus >= 15) {
                    publish(engine, phase, interactive, true, preflight, lastError, cast);
                    lastStatus = Store.now();
                }
            } catch (Exception e) {
                loopFailures++;
                errorDelay =
                        (long) Math.min(60000, 5000 * Math.pow(2, Math.min(4, loopFailures - 1)));
                lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
                phase = "retrying";
                try {
                    engine.gap(Store.now() - lastFresh);
                    publish(engine, phase, interactive, true, preflight, lastError, cast);
                    store.event("retrying", new JSONObject().put("error", lastError));
                } catch (Exception ignored) {
                }
                if (cast != null) cast.close();
            }
            boolean terminalCheck =
                    !interactive
                            && (ApplePlaybackEnd.mayProbeStandby(
                                            engine.active, screenOffAt, Store.now())
                                    || localStandbyPending(engine, screenOffAt));
            long interval =
                    errorDelay > 0 ? errorDelay : interactive || terminalCheck ? 5000 : 20000;
            waitFor(Math.max(500, interval - (android.os.SystemClock.elapsedRealtime() - began)));
        }
        try {
            engine.standby();
            if (checked) writer.tick();
            publish(engine, "stopped", false, true, preflight, lastError, cast);
        } catch (Exception ignored) {
        }
        appleSource.close();
        if (cast != null) cast.close();
    }

    boolean localStandbyPending(Engine engine, double screenOffAt) {
        try {
            return LocalPlayback.mayProbeStandby(
                    engine.active, store.get("last_source"), screenOffAt, Store.now());
        } catch (Exception unavailable) {
            return false;
        }
    }

    static JSONObject preflightFailure(int code, Exception error, double retryAt) throws Exception {
        return new JSONObject()
                .put("at", Store.now())
                .put("ready", false)
                .put("trakt_account_http", code)
                .put("error_type", error.getClass().getSimpleName())
                .put("retry_at", retryAt)
                .put("observations_continue", true)
                .put("writes_blocked", true);
    }

    void publish(
            Engine engine,
            String phase,
            boolean interactive,
            boolean ready,
            JSONObject preflight,
            String error,
            CastClient cast)
            throws Exception {
        JSONObject s =
                new JSONObject()
                        .put("updated_at_epoch", Store.now())
                        .put("pid", Process.myPid())
                        .put("uid", Process.myUid())
                        .put(
                                "running",
                                !stopped
                                        && getSharedPreferences("tracking-control", MODE_PRIVATE)
                                                .getBoolean("enabled", true))
                        .put("phase", phase)
                        .put("interactive", interactive)
                        .put("configured", ready)
                        .put("writer_enabled", vault.execute())
                        .put("credentials_encrypted", true)
                        .put("cast_host", "127.0.0.1")
                        .put("mac_required", false)
                        .put(
                                "completion_policy",
                                Engine.WATCHED_PERCENT + "_percent_progress_then_end_or_switch")
                        .put("observed_coverage_is_diagnostic", true)
                        .put("progress_percent", engine.progress())
                        .put("coverage_percent", engine.coverage())
                        .put("error", error)
                        .put(
                                "outbox",
                                store.rows(
                                        "SELECT action,status,count(*) AS count FROM outbox GROUP"
                                                + " BY action,status"))
                        .put(
                                "review_count",
                                store.rows("SELECT count(*) AS count FROM reviews")
                                        .getJSONObject(0)
                                        .getInt("count"));
        s.put("history_repair", store.get(HistoryCatalogRepair.KEY));
        s.put("hotstar_identity", store.get("hotstar_identity_status"));
        s.put("hotstar_account", store.get("hotstar_account_status"));
        s.put(
                "writer_ready",
                vault.execute() && preflight != null && preflight.optBoolean("ready"));
        s.put("trakt_readback", store.get("trakt_readback"));
        s.put("apple_account", store.get("apple_account_status"));
        s.put("apple_player_label", store.get("apple_label_service"));
        s.put("now_playing_lease", store.get("now_playing_lease_status"));
        s.put("apple_tv", store.get("apple_tv_status"));
        s.put("plex_webhook", webhooks.status());
        s.put("plex_server", store.get("plex_server_status"));
        s.put("cast_authentication", store.get("cast_auth_status"));
        if (cast != null)
            s.put(
                    "cast_observer",
                    new JSONObject()
                            .put("app", cast.app)
                            .put("error", cast.observationError)
                            .put("retry_at", cast.retryAt)
                            .put("connected", cast.socket != null));
        s.put("internet_http", Http.metrics())
                .put("process_cpu_ms", Process.getElapsedCpuTime())
                .put(
                        "process_uptime_ms",
                        android.os.SystemClock.elapsedRealtime()
                                - Process.getStartElapsedRealtime());
        if (preflight != null) s.put("preflight", preflight);
        JSONObject source = store.get("last_source");
        if (source != null) s.put("source", source);
        s.put("now_playing_verification", store.get("now_playing_verification_status"));
        s.put(
                "progress_is_lower_bound",
                engine.active != null && engine.active.optBoolean("progress_is_lower_bound"));
        s.put(
                "recent_actions",
                store.rows(
                        "SELECT"
                            + " id,action,media_type,media_id,episode_id,progress,status,response,created"
                            + " FROM outbox ORDER BY id DESC LIMIT 8"));
        s.put(
                "recent_events",
                store.rows("SELECT at,kind,data FROM events ORDER BY id DESC LIMIT 8"));
        s.put("pending_catalog", PendingCatalog.status(store));
        if (engine.active != null) {
            JSONObject m = engine.active.getJSONObject("mapping");
            if (PendingCatalog.verified(m)) {
                s.put("awaiting_catalog", true)
                        .put("title", m.optString("cast_title"))
                        .put("show", m.optString("show"))
                        .put("episode", m.optString("cast_title"))
                        .put("position_seconds", engine.active.optDouble("position"))
                        .put("ended", engine.active.optBoolean("ended"))
                        .put("completion_qualified", engine.active.optBoolean("completed"))
                        .put("completed", false);
            } else {
                MediaTarget target = MediaTarget.mapping(m);
                s.put("media_type", target.type)
                        .put("media_id", target.id)
                        .put("title", m.optString("title", m.optString("cast_title")))
                        .put("position_seconds", engine.active.optDouble("position"))
                        .put("ended", engine.active.optBoolean("ended"))
                        .put("completed", engine.active.optBoolean("completed"));
                if ("movie".equals(target.type))
                    s.put("movie", m.getString("title"))
                            .put("year", m.getInt("year"))
                            .put("trakt_movie_id", target.id);
                else
                    s.put("show", m.optString("show"))
                            .put(
                                    "episode",
                                    "sonyliv".equals(m.optString("provider"))
                                            ? "S"
                                                    + m.optInt("season")
                                                    + " E"
                                                    + m.optInt("episode")
                                                    + " "
                                                    + m.optString("episode_name")
                                            : m.optString("cast_title"))
                            .put("trakt_episode_id", target.id);
            }
        }
        store.status(s);
        String note =
                phase.equals("standby")
                        ? "Ready to resume after standby"
                        : phase.equals("awaiting_catalog")
                                ? "Waiting for Trakt catalog"
                                : phase.equals("playing")
                                        ? ("movie".equals(s.optString("media_type"))
                                                ? s.optString("movie")
                                                        + " ("
                                                        + s.optInt("year")
                                                        + ")"
                                                : s.optString("show")
                                                        + " · "
                                                        + s.optString("episode"))
                                        : phase.equals("paused")
                                                ? "Playback paused"
                                                : phase.equals("stopped")
                                                        ? "Tracking stopped · setup available"
                                                        : phase.equals("setup_required")
                                                                ? "Setup required"
                                                                : "Watching for Netflix,"
                                                                        + " JioHotstar, Sony LIV,"
                                                                        + " Prime Video, Plex or"
                                                                        + " Apple TV playback";
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .notify(1, notification(note));
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0
                || args.length != 3
                || !"--completion".equals(args[0])
                || !args[2].matches("[1-9][0-9]{0,11}")) {
            out.println("Usage: --completion movie|episode TRAKT_ID (debug builds only)");
            return;
        }
        try {
            if (store == null || !store.db.isOpen()) throw new IllegalStateException();
            out.println(PlaybackDiagnostics.completion(store, args[1], Long.parseLong(args[2])));
        } catch (Exception unavailable) {
            out.println("{\"error\":\"completion_diagnostic_unavailable\"}");
        }
    }

    public void onDestroy() {
        stopped = true;
        if (instance == this) instance = null;
        if (webhooks != null) webhooks.close();
        synchronized (signal) {
            signal.notifyAll();
        }
        try {
            unregisterReceiver(power);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }
}
