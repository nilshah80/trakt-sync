package dev.watchsync.shield;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    public void onReceive(Context context, Intent intent) {
        if ((Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                        || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))
                && context.getSharedPreferences("tracking-control", Context.MODE_PRIVATE)
                        .getBoolean("enabled", true))
            context.startForegroundService(new Intent(context, SyncService.class));
    }
}
