package dev.watchsync.shield;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bounded protobuf wire subset for Cast authentication, not a general protobuf runtime. */
final class CastWire {
    static final int MAX_BYTES = 262144, MAX_FIELDS = 128;

    static final class Value {
        final int wire;
        final long number;
        final byte[] bytes;

        Value(int w, long n, byte[] b) {
            wire = w;
            number = n;
            bytes = b;
        }
    }

    final Map<Integer, List<Value>> fields = new HashMap<>();

    static void number(ByteArrayOutputStream out, int field, long value) {
        CastClient.varint(out, ((long) field << 3));
        CastClient.varint(out, value);
    }

    static void bytes(ByteArrayOutputStream out, int field, byte[] value) {
        CastClient.varint(out, ((long) field << 3) | 2);
        CastClient.varint(out, value.length);
        out.write(value, 0, value.length);
    }

    static void text(ByteArrayOutputStream out, int field, String value) {
        bytes(out, field, value.getBytes(StandardCharsets.UTF_8));
    }

    static long varint(byte[] input, int[] at) throws CastAuth.Failure {
        long value = 0;
        for (int i = 0; i < 10; i++) {
            if (at[0] >= input.length) throw bad();
            int next = input[at[0]++] & 255;
            if (i == 9 && (next & 254) != 0) throw bad();
            value |= (long) (next & 127) << (i * 7);
            if ((next & 128) == 0) return value;
        }
        throw bad();
    }

    static CastAuth.Failure bad() {
        return new CastAuth.Failure("device_auth_invalid_wire");
    }

    static CastWire parse(byte[] input) throws CastAuth.Failure {
        if (input == null || input.length > MAX_BYTES) throw bad();
        CastWire result = new CastWire();
        int[] at = {0};
        int count = 0;
        while (at[0] < input.length) {
            if (++count > MAX_FIELDS) throw bad();
            long key = varint(input, at);
            long field = key >>> 3;
            int wire = (int) (key & 7);
            if (field < 1 || field > 536870911) throw bad();
            Value value;
            if (wire == 0) value = new Value(wire, varint(input, at), null);
            else if (wire == 2) {
                long length = varint(input, at);
                if (length < 0 || length > input.length - at[0]) throw bad();
                byte[] b = java.util.Arrays.copyOfRange(input, at[0], at[0] + (int) length);
                at[0] += (int) length;
                value = new Value(wire, 0, b);
            } else if (wire == 1 || wire == 5) {
                int length = wire == 1 ? 8 : 4;
                if (input.length - at[0] < length) throw bad();
                at[0] += length;
                value = new Value(wire, 0, null);
            } else throw bad();
            List<Value> values = result.fields.get((int) field);
            if (values == null) {
                values = new ArrayList<>();
                result.fields.put((int) field, values);
            }
            values.add(value);
        }
        return result;
    }

    boolean has(int field) {
        return fields.containsKey(field);
    }

    Value one(int field, int wire, boolean required) throws CastAuth.Failure {
        List<Value> list = fields.get(field);
        if (list == null) {
            if (required) throw bad();
            return null;
        }
        if (list.size() != 1 || list.get(0).wire != wire) throw bad();
        return list.get(0);
    }

    byte[] bytes(int field, int min, int max, boolean required) throws CastAuth.Failure {
        Value value = one(field, 2, required);
        if (value == null) return null;
        if (value.bytes.length < min || value.bytes.length > max) throw bad();
        return value.bytes;
    }

    long number(int field, long fallback) throws CastAuth.Failure {
        Value value = one(field, 0, false);
        return value == null ? fallback : value.number;
    }

    String text(int field, int max) throws CastAuth.Failure {
        return new String(bytes(field, 0, max, true), StandardCharsets.UTF_8);
    }
}
