package dev.watchsync.shield;

import java.util.LinkedHashMap;

/** Bounded, per-item failure backoff. Successful cached lookups incur no delay. */
final class RetryGate {
    static final class Entry {
        int failures;
        double next;
    }

    final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

    boolean allowed(String key, double now) {
        Entry e = entries.get(key);
        return e == null || now >= e.next;
    }

    double failed(String key, double now) {
        return failed(key, now, 60);
    }

    double failed(String key, double now, double minimum) {
        Entry e = entries.get(key);
        if (e == null) {
            e = new Entry();
            entries.put(key, e);
        }
        e.failures++;
        double delay =
                Math.max(minimum, Math.min(900, 60 * Math.pow(2, Math.min(4, e.failures - 1))));
        e.next = now + delay;
        while (entries.size() > 128) entries.remove(entries.keySet().iterator().next());
        return delay;
    }

    void success(String key) {
        entries.remove(key);
    }
}
