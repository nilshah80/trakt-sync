package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ignore malformed free-text descriptions without repairing any identity field. */
final class PublicJsonLd {
    static Object strict(String raw) throws Exception {
        return raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONObject(raw);
    }

    static Object parse(String raw) throws Exception {
        try {
            return strict(raw);
        } catch (Exception original) {
            String repaired = withoutDescriptions(raw);
            if (repaired.equals(raw)) throw original;
            return strict(repaired);
        }
    }

    static String withoutDescriptions(String raw) {
        Pattern start = Pattern.compile("\"description\"\\s*:\\s*\""),
                end = Pattern.compile("\"\\s*,\\s*\"(?:inLanguage|contentUrl)\"\\s*:");
        Pattern embeddedKey = Pattern.compile("\"[^\"\\\\\\r\\n]{1,80}\"\\s*:");
        StringBuilder result = new StringBuilder();
        int cursor = 0, count = 0;
        Matcher field = start.matcher(raw);
        while (field.find(cursor)) {
            if (++count > 8) return raw;
            Matcher next = end.matcher(raw);
            if (!next.find(field.end()) || next.start() - field.end() > 16384) return raw;
            String description = raw.substring(field.end(), next.start());
            if (embeddedKey.matcher(description).find()) return raw;
            result.append(raw, cursor, field.start()).append("\"description\":\"\"");
            cursor = next.start() + 1;
        }
        if (count == 0) return raw;
        return result.append(raw, cursor, raw.length()).toString();
    }
}
