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

/** User-facing setup/status. The receiver key and account tokens are never displayed. */
public final class PlexWebhookActivity extends Activity {
    final Handler handler = new Handler();
    TextView text;
    boolean visible;
    final Runnable refresh =
            new Runnable() {
                public void run() {
                    if (!visible) return;
                    render();
                    handler.postDelayed(this, 2000);
                }
            };

    public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(60, 35, 60, 30);
        layout.setBackgroundColor(Color.rgb(15, 27, 39));
        text = new TextView(this);
        text.setTextColor(Color.WHITE);
        text.setTextSize(23);
        layout.addView(text);
        Button enable = new Button(this);
        enable.setText("Enable or repair Plex webhooks");
        enable.setOnClickListener(
                v ->
                        startForegroundService(
                                new Intent(this, SyncService.class)
                                        .setAction("dev.watchsync.CONFIGURE_PLEX_WEBHOOKS")));
        layout.addView(enable);
        Button done = new Button(this);
        done.setText("Done");
        done.setOnClickListener(v -> finish());
        layout.addView(done);
        setContentView(layout);
    }

    void render() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "status.json");
            JSONObject
                    s =
                            f.exists()
                                    ? new JSONObject(
                                            new String(
                                                    java.nio.file.Files.readAllBytes(f.toPath()),
                                                    java.nio.charset.StandardCharsets.UTF_8))
                                    : new JSONObject(),
                    h = s.optJSONObject("plex_webhook");
            if (h == null) {
                text.setText(
                        "Plex playback events\n\nStart tracking and link your Plex server first.");
                return;
            }
            JSONObject events = h.optJSONObject("events"),
                    listener = h.optJSONObject("listener"),
                    setup = h.optJSONObject("setup");
            String state =
                    !h.optBoolean("registered")
                            ? "Ready to configure"
                            : events != null && events.optDouble("delivery_confirmed_at") > 0
                                    ? "Receiving Plex playback events"
                                    : "Configured · waiting for Plex playback";
            text.setText(
                    "Plex playback events\n\n"
                            + state
                            + "\nReceiver: "
                            + (listener != null && listener.optBoolean("running")
                                    ? "running"
                                    : "not running")
                            + (setup != null && setup.optString("phase").startsWith("setup_failed")
                                    ? "\nSetup could not finish. Retry after checking the Plex connection."
                                    : "")
                            + "\n\nEvents received: "
                            + (events == null ? 0 : events.optLong("accepted"))
                            + "\n\nEvents trigger playback checks. Slower polling keeps progress in sync and recovers missed events.\nYour Plex server must reach this Shield over your private network.\n\nExisting Plex webhooks and Trakt connection are preserved.");
        } catch (Exception e) {
            text.setText("Plex event status is updating…");
        }
    }

    public void onResume() {
        super.onResume();
        visible = true;
        handler.post(refresh);
    }

    public void onPause() {
        visible = false;
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
