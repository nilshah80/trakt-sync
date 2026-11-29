package dev.watchsync.shield;

import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Real Android service lifecycle, synthetic slow writer, separate test-app UID. */
public final class LifecycleTestService extends SyncService {
    static CountDownLatch firstEntered,
            secondCreated,
            secondEntered,
            releaseFirst,
            releaseSecond,
            exited;
    static final AtomicInteger creations = new AtomicInteger(),
            entries = new AtomicInteger(),
            active = new AtomicInteger(),
            maximum = new AtomicInteger();
    static volatile String secondToken, secondRowStatus;
    static volatile boolean importedCheckpoint;
    static volatile boolean setupMode;
    static CountDownLatch setupExited;
    static CountDownLatch firstExited, destroyed, replacementDestroyed;
    int generation;

    static void reset() {
        creations.set(0);
        entries.set(0);
        active.set(0);
        maximum.set(0);
        firstEntered = new CountDownLatch(1);
        secondCreated = new CountDownLatch(1);
        secondEntered = new CountDownLatch(1);
        releaseFirst = new CountDownLatch(1);
        releaseSecond = new CountDownLatch(1);
        exited = new CountDownLatch(2);
        secondToken = secondRowStatus = "";
        importedCheckpoint = false;
        setupMode = false;
        setupExited = new CountDownLatch(1);
        firstExited = new CountDownLatch(1);
        destroyed = new CountDownLatch(1);
        replacementDestroyed = new CountDownLatch(1);
    }

    public void onCreate() {
        super.onCreate();
        generation = creations.incrementAndGet();
        if (generation == 2) secondCreated.countDown();
    }

    void loop() {
        if (setupMode) {
            try {
                super.loop();
            } finally {
                setupExited.countDown();
            }
            return;
        }
        boolean first = entries.incrementAndGet() == 1;
        int running = active.incrementAndGet();
        maximum.accumulateAndGet(running, Math::max);
        try {
            if (first) {
                JSONObject checkpoint = new Engine(store).active;
                importedCheckpoint =
                        checkpoint != null && checkpoint.optBoolean("fixture_checkpoint");
                vault.save(
                        new JSONObject()
                                .put("access_token", "fixture-before-refresh")
                                .put("execute", false));
                store.db.execSQL(
                        "INSERT INTO"
                            + " outbox(viewing,action,episode_id,media_type,media_id,progress,status,created)"
                            + " VALUES('lifecycle-fixture','start',1,'episode',1,10,'sending',0)");
                firstEntered.countDown();
                if (!releaseFirst.await(15, TimeUnit.SECONDS))
                    throw new AssertionError("Fixture writer not released");
                vault.save(
                        new JSONObject()
                                .put("access_token", "fixture-after-refresh")
                                .put("execute", false));
                store.db.execSQL(
                        "UPDATE outbox SET status='sent' WHERE viewing='lifecycle-fixture'");
            } else {
                secondToken = vault.get().optString("access_token");
                secondRowStatus =
                        store.rows("SELECT status FROM outbox WHERE viewing='lifecycle-fixture'")
                                .getJSONObject(0)
                                .getString("status");
                secondEntered.countDown();
                if (!releaseSecond.await(15, TimeUnit.SECONDS))
                    throw new AssertionError("Fixture reader not released");
            }
        } catch (Exception error) {
            throw new AssertionError(error);
        } finally {
            active.decrementAndGet();
            exited.countDown();
            if (first) firstExited.countDown();
        }
    }

    public void onDestroy() {
        super.onDestroy();
        destroyed.countDown();
        if (generation == 2) replacementDestroyed.countDown();
    }
}
