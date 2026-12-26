import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only shell diagnostic. Uses hidden Android APIs; validated on Shield Android 11 only. */
public final class ReadMediaMetadata {
    private static Object call(Class<?> type, Object target, String name) throws Exception {
        return type.getMethod(name).invoke(target);
    }

    private static Object safeBundleValue(Object value, int depth) throws Exception {
        if (value == null
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof CharSequence) return value;
        if (depth > 4) return "[nested value omitted]";
        Class<?> bundleType = Class.forName("android.os.Bundle");
        if (bundleType.isInstance(value)) {
            Map<String, Object> fields = new LinkedHashMap<>();
            Set<?> keys = (Set<?>) call(bundleType, value, "keySet");
            for (Object key : keys) {
                String name = key.toString();
                Object item = bundleType.getMethod("get", String.class).invoke(value, name);
                fields.put(
                        name,
                        name.toLowerCase()
                                        .matches(".*(token|password|secret|cookie|authorization).*")
                                ? "[credential/capability value omitted]"
                                : safeBundleValue(item, depth + 1));
            }
            return fields;
        }
        if (value instanceof List) {
            List<Object> items = new ArrayList<>();
            for (Object item : (List<?>) value) items.add(safeBundleValue(item, depth + 1));
            return items;
        }
        return "[" + value.getClass().getName() + "]";
    }

    private static Map<String, Object> description(Object value) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value == null) return result;
        Class<?> type = Class.forName("android.media.MediaDescription");
        for (String method :
                new String[] {
                    "getTitle", "getSubtitle", "getDescription", "getMediaId", "getMediaUri"
                }) {
            Object field = call(type, value, method);
            result.put(method.substring(3), field == null ? null : field.toString());
        }
        result.put("Extras", safeBundleValue(call(type, value, "getExtras"), 0));
        return result;
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map) {
            List<String> entries = new ArrayList<>();
            for (Object item : ((Map<?, ?>) value).entrySet()) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) item;
                entries.add(json(entry.getKey().toString()) + ":" + json(entry.getValue()));
            }
            return "{" + String.join(",", entries) + "}";
        }
        if (value instanceof Iterable) {
            List<String> entries = new ArrayList<>();
            for (Object item : (Iterable<?>) value) entries.add(json(item));
            return "[" + String.join(",", entries) + "]";
        }
        StringBuilder result = new StringBuilder("\"");
        for (char c : value.toString().toCharArray()) {
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < 32) result.append(String.format("\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }

    public static void main(String[] args) throws Exception {
        Class<?> binderType = Class.forName("android.os.IBinder");
        Object binder =
                Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class)
                        .invoke(null, "media_session");
        Object manager =
                Class.forName("android.media.session.ISessionManager$Stub")
                        .getMethod("asInterface", binderType)
                        .invoke(null, binder);
        Class<?> managerType = Class.forName("android.media.session.ISessionManager");
        List<?> tokens =
                (List<?>)
                        managerType
                                .getMethod(
                                        "getSessions",
                                        Class.forName("android.content.ComponentName"),
                                        int.class)
                                .invoke(manager, null, 0);
        Class<?> tokenType = Class.forName("android.media.session.MediaSession$Token");
        Class<?> controllerType = Class.forName("android.media.session.ISessionController");
        Class<?> metadataType = Class.forName("android.media.MediaMetadata");
        Method getText = metadataType.getMethod("getText", String.class);
        Method getLong = metadataType.getMethod("getLong", String.class);
        List<Object> sessions = new ArrayList<>();
        for (Object token : tokens) {
            Object controller = tokenType.getMethod("getBinder").invoke(token);
            String packageName = (String) call(controllerType, controller, "getPackageName");
            if (args.length > 0 && !args[0].equals(packageName)) continue;
            Map<String, Object> session = new LinkedHashMap<>();
            session.put("package", packageName);
            session.put("session_group", tokens.indexOf(token));
            session.put("tag", call(controllerType, controller, "getTag"));
            Object state = call(controllerType, controller, "getPlaybackState");
            if (state != null) {
                Class<?> stateType = Class.forName("android.media.session.PlaybackState");
                session.put("state_code", call(stateType, state, "getState"));
                session.put("position_ms", call(stateType, state, "getPosition"));
                session.put("speed", call(stateType, state, "getPlaybackSpeed"));
                session.put("actions", call(stateType, state, "getActions"));
                session.put(
                        "updated_at_elapsed_ms",
                        call(stateType, state, "getLastPositionUpdateTime"));
                session.put(
                        "state_extras", safeBundleValue(call(stateType, state, "getExtras"), 0));
            }
            Object metadata = call(controllerType, controller, "getMetadata");
            Map<String, Object> fields = new LinkedHashMap<>();
            if (metadata != null) {
                Set<?> keys = (Set<?>) call(metadataType, metadata, "keySet");
                for (Object item : keys) {
                    String key = item.toString();
                    if (key.matches(
                            ".*\\.(DURATION|YEAR|TRACK_NUMBER|NUM_TRACKS|DISC_NUMBER|BT_FOLDER_TYPE|ADVERTISEMENT|DOWNLOAD_STATUS)$")) {
                        fields.put(key, getLong.invoke(metadata, key));
                    } else if (key.endsWith(".ART")
                            || key.endsWith(".ALBUM_ART")
                            || key.endsWith(".DISPLAY_ICON")) {
                        fields.put(key, "[bitmap omitted]");
                    } else if (key.endsWith(".RATING") || key.endsWith(".USER_RATING")) {
                        Object rating =
                                metadataType
                                        .getMethod("getRating", String.class)
                                        .invoke(metadata, key);
                        fields.put(key, rating == null ? null : rating.toString());
                    } else {
                        Object text = getText.invoke(metadata, key);
                        fields.put(key, text == null ? null : text.toString());
                    }
                }
            }
            session.put("metadata", metadata == null ? null : fields);
            session.put(
                    "description",
                    metadata == null
                            ? null
                            : description(call(metadataType, metadata, "getDescription")));
            session.put(
                    "extras", safeBundleValue(call(controllerType, controller, "getExtras"), 0));
            try {
                session.put(
                        "session_info",
                        safeBundleValue(call(controllerType, controller, "getSessionInfo"), 0));
            } catch (NoSuchMethodException absentOnThisVersion) {
                session.put("session_info", "[not available on this Android version]");
            }
            Object queueSlice = call(controllerType, controller, "getQueue");
            List<Object> queue = new ArrayList<>();
            if (queueSlice != null) {
                List<?> items =
                        (List<?>)
                                call(
                                        Class.forName("android.content.pm.ParceledListSlice"),
                                        queueSlice,
                                        "getList");
                Class<?> itemType = Class.forName("android.media.session.MediaSession$QueueItem");
                for (Object item : items) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", call(itemType, item, "getQueueId"));
                    entry.put("description", description(call(itemType, item, "getDescription")));
                    queue.add(entry);
                }
            }
            session.put("queue", queue);
            sessions.add(session);
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("sessions", sessions);
        System.out.println(json(output));
        System.exit(0);
    }
}
