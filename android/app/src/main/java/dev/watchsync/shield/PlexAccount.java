package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import javax.net.ssl.HttpsURLConnection;

/** User-linked Plex authorization, separate from the Trakt vault. Never reads Plex app storage. */
class PlexAccount {
    static final Object LOCK = new Object();
    final Context context;

    PlexAccount(Context c) {
        context = c;
    }

    Vault vault() throws Exception {
        return new Vault(context, "plex-vault.bin", "watchsync-plex-v1");
    }

    JSONObject config() throws Exception {
        synchronized (LOCK) {
            return vault().get();
        }
    }

    void save(JSONObject c) throws Exception {
        synchronized (LOCK) {
            vault().save(c);
            JSONObject status =
                    new JSONObject()
                            .put("at", Store.now())
                            .put("linked", !c.optString("token").isEmpty())
                            .put("bound", c.has("binding"))
                            .put(
                                    "owned_server_count",
                                    c.optJSONArray("servers") == null
                                            ? 0
                                            : c.getJSONArray("servers").length());
            Store.write(
                    new java.io.File(context.getFilesDir(), "plex-account-status.json"),
                    status.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    void patch(JSONObject changes, double generation) throws Exception {
        synchronized (LOCK) {
            JSONObject c = config();
            if (c.optDouble("linked_at") != generation)
                throw new IllegalStateException("Plex authorization changed");
            java.util.Iterator<String> keys = changes.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                c.put(k, changes.get(k));
            }
            save(c);
        }
    }

    JSONObject headers(JSONObject c, String token) throws Exception {
        JSONObject h =
                new JSONObject()
                        .put("Accept", "application/json")
                        .put("Content-Type", "application/json")
                        .put("X-Plex-Product", "Shield Watch Sync")
                        .put("X-Plex-Version", BuildConfig.VERSION_NAME)
                        .put("X-Plex-Platform", "Android")
                        .put("X-Plex-Device", android.os.Build.MODEL)
                        .put("X-Plex-Device-Name", "Shield Watch Sync")
                        .put("X-Plex-Client-Identifier", c.getString("client_id"));
        if (!token.isEmpty()) h.put("X-Plex-Token", token);
        return h;
    }

    JSONObject createPin() throws Exception {
        JSONObject c = config();
        if (c.optString("client_id").isEmpty()) {
            c.put("client_id", UUID.randomUUID().toString());
            save(c);
        }
        Http.Reply r =
                Http.call(
                        "https://clients.plex.tv/api/v2/pins",
                        headers(c, ""),
                        new JSONObject().put("strong", false),
                        65536);
        if (r.code != 201 && r.code != 200)
            throw new IllegalStateException("Plex link HTTP " + r.code);
        return r.object();
    }

    boolean checkPin(long id) throws Exception {
        JSONObject c = config();
        Http.Reply r =
                Http.call("https://clients.plex.tv/api/v2/pins/" + id, headers(c, ""), null, 65536);
        if (r.code != 200) throw new IllegalStateException("Plex link HTTP " + r.code);
        String token = r.object().optString("authToken");
        if (token.isEmpty() || "null".equals(token)) return false;
        synchronized (LOCK) {
            c = config();
            c.put("token", token).remove("servers");
            c.remove("binding");
            c.remove("webhook");
            c.remove("webhook_owner_id");
            c.put("linked_at", Store.now());
            save(c);
        }
        return true;
    }

    static String ownerId(String body) throws Exception {
        String id = new JSONObject(body).optString("id");
        if (!id.matches("[1-9][0-9]{0,17}"))
            throw new IllegalArgumentException("Invalid authenticated Plex account identity");
        return id;
    }

    void bindWebhookOwner() throws Exception {
        JSONObject c = config();
        Http.Reply reply =
                Http.call(
                        "https://plex.tv/api/v2/user",
                        headers(c, c.getString("token")),
                        null,
                        131072);
        if (reply.code != 200) throw new IllegalStateException("Plex account identity unavailable");
        patch(
                new JSONObject().put("webhook_owner_id", ownerId(reply.body)),
                c.optDouble("linked_at"));
    }

    static boolean safeBase(String value) {
        try {
            URL u = new URL(value);
            return "https".equals(u.getProtocol())
                    && u.getUserInfo() == null
                    && u.getQuery() == null
                    && u.getRef() == null
                    && (u.getPath().isEmpty() || u.getPath().equals("/"))
                    && !u.getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    JSONArray discover() throws Exception {
        JSONObject c = config();
        Http.Reply r =
                Http.call(
                        "https://clients.plex.tv/api/v2/resources?includeHttps=1&includeRelay=0&includeIPv6=0",
                        headers(c, c.getString("token")),
                        null,
                        524288);
        if (r.code != 200) throw new IllegalStateException("Plex resources HTTP " + r.code);
        JSONArray resources = new JSONArray(r.body), servers = new JSONArray();
        for (int i = 0; i < resources.length() && servers.length() < 8; i++) {
            JSONObject resource = resources.getJSONObject(i);
            if (!resource.optBoolean("owned")
                    || !resource.optString("provides").contains("server")
                    || resource.optString("accessToken").isEmpty()) continue;
            JSONArray connections = resource.optJSONArray("connections"), bases = new JSONArray();
            if (connections == null) continue;
            for (int local = 1; local >= 0; local--)
                for (int j = 0; j < connections.length() && bases.length() < 8; j++) {
                    JSONObject connection = connections.getJSONObject(j);
                    String uri = connection.optString("uri");
                    if (connection.optBoolean("local") == (local == 1)
                            && !connection.optBoolean("relay")
                            && safeBase(uri))
                        bases.put(uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri);
                }
            if (bases.length() > 0)
                servers.put(
                        new JSONObject()
                                .put("id", resource.getString("clientIdentifier"))
                                .put("token", resource.getString("accessToken"))
                                .put("bases", bases));
        }
        patch(
                new JSONObject().put("servers", servers).put("resources_at", Store.now()),
                c.optDouble("linked_at"));
        return servers;
    }

    /** Read-only session endpoint; no controls, history writes or arbitrary URLs. */
    Http.Reply sessions(JSONObject server, int baseIndex) throws Exception {
        return serverRead(
                server,
                baseIndex,
                "/status/sessions?includeGuids=1&excludeElements=Media,TranscodeSession,User");
    }

    Http.Reply metadata(JSONObject server, int baseIndex, String key) throws Exception {
        if (!key.matches("[1-9][0-9]{0,17}"))
            throw new SecurityException("Invalid Plex metadata key");
        return serverRead(
                server,
                baseIndex,
                "/library/metadata/" + key + "?includeGuids=1&excludeElements=Media,User");
    }

    private Http.Reply serverRead(JSONObject server, int baseIndex, String path) throws Exception {
        JSONObject c = config();
        String base = server.getJSONArray("bases").getString(baseIndex);
        if (!safeBase(base)) throw new SecurityException("Invalid Plex server origin");
        HttpsURLConnection connection = (HttpsURLConnection) new URL(base + path).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(4000);
        connection.setRequestMethod("GET");
        JSONObject h = headers(c, server.getString("token"));
        java.util.Iterator<String> keys = h.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            connection.setRequestProperty(k, h.getString(k));
        }
        Http.requested("plex_server", 0);
        try {
            int code = connection.getResponseCode();
            if (code != 200) return new Http.Reply(code, "", 60);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] bytes = new byte[4096];
                int n;
                while ((n = in.read(bytes)) >= 0) {
                    Http.received(n);
                    b.write(bytes, 0, n);
                    if (b.size() > 524288)
                        throw new IllegalStateException("Plex response too large");
                }
            }
            return new Http.Reply(code, new String(b.toByteArray(), StandardCharsets.UTF_8), 60);
        } finally {
            connection.disconnect();
        }
    }

    /** Explicit one-shot diagnostic; only these two fixed read-only server paths. */
    Http.Reply diagnostic(JSONObject server, int baseIndex, String path) throws Exception {
        if (!path.equals("/") && !path.equals("/:/prefs"))
            throw new SecurityException("Unsupported Plex diagnostic path");
        JSONObject c = config();
        String base = server.getJSONArray("bases").getString(baseIndex);
        if (!safeBase(base)) throw new SecurityException("Invalid Plex server origin");
        HttpsURLConnection connection = (HttpsURLConnection) new URL(base + path).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(4000);
        connection.setRequestMethod("GET");
        JSONObject h = headers(c, server.getString("token"));
        java.util.Iterator<String> keys = h.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            connection.setRequestProperty(key, h.getString(key));
        }
        Http.requested("plex_server_diagnostic", 0);
        try {
            int code = connection.getResponseCode();
            if (code != 200) return new Http.Reply(code, "", 60);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) >= 0) {
                    Http.received(n);
                    b.write(chunk, 0, n);
                    if (b.size() > 524288)
                        throw new IllegalStateException("Diagnostic response too large");
                }
            }
            return new Http.Reply(code, new String(b.toByteArray(), StandardCharsets.UTF_8), 60);
        } finally {
            connection.disconnect();
        }
    }

    static java.util.ArrayList<String> hookUrls(String body) throws Exception {
        java.util.ArrayList<String> result = new java.util.ArrayList<>();
        String b = body.trim();
        if (b.startsWith("[")) {
            JSONArray a = new JSONArray(b);
            for (int i = 0; i < a.length(); i++) {
                Object v = a.get(i);
                result.add(
                        v instanceof JSONObject
                                ? ((JSONObject) v).getString("url")
                                : String.valueOf(v));
            }
            return result;
        }
        if (b.startsWith("{")) {
            JSONObject o = new JSONObject(b);
            JSONArray a = o.optJSONArray("urls");
            if (a == null) a = o.optJSONArray("webhooks");
            if (a == null) a = o.optJSONArray("webhook");
            if (a == null && o.has("MediaContainer")) {
                JSONObject mc = o.getJSONObject("MediaContainer");
                a = mc.optJSONArray("Webhook");
                if (a == null) a = mc.optJSONArray("webhook");
                if (a == null && mc.optInt("size", -1) == 0) return result;
            }
            if (a == null) throw new IllegalArgumentException("Unknown webhook list");
            for (int i = 0; i < a.length(); i++) {
                Object v = a.get(i);
                result.add(
                        v instanceof JSONObject
                                ? ((JSONObject) v).getString("url")
                                : String.valueOf(v));
            }
            return result;
        }
        if (!b.startsWith("<") || b.contains("<!DOCTYPE") || b.contains("<!ENTITY"))
            throw new IllegalArgumentException("Unknown webhook list");
        org.xmlpull.v1.XmlPullParser p = android.util.Xml.newPullParser();
        p.setInput(new java.io.StringReader(b));
        for (int t = p.getEventType(); t != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; t = p.next())
            if (t == org.xmlpull.v1.XmlPullParser.START_TAG
                    && p.getName().equalsIgnoreCase("webhook")) {
                String url = p.getAttributeValue(null, "url");
                if (url != null) result.add(url);
            }
        return result;
    }

    static java.util.ArrayList<String> mergeHooks(
            java.util.List<String> existing, String url, String previous) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (String v : existing)
            if (!v.equals(url) && !(previous != null && !previous.isEmpty() && v.equals(previous)))
                out.add(v);
        out.add(url);
        return out;
    }

    Http.Reply hooks(String form) throws Exception {
        JSONObject c = config(), h = headers(c, c.getString("token"));
        HttpsURLConnection connection =
                (HttpsURLConnection)
                        new URL("https://plex.tv/api/v2/user/webhooks").openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(10000);
        connection.setRequestMethod(form == null ? "GET" : "POST");
        h.put("Content-Type", "application/x-www-form-urlencoded");
        java.util.Iterator<String> keys = h.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            connection.setRequestProperty(k, h.getString(k));
        }
        byte[] payload = form == null ? new byte[0] : form.getBytes(StandardCharsets.UTF_8);
        Http.requested("plex.tv", payload.length);
        try {
            if (form != null) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                try (java.io.OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) return new Http.Reply(code, "", 60);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) >= 0) {
                    Http.received(n);
                    bytes.write(chunk, 0, n);
                    if (bytes.size() > 131072)
                        throw new IllegalStateException("Webhook response too large");
                }
            }
            return new Http.Reply(
                    code, new String(bytes.toByteArray(), StandardCharsets.UTF_8), 60);
        } finally {
            connection.disconnect();
        }
    }

    void registerWebhook(String url, String previous) throws Exception {
        Http.Reply before = hooks(null);
        if (before.code != 200) throw new IllegalStateException("Webhook list HTTP " + before.code);
        java.util.ArrayList<String> existing = hookUrls(before.body);
        java.util.ArrayList<String> merged = mergeHooks(existing, url, previous);
        if (!existing.contains(url)
                || (!previous.isEmpty() && !previous.equals(url) && existing.contains(previous))) {
            StringBuilder form = new StringBuilder();
            for (String v : merged) {
                if (form.length() > 0) form.append('&');
                form.append("urls%5B%5D=").append(java.net.URLEncoder.encode(v, "UTF-8"));
            }
            Http.Reply saved = hooks(form.toString());
            if (saved.code < 200 || saved.code >= 300)
                throw new IllegalStateException("Webhook registration HTTP " + saved.code);
        }
        Http.Reply after = hooks(null);
        if (after.code != 200)
            throw new IllegalStateException("Webhook verification HTTP " + after.code);
        java.util.ArrayList<String> actual = hookUrls(after.body);
        if (!actual.contains(url))
            throw new IllegalStateException("Webhook registration not confirmed");
        for (String v : existing)
            if (!v.equals(previous) && !v.equals(url) && !actual.contains(v))
                throw new IllegalStateException("Existing webhook changed");
    }
}
