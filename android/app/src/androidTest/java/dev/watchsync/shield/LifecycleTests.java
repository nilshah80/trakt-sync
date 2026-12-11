package dev.watchsync.shield;

import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class LifecycleTests {
    static void run(SelfTestRunner r) {
        r.test(
                "Stopped worker does not sleep after a missed shutdown signal",
                () -> {
                    SyncService service = new SyncService();
                    service.stopped = true;
                    CountDownLatch exited = new CountDownLatch(1);
                    Thread worker =
                            new Thread(
                                    () -> {
                                        try {
                                            service.waitFor(15000);
                                        } finally {
                                            exited.countDown();
                                        }
                                    });
                    try {
                        worker.start();
                        SelfTestRunner.check(
                                exited.await(2, TimeUnit.SECONDS),
                                "Stopped worker slept after the shutdown notification");
                    } finally {
                        worker.interrupt();
                        worker.join(2000);
                        SelfTestRunner.check(!worker.isAlive(), "Wait fixture did not exit");
                    }
                });
        r.test(
                "Rapid service stop/start serializes writers, recovery and rotated credentials",
                () -> {
                    Context context = r.getTargetContext();
                    SelfTestRunner.check(
                            context.getPackageName().equals("dev.watchsync.shield.tests"),
                            "Lifecycle test requires isolated test UID");
                    Intent service = new Intent(context, LifecycleTestService.class);
                    context.deleteDatabase("watchsync.db");
                    new File(context.getFilesDir(), "vault.bin").delete();
                    Store.write(
                            new File(context.getFilesDir(), "bootstrap.json"),
                            new org.json.JSONObject()
                                    .put(
                                            "config",
                                            new org.json.JSONObject()
                                                    .put("username", "fixture-owner")
                                                    .put(
                                                            "cast_pin",
                                                            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                                                    .put("execute", false))
                                    .put(
                                            "state",
                                            new org.json.JSONObject()
                                                    .put(
                                                            "kv",
                                                            new org.json.JSONObject()
                                                                    .put(
                                                                            "active",
                                                                            new org.json
                                                                                            .JSONObject()
                                                                                    .put(
                                                                                            "fixture_checkpoint",
                                                                                            true))))
                                    .toString()
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    LifecycleTestService.reset();
                    try {
                        context.startForegroundService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.firstEntered.await(10, TimeUnit.SECONDS),
                                "First fixture worker did not start");
                        SelfTestRunner.check(
                                LifecycleTestService.importedCheckpoint,
                                "Initial worker loaded state before consuming its bootstrap");
                        context.stopService(service);
                        context.startForegroundService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.secondCreated.await(10, TimeUnit.SECONDS),
                                "Replacement service did not create");
                        boolean overlapped =
                                LifecycleTestService.secondEntered.await(
                                        250, TimeUnit.MILLISECONDS);
                        LifecycleTestService.releaseFirst.countDown();
                        SelfTestRunner.check(
                                LifecycleTestService.secondEntered.await(10, TimeUnit.SECONDS),
                                "Replacement worker did not start after previous exit");
                        SelfTestRunner.check(
                                !overlapped && LifecycleTestService.maximum.get() == 1,
                                "Two worker generations owned playback/writes concurrently");
                        SelfTestRunner.check(
                                LifecycleTestService.secondToken.equals("fixture-after-refresh"),
                                "Replacement loaded stale pre-refresh credentials");
                        SelfTestRunner.check(
                                LifecycleTestService.secondRowStatus.equals("sent"),
                                "Recovery reset a still-running writer's in-flight row");
                    } finally {
                        LifecycleTestService.releaseFirst.countDown();
                        LifecycleTestService.releaseSecond.countDown();
                        context.stopService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.exited.await(10, TimeUnit.SECONDS),
                                "Fixture workers still own storage during cleanup");
                        context.deleteDatabase("watchsync.db");
                        new File(context.getFilesDir(), "vault.bin").delete();
                    }
                });
        r.test(
                "A replacement canceled while waiting never acquires writer ownership",
                () -> {
                    Context context = r.getTargetContext();
                    Intent service = new Intent(context, LifecycleTestService.class);
                    context.deleteDatabase("watchsync.db");
                    new File(context.getFilesDir(), "vault.bin").delete();
                    LifecycleTestService.reset();
                    try {
                        context.startForegroundService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.firstEntered.await(10, TimeUnit.SECONDS),
                                "First fixture did not start");
                        context.stopService(service);
                        context.startForegroundService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.secondCreated.await(10, TimeUnit.SECONDS),
                                "Replacement was not created");
                        context.stopService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.replacementDestroyed.await(
                                        10, TimeUnit.SECONDS),
                                "Replacement stop callback did not finish");
                        LifecycleTestService.releaseFirst.countDown();
                        SelfTestRunner.check(
                                LifecycleTestService.firstExited.await(10, TimeUnit.SECONDS),
                                "Outgoing fixture did not exit");
                        // Drain Android's stop callback and then let the waiting thread observe it.
                        r.runOnMainSync(() -> {});
                        Thread.sleep(100);
                        SelfTestRunner.check(
                                LifecycleTestService.entries.get() == 1,
                                "Canceled replacement started a ghost worker");
                    } finally {
                        LifecycleTestService.releaseFirst.countDown();
                        LifecycleTestService.releaseSecond.countDown();
                        context.stopService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.firstExited.await(10, TimeUnit.SECONDS)
                                        || LifecycleTestService.entries.get() == 0,
                                "Outgoing fixture still owns storage during cleanup");
                        context.deleteDatabase("watchsync.db");
                        new File(context.getFilesDir(), "vault.bin").delete();
                    }
                });
        r.test(
                "A diagnostic intent cannot enable tracking after an explicit stop",
                () -> {
                    Context context = r.getTargetContext();
                    Intent service =
                            new Intent(context, LifecycleTestService.class)
                                    .setAction("dev.watchsync.CHECK_TRAKT_NOW_PLAYING");
                    context.getSharedPreferences("tracking-control", Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean("enabled", false)
                            .commit();
                    LifecycleTestService.reset();
                    try {
                        context.startForegroundService(service);
                        SelfTestRunner.check(
                                LifecycleTestService.destroyed.await(10, TimeUnit.SECONDS)
                                        && LifecycleTestService.entries.get() == 0,
                                "Diagnostic started a disabled tracker");
                    } finally {
                        context.stopService(service);
                        context.getSharedPreferences("tracking-control", Context.MODE_PRIVATE)
                                .edit()
                                .putBoolean("enabled", true)
                                .commit();
                    }
                });
    }
}
