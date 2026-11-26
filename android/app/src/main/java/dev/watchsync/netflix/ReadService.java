package dev.watchsync.netflix;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

import dev.watchsync.shield.R;

import org.json.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** One bounded account read; cadence and all Trakt writes belong to the main worker. */
public final class ReadService extends Service {
    volatile boolean stopped;
    boolean started;
    Thread worker;

    public void onCreate() {
        super.onCreate();
        NotificationManager n = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        n.createNotificationChannel(
                new NotificationChannel(
                        "netflix-account-read",
                        "Netflix playback metadata",
                        NotificationManager.IMPORTANCE_LOW));
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        21,
                        new Intent(this, dev.watchsync.shield.AccountsActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(
                21,
                new Notification.Builder(this, "netflix-account-read")
                        .setSmallIcon(R.drawable.icon)
                        .setContentTitle("Watch Sync · Netflix")
                        .setContentText("Reading playback metadata")
                        .setContentIntent(open)
                        .build());
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (started) return START_NOT_STICKY;
        started = true;
        long known = intent == null ? 0 : intent.getLongExtra("known_episode_id", 0);
        worker = new Thread(() -> read(known), "netflix-account-read");
        worker.start();
        return START_NOT_STICKY;
    }

    void read(long known) {
        long began = android.os.SystemClock.elapsedRealtime(),
                cpu = android.os.Debug.threadCpuTimeNanos();
        JSONObject result;
        try {
            result = new AccountClient(this).read(known);
        } catch (AccountClient.Failure e) {
            result = new JSONObject();
            try {
                result.put("phase", e.phase).put("message", e.getMessage());
            } catch (Exception ignored) {
            }
        } catch (Exception e) {
            result = new JSONObject();
            try {
                result.put("phase", "read_failed")
                        .put(
                                "message",
                                "Account read failed ("
                                        + e.getClass().getSimpleName()
                                        + "). No credentials or response body were logged.");
            } catch (Exception ignored) {
            }
        }
        if (!stopped)
            try {
                result.put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - began)
                        .put(
                                "thread_cpu_ms",
                                (android.os.Debug.threadCpuTimeNanos() - cpu) / 1000000)
                        .put("webview_running_in_reader", false);
                SessionStore.status(this, result);
                File file = new File(SessionStore.directory(this), "observations.json");
                JSONArray
                        previous =
                                file.exists()
                                        ? new JSONArray(
                                                new String(
                                                        Files.readAllBytes(file.toPath()),
                                                        StandardCharsets.UTF_8))
                                        : new JSONArray(),
                        bounded = new JSONArray();
                for (int i = Math.max(0, previous.length() - 11); i < previous.length(); i++)
                    bounded.put(previous.getJSONObject(i));
                bounded.put(result);
                SessionStore.write(file, bounded.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        stopSelf();
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        stopped = true;
        if (worker != null) worker.interrupt();
        stopForeground(true);
        super.onDestroy();
    }
}
