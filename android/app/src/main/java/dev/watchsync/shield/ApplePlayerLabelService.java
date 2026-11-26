package dev.watchsync.shield;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.util.HashMap;

/** Apple-only, event-driven metadata reader. No actions, keys, gestures, screenshots or HTTP. */
public final class ApplePlayerLabelService extends AccessibilityService {
    static final ApplePlayerLabel.Buffer buffer = new ApplePlayerLabel.Buffer();
    final Handler handler = new Handler(Looper.getMainLooper());
    Store store;
    String lastVerified = "";
    double wakeUntil;
    long lastRead;
    int visited;
    boolean info, insight, scheduled;
    HashMap<String, JSONObject> labels = new HashMap<>();
    final Runnable read =
            () -> {
                scheduled = false;
                snapshot();
            };

    void schedule(long delay) {
        if (!scheduled) {
            scheduled = true;
            handler.postDelayed(
                    read,
                    Math.max(delay, 1200 - (android.os.SystemClock.uptimeMillis() - lastRead)));
        }
    }

    protected void onServiceConnected() {
        try {
            store = new Store(this, "watchsync.db");
            buffer.clear();
            store.put("apple_ui_observation", null);
            wakeUntil = Store.now() + 20;
            store.put(
                    "apple_label_service",
                    new JSONObject()
                            .put("enabled", true)
                            .put("at", Store.now())
                            .put("scope", AppleTVSource.PACKAGE)
                            .put("controls", false));
            schedule(0);
        } catch (Exception ignored) {
            disableSelf();
        }
    }

    void visit(AccessibilityNodeInfo node) throws Exception {
        if (node == null || visited++ >= 256) return;
        CharSequence pkg = node.getPackageName();
        if (pkg != null && !AppleTVSource.PACKAGE.contentEquals(pkg)) return;
        if (!node.isEditable() && !node.isPassword())
            for (CharSequence value :
                    new CharSequence[] {node.getText(), node.getContentDescription()})
                if (value != null) {
                    String text = value.toString().trim();
                    info |= "Info".equalsIgnoreCase(text);
                    insight |= "InSight".equalsIgnoreCase(text);
                    JSONObject label = ApplePlayerLabel.parse(text);
                    if (label != null) labels.put(label.getString("player_heading"), label);
                }
        for (int i = 0; i < node.getChildCount() && visited < 256; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            try {
                visit(child);
            } finally {
                if (child != null) child.recycle();
            }
        }
    }

    void clear() {
        buffer.clear();
        lastVerified = "";
    }

    MediaController player() {
        MediaController selected = null;
        MediaSessionManager manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        for (MediaController c :
                manager.getActiveSessions(new ComponentName(this, PlaybackAccess.class))) {
            PlaybackState state = c.getPlaybackState();
            if (AppleTVSource.PACKAGE.equals(c.getPackageName())) {
                if (selected != null) return null;
                selected = c;
            } else if (state != null && state.getState() == PlaybackState.STATE_PLAYING)
                return null;
        }
        if (selected == null || selected.getPlaybackState() == null) return null;
        int state = selected.getPlaybackState().getState();
        return state == PlaybackState.STATE_PLAYING
                        || state == PlaybackState.STATE_PAUSED
                        || state == PlaybackState.STATE_BUFFERING
                ? selected
                : null;
    }

    void snapshot() {
        if (store == null) return;
        lastRead = android.os.SystemClock.uptimeMillis();
        try {
            double now = Store.now();
            labels.clear();
            visited = 0;
            info = insight = false;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            try {
                if (root != null
                        && AppleTVSource.PACKAGE.contentEquals(
                                root.getPackageName() == null ? "" : root.getPackageName()))
                    visit(root);
            } finally {
                if (root != null) root.recycle();
            }
            if (!info || !insight || labels.size() != 1) {
                if (now < wakeUntil) schedule(1200);
                return;
            }
            MediaController player = player();
            if (player == null) {
                clear();
                if (now < wakeUntil) schedule(1200);
                return;
            }
            JSONObject label = labels.values().iterator().next();
            MediaMetadata metadata = player.getMetadata();
            double duration =
                    metadata == null
                            ? 0
                            : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0;
            buffer.offer(label, player.getSessionToken(), duration, now);
            String signature =
                    player.getSessionToken().hashCode() + "|" + label.getString("player_heading");
            if (!signature.equals(lastVerified)) {
                lastVerified = signature;
                SyncService.wakeMetadata();
            }
            if (now < wakeUntil) schedule(1200);
        } catch (Exception ignored) {
            clear();
        }
    }

    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null
                && AppleTVSource.PACKAGE.contentEquals(
                        event.getPackageName() == null ? "" : event.getPackageName())) {
            wakeUntil = Store.now() + 20;
            schedule(200);
        }
    }

    public void onInterrupt() {
        clear();
    }

    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        clear();
        if (store != null) {
            try {
                store.put("apple_ui_observation", null);
                store.put(
                        "apple_label_service",
                        new JSONObject().put("enabled", false).put("at", Store.now()));
            } catch (Exception ignored) {
            }
            store.db.close();
        }
        super.onDestroy();
    }
}
