package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** A native, local-only, status-only Cast V2 client. There is no launch/control API. */
final class CastClient implements java.io.Closeable {
    static final String CONNECTION = "urn:x-cast:com.google.cast.tp.connection",
            RECEIVER = "urn:x-cast:com.google.cast.receiver",
            MEDIA = "urn:x-cast:com.google.cast.media",
            HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    SSLSocket socket;
    DataInputStream input;
    DataOutputStream output;
    String sender = "sender-0", transport = "", app = "", lastSession = "";
    JSONObject lastMedia, lastPoint;
    int requestId;
    double connectedAt, retryAt;
    int failures;
    String observationError = "";
    boolean mediaAvailable;
    String pin;
    final CastTrust trust;

    // Strict fixed-pin mode is retained for isolated tests and diagnostics.
    CastClient(String pin) {
        this.pin = pin;
        trust = null;
    }

    CastClient(Vault vault, Store store) {
        pin = "";
        trust = new CastTrust(vault, store);
    }

    interface Poller {
        JSONObject poll() throws Exception;
    }

    JSONObject observe() {
        return observe(() -> poll(), Store.now());
    }

    JSONObject observe(Poller poller, double now) {
        if (now < retryAt) return null;
        try {
            JSONObject point = poller.poll();
            failures = 0;
            retryAt = 0;
            observationError = "";
            return point;
        } catch (Exception e) {
            close();
            failures++;
            retryAt = now + Math.min(60, 5 * Math.pow(2, Math.min(4, failures - 1)));
            observationError = errorCode(e);
            return null;
        }
    }

    static String errorCode(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof CastAuth.Failure) return ((CastAuth.Failure) t).code;
            if (t.getMessage() != null && t.getMessage().contains("Receiver pin mismatch"))
                return "receiver_pin_mismatch";
        }
        return error.getClass().getSimpleName();
    }

    static void varint(ByteArrayOutputStream b, long v) {
        while ((v & ~127L) != 0) {
            b.write((int) (v & 127) | 128);
            v >>>= 7;
        }
        b.write((int) v);
    }

    static void string(ByteArrayOutputStream b, int field, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        varint(b, (field << 3) | 2);
        varint(b, bytes.length);
        b.write(bytes, 0, bytes.length);
    }

    static long readVarint(byte[] b, int[] c) throws Exception {
        long v = 0;
        for (int shift = 0; shift < 64 && c[0] < b.length; shift += 7) {
            int next = b[c[0]++] & 255;
            v |= (long) (next & 127) << shift;
            if ((next & 128) == 0) return v;
        }
        throw new IllegalArgumentException("Invalid Cast varint");
    }

    static String[] decode(byte[] bytes) throws Exception {
        String[] fields = new String[8];
        int[] c = {0};
        while (c[0] < bytes.length) {
            int key = (int) readVarint(bytes, c), field = key >>> 3, wire = key & 7;
            if (wire == 0) readVarint(bytes, c);
            else if (wire == 2) {
                long size = readVarint(bytes, c);
                if (size < 0 || size > bytes.length - c[0])
                    throw new IllegalArgumentException("Invalid Cast length");
                if (field < fields.length)
                    fields[field] = new String(bytes, c[0], (int) size, StandardCharsets.UTF_8);
                c[0] += (int) size;
            } else if (wire == 1) c[0] += 8;
            else if (wire == 5) c[0] += 4;
            else throw new IllegalArgumentException("Unsupported Cast wire type");
            if (c[0] > bytes.length) throw new IllegalArgumentException("Truncated Cast frame");
        }
        return fields;
    }

    void send(String dest, String namespace, JSONObject message) throws Exception {
        // Protocol commands are explicitly restricted; never LAUNCH, STOP, PLAY or PAUSE.
        String type = message.getString("type");
        if (!type.equals("CONNECT") && !type.equals("GET_STATUS") && !type.equals("PONG"))
            throw new SecurityException("Playback controls prohibited");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        varint(b, 8);
        varint(b, 0);
        string(b, 2, sender);
        string(b, 3, dest);
        string(b, 4, namespace);
        varint(b, 40);
        varint(b, 0);
        string(b, 6, message.toString());
        output.writeInt(b.size());
        output.write(b.toByteArray());
        output.flush();
    }

    void connect() throws Exception {
        connect(false);
    }

    static void enrollLocal(Vault vault, Store store) throws Exception {
        JSONObject config = vault.get();
        if (!config.optString("cast_device_key").isEmpty()) return;
        try (CastClient client = new CastClient(vault, store)) {
            client.connect(true);
        }
    }

    private void connect(boolean enrollment) throws Exception {
        final CastTrust.Snapshot before =
                trust == null ? new CastTrust.Snapshot(pin, "") : trust.snapshot();
        pin = before.pin;
        final boolean firstUse =
                enrollment && trust != null && before.pin.isEmpty() && before.key.isEmpty();
        final byte[][] peer = {null};
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(
                null,
                new TrustManager[] {
                    new X509TrustManager() {
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }

                        public void checkClientTrusted(X509Certificate[] c, String a)
                                throws CertificateException {
                            throw new CertificateException("Not a server");
                        }

                        public void checkServerTrusted(X509Certificate[] chain, String a)
                                throws CertificateException {
                            try {
                                if (chain == null || chain.length == 0 || chain.length > 6)
                                    throw new CertificateException("Missing receiver certificate");
                                peer[0] = chain[0].getEncoded();
                                String actual = CastAuth.hash(peer[0]);
                                if (!firstUse
                                        && !CastAuth.same(before.pin, actual)
                                        && (trust == null || before.key.isEmpty()))
                                    throw new CertificateException("Receiver pin mismatch");
                            } catch (CertificateException e) {
                                throw e;
                            } catch (Exception e) {
                                throw new CertificateException(e);
                            }
                        }
                    }
                },
                null);
        try {
            socket = (SSLSocket) context.getSocketFactory().createSocket();
            socket.connect(new InetSocketAddress("127.0.0.1", 8009), 3000);
            socket.setSoTimeout(3000);
            socket.startHandshake();
            if (peer[0] == null)
                peer[0] = socket.getSession().getPeerCertificates()[0].getEncoded();
            input = new DataInputStream(socket.getInputStream());
            output = new DataOutputStream(socket.getOutputStream());
            if (trust != null) {
                CastAuth.validateTls(peer[0], Store.now());
                byte[] nonce = CastAuth.nonce(), challenge = CastAuth.challenge(nonce);
                output.writeInt(challenge.length);
                output.write(challenge);
                output.flush();
                long deadline = android.os.SystemClock.elapsedRealtime() + 3000;
                boolean authenticated = false;
                for (int i = 0; i < 8; i++) {
                    byte[] header = authRead(4, deadline);
                    int size = java.nio.ByteBuffer.wrap(header).getInt();
                    if (size < 1 || size > CastWire.MAX_BYTES)
                        throw new CastAuth.Failure("device_auth_frame_size_invalid");
                    byte[] frame = authRead(size, deadline);
                    CastWire envelope = CastWire.parse(frame);
                    if (!CastAuth.NAMESPACE.equals(envelope.text(4, 128))) continue;
                    CastAuth.Verified proof =
                            trust.accept(
                                    before,
                                    peer[0],
                                    CastAuth.responsePayload(frame),
                                    nonce,
                                    Store.now(),
                                    firstUse);
                    pin = proof.pin;
                    authenticated = true;
                    break;
                }
                if (!authenticated) throw new CastAuth.Failure("device_auth_missing_response");
            }
            socket.setSoTimeout(600);
            if (enrollment) return; // Authentication only; no receiver/app connection or controls.
            send(
                    "receiver-0",
                    CONNECTION,
                    new JSONObject().put("type", "CONNECT").put("origin", new JSONObject()));
            connectedAt = Store.now();
        } catch (Exception e) {
            if (trust != null) trust.failed(errorCode(e), Store.now());
            close();
            throw e;
        }
    }

    byte[] authRead(int size, long deadline) throws Exception {
        try {
            return readBytes(size, deadline);
        } catch (SocketTimeoutException timeout) {
            throw new CastAuth.Failure("device_auth_timeout");
        }
    }

    byte[] readBytes(int size, long deadline) throws Exception {
        byte[] bytes = new byte[size];
        int offset = 0;
        while (offset < size) {
            long left = deadline - android.os.SystemClock.elapsedRealtime();
            if (left <= 0) throw new SocketTimeoutException("Cast frame deadline reached");
            socket.setSoTimeout((int) Math.min(1000, left));
            try {
                int n = input.read(bytes, offset, size - offset);
                if (n < 0) throw new java.io.EOFException("Receiver auth connection ended");
                offset += n;
            } catch (SocketTimeoutException ignored) {
            }
        }
        return bytes;
    }

    JSONObject poll() throws Exception {
        if (socket == null) connect();
        send(
                "receiver-0",
                RECEIVER,
                new JSONObject().put("type", "GET_STATUS").put("requestId", ++requestId));
        if (mediaAvailable && !transport.isEmpty())
            send(
                    transport,
                    MEDIA,
                    new JSONObject().put("type", "GET_STATUS").put("requestId", ++requestId));
        JSONObject fresh = null;
        boolean receiverFresh = false;
        long deadline = android.os.SystemClock.elapsedRealtime() + 2000;
        try {
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                int first;
                try {
                    socket.setSoTimeout(
                            (int)
                                    Math.max(
                                            1,
                                            Math.min(
                                                    600,
                                                    deadline
                                                            - android.os.SystemClock
                                                                    .elapsedRealtime())));
                    first = input.read();
                } catch (SocketTimeoutException noFrame) {
                    continue;
                }
                if (first < 0) throw new java.io.EOFException("Receiver connection ended");
                byte[] tail = readBytes(3, deadline);
                int size =
                        first << 24 | (tail[0] & 255) << 16 | (tail[1] & 255) << 8 | tail[2] & 255;
                if (size < 1 || size > 1048576)
                    throw new IllegalArgumentException("Invalid Cast frame size");
                byte[] bytes = readBytes(size, deadline);
                String[] fields = decode(bytes);
                if (fields[6] == null) continue;
                JSONObject data = new JSONObject(fields[6]);
                String type = data.optString("type");
                if (HEARTBEAT.equals(fields[4]) && type.equals("PING")) {
                    send(fields[2], HEARTBEAT, new JSONObject().put("type", "PONG"));
                    continue;
                }
                if (RECEIVER.equals(fields[4]) && type.equals("RECEIVER_STATUS")) {
                    receiverFresh = true;
                    JSONArray apps = data.getJSONObject("status").optJSONArray("applications");
                    JSONObject current =
                            apps != null && apps.length() > 0
                                    ? apps.getJSONObject(0)
                                    : new JSONObject();
                    String next = current.optString("transportId"),
                            name = current.optString("displayName");
                    boolean changed = !next.equals(transport) || !name.equals(app);
                    if (changed) {
                        transport = next;
                        app = name;
                        lastMedia = null;
                        lastPoint = null;
                        lastSession = "";
                        mediaAvailable = false;
                    }
                    JSONArray spaces = current.optJSONArray("namespaces");
                    boolean supports = false;
                    if (spaces != null)
                        for (int i = 0; i < spaces.length(); i++)
                            if (MEDIA.equals(spaces.getJSONObject(i).optString("name")))
                                supports = true;
                    if (supported(app)
                            && supports
                            && !transport.isEmpty()
                            && (!mediaAvailable || changed)) {
                        mediaAvailable = true;
                        send(
                                transport,
                                CONNECTION,
                                new JSONObject()
                                        .put("type", "CONNECT")
                                        .put("origin", new JSONObject()));
                        send(
                                transport,
                                MEDIA,
                                new JSONObject()
                                        .put("type", "GET_STATUS")
                                        .put("requestId", ++requestId));
                    }
                }
                // Native Android receivers can relay media via the platform channel.
                // Route the pinned peer's media namespace as the validated Mac client does;
                // active-app, canonical episode identity and coverage still gate all writes.
                if (MEDIA.equals(fields[4]) && type.equals("MEDIA_STATUS") && supported(app)) {
                    JSONArray list = data.optJSONArray("status");
                    if (list == null || list.length() == 0) continue;
                    JSONObject status = list.getJSONObject(0);
                    String session = status.optString("mediaSessionId");
                    JSONObject media = status.optJSONObject("media");
                    if (media != null) {
                        lastMedia = media;
                    } else if (!session.equals(lastSession)) {
                        lastMedia = null;
                        lastPoint = null;
                    }
                    if (lastMedia == null) continue;
                    JSONObject custom = lastMedia.optJSONObject("customData"),
                            metadata = lastMedia.optJSONObject("metadata");
                    if (custom == null) custom = new JSONObject();
                    if (metadata == null) metadata = new JSONObject();
                    String id =
                            custom.optString(
                                    "content_id",
                                    custom.optString(
                                            "contentId", lastMedia.optString("contentId")));
                    if ("Plex".equals(app) && !PlexSource.publicGuid(id)) id = "";
                    double position =
                            status.has("currentTime")
                                    ? status.optDouble("currentTime")
                                    : lastPoint != null && session.equals(lastSession)
                                            ? lastPoint.optDouble("position")
                                            : 0;
                    fresh =
                            new JSONObject()
                                    .put("time", Store.now())
                                    .put("app", app)
                                    .put("provider_id", id)
                                    .put("title", metadata.optString("title"))
                                    .put("subtitle", metadata.optString("subtitle"))
                                    .put("duration", lastMedia.optDouble("duration", 0))
                                    .put("position", position)
                                    .put("state", status.optString("playerState"))
                                    .put("speed", status.optDouble("playbackRate", 1))
                                    .put("session_id", session)
                                    .put("idle_reason", status.optString("idleReason"))
                                    .put(
                                            "seek_available",
                                            status.has("supportedMediaCommands")
                                                    && (status.optLong("supportedMediaCommands")
                                                                    & 2)
                                                            != 0)
                                    .put("ad_break", status.optJSONObject("breakStatus") != null);
                    if ("Plex".equals(app) && PlexSource.publicGuid(custom.optString("guid")))
                        fresh.put("plex_guid", custom.optString("guid"));
                    lastPoint = fresh;
                    lastSession = session;
                }
            }
        } catch (Exception e) {
            close();
            throw e;
        }
        if (fresh != null) return fresh;
        if (receiverFresh && !supported(app))
            return new JSONObject().put("app", app).put("time", Store.now());
        return null;
    }

    static boolean supported(String app) {
        return "JioHotstar".equals(app)
                || "Sony LIV".equals(app)
                || "Prime Video".equals(app)
                || "Plex".equals(app)
                || "Apple TV".equals(app);
    }

    public void close() {
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        transport = "";
        app = "";
        lastMedia = null;
        lastPoint = null;
        lastSession = "";
        mediaAvailable = false;
    }
}
