package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Whitelisted diagnostics only: never persist preference bodies or callback URLs. */
final class PlexWebhookDiagnostic {
    static Boolean bool(Object value) {
        String text = String.valueOf(value);
        if (text.equalsIgnoreCase("true") || text.equals("1")) return true;
        if (text.equalsIgnoreCase("false") || text.equals("0")) return false;
        return null;
    }

    static Boolean enabled(String body) throws Exception {
        String text = body.trim();
        Boolean found = null;
        int matches = 0;
        if (text.startsWith("{")) {
            JSONArray settings =
                    new JSONObject(text).getJSONObject("MediaContainer").optJSONArray("Setting");
            if (settings == null) return null;
            for (int i = 0; i < settings.length(); i++) {
                JSONObject s = settings.getJSONObject(i);
                if ("webhooksenabled".equalsIgnoreCase(s.optString("id"))) {
                    matches++;
                    found = bool(s.opt("value"));
                }
            }
        } else {
            if (!text.startsWith("<") || text.contains("<!DOCTYPE") || text.contains("<!ENTITY"))
                throw new IllegalArgumentException("Invalid settings document");
            org.xmlpull.v1.XmlPullParser parser = android.util.Xml.newPullParser();
            parser.setInput(new java.io.StringReader(text));
            for (int type = parser.getEventType();
                    type != org.xmlpull.v1.XmlPullParser.END_DOCUMENT;
                    type = parser.next())
                if (type == org.xmlpull.v1.XmlPullParser.START_TAG
                        && "Setting".equals(parser.getName())
                        && "webhooksenabled"
                                .equalsIgnoreCase(parser.getAttributeValue(null, "id"))) {
                    matches++;
                    found = bool(parser.getAttributeValue(null, "value"));
                }
        }
        if (matches > 1) throw new IllegalArgumentException("Duplicate webhook setting");
        return found;
    }

    static JSONObject root(String body) throws Exception {
        JSONObject source = new JSONObject(body).getJSONObject("MediaContainer"),
                out = new JSONObject();
        for (String key : new String[] {"platform", "version", "myPlexSigninState"})
            if (source.has(key)) out.put(key, source.optString(key));
        Boolean subscription =
                source.has("myPlexSubscription") ? bool(source.opt("myPlexSubscription")) : null;
        if (subscription != null) out.put("server_reports_plex_pass", subscription);
        return out;
    }
}
