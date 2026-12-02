package dev.watchsync.apple;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

import dev.watchsync.shield.R;

import org.json.JSONObject;

/** One requested metadata read. The main worker owns cadence and Trakt writes. */
public final class ReadService extends Service {
    volatile boolean stopped;
    boolean started;
    Thread worker;

    public void onCreate() {
        super.onCreate();
        NotificationManager n = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        n.createNotificationChannel(
                new NotificationChannel(
                        "apple-account-read",
                        "Apple playback metadata",
                        NotificationManager.IMPORTANCE_LOW));
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        22,
                        new Intent(this, dev.watchsync.shield.AccountsActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(
                22,
                new Notification.Builder(this, "apple-account-read")
                        .setSmallIcon(R.drawable.icon)
                        .setContentTitle("Watch Sync · Apple TV")
                        .setContentText("Reading playback metadata · No playback controls")
                        .setContentIntent(open)
                        .build());
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (started) return START_NOT_STICKY;
        started = true;
        String known = intent == null ? null : intent.getStringExtra("known_episode_id");
        String predecessor = intent == null ? null : intent.getStringExtra("predecessor_id");
        String knownType = intent == null ? null : intent.getStringExtra("known_media_type");
        double duration = intent == null ? 0 : intent.getDoubleExtra("expected_duration", 0);
        worker =
                new Thread(
                        () -> read(known, duration, predecessor, knownType), "apple-account-read");
        worker.start();
        return START_NOT_STICKY;
    }

    void read(String known, double duration, String predecessor, String knownType) {
        long began = android.os.SystemClock.elapsedRealtime();
        JSONObject result;
        AccountClient client = null;
        try {
            client = AccountClient.shared(this);
            result = client.readTracking(known, duration, predecessor, knownType);
        } catch (Exception e) {
            result = new JSONObject();
            try {
                result = AccountClient.failure(e, client == null ? "session" : client.stage);
            } catch (Exception ignored) {
            }
        }
        if (!stopped)
            try {
                result.put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - began)
                        .put("webview_running_in_reader", false);
                SessionStore.status(this, result);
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
