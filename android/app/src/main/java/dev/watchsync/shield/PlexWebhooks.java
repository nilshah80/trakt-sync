package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Enumeration;

/** Receiver lifecycle and one-time account registration; independent of the tracking loop. */
final class PlexWebhooks implements java.io.Closeable {
    static final int PORT = 8766;
    final PlexAccount account;
    final Store store;
    final PlexWebhookJournal journal;
    final Runnable wake;
    PlexWebhookReceiver receiver;
    String activeKey = "";
    volatile boolean configuring, diagnosing, ownerResolving, disposed;
    double nextEnsure, nextOwnerAttempt;

    PlexWebhooks(Context context, Store store, Runnable wake) {
        this.account = new PlexAccount(context);
        this.store = store;
        this.wake = wake;
        journal = new PlexWebhookJournal(store);
    }

    static String newSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) b.append(String.format(java.util.Locale.ROOT, "%02x", x & 255));
        return b.toString();
    }

    static String localHost() throws Exception {
        ArrayList<String> fallback = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces.hasMoreElements()) {
            NetworkInterface n = interfaces.nextElement();
            if (!n.isUp() || n.isLoopback()) continue;
            Enumeration<InetAddress> addresses = n.getInetAddresses();
            while (addresses.hasMoreElements()) {
                InetAddress a = addresses.nextElement();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                    if (n.getName().matches("(?i)(eth|wlan|en).*")) return a.getHostAddress();
                    fallback.add(a.getHostAddress());
                }
            }
        }
        if (fallback.isEmpty()) throw new IllegalStateException("No private network address");
        return fallback.get(0);
    }

    synchronized void ensure() {
        if (disposed || Store.now() < nextEnsure) return;
        nextEnsure = Store.now() + 10;
        try {
            JSONObject c = account.config(),
                    h = c.optJSONObject("webhook"),
                    binding = c.optJSONObject("binding");
            if (h == null || binding == null || !h.optBoolean("enabled")) {
                closeReceiver();
                store.put("plex_webhook_listener", new JSONObject().put("running", false));
                return;
            }
            String owner = c.optString("webhook_owner_id");
            if (owner.isEmpty() && !ownerResolving && Store.now() >= nextOwnerAttempt) {
                ownerResolving = true;
                nextOwnerAttempt = Store.now() + 900;
                new Thread(
                                () -> {
                                    try {
                                        account.bindWebhookOwner();
                                        if (disposed) return;
                                        store.put(
                                                "plex_webhook_owner_status",
                                                new JSONObject()
                                                        .put("at", Store.now())
                                                        .put(
                                                                "phase",
                                                                "bound_to_authenticated_account"));
                                    } catch (Exception e) {
                                        try {
                                            store.put(
                                                    "plex_webhook_owner_status",
                                                    new JSONObject()
                                                            .put("at", Store.now())
                                                            .put(
                                                                    "phase",
                                                                    "owner_lookup_retry_pending")
                                                            .put(
                                                                    "error_type",
                                                                    e.getClass().getSimpleName()));
                                        } catch (Exception ignored) {
                                        }
                                    } finally {
                                        synchronized (PlexWebhooks.this) {
                                            ownerResolving = false;
                                            nextEnsure = 0;
                                        }
                                        wake.run();
                                    }
                                },
                                "PlexWebhookOwner")
                        .start();
            }
            binding = new JSONObject(binding.toString()).put("owner_account_id", owner);
            String key =
                    h.optString("secret")
                            + "|"
                            + binding.optString("player")
                            + "|"
                            + binding.optString("server")
                            + "|"
                            + owner;
            if (receiver == null || receiver.server.isClosed() || !key.equals(activeKey)) {
                closeReceiver();
                receiver =
                        new PlexWebhookReceiver(
                                journal, binding, h.getString("secret"), PORT, wake);
                receiver.start();
                activeKey = key;
            }
            store.put("plex_webhook_listener", receiver.status());
        } catch (Exception e) {
            closeReceiver();
            try {
                store.put(
                        "plex_webhook_listener",
                        new JSONObject()
                                .put("running", false)
                                .put("error", e.getClass().getSimpleName()));
            } catch (Exception ignored) {
            }
        }
    }

    void phase(String phase) throws Exception {
        if (disposed) return;
        JSONObject status = store.get("plex_webhook_setup");
        if (status == null) status = new JSONObject();
        store.put("plex_webhook_setup", status.put("phase", phase).put("at", Store.now()));
        wake.run();
    }

    void configure() {
        synchronized (this) {
            if (disposed || configuring) return;
            configuring = true;
        }
        new Thread(
                        () -> {
                            try {
                                phase("configuring");
                                JSONObject c = account.config();
                                if (c.optString("token").isEmpty()
                                        || c.optJSONObject("binding") == null)
                                    throw new IllegalStateException(
                                            "Link and identify Shield first");
                                JSONObject old = c.optJSONObject("webhook"),
                                        h =
                                                old == null
                                                        ? new JSONObject()
                                                        : new JSONObject(old.toString());
                                String host = localHost();
                                if (!h.optString("secret").matches("[0-9a-f]{64}"))
                                    h.put("secret", newSecret());
                                String url =
                                        "http://"
                                                + host
                                                + ":"
                                                + PORT
                                                + "/plex/"
                                                + h.getString("secret");
                                h.put("enabled", true)
                                        .put("host", host)
                                        .put("url", url)
                                        .put("registered", false);
                                account.patch(
                                        new JSONObject().put("webhook", h),
                                        c.optDouble("linked_at"));
                                nextEnsure = 0;
                                ensure();
                                if (receiver == null)
                                    throw new IllegalStateException("Receiver unavailable");
                                if (old == null || !url.equals(old.optString("url")))
                                    journal.resetDelivery();
                                try (java.net.Socket socket =
                                        new java.net.Socket("127.0.0.1", PORT)) {
                                    socket.setSoTimeout(3000);
                                    socket.getOutputStream()
                                            .write(
                                                    ("GET /plex/"
                                                                    + h.getString("secret")
                                                                    + "/health HTTP/1.1\r\nHost: localhost\r\n\r\n")
                                                            .getBytes(
                                                                    java.nio.charset
                                                                            .StandardCharsets
                                                                            .US_ASCII));
                                    String line =
                                            PlexWebhookHttp.line(socket.getInputStream(), 1024);
                                    if (!line.contains(" 200 "))
                                        throw new IllegalStateException(
                                                "Receiver self check failed");
                                    JSONObject status = store.get("plex_webhook_setup");
                                    store.put(
                                            "plex_webhook_setup",
                                            status.put("self_probe_http", 200));
                                }
                                account.registerWebhook(
                                        url, old == null ? "" : old.optString("url"));
                                h.put("registered", true).put("registered_at", Store.now());
                                account.patch(
                                        new JSONObject().put("webhook", h),
                                        c.optDouble("linked_at"));
                                phase("configured_waiting_for_plex_event");
                            } catch (Exception e) {
                                try {
                                    java.util.regex.Matcher m =
                                            java.util.regex.Pattern.compile("HTTP ([0-9]{3})")
                                                    .matcher(
                                                            e.getMessage() == null
                                                                    ? ""
                                                                    : e.getMessage());
                                    phase(
                                            "setup_failed_"
                                                    + (m.find()
                                                            ? "http_" + m.group(1)
                                                            : e.getClass().getSimpleName()));
                                } catch (Exception ignored) {
                                }
                            } finally {
                                configuring = false;
                            }
                        },
                        "PlexWebhookSetup")
                .start();
    }

    void diagnose() {
        synchronized (this) {
            if (disposed || diagnosing) return;
            diagnosing = true;
        }
        new Thread(
                        () -> {
                            JSONObject result = new JSONObject();
                            try {
                                result.put("at", Store.now())
                                        .put("read_only", true)
                                        .put("one_shot", true);
                                JSONObject c = account.config(),
                                        binding = c.getJSONObject("binding"),
                                        hook = c.getJSONObject("webhook"),
                                        server = null;
                                JSONArray servers = c.getJSONArray("servers");
                                for (int i = 0; i < servers.length(); i++)
                                    if (servers.getJSONObject(i)
                                            .optString("id")
                                            .equals(binding.optString("server"))) {
                                        server = servers.getJSONObject(i);
                                        break;
                                    }
                                if (server == null)
                                    throw new IllegalStateException("Bound server unavailable");
                                int index = binding.optInt("connection_index");
                                result.put("callback_host", hook.optString("host"))
                                        .put("callback_port", PORT);
                                JSONArray addresses = new JSONArray();
                                for (java.net.InetAddress address :
                                        java.net.InetAddress.getAllByName(
                                                new java.net.URL(
                                                                server.getJSONArray("bases")
                                                                        .getString(index))
                                                        .getHost()))
                                    addresses.put(address.getHostAddress());
                                result.put("server_addresses", addresses);
                                Http.Reply root = account.diagnostic(server, index, "/");
                                result.put("server_root_http", root.code);
                                if (root.code == 200)
                                    result.put("server", PlexWebhookDiagnostic.root(root.body));
                                Http.Reply prefs = account.diagnostic(server, index, "/:/prefs");
                                result.put("server_preferences_http", prefs.code);
                                if (prefs.code == 200) {
                                    Boolean enabled = PlexWebhookDiagnostic.enabled(prefs.body);
                                    result.put(
                                            "server_webhooks_enabled",
                                            enabled == null ? JSONObject.NULL : enabled);
                                }
                                Http.Reply hooks = account.hooks(null);
                                result.put("account_webhooks_http", hooks.code);
                                if (hooks.code == 200) {
                                    java.util.ArrayList<String> urls =
                                            PlexAccount.hookUrls(hooks.body);
                                    result.put(
                                                    "registered_url_matches",
                                                    urls.contains(hook.getString("url")))
                                            .put("registered_url_count", urls.size());
                                }
                                if (account.config().optDouble("linked_at")
                                        != c.optDouble("linked_at"))
                                    throw new IllegalStateException("Plex authorization changed");
                                result.put("phase", "checked");
                            } catch (Exception e) {
                                try {
                                    result.put("phase", "check_failed")
                                            .put("error_type", e.getClass().getSimpleName());
                                } catch (Exception ignored) {
                                }
                            } finally {
                                if (!disposed) store.put("plex_webhook_diagnostic", result);
                                diagnosing = false;
                                wake.run();
                            }
                        },
                        "PlexWebhookDiagnostic")
                .start();
    }

    JSONObject status() throws Exception {
        JSONObject c = account.config(),
                h = c.optJSONObject("webhook"),
                s =
                        new JSONObject()
                                .put("implemented", true)
                                .put("enabled", h != null && h.optBoolean("enabled"))
                                .put("registered", h != null && h.optBoolean("registered"))
                                .put(
                                        "owner_account_bound",
                                        !c.optString("webhook_owner_id").isEmpty())
                                .put("events", journal.status())
                                .put("steady_playback_poll_seconds", 60)
                                .put("idle_poll_seconds", 300);
        JSONObject setup = store.get("plex_webhook_setup");
        if (setup != null) s.put("setup", setup);
        s.put("listener", store.get("plex_webhook_listener"));
        JSONObject diagnostic = store.get("plex_webhook_diagnostic");
        if (diagnostic != null) s.put("diagnostic", diagnostic);
        s.put("owner_binding", store.get("plex_webhook_owner_status"));
        return s;
    }

    private synchronized void closeReceiver() {
        if (receiver != null) receiver.close();
        receiver = null;
        activeKey = "";
    }

    public synchronized void close() {
        disposed = true;
        closeReceiver();
    }
}
