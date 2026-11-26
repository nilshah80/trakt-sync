package dev.watchsync.shield;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Small bounded HTTP/multipart decoder; image parts are streamed past, not decoded or saved. */
final class PlexWebhookHttp {
    static final int BODY_LIMIT = 2 * 1024 * 1024, JSON_LIMIT = 128 * 1024;

    static String line(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int n = 0; n < limit; n++) {
            int v = in.read();
            if (v < 0) throw new java.io.EOFException();
            if (v == '\n') {
                byte[] a = b.toByteArray();
                int len = a.length;
                if (len > 0 && a[len - 1] == '\r') len--;
                return new String(a, 0, len, StandardCharsets.ISO_8859_1);
            }
            b.write(v);
        }
        throw new IllegalArgumentException("Header too long");
    }

    static final class Body extends java.io.FilterInputStream {
        int remaining;
        final boolean exact;

        Body(InputStream in, int n) {
            super(in);
            exact = n >= 0;
            remaining = exact ? n : BODY_LIMIT;
        }

        public int read() throws java.io.IOException {
            if (remaining <= 0) return -1;
            int v = super.read();
            if (v < 0) {
                if (exact) throw new java.io.EOFException();
                return -1;
            }
            remaining--;
            return v;
        }
    }

    static final class Chunked extends InputStream {
        final InputStream in;
        int left, total;
        boolean ended, separator;

        Chunked(InputStream in) {
            this.in = in;
        }

        public int read() throws java.io.IOException {
            try {
                if (ended) return -1;
                if (left == 0) {
                    if (separator && (!line(in, 4).isEmpty())) throw new IllegalArgumentException();
                    String size = line(in, 128).split(";", 2)[0].trim();
                    if (!size.matches("[0-9a-fA-F]{1,8}")) throw new IllegalArgumentException();
                    long n = Long.parseLong(size, 16);
                    if (n > BODY_LIMIT - total) throw new IllegalArgumentException();
                    left = (int) n;
                    if (left == 0) {
                        int headers = 0;
                        for (String h; !(h = line(in, 4096)).isEmpty(); ) {
                            headers += h.length();
                            if (headers > 8192) throw new IllegalArgumentException();
                        }
                        ended = true;
                        return -1;
                    }
                }
                int v = in.read();
                if (v < 0) throw new java.io.EOFException();
                left--;
                total++;
                if (left == 0) separator = true;
                return v;
            } catch (java.io.IOException e) {
                throw e;
            } catch (Exception e) {
                throw new java.io.IOException("Invalid chunked body");
            }
        }
    }

    static byte[] part(Body in, byte[] delimiter, boolean keep) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] pending = new byte[delimiter.length];
        int size = 0;
        for (int v; (v = in.read()) >= 0; ) {
            pending[size++] = (byte) v;
            boolean prefix = true;
            for (int i = 0; i < size; i++)
                if (pending[i] != delimiter[i]) {
                    prefix = false;
                    break;
                }
            while (!prefix && size > 0) {
                if (keep) {
                    out.write(pending[0]);
                    if (out.size() > JSON_LIMIT)
                        throw new IllegalArgumentException("Payload too large");
                }
                System.arraycopy(pending, 1, pending, 0, --size);
                prefix = true;
                for (int i = 0; i < size; i++)
                    if (pending[i] != delimiter[i]) {
                        prefix = false;
                        break;
                    }
            }
            if (size == delimiter.length) return out.toByteArray();
        }
        throw new IllegalArgumentException("Multipart boundary missing");
    }

    static JSONObject payload(InputStream raw, int length, String contentType) throws Exception {
        if ((length < 0 && !(raw instanceof Chunked)) || length > BODY_LIMIT)
            throw new IllegalArgumentException("Body too large");
        Body in = new Body(raw, length);
        if (contentType.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
            if (length > JSON_LIMIT) throw new IllegalArgumentException("Payload too large");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            for (int v; (v = in.read()) >= 0; ) {
                b.write(v);
                if (b.size() > JSON_LIMIT) throw new IllegalArgumentException("Payload too large");
            }
            return new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
        }
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile(
                                "boundary=(?:\"([^\"]+)\"|([^; ]+))",
                                java.util.regex.Pattern.CASE_INSENSITIVE)
                        .matcher(contentType);
        if (!contentType.toLowerCase(java.util.Locale.ROOT).startsWith("multipart/form-data")
                || !m.find()) throw new IllegalArgumentException("Unsupported body");
        String boundary = m.group(1) != null ? m.group(1) : m.group(2);
        if (boundary.length() > 200
                || boundary.isEmpty()
                || boundary.indexOf('\r') >= 0
                || boundary.indexOf('\n') >= 0)
            throw new IllegalArgumentException("Invalid boundary");
        if (!line(in, 256).equals("--" + boundary))
            throw new IllegalArgumentException("Invalid multipart start");
        byte[] delimiter = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        JSONObject result = null;
        for (int i = 0; i < 8; i++) {
            String disposition = "";
            int headers = 0;
            for (String header; !(header = line(in, 4096)).isEmpty(); ) {
                headers += header.length();
                if (headers > 8192) throw new IllegalArgumentException("Part headers too large");
                if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-disposition:"))
                    disposition = header;
            }
            boolean wanted = disposition.matches("(?is).*\\bname=\"payload\"(?:;.*)?");
            byte[] bytes = part(in, delimiter, wanted);
            if (wanted) {
                if (result != null) throw new IllegalArgumentException("Duplicate payload");
                result = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            }
            String tail = line(in, 256);
            if (tail.equals("--")) {
                if (result == null) throw new IllegalArgumentException("Payload missing");
                return result;
            }
            if (!tail.isEmpty()) throw new IllegalArgumentException("Invalid multipart separator");
        }
        throw new IllegalArgumentException("Too many parts");
    }
}
