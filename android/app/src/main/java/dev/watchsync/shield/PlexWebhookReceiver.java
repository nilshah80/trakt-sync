package dev.watchsync.shield;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Private-network receiver. The endpoint key is independent of both account tokens. */
final class PlexWebhookReceiver implements java.io.Closeable {
    final PlexWebhookJournal journal;
    final JSONObject binding;
    final String path;
    final Runnable wake;
    final ServerSocket server;
    final ThreadPoolExecutor clients;
    final java.util.Set<Socket> sockets = java.util.concurrent.ConcurrentHashMap.newKeySet();
    volatile boolean closed;
    volatile long rejected, badRequests, received, endpointRejected, identityRejected, peerRejected;
    volatile JSONObject lastRejection;
    Thread listener;

    PlexWebhookReceiver(
            PlexWebhookJournal journal, JSONObject binding, String secret, int port, Runnable wake)
            throws Exception {
        if (!secret.matches("[0-9a-f]{64}")) throw new SecurityException("Invalid receiver key");
        this.journal = journal;
        this.binding = new JSONObject(binding.toString());
        this.path = "/plex/" + secret;
        this.wake = wake;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress("0.0.0.0", port), 8);
        clients =
                new ThreadPoolExecutor(
                        1,
                        2,
                        30,
                        TimeUnit.SECONDS,
                        new ArrayBlockingQueue<Runnable>(4),
                        r -> {
                            Thread t = new Thread(r, "PlexWebhookRequest");
                            t.setDaemon(true);
                            return t;
                        },
                        new ThreadPoolExecutor.AbortPolicy());
    }

    void start() {
        listener =
                new Thread(
                        () -> {
                            while (!closed) {
                                try {
                                    Socket socket = server.accept();
                                    sockets.add(socket);
                                    if (closed) {
                                        sockets.remove(socket);
                                        socket.close();
                                        break;
                                    }
                                    socket.setSoTimeout(2000);
                                    try {
                                        clients.execute(() -> handle(socket));
                                    } catch (java.util.concurrent.RejectedExecutionException e) {
                                        sockets.remove(socket);
                                        socket.close();
                                    }
                                } catch (Exception e) {
                                    if (!closed) badRequests++;
                                    close();
                                    break;
                                }
                            }
                        },
                        "PlexWebhookListener");
        listener.setDaemon(true);
        listener.start();
    }

    static boolean privatePeer(InetAddress a) {
        byte[] b = a.getAddress();
        return a.isLoopbackAddress()
                || a.isSiteLocalAddress()
                || b.length == 16 && (b[0] & 0xfe) == 0xfc;
    }

    static JSONObject identityChecks(JSONObject raw, JSONObject binding) throws Exception {
        JSONObject server = raw.optJSONObject("Server"),
                player = raw.optJSONObject("Player"),
                account = raw.optJSONObject("Account");
        return new JSONObject()
                .put(
                        "server_matches",
                        server != null
                                && binding.optString("server").equals(server.optString("uuid")))
                .put(
                        "player_matches",
                        player != null
                                && binding.optString("player").equals(player.optString("uuid")))
                .put("account_matches", PlexWebhookJournal.accountMatches(account, binding))
                .put("has_metadata", raw.optJSONObject("Metadata") != null)
                .put("event_supported", PlexWebhookJournal.supported(raw.optString("event")));
    }

    static void reply(Socket s, int code) throws Exception {
        String reason =
                code == 200
                        ? "OK"
                        : code == 202
                                ? "Accepted"
                                : code == 403
                                        ? "Forbidden"
                                        : code == 413 ? "Payload Too Large" : "Bad Request";
        byte[] b = ("{\"status\":" + code + "}").getBytes(StandardCharsets.US_ASCII);
        s.getOutputStream()
                .write(
                        ("HTTP/1.1 "
                                        + code
                                        + " "
                                        + reason
                                        + "\r\nContent-Type: application/json\r\nContent-Length: "
                                        + b.length
                                        + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
        s.getOutputStream().write(b);
        s.getOutputStream().flush();
    }

    void handle(Socket socket) {
        Socket s = socket;
        try {
            if (!privatePeer(s.getInetAddress())) {
                rejected++;
                peerRejected++;
                reply(s, 403);
                return;
            }
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 8192);
            String[] request = PlexWebhookHttp.line(in, 1024).split(" ");
            if (request.length != 3) throw new IllegalArgumentException();
            boolean health =
                    request[0].equals("GET")
                            && MessageDigest.isEqual(
                                    request[1].getBytes(StandardCharsets.UTF_8),
                                    (path + "/health").getBytes(StandardCharsets.UTF_8));
            boolean post =
                    request[0].equals("POST")
                            && MessageDigest.isEqual(
                                    request[1].getBytes(StandardCharsets.UTF_8),
                                    path.getBytes(StandardCharsets.UTF_8));
            if (!health && !post) {
                rejected++;
                endpointRejected++;
                lastRejection =
                        new JSONObject()
                                .put("at", Store.now())
                                .put("reason", "endpoint")
                                .put("peer_address", s.getInetAddress().getHostAddress())
                                .put("post_method", request[0].equals("POST"))
                                .put(
                                        "target_absolute",
                                        request[1].startsWith("http://")
                                                || request[1].startsWith("https://"))
                                .put("configured_path_present", request[1].contains(path))
                                .put("query_present", request[1].contains("?"));
                reply(s, 403);
                return;
            }
            int length = -1, total = 0;
            String type = "";
            boolean chunked = false;
            for (String header; !(header = PlexWebhookHttp.line(in, 4096)).isEmpty(); ) {
                total += header.length();
                if (total > 16384) throw new IllegalArgumentException();
                int colon = header.indexOf(':');
                if (colon < 1) throw new IllegalArgumentException();
                String key = header.substring(0, colon).trim().toLowerCase(java.util.Locale.ROOT),
                        value = header.substring(colon + 1).trim();
                if (key.equals("content-length")) {
                    if (length >= 0) throw new IllegalArgumentException();
                    length = Integer.parseInt(value);
                }
                if (key.equals("content-type")) type = value;
                if (key.equals("transfer-encoding")) {
                    if (!value.equalsIgnoreCase("chunked")) throw new IllegalArgumentException();
                    chunked = true;
                }
            }
            if (health) {
                reply(s, 200);
                return;
            }
            if (chunked && length >= 0 || !chunked && length < 0)
                throw new IllegalArgumentException();
            if (length > PlexWebhookHttp.BODY_LIMIT) {
                badRequests++;
                reply(s, 413);
                return;
            }
            java.io.InputStream decoded = chunked ? new PlexWebhookHttp.Chunked(in) : in;
            JSONObject raw = PlexWebhookHttp.payload(decoded, chunked ? -1 : length, type), event;
            if (chunked) while (decoded.read() >= 0) {}
            try {
                event = PlexWebhookJournal.normalize(raw, binding, Store.now());
            } catch (SecurityException e) {
                rejected++;
                identityRejected++;
                lastRejection =
                        identityChecks(raw, binding)
                                .put("at", Store.now())
                                .put("reason", "identity")
                                .put("peer_address", s.getInetAddress().getHostAddress());
                reply(s, 403);
                return;
            }
            received++;
            if (event != null && journal.append(event)) wake.run();
            reply(s, 202);
        } catch (Exception e) {
            badRequests++;
            try {
                if (!socket.isClosed()) reply(socket, 400);
            } catch (Exception ignored) {
            }
        } finally {
            sockets.remove(socket);
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    JSONObject status() throws Exception {
        return new JSONObject()
                .put("running", !closed && !server.isClosed())
                .put("port", server.getLocalPort())
                .put("private_network_only", true)
                .put("endpoint_key_required", true)
                .put("requests", received)
                .put("rejected", rejected)
                .put("endpoint_rejected", endpointRejected)
                .put("identity_rejected", identityRejected)
                .put("peer_rejected", peerRejected)
                .put("last_rejection", lastRejection == null ? JSONObject.NULL : lastRejection)
                .put("bad_requests", badRequests);
    }

    public void close() {
        closed = true;
        try {
            server.close();
        } catch (Exception ignored) {
        }
        for (Socket socket : sockets) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        sockets.clear();
        clients.shutdownNow();
    }
}
