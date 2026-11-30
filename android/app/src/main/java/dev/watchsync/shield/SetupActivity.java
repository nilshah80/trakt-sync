package dev.watchsync.shield;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/** First-time setup and same-account reauthorization; all persisted changes use the sole worker. */
public final class SetupActivity extends Activity {
    final Handler handler = new Handler();
    TextView status, message;
    EditText clientId;
    Button connect, receiver, start;
    volatile boolean closed, busy, authorizing;
    volatile TraktDeviceAuth auth;
    Thread authorization;

    public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(60, 30, 60, 30);
        layout.setBackgroundColor(Color.rgb(15, 27, 39));
        label(layout, "Set up Watch Sync", 30);
        status = label(layout, "Checking this TV…", 19);
        label(
                layout,
                "1. Allow playback metadata access in Android settings. Notification contents"
                        + " are not stored.",
                17);
        button(
                layout,
                "Playback metadata access",
                () -> PlaybackAccess.openSettings(this));
        label(
                layout,
                "2. Enroll this TV's built-in Cast receiver. First-use trust stays on this TV;"
                    + " later connections must prove the same device identity. No playback controls"
                    + " are sent.",
                17);
        receiver =
                button(
                        layout,
                        "Prepare this TV",
                        () -> {
                            if (busy) return;
                            working(true);
                            message.setText("Authenticating this TV's local Cast receiver…");
                            SyncService.setup(
                                    this,
                                    (vault, store) -> CastClient.enrollLocal(vault, store),
                                    error -> completed(error, "This TV is enrolled."));
                        });
        label(
                layout,
                "3. Connect your Trakt account. Create a personal Development app at"
                    + " developer.trakt.tv/apps on your phone and enter its Client ID below. Use"
                    + " http://localhost:8765/callback as its callback. No client secret or VIP is"
                    + " needed. You can use your phone's TV remote keyboard.",
                17);
        clientId = new EditText(this);
        clientId.setId(android.view.View.generateViewId());
        clientId.setSingleLine(true);
        clientId.setTextColor(Color.WHITE);
        clientId.setHintTextColor(Color.LTGRAY);
        clientId.setHint("Your Trakt Client ID");
        clientId.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        layout.addView(clientId);
        connect = button(layout, "Connect / reconnect Trakt", () -> authorize());
        receiver.setNextFocusDownId(clientId.getId());
        connect.setNextFocusUpId(clientId.getId());
        message = label(layout, "", 23);
        button(layout, "Cancel authorization", () -> cancelAuthorization());
        label(
                layout,
                "This TV will update the authorized Trakt account when you start tracking. Use one"
                    + " Watch Sync writer per Trakt account. Reconnecting keeps existing viewings"
                    + " and receiver trust, and must use the same Trakt account.",
                17);
        start =
                button(
                        layout,
                        "Start tracking",
                        () -> {
                            if (busy) return;
                            working(true);
                            SyncService.setup(
                                    this,
                                    (vault, store) -> {
                                        if (!metadataAllowed(this))
                                            throw new IllegalStateException(
                                                    "Enable playback metadata access first");
                                        vault.enableWriter();
                                        getSharedPreferences("tracking-control", MODE_PRIVATE)
                                                .edit()
                                                .putBoolean("enabled", true)
                                                .apply();
                                    },
                                    error ->
                                            completed(
                                                    error,
                                                    "Tracking enabled. Return to your streaming"
                                                            + " app."));
                        });
        button(
                layout,
                "Streaming accounts",
                () -> startActivity(new Intent(this, AccountsActivity.class)));
        button(
                layout,
                "Link Plex server",
                () -> startActivity(new Intent(this, PlexLinkActivity.class)));
        label(
                layout,
                "Apple TV: signed account tracking works without privileged diagnostic grants."
                    + " Optional passive player-label access can be enabled below. It reads Apple"
                    + " TV labels only and never opens controls. Some startup, seek and completion"
                    + " cases still need live verification.",
                17);
        button(
                layout,
                "Optional Apple TV label access",
                () -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        label(layout, "Watch Sync uses Trakt but is not endorsed or certified by Trakt.", 16);
        button(layout, "Back", () -> finish());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    static TextView label(LinearLayout layout, String value, int size) {
        TextView text = new TextView(layout.getContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.WHITE);
        text.setPadding(0, 12, 0, 12);
        layout.addView(text);
        return text;
    }

    static Button button(LinearLayout layout, String text, Runnable action) {
        Button button = new Button(layout.getContext());
        button.setText(text);
        button.setOnClickListener(v -> action.run());
        layout.addView(button);
        return button;
    }

    static boolean metadataAllowed(android.content.Context context) {
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager)
                            context.getSystemService(NOTIFICATION_SERVICE);
            return manager.isNotificationListenerAccessGranted(
                    new ComponentName(context, PlaybackAccess.class));
        }
        String enabled =
                Settings.Secure.getString(
                        context.getContentResolver(), "enabled_notification_listeners");
        ComponentName expected = new ComponentName(context, PlaybackAccess.class);
        if (enabled != null)
            for (String name : enabled.split(":"))
                if (expected.equals(ComponentName.unflattenFromString(name))) return true;
        return false;
    }

    void open(String action) {
        try {
            startActivity(new Intent(action));
        } catch (Exception unavailable) {
            message.setText("Open this TV's Settings → Special app access or Accessibility.");
        }
    }

    void working(boolean value) {
        busy = value;
        connect.setEnabled(!value);
        receiver.setEnabled(!value);
        start.setEnabled(!value);
        clientId.setEnabled(!value);
    }

    void refresh() {
        new Thread(
                        () -> {
                            try {
                                JSONObject config = new Vault(getApplicationContext()).get();
                                String id = config.optString("client_id"),
                                        account = config.optString("username");
                                boolean trusted = !config.optString("cast_device_key").isEmpty();
                                boolean connected = TraktDeviceAuth.configured(config);
                                boolean diagnostic =
                                        checkSelfPermission("android.permission.DUMP")
                                                == PackageManager.PERMISSION_GRANTED;
                                handler.post(
                                        () -> {
                                            if (closed) return;
                                            status.setText(
                                                    "Playback access: "
                                                            + (metadataAllowed(this)
                                                                    ? "allowed"
                                                                    : "required")
                                                            + "\nLocal receiver: "
                                                            + (trusted
                                                                    ? "enrolled"
                                                                    : "setup required")
                                                            + "\nTrakt: "
                                                            + (connected
                                                                    ? "connected to " + account
                                                                    : "not connected")
                                                            + "\nOptional Apple diagnostics: "
                                                            + (diagnostic
                                                                    ? "available"
                                                                    : "not granted (optional)"));
                                            if (!busy && clientId.getText().length() == 0)
                                                clientId.setText(id);
                                        });
                            } catch (Exception unavailable) {
                                handler.post(
                                        () -> {
                                            if (!closed)
                                                status.setText(
                                                        "Unable to read private setup. Existing"
                                                                + " accounts were not changed.");
                                        });
                            }
                        },
                        "WatchSyncSetupStatus")
                .start();
    }

    void completed(Exception error, String success) {
        if (closed) return;
        working(false);
        message.setText(
                error == null
                        ? success
                        : error instanceof SecurityException
                                ? "Setup refused an account or receiver identity change. Existing"
                                        + " configuration was preserved."
                                : "Setup could not finish. Check playback access, receiver"
                                        + " availability and internet, then retry.");
        refresh();
    }

    void authorize() {
        if (busy) return;
        final TraktDeviceAuth session;
        try {
            session = new TraktDeviceAuth(clientId.getText().toString().trim());
        } catch (Exception invalid) {
            message.setText("Enter the Client ID from your personal Trakt Development app.");
            return;
        }
        auth = session;
        authorizing = true;
        working(true);
        message.setText("Requesting Trakt authorization…");
        authorization =
                new Thread(
                        () -> {
                            try {
                                session.start();
                                handler.post(
                                        () -> {
                                            if (!closed && !session.cancelled)
                                                message.setText(
                                                        "On your phone, open:\n"
                                                                + session.verificationUrl
                                                                + "\n\nEnter code: "
                                                                + session.userCode
                                                                + "\n\n"
                                                                + "Approve Watch Sync for your"
                                                                + " intended Trakt account. Waiting"
                                                                + " for approval…");
                                        });
                                while (!session.cancelled) {
                                    Thread.sleep(1000);
                                    TraktDeviceAuth.Grant grant = session.poll();
                                    if (grant == null) continue;
                                    SyncService.setup(
                                            getApplicationContext(),
                                            (vault, store) -> {
                                                session.checkCancelled();
                                                vault.connectTrakt(
                                                        grant.clientId,
                                                        grant.tokens,
                                                        grant.username);
                                            },
                                            error -> {
                                                if (session.cancelled || auth != session) return;
                                                authorizing = false;
                                                completed(
                                                        error,
                                                        "Trakt connected to "
                                                                + grant.username
                                                                + ". Select Start tracking when"
                                                                + " this TV is enrolled and"
                                                                + " playback access is allowed.");
                                            });
                                    return;
                                }
                            } catch (Exception failure) {
                                handler.post(
                                        () -> {
                                            if (closed || session.cancelled) return;
                                            authorizing = false;
                                            working(false);
                                            String code =
                                                    failure instanceof TraktDeviceAuth.Failure
                                                            ? failure.getMessage()
                                                            : "connection_failed";
                                            message.setText(
                                                    "Trakt authorization did not finish ("
                                                            + code
                                                            + "). Try Connect again. Existing"
                                                            + " accounts and viewing history were"
                                                            + " not changed.");
                                        });
                            }
                        },
                        "WatchSyncTraktAuthorization");
        authorization.start();
    }

    void cancelAuthorization() {
        if (auth == null || !authorizing) return;
        auth.cancel();
        authorizing = false;
        if (authorization != null) authorization.interrupt();
        working(false);
        message.setText("Authorization cancelled. Existing configuration was preserved.");
    }

    public void onResume() {
        super.onResume();
        refresh();
    }

    public void onDestroy() {
        closed = true;
        if (auth != null) auth.cancel();
        if (authorization != null) authorization.interrupt();
        if (!getSharedPreferences("tracking-control", MODE_PRIVATE).getBoolean("enabled", true))
            stopService(new Intent(this, SyncService.class));
        super.onDestroy();
    }
}
