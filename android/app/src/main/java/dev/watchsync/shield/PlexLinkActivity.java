package dev.watchsync.shield;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Plex's standard PIN flow; passwords and tokens are never displayed or exported. */
public final class PlexLinkActivity extends Activity {
    TextView message;
    final Handler handler = new Handler();
    volatile boolean closed;
    PlexAccount account;

    public void onCreate(Bundle state) {
        super.onCreate(state);
        account = new PlexAccount(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(70, 50, 70, 35);
        layout.setBackgroundColor(Color.rgb(15, 27, 39));
        message = new TextView(this);
        message.setTextColor(Color.WHITE);
        message.setTextSize(27);
        message.setText("Connecting Plex…");
        layout.addView(message);
        Button retry = new Button(this);
        retry.setText("Link Plex account");
        retry.setOnClickListener(v -> link());
        layout.addView(retry);
        Button back = new Button(this);
        back.setText("Return to Plex");
        back.setOnClickListener(
                v -> {
                    Intent i =
                            getPackageManager()
                                    .getLeanbackLaunchIntentForPackage("com.plexapp.android");
                    if (i != null) startActivity(i);
                    finish();
                });
        layout.addView(back);
        setContentView(layout);
        new Thread(
                        () -> {
                            try {
                                if (!account.config().optString("token").isEmpty())
                                    show(
                                            "Plex linked.\n\nReturn to Plex and play an episode. Watch Sync will identify this Shield's player on your own server.\n\nPlex reads are limited to server discovery and active playback sessions. Credentials stay encrypted on Shield.");
                                else link();
                            } catch (Exception e) {
                                show("Unable to open Plex link. Try again.");
                            }
                        },
                        "PlexLinkInit")
                .start();
    }

    void show(String text) {
        handler.post(
                () -> {
                    if (!closed) message.setText(text);
                });
    }

    volatile boolean linking;

    void link() {
        if (linking || closed) return;
        linking = true;
        new Thread(
                        () -> {
                            try {
                                JSONObject pin = account.createPin();
                                long id = pin.getLong("id");
                                show(
                                        "Link Plex\n\nOn your phone or computer, open:\nhttps://plex.tv/link\n\nEnter this code:  "
                                                + pin.getString("code")
                                                        .toUpperCase(java.util.Locale.ROOT)
                                                + "\n\nSign in to the account that owns your Plex server. Leave this screen open.");
                                long deadline =
                                        android.os.SystemClock.elapsedRealtime()
                                                + Math.min(600, pin.optInt("expiresIn", 300))
                                                        * 1000L;
                                while (!closed
                                        && android.os.SystemClock.elapsedRealtime() < deadline) {
                                    Thread.sleep(5000);
                                    if (account.checkPin(id)) {
                                        show(
                                                "Plex linked successfully.\n\nChoose Return to Plex and resume your episode.\nTracking will recover automatically using your server's active session.");
                                        return;
                                    }
                                }
                                if (!closed)
                                    show("Plex link expired. Choose Link Plex account to retry.");
                            } catch (Exception e) {
                                show(
                                        "Plex linking could not finish ("
                                                + e.getClass().getSimpleName()
                                                + "). Choose Link Plex account to retry.");
                            } finally {
                                linking = false;
                            }
                        },
                        "PlexLink")
                .start();
    }

    public void onDestroy() {
        closed = true;
        super.onDestroy();
    }
}
