package dev.watchsync.shield;

import java.text.Normalizer;
import java.util.Locale;

/** Shared exact-name normalization; provider matching rules stay in their adapters. */
final class MediaNames {
    static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT)
                .replace("&", "and")
                .replaceAll("[^\\p{L}\\p{N}_]", "");
    }
}
