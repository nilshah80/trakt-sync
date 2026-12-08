package dev.watchsync.hotstar;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

import dev.watchsync.shield.R;

import org.json.JSONObject;

/** One metadata request; no WebView, media session, player or Trakt writer. */
public final class ReadService extends Service {
    boolean started;
    volatile boolean stopped;
    Thread worker;

    public void onCreate() {
        super.onCreate();
        NotificationManager n = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        n.createNotificationChannel(
                new NotificationChannel(
                        "hotstar-account-read",
                        "JioHotstar metadata",
                        NotificationManager.IMPORTANCE_LOW));
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        23,
                        new Intent(this, dev.watchsync.shield.AccountsActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(
                23,
                new Notification.Builder(this, "hotstar-account-read")
                        .setSmallIcon(R.drawable.icon)
                        .setContentTitle("Watch Sync · JioHotstar")
                        .setContentText("Reading playback metadata")
                        .setContentIntent(open)
                        .build());
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (started) return START_NOT_STICKY;
        started = true;
        worker = new Thread(() -> read(), "hotstar-account-read");
        worker.start();
        return START_NOT_STICKY;
    }

    void read() {
        long began = android.os.SystemClock.elapsedRealtime();
        JSONObject result;
        AccountClient client = new AccountClient(this);
        try {
            result = client.read(client.store.load());
        } catch (Exception e) {
            result = new JSONObject();
            try {
                result.put("error_type", e.getClass().getSimpleName());
                if (e.getStackTrace().length > 0)
                    result.put(
                            "error_location",
                            e.getStackTrace()[0].getClassName()
                                    + "."
                                    + e.getStackTrace()[0].getMethodName());
                String detail = e.getMessage();
                if (detail != null && detail.contains("authentication challenges"))
                    result.put("io_reason", "missing_authentication_challenge");
                result.put("requests", client.requests).put("response_bytes", client.bytes);
                result.put(
                        "phase",
                        e instanceof AccountClient.Failure
                                ? ((AccountClient.Failure) e).phase
                                : "read_failed");
                if (e instanceof AccountClient.Failure)
                    result.put("retry_at", ((AccountClient.Failure) e).retryAt);
                if (e instanceof AccountClient.Failure
                        && ((AccountClient.Failure) e).diagnostic != null)
                    result.put("schema_diagnostic", ((AccountClient.Failure) e).diagnostic);
            } catch (Exception ignored) {
            }
        }
        try {
            if (!stopped)
                SessionStore.status(
                        this,
                        result.put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - began)
                                .put("webview_running_in_reader", false));
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    public IBinder onBind(Intent i) {
        return null;
    }

    public void onDestroy() {
        stopped = true;
        if (worker != null) worker.interrupt();
        stopForeground(true);
        super.onDestroy();
    }
}
