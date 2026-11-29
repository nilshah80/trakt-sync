package dev.watchsync.shield;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class MainActivity extends Activity {
    final Handler handler = new Handler();
    TextView summary;
    boolean visible;
    final Runnable refresh =
            new Runnable() {
                public void run() {
                    if (!visible) return;
                    render();
                    handler.postDelayed(this, 3000);
                }
            };

    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!new File(getFilesDir(), "vault.bin").exists()
                && !getSharedPreferences("tracking-control", MODE_PRIVATE).contains("enabled"))
            getSharedPreferences("tracking-control", MODE_PRIVATE)
                    .edit()
                    .putBoolean("enabled", false)
                    .apply();
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(70, 40, 70, 40);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setBackgroundColor(Color.rgb(15, 27, 39));
        TextView title = new TextView(this);
        title.setText("Shield Watch Sync");
        title.setTextSize(32);
        title.setTextColor(Color.WHITE);
        layout.addView(title);
        summary = new TextView(this);
        summary.setTextSize(21);
        summary.setTextColor(Color.rgb(198, 218, 225));
        summary.setPadding(0, 24, 0, 24);
        layout.addView(summary);
        Button setup = new Button(this);
        setup.setText("Set up / reconnect Trakt");
        setup.setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));
        layout.addView(setup);
        Button start = new Button(this);
        start.setText("Start tracking");
        start.setOnClickListener(
                v -> {
                    start.setEnabled(false);
                    SyncService.setup(
                            this,
                            (vault, store) -> {
                                if (!SetupActivity.metadataAllowed(this))
                                    throw new IllegalStateException("Playback access required");
                                vault.enableWriter();
                                getSharedPreferences("tracking-control", MODE_PRIVATE)
                                        .edit()
                                        .putBoolean("enabled", true)
                                        .apply();
                            },
                            error -> {
                                start.setEnabled(true);
                                if (error != null && visible && !isFinishing() && !isDestroyed())
                                    startActivity(new Intent(this, SetupActivity.class));
                            });
                });
        layout.addView(start);
        Button stop = new Button(this);
        stop.setText("Stop tracking");
        stop.setOnClickListener(
                v -> {
                    getSharedPreferences("tracking-control", MODE_PRIVATE)
                            .edit()
                            .putBoolean("enabled", false)
                            .apply();
                    stopService(new Intent(this, SyncService.class));
                });
        layout.addView(stop);
        Button access = new Button(this);
        access.setText("Playback metadata access");
        access.setOnClickListener(
                v ->
                        startActivity(
                                new Intent(
                                        android.provider.Settings
                                                .ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        layout.addView(access);
        Button accounts = new Button(this);
        accounts.setText("Streaming accounts");
        accounts.setOnClickListener(v -> startActivity(new Intent(this, AccountsActivity.class)));
        layout.addView(accounts);
        Button plex = new Button(this);
        plex.setText("Link Plex server");
        plex.setOnClickListener(v -> startActivity(new Intent(this, PlexLinkActivity.class)));
        layout.addView(plex);
        Button hooks = new Button(this);
        hooks.setText("Plex playback events");
        hooks.setOnClickListener(v -> startActivity(new Intent(this, PlexWebhookActivity.class)));
        layout.addView(hooks);
        TextView note = new TextView(this);
        note.setText(
                "TV episodes and movies from supported services · Tracks automatically in the"
                        + " background\n"
                        + "You can return to your streaming app after starting tracking.");
        note.setTextSize(16);
        note.setPadding(0, 24, 0, 0);
        layout.addView(note);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    void render() {
        try {
            File f = new File(getFilesDir(), "status.json");
            if (!f.exists()) {
                summary.setText("Use Set up / reconnect Trakt to configure this TV.");
                return;
            }
            JSONObject s =
                    new JSONObject(
                            new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            String phase = s.optString("phase");
            String state =
                    !s.optBoolean("running")
                            ? "Tracking stopped"
                            : phase.equals("standby")
                                    ? "Ready to resume"
                                    : phase.equals("playing")
                                            ? "Tracking playback"
                                            : phase.equals("paused")
                                                    ? "Playback paused"
                                                    : phase.equals("identity_hold")
                                                            ? "Checking playback identity"
                                                            : phase.equals("ad_hold")
                                                                    ? "Ad break or playback check ·"
                                                                            + " tracking paused"
                                                                    : phase.equals("setup_required")
                                                                            ? "Setup required"
                                                                            : phase.equals(
                                                                                            "retrying")
                                                                                    ? "Reconnecting…"
                                                                                    : "Waiting for"
                                                                                          + " playback";
            String
                    show =
                            "movie".equals(s.optString("media_type"))
                                    ? s.optString("movie") + " (" + s.optInt("year") + ")"
                                    : s.optString("show"),
                    episode = s.optString("episode");
            summary.setText(
                    state
                            + (show.isEmpty() ? "" : "\n\n" + show + "\n" + episode)
                            + "\n\nObserved viewing: "
                            + Math.round(s.optDouble("coverage_percent"))
                            + "%"
                            + (s.optBoolean("progress_is_lower_bound")
                                    ? "\nPlayback progress: at least "
                                            + (int) Math.floor(s.optDouble("progress_percent"))
                                            + "%"
                                    : "")
                            + (s.optBoolean("writer_enabled")
                                    ? (s.optBoolean("writer_ready")
                                            ? "\nTrakt sync enabled"
                                            : "\n"
                                                  + "Trakt connection pending — playback saved for"
                                                  + " sync")
                                    : "\nObservation mode"));
        } catch (Exception e) {
            summary.setText("Tracking status is updating…");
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
