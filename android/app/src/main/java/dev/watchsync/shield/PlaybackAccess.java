package dev.watchsync.shield;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.provider.Settings;
import android.widget.Toast;

/** Permission bridge and settings UI. Notification contents are never requested or processed. */
public final class PlaybackAccess
        extends android.service.notification.NotificationListenerService {
    static void openSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // Some TV builds expose the permission in Settings without registering
            // the notification-access intent. Use their normal Settings UI instead.
        }
        CharSequence label =
                activity.getApplicationInfo().loadLabel(activity.getPackageManager());
        new AlertDialog.Builder(activity)
                .setTitle("Allow playback metadata access")
                .setMessage(
                        "Open Apps → Special app access → Notification access and enable "
                                + label
                                + ". Then press Back to return to Watch Sync. Menu names may vary"
                                + " on other TVs.")
                .setPositiveButton(
                        "Open TV Settings",
                        (dialog, which) -> {
                            try {
                                activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
                            } catch (ActivityNotFoundException | SecurityException unavailable) {
                                Toast.makeText(
                                                activity,
                                                "Open your TV's Settings manually and follow the"
                                                        + " notification-access steps.",
                                                Toast.LENGTH_LONG)
                                        .show();
                            }
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
