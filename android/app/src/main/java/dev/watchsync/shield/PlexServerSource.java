package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;

/** Read-only, device-bound PMS sessions. Does not depend on Android/Vizbee's session lifecycle. */
class PlexServerSource {
    final PlexAccount account;
    final Store store;
    final Context context;
    final PlexWebhookJournal hooks;
    double nextAt, linkedAt, acquisitionAt, confirmedAfter;
    int serverIndex, baseIndex, missing, failures, lastHttp;
    long requests;
    boolean waiting, restoredEndpoint, localPlexPlaying;
    JSONObject last, diagnostic = new JSONObject(), pendingEvent, boundaryEvent, terminal, deferred;
    int terminalSamples, confirmations;
    String confirmedGuid = "";
    double interval = 15;

    PlexServerSource(Context c, Store s) {
        this(c, s, new PlexWebhookJournal(s));
    }

    PlexServerSource(Context c, Store s, PlexWebhookJournal h) {
        this(c, s, h, new PlexAccount(c));
    }

    PlexServerSource(Context c, Store s, PlexWebhookJournal h, PlexAccount a) {
        context = c;
        account = a;
        store = s;
        hooks = h;
    }

    void invalidate() {
        nextAt = 0;
        confirmations = 0;
        terminal = null;
        deferred = null;
    }

    void confirmAfter(double checkedAt, double now) {
        if (!Double.isFinite(checkedAt)
                || checkedAt <= confirmedAfter
                || now - checkedAt < -2
                || now - checkedAt > 30) return;
        confirmedAfter = checkedAt;
        nextAt = Math.min(nextAt, now);
    }

    boolean enabled() throws Exception {
        return !account.config().optString("token").isEmpty();
    }

    static boolean eligible(JSONObject point, String receiver, String owner) {
        if (!"Plex".equals(owner) && LocalPlayback.ownedTerminal(point, owner)) return false;
        return "Plex".equals(receiver)
                || receiver.isEmpty()
                        && (point == null
                                || point.optString("app").isEmpty()
                                || "Netflix".equals(point.optString("app"))
                                        && "IDLE".equals(point.optString("state")));
    }

    static boolean webhookEligible(JSONObject point, boolean localPlexPlaying, String owner) {
        if (!"Plex".equals(owner) && LocalPlayback.ownedTerminal(point, owner)) return false;
        return localPlexPlaying
                || point == null
                || !Engine.supported(point.optString("app"))
                || "Plex".equals(point.optString("app"));
    }

    String otherPlayer() {
        localPlexPlaying = false;
        String other = "";
        android.media.session.MediaSessionManager manager =
                (android.media.session.MediaSessionManager)
                        context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (android.media.session.MediaController c :
                manager.getActiveSessions(
                        new android.content.ComponentName(context, PlaybackAccess.class))) {
            android.media.session.PlaybackState s = c.getPlaybackState();
            if (s != null) {
                if ("com.plexapp.android".equals(c.getPackageName())) {
                    if (s.getState() == android.media.session.PlaybackState.STATE_PLAYING)
                        localPlexPlaying = true;
                } else if (PlaybackClocks.activeState(s.getState()) && other.isEmpty())
                    other = c.getPackageName();
            }
        }
        return other;
    }

    static double acquisitionInterval(double elapsed) {
        return elapsed < 120 ? 5 : 15;
    }

    static Set<String> localAddresses() throws Exception {
        Set<String> result = new HashSet<>();
        java.util.Enumeration<NetworkInterface> interfaces =
                NetworkInterface.getNetworkInterfaces();
        while (interfaces.hasMoreElements()) {
            java.util.Enumeration<InetAddress> addresses =
                    interfaces.nextElement().getInetAddresses();
            while (addresses.hasMoreElements()) {
                InetAddress a = addresses.nextElement();
                if (!a.isLoopbackAddress() && !a.isLinkLocalAddress())
                    result.add(a.getHostAddress().split("%", 2)[0]);
            }
        }
        return result;
    }

    static boolean localPlayer(JSONObject player, Set<String> addresses, String bound) {
        String id = player.optString("machineIdentifier"),
                address = player.optString("address").split("%", 2)[0];
        return !id.isEmpty()
                && (bound.isEmpty() || id.equals(bound))
                && addresses.contains(address)
                && ("Android".equalsIgnoreCase(player.optString("platform"))
                        || player.optString("product")
                                .toLowerCase(java.util.Locale.ROOT)
                                .contains("android"));
    }

    static JSONObject select(JSONArray sessions, Set<String> addresses, String bound)
            throws Exception {
        JSONObject found = null;
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject s = sessions.getJSONObject(i), p = s.optJSONObject("Player");
            if (p != null && localPlayer(p, addresses, bound)) {
                if (found != null)
                    throw new IllegalArgumentException("Ambiguous local Plex sessions");
                found = s;
            }
        }
        return found;
    }

    static String shortHash(String value) throws Exception {
        byte[] bytes =
                MessageDigest.getInstance("SHA-256")
                        .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 12; i++)
            b.append(String.format(java.util.Locale.ROOT, "%02x", bytes[i] & 255));
        return b.toString();
    }

    static JSONObject point(JSONObject s, String server, double at) throws Exception {
        String type = s.optString("type");
        if (!"episode".equals(type) && !"movie".equals(type))
            throw new IllegalArgumentException("Plex server item is not an episode or movie");
        String guid = s.optString("guid"),
                title = s.optString("title"),
                show = s.optString("grandparentTitle");
        int season = s.optInt("parentIndex"), episode = s.optInt("index");
        double duration = s.optDouble("duration", 0) / 1000,
                position = s.optDouble("viewOffset", Double.NaN) / 1000;
        if (!Double.isFinite(position)
                || position < 0
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 43200
                || position > duration + 2)
            throw new IllegalArgumentException("Plex server clock unavailable");
        JSONObject meta;
        String label;
        if ("movie".equals(type)) {
            if (!s.optString("year").matches("[0-9]{4}"))
                throw new IllegalArgumentException("Plex movie year unavailable");
            meta =
                    PlexSource.parseMovie(
                            guid, MovieMatch.text(s, "title"), s.optInt("year"), duration);
            label = meta.getString("title");
        } else {
            meta =
                    PlexSource.parse(
                            guid,
                            title,
                            "S"
                                    + season
                                    + " • E"
                                    + episode
                                    + " • "
                                    + show
                                    + " • "
                                    + Math.round(duration / 60)
                                    + "m",
                            duration);
            if (show.isEmpty()) throw new IllegalArgumentException("Plex server show missing");
            meta.put("release_date", EpisodeMatch.isoDate(s.optString("originallyAvailableAt")));
            label = "S" + season + " E" + episode + " " + title;
        }
        JSONObject player = s.getJSONObject("Player"), session = s.optJSONObject("Session");
        meta.put("external_ids", PlexSource.externalIds(s));
        String state = player.optString("state").toUpperCase(java.util.Locale.ROOT);
        if (state.equals("STOPPED")) state = "IDLE";
        if (!state.equals("PLAYING")
                && !state.equals("PAUSED")
                && !state.equals("BUFFERING")
                && !state.equals("IDLE"))
            throw new IllegalArgumentException("Plex server playback state unknown");
        String key =
                server
                        + "|"
                        + player.getString("machineIdentifier")
                        + "|"
                        + (session == null
                                ? s.optString("sessionKey")
                                : session.optString("id", s.optString("sessionKey")));
        return new JSONObject()
                .put("app", "Plex")
                .put("time", at)
                .put("provider_id", PlexSource.providerId(guid))
                .put("media_type", type)
                .put("plex_guid", guid)
                .put("plex_metadata", meta)
                .put("title", label)
                .put("duration", duration)
                .put("position", Math.min(duration, position))
                .put("state", state)
                .put("speed", state.equals("PLAYING") ? 1 : 0)
                .put("session_id", "plexserver:" + shortHash(key))
                .put("idle_reason", "SERVER_STOPPED")
                .put("source", "native_plex_bound_server_session");
    }

    boolean webhookHealthy() throws Exception {
        JSONObject h = account.config().optJSONObject("webhook"),
                listener = store.get("plex_webhook_listener");
        return h != null
                && h.optBoolean("enabled")
                && h.optBoolean("registered")
                && listener != null
                && listener.optBoolean("running")
                && hooks.healthy();
    }

    void enrichIds(JSONObject selected, JSONObject server) throws Exception {
        if (PlexSource.externalIds(selected).length() > 0) return;
        String rating = selected.optString("ratingKey"), guid = selected.optString("guid");
        if (!rating.matches("[1-9][0-9]{0,17}") || !PlexSource.publicGuid(guid)) return;
        if (store.mapping(PlexSource.providerId(guid)) != null) return;
        String key = "plex_external_ids:" + shortHash(server.getString("id") + "|" + guid);
        JSONObject cached = store.get(key);
        double now = Store.now();
        if (cached != null
                && now >= cached.optDouble("at")
                && now - cached.optDouble("at") < cached.optInt("ttl")) {
            selected.put("Guid", cached.getJSONArray("guids"));
            return;
        }
        org.json.JSONArray guids = new org.json.JSONArray();
        int ttl = 60;
        try {
            Http.Reply reply = account.metadata(server, baseIndex, rating);
            if (reply.code != 200)
                throw new IllegalStateException("Plex metadata HTTP " + reply.code);
            JSONArray rows =
                    reply.object().getJSONObject("MediaContainer").getJSONArray("Metadata");
            if (rows.length() != 1) throw new IllegalArgumentException("Ambiguous Plex metadata");
            JSONObject row = rows.getJSONObject(0);
            if (!rating.equals(row.optString("ratingKey"))
                    || !guid.equals(row.optString("guid"))
                    || !selected.optString("type").equals(row.optString("type"))
                    || !selected.optString("title").equals(row.optString("title"))
                    || ("episode".equals(selected.optString("type"))
                            ? selected.optInt("index") != row.optInt("index")
                                    || selected.optInt("parentIndex") != row.optInt("parentIndex")
                                    || !selected.optString("grandparentTitle")
                                            .equals(row.optString("grandparentTitle"))
                            : selected.optInt("year") != row.optInt("year")))
                throw new IllegalArgumentException(
                        "Plex metadata does not identify the selected item");
            JSONObject ids = PlexSource.externalIds(row);
            java.util.Iterator<String> keys = ids.keys();
            while (keys.hasNext()) {
                String provider = keys.next();
                guids.put(new JSONObject().put("id", provider + "://" + ids.getString(provider)));
            }
            if (guids.length() > 0) ttl = 86400;
        } catch (Exception unavailable) {
            // Optional independent evidence: keep exact-GUID tracking usable.
        }
        store.put(key, new JSONObject().put("at", now).put("ttl", ttl).put("guids", guids));
        selected.put("Guid", guids);
    }

    void report(String phase) throws Exception {
        diagnostic =
                new JSONObject()
                        .put("phase", phase)
                        .put("updated_at", Store.now())
                        .put("read_only", true)
                        .put("poll_seconds", interval)
                        .put("next_poll_at", nextAt)
                        .put("mode", webhookHealthy() ? "webhook_primary" : "polling_fallback")
                        .put("session_requests", requests)
                        .put("last_http", lastHttp)
                        .put("connection_index", baseIndex)
                        .put("server_index", serverIndex)
                        .put("bound", account.config().has("binding"));
        store.put("plex_server_status", diagnostic);
    }

    JSONObject hold(String reason) throws Exception {
        return new JSONObject()
                .put("app", "Plex")
                .put("time", Store.now())
                .put("state", "IDENTITY_HOLD")
                .put("hold_reason", reason);
    }

    JSONObject poll() throws Exception {
        waiting = false;
        double now = Store.now();
        JSONObject c = account.config();
        if (c.optString("token").isEmpty()) return null;
        String other = otherPlayer();
        if (!other.isEmpty()) {
            last = null;
            missing = 0;
            confirmations = 0;
            nextAt = acquisitionAt = 0;
            return new JSONObject().put("app", other).put("time", now);
        }
        if (c.optDouble("linked_at") != linkedAt) {
            linkedAt = c.optDouble("linked_at");
            nextAt = acquisitionAt = 0;
            last = null;
            missing = 0;
            serverIndex = baseIndex = failures = 0;
            restoredEndpoint = false;
            confirmations = 0;
            confirmedGuid = "";
            pendingEvent = boundaryEvent = terminal = deferred = null;
        }
        JSONArray events = hooks.drain(now);
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            pendingEvent = e;
            nextAt = 0;
            if (PlexWebhookJournal.matches(e, last)) {
                String event = e.optString("event");
                if (event.equals("media.stop") || event.equals("media.pause")) boundaryEvent = e;
                else if (event.equals("media.play") || event.equals("media.resume"))
                    boundaryEvent = null;
            }
            if (terminal != null
                    && e.optString("guid").equals(terminal.optString("plex_guid"))
                    && (e.optString("event").equals("media.play")
                            || e.optString("event").equals("media.resume"))) {
                terminal = null;
                deferred = null;
            }
        }
        if (pendingEvent != null && now - pendingEvent.optDouble("received") > 120)
            pendingEvent = null;
        if (boundaryEvent != null && now - boundaryEvent.optDouble("received") > 120)
            boundaryEvent = null;
        boolean startHint =
                pendingEvent != null
                        && (pendingEvent.optString("event").equals("media.play")
                                || pendingEvent.optString("event").equals("media.resume"));
        boolean acquiring =
                startHint
                        || localPlexPlaying
                                && (last == null || !"PLAYING".equals(last.optString("state")));
        if (acquiring) {
            if (acquisitionAt == 0) acquisitionAt = now;
            nextAt = Math.min(nextAt, now + acquisitionInterval(now - acquisitionAt));
        }
        if (terminal != null) {
            JSONObject p = new JSONObject(terminal.toString()).put("time", now);
            if (++terminalSamples >= 2) {
                terminal = null;
                nextAt = now + PlexWebhookJournal.interval(webhookHealthy(), p, 2);
            }
            return p;
        }
        if (deferred != null) {
            JSONObject p = deferred;
            deferred = null;
            last = p;
            confirmations = 1;
            confirmedGuid = p.optString("plex_guid");
            nextAt = now + 5;
            return p;
        }
        if (now + 0.2 < nextAt) {
            waiting = true;
            return null;
        }
        nextAt = now + 15;
        try {
            JSONArray servers = c.optJSONArray("servers");
            if (servers == null) {
                servers = account.discover();
                c = account.config();
            }
            if (servers.length() == 0) {
                nextAt = now + 300;
                report("no_owned_https_server");
                return hold("plex_owned_https_server_unavailable");
            }
            JSONObject binding = c.optJSONObject("binding");
            if (binding != null) {
                boolean found = false;
                for (int i = 0; i < servers.length(); i++)
                    if (servers.getJSONObject(i)
                            .optString("id")
                            .equals(binding.optString("server"))) {
                        serverIndex = i;
                        found = true;
                        break;
                    }
                if (!found) {
                    report("bound_server_unavailable");
                    return hold("plex_bound_server_unavailable");
                }
                if (!restoredEndpoint) {
                    baseIndex = Math.max(0, binding.optInt("connection_index"));
                    restoredEndpoint = true;
                }
            }
            serverIndex %= servers.length();
            JSONObject server = servers.getJSONObject(serverIndex);
            baseIndex %= server.getJSONArray("bases").length();
            requests++;
            Http.Reply reply = account.sessions(server, baseIndex);
            lastHttp = reply.code;
            if (reply.code != 200)
                throw new IllegalStateException("Plex sessions HTTP " + reply.code);
            JSONArray sessions =
                    reply.object().getJSONObject("MediaContainer").optJSONArray("Metadata");
            if (sessions == null) sessions = new JSONArray();
            JSONObject selected =
                    select(
                            sessions,
                            localAddresses(),
                            binding == null ? "" : binding.getString("player"));
            failures = 0;
            if (selected == null) {
                if (binding == null) {
                    serverIndex = (serverIndex + 1) % servers.length();
                    baseIndex = 0;
                    interval = 60;
                    nextAt = now + interval;
                    report("waiting_for_shield_session");
                    return hold("plex_no_unique_shield_session");
                }
                missing++;
                JSONObject boundary = PlexWebhookJournal.boundary(boundaryEvent, last, now);
                if (boundary != null) {
                    hooks.confirmed(now);
                    pendingEvent = boundaryEvent = null;
                    if ("IDLE".equals(boundary.optString("state")))
                        return beginTerminal(boundary, null, now);
                    last = boundary;
                    interval = 180;
                    nextAt = now + interval;
                    report("webhook_paused");
                    return boundary;
                }
                if (last != null && missing >= 2 && !"IDLE".equals(last.optString("state")))
                    return beginTerminal(
                            new JSONObject(last.toString())
                                    .put("state", "IDLE")
                                    .put("idle_reason", "SERVER_SESSION_REMOVED"),
                            null,
                            now);
                interval =
                        acquiring
                                ? acquisitionInterval(now - acquisitionAt)
                                : last != null && missing < 2
                                        ? 5
                                        : PlexWebhookJournal.interval(webhookHealthy(), null, 2);
                nextAt = now + interval;
                report("waiting_for_shield_session");
                return hold("plex_server_session_temporarily_missing");
            }
            missing = 0;
            if (binding == null) {
                binding =
                        new JSONObject()
                                .put("server", server.getString("id"))
                                .put(
                                        "player",
                                        selected.getJSONObject("Player")
                                                .getString("machineIdentifier"))
                                .put("account", "1");
                c.put("binding", binding);
            }
            if (!binding.has("connection_index")
                    || binding.optInt("connection_index") != baseIndex) {
                binding.put("connection_index", baseIndex);
                account.patch(new JSONObject().put("binding", binding), c.optDouble("linked_at"));
            }
            restoredEndpoint = true;
            enrichIds(selected, server);
            JSONObject point = point(selected, server.getString("id"), now);
            boolean deliveryAgrees = PlexWebhookJournal.stateAgrees(pendingEvent, point);
            if (webhookHealthy()
                    && last != null
                    && !PlexWebhookJournal.matches(pendingEvent, point)
                    && !deliveryAgrees
                    && (!point.optString("plex_guid").equals(last.optString("plex_guid"))
                            || ("PLAYING".equals(point.optString("state"))
                                            || "PAUSED".equals(point.optString("state")))
                                    && ("PLAYING".equals(last.optString("state"))
                                            || "PAUSED".equals(last.optString("state")))
                                    && !point.optString("state").equals(last.optString("state"))))
                hooks.suspect(now);
            JSONObject boundary = PlexWebhookJournal.boundary(boundaryEvent, last, now);
            if (boundary != null
                    && "IDLE".equals(boundary.optString("state"))
                    && !point.optString("plex_guid").equals(last.optString("plex_guid"))) {
                hooks.confirmed(now);
                pendingEvent = boundaryEvent = null;
                return beginTerminal(boundary, point, now);
            }
            if (PlexWebhookJournal.matches(pendingEvent, point)) {
                hooks.confirmed(now);
                String type = pendingEvent.optString("event");
                if (type.equals("media.pause") && "PAUSED".equals(point.optString("state"))) {
                    JSONObject paused = PlexWebhookJournal.boundary(pendingEvent, point, now);
                    if (paused != null) point = paused;
                    pendingEvent = null;
                } else if (!type.equals("media.stop") && !type.equals("media.pause"))
                    pendingEvent = null;
            } else if (deliveryAgrees) {
                hooks.confirmed(now);
                pendingEvent = null;
            }
            if ("PLAYING".equals(point.optString("state")) && pendingEvent == null)
                acquisitionAt = 0;
            if (point.optString("plex_guid").equals(confirmedGuid)) confirmations++;
            else {
                confirmedGuid = point.optString("plex_guid");
                confirmations = 1;
            }
            last = point;
            interval =
                    pendingEvent != null
                            ? 5
                            : PlexWebhookJournal.interval(webhookHealthy(), point, confirmations);
            nextAt = now + interval;
            report("tracking_shield_session");
            return point;
        } catch (Exception e) {
            missing = 0;
            // A failed read supplies no playback evidence. Retain the accepted
            // checkpoint so two later successful empty snapshots can end it;
            // never extrapolate its progress or treat the outage itself as an end.
            failures++;
            baseIndex++;
            JSONArray saved = c.optJSONArray("servers");
            if (!c.has("binding")
                    && saved != null
                    && saved.length() > 0
                    && baseIndex
                            >= saved.getJSONObject(serverIndex % saved.length())
                                    .getJSONArray("bases")
                                    .length()) {
                serverIndex = (serverIndex + 1) % saved.length();
                baseIndex = 0;
            }
            nextAt = now + Math.min(60, 5 * Math.pow(2, Math.min(4, failures - 1)));
            report("retrying_" + e.getClass().getSimpleName());
            return hold("plex_server_read_unavailable");
        }
    }

    JSONObject beginTerminal(JSONObject p, JSONObject next, double now) throws Exception {
        terminal = new JSONObject(p.toString()).put("time", now);
        terminalSamples = 1;
        deferred = next;
        last = terminal;
        interval = 5;
        nextAt = now + 5;
        report("confirmed_session_end");
        return new JSONObject(terminal.toString());
    }
}
