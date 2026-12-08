package dev.watchsync.shield;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.*;

import dev.watchsync.shield.accounts.AccountSessionStore;

/** Sign-in controls for the account readers inside this app. */
public final class AccountsActivity extends Activity {
    LinearLayout layout;

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
    }

    void button(String title, android.view.View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(title);
        b.setOnClickListener(listener);
        layout.addView(b);
    }

    void account(String provider, String title, Class<?> signIn, Class<?> reader) {
        TextView status = new TextView(this);
        status.setTextColor(Color.LTGRAY);
        status.setTextSize(19);
        status.setPadding(0, 24, 0, 8);
        try {
            AccountSessionStore store = new AccountSessionStore(this, provider);
            String phase = store.readStatus().optString("phase");
            status.setText(
                    title
                            + " · "
                            + (!store.configured()
                                    ? "Sign-in required"
                                    : "sign_in_required".equals(phase)
                                                    || "profile_required".equals(phase)
                                            ? "Sign in again"
                                            : "Session saved"));
        } catch (Exception e) {
            status.setText(title + " · Sign-in required");
        }
        layout.addView(status);
        button("Sign in to " + title, v -> startActivity(new Intent(this, signIn)));
        button(
                "Forget " + title + " session",
                v ->
                        new AlertDialog.Builder(this)
                                .setMessage("Forget this app’s saved " + title + " session?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton(
                                        "Forget",
                                        (d, w) -> {
                                            try {
                                                stopService(new Intent(this, reader));
                                                new AccountSessionStore(this, provider).clear();
                                                startActivity(
                                                        new Intent(this, signIn)
                                                                .setAction("clear"));
                                            } catch (Exception e) {
                                                Toast.makeText(
                                                                this,
                                                                "Could not clear the session."
                                                                    + " Please retry.",
                                                                Toast.LENGTH_LONG)
                                                        .show();
                                            }
                                        })
                                .show());
    }

    public void onResume() {
        super.onResume();
        ScrollView scroll = new ScrollView(this);
        layout = new LinearLayout(this);
        layout.setOrientation(1);
        layout.setPadding(60, 28, 60, 28);
        layout.setBackgroundColor(Color.rgb(15, 27, 39));
        scroll.addView(layout);
        TextView title = new TextView(this);
        title.setText("Streaming accounts");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        layout.addView(title);
        account(
                "netflix",
                "Netflix",
                dev.watchsync.netflix.SignInActivity.class,
                dev.watchsync.netflix.ReadService.class);
        account(
                "apple",
                "Apple TV",
                dev.watchsync.apple.SignInActivity.class,
                dev.watchsync.apple.ReadService.class);
        account(
                "hotstar",
                "JioHotstar",
                dev.watchsync.hotstar.SignInActivity.class,
                dev.watchsync.hotstar.ReadService.class);
        TextView note = new TextView(this);
        note.setText(
                "Sign in once. Watch Sync checks playback automatically when you return to the"
                    + " streaming app. Trakt and Plex stay linked in Watch Sync.");
        note.setTextColor(Color.LTGRAY);
        note.setPadding(0, 24, 0, 12);
        layout.addView(note);
        button("Back to Watch Sync", v -> finish());
        setContentView(scroll);
    }
}
