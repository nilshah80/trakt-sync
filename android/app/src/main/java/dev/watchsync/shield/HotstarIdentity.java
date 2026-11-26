package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public canonical episode discovery for legacy assets whose player omits content IDs. */
final class HotstarIdentity {
    interface PublicTitle {
        JSONObject get(String id) throws Exception;
    }

    interface Pages {
        JSONObject root(String id) throws Exception;

        JSONObject widget(String path, JSONObject context) throws Exception;
    }

    static final String AGENT =
            "ShieldWatchSyncMetadataBot/0.1 (Googlebot-compatible; public metadata only)";
    final Store store;
    final PublicTitle catalog;
    final Pages pages;
    String checked = "", reason = "hotstar_public_identity_unavailable", indexRoot = "", stage = "";
    int indexSeason;
    double retryAt, acceptedDuration, indexUntil;
    JSONObject accepted;
    JSONArray index;

    HotstarIdentity(Store s, HotstarCatalog c) {
        this(
                s,
                id -> c.gateway.title(id),
                new Pages() {
                    public JSONObject root(String id) throws Exception {
                        Http.Reply r =
                                Http.call(
                                        "https://www.hotstar.com/in/" + id,
                                        new JSONObject()
                                                .put("User-Agent", AGENT)
                                                .put("Accept", "text/html")
                                                .put("Cache-Control", "no-cache"),
                                        null,
                                        4_000_000);
                        if (r.code != 200)
                            throw new IllegalStateException("Public show index unavailable");
                        return props(r.body);
                    }

                    public JSONObject widget(String path, JSONObject context) throws Exception {
                        // The public page supplies its own anonymous continuation context.
                        // It is used only for this same-origin episode listing and never saved.
                        Http.Reply r =
                                Http.call(
                                        "https://www.hotstar.com/api/internal/bff" + path,
                                        continuationHeaders(context),
                                        null,
                                        4_000_000);
                        if (r.code != 200)
                            throw new IllegalStateException("Public episode listing unavailable");
                        return r.object();
                    }
                });
    }

    HotstarIdentity(Store s, PublicTitle c, Pages p) {
        store = s;
        catalog = c;
        pages = p;
    }

    static JSONObject continuationHeaders(JSONObject context) throws Exception {
        String state = context.getJSONObject("cpsData").getString("x-hs-setproxystate"),
                device = context.getString("deviceID");
        if (state.isEmpty()
                || state.length() > 16384
                || state.contains("\r")
                || state.contains("\n")
                || device.isEmpty()
                || device.length() > 128
                || device.contains("\r")
                || device.contains("\n"))
            throw new IllegalArgumentException("Invalid anonymous catalog context");
        return new JSONObject()
                .put("User-Agent", AGENT)
                .put("Accept", "application/json")
                .put("x-hs-proxystate", state)
                .put("x-hs-device-id", device)
                .put("X-HS-Platform", "web")
                .put("X-Country-Code", "in");
    }

    void report(String error) throws Exception {
        store.put(
                "hotstar_identity_status",
                new JSONObject()
                        .put("at", Store.now())
                        .put("phase", reason)
                        .put("stage", stage)
                        .put("error_type", error)
                        .put("retry_at", accepted == null ? retryAt : 0)
                        .put("index_series_id", indexRoot)
                        .put("index_season", indexSeason)
                        .put("index_cached_until", indexUntil));
    }

    JSONObject detail(String id) throws Exception {
        stage = "canonical_episode";
        return catalog.get(id);
    }

    static JSONObject props(String html) throws Exception {
        if (html.length() > 4_000_000) throw new IllegalArgumentException("Oversized public index");
        Matcher m =
                Pattern.compile(
                                "<script\\b[^>]*\\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
                                Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                        .matcher(html);
        if (!m.find()) throw new IllegalArgumentException("Public index data unavailable");
        JSONObject p = new JSONObject(m.group(1)).getJSONObject("props").getJSONObject("pageProps");
        if (m.find()) throw new IllegalArgumentException("Ambiguous public index data");
        return p;
    }

    static String asset(String value) throws Exception {
        URI u = new URI(value == null ? "" : value);
        String host = u.getHost();
        if (!"https".equals(u.getScheme())
                || host == null
                || !(host.toLowerCase(Locale.ROOT).endsWith(".cdn.hotstar.com")
                        || "ak-mediavod.hotstar.com".equalsIgnoreCase(host))
                || u.getUserInfo() != null
                || u.getPort() != -1 && u.getPort() != 443
                || u.getFragment() != null) return "";
        Matcher m =
                Pattern.compile(
                                "^/hvvod/vod/([0-9]{6,12}_[1-9][0-9]?)/bpkvod/vod/widevine/([a-f0-9]{24}_v[1-9][0-9]?)/\\2/index_[A-Za-z0-9_-]{1,96}\\.mpd$")
                        .matcher(u.getRawPath() == null ? "" : u.getRawPath());
        return m.matches() ? m.group(1) + ":" + m.group(2) : "";
    }

    static JSONObject label(String title) throws Exception {
        Matcher m =
                Pattern.compile("S([1-9][0-9]{0,3})\\s+E([1-9][0-9]{0,4})\\s+(.+)").matcher(title);
        if (!m.matches()) throw new IllegalArgumentException("Regular episode label unavailable");
        return new JSONObject()
                .put("season", Integer.parseInt(m.group(1)))
                .put("episode", Integer.parseInt(m.group(2)))
                .put("name", m.group(3));
    }

    static boolean matches(JSONObject p, String id, String root, JSONObject l, double duration) {
        return p != null
                && !"movie".equals(p.optString("media_type"))
                && id.matches("[0-9]{8,12}")
                && id.equals(p.optString("canonical_episode_id"))
                && p.optString("provider_show_id").matches("[0-9]{8,12}")
                && (root.isEmpty() || root.equals(p.optString("provider_show_id")))
                && !p.optString("series_name").isEmpty()
                && p.optInt("season") == l.optInt("season")
                && p.optInt("episode") == l.optInt("episode")
                && MediaNames.normalized(p.optString("episode_name"))
                        .equals(MediaNames.normalized(l.optString("name")))
                && Double.isFinite(p.optDouble("duration"))
                && Math.abs(p.optDouble("duration") - duration) <= 3;
    }

    static boolean known(JSONObject m) {
        JSONObject p = m == null ? null : m.optJSONObject("public_catalog_metadata");
        return m != null
                && !"movie".equals(m.optString("media_type"))
                && m.optLong("trakt_episode_id") > 0
                && m.optString("provider_id").matches("[0-9]{8,12}")
                && m.optString("provider_show_id").matches("[0-9]{8,12}")
                && p != null
                && m.optString("provider_id").equals(p.optString("canonical_episode_id"))
                && m.optString("provider_show_id").equals(p.optString("provider_show_id"));
    }

    static JSONObject query(String path, String root, String season) throws Exception {
        URI u = new URI(path);
        if (u.isAbsolute()
                || u.getRawAuthority() != null
                || u.getFragment() != null
                || u.getRawPath() == null
                || !u.getRawPath()
                        .matches(
                                "/v2/pages/[0-9]+/spaces/[0-9]+/widgets/[0-9]+/widgets/[0-9]+(?:/items)?")
                || u.getRawQuery() == null
                || path.length() > 4096)
            throw new IllegalArgumentException("Untrusted episode-list path");
        JSONObject q = new JSONObject();
        for (String part : u.getRawQuery().split("&")) {
            String[] pair = part.split("=", 2);
            if (pair.length != 2)
                throw new IllegalArgumentException("Malformed episode-list query");
            String key = URLDecoder.decode(pair[0], "UTF-8"),
                    value = URLDecoder.decode(pair[1], "UTF-8");
            if (!key.matches("content_id|page_enum|season_content_id|season_id|token|wti_name")
                    || q.has(key))
                throw new IllegalArgumentException("Unknown or duplicate episode-list parameter");
            q.put(key, value);
        }
        if (!root.equals(q.optString("content_id"))
                || !"detail".equals(q.optString("page_enum"))
                || !"EpisodeNavigation".equals(q.optString("wti_name"))
                || !q.optString("season_id").matches("[0-9]{8,12}")
                || !q.optString("season_id").equals(q.optString("season_content_id"))
                || !season.isEmpty() && !season.equals(q.optString("season_id")))
            throw new IllegalArgumentException("Episode-list series or season conflict");
        return q;
    }

    static String episodeId(String value, String root, JSONObject l) throws Exception {
        URI u;
        try {
            u = new URI(value.startsWith("/") ? "https://www.hotstar.com" + value : value);
        } catch (Exception invalid) {
            return "";
        }
        if (!"https".equals(u.getScheme())
                || !"www.hotstar.com".equals(u.getHost())
                || u.getUserInfo() != null
                || u.getFragment() != null
                || u.getPort() != -1 && u.getPort() != 443) return "";
        Matcher m =
                Pattern.compile("^/in/shows/[^/]+/([0-9]{8,12})/([^/]+)/([0-9]{8,12})/watch/?$")
                        .matcher(u.getRawPath() == null ? "" : u.getRawPath());
        if (!m.matches() || !root.equals(m.group(1))) return "";
        String slug = URLDecoder.decode(m.group(2).replace("+", "%2B"), "UTF-8");
        return !slug.contains("/")
                        && !slug.contains("\\")
                        && MediaNames.normalized(slug)
                                .equals(MediaNames.normalized(l.getString("name")))
                ? m.group(3)
                : "";
    }

    static void strings(Object value, JSONArray out, int depth, int[] nodes) throws Exception {
        if (depth > 40 || ++nodes[0] > 20000 || out.length() > 2000)
            throw new IllegalArgumentException("Unbounded episode listing");
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) strings(o.get(keys.next()), out, depth + 1, nodes);
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) strings(a.get(i), out, depth + 1, nodes);
        } else if (value instanceof String && ((String) value).contains("/in/shows/"))
            out.put(value);
    }

    static void nextPaths(Object value, HashSet<String> out, int depth) throws Exception {
        if (depth > 40) throw new IllegalArgumentException("Unbounded episode listing");
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if ("next_tray_url".equals(key) && !o.optString(key).isEmpty())
                    out.add(o.getString(key));
                else nextPaths(o.get(key), out, depth + 1);
            }
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) nextPaths(a.get(i), out, depth + 1);
        }
    }

    JSONArray listing(String root, int season, double now) throws Exception {
        if (index != null && root.equals(indexRoot) && season == indexSeason && now < indexUntil)
            return index;
        stage = "public_series_index";
        JSONObject context = pages.root(root), selected = null, data = null;
        JSONArray wrappers =
                context.getJSONObject("success")
                        .getJSONObject("page")
                        .getJSONObject("spaces")
                        .getJSONObject("tray")
                        .getJSONArray("widget_wrappers");
        for (int i = 0; i < wrappers.length(); i++) {
            JSONObject d = wrappers.getJSONObject(i).getJSONObject("widget").optJSONObject("data");
            if (d == null || !d.has("category_picker")) continue;
            JSONArray tabs =
                    d.getJSONObject("category_picker").getJSONObject("data").getJSONArray("tabs");
            for (int t = 0; t < tabs.length(); t++) {
                JSONObject tab = tabs.getJSONObject(t).getJSONObject("tab").getJSONObject("data");
                if (("Season " + season).equals(tab.optString("title"))) {
                    if (selected != null)
                        throw new IllegalArgumentException("Ambiguous published season");
                    selected = tab;
                    data = d;
                }
            }
        }
        if (selected == null) throw new IllegalArgumentException("Published season unavailable");
        stage = "public_season_listing";
        String first = selected.getString("tray_widget_url"),
                seasonId = query(first, root, "").getString("season_id");
        JSONObject page =
                selected.optBoolean("is_selected")
                        ? data.getJSONObject("tray_items").getJSONObject("data")
                        : pages.widget(first, context);
        JSONArray paths = new JSONArray();
        HashSet<String> visited = new HashSet<>();
        for (int count = 0; count < 10; count++) {
            strings(page, paths, 0, new int[] {0});
            HashSet<String> next = new HashSet<>();
            nextPaths(page, next, 0);
            if (next.size() > 1) throw new IllegalArgumentException("Ambiguous episode pagination");
            if (next.isEmpty()) {
                indexRoot = root;
                indexSeason = season;
                indexUntil = now + 21600;
                index = paths;
                return index;
            }
            String path = next.iterator().next();
            query(path, root, seasonId);
            if (!visited.add(path))
                throw new IllegalArgumentException("Repeated episode pagination");
            page = pages.widget(path, context);
        }
        throw new IllegalArgumentException("Episode pagination budget exhausted");
    }

    JSONObject discover(String title, JSONObject l, double duration, double now, String supplied)
            throws Exception {
        if (!supplied.isEmpty()) {
            JSONObject p = detail(supplied);
            return matches(p, supplied, "", l, duration) ? p : null;
        }
        JSONArray rows =
                store.rows(
                        "SELECT value FROM mappings WHERE instr(value,?)>0 LIMIT 257",
                        "\"cast_title\":" + JSONObject.quote(title));
        if (rows.length() > 256) return null;
        JSONObject cached = null;
        HashSet<String> ids = new HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject m = new JSONObject(rows.getJSONObject(i).getString("value"));
            if (known(m)
                    && title.equals(m.optString("cast_title"))
                    && Double.isFinite(m.optDouble("duration"))
                    && Math.abs(m.optDouble("duration") - duration) <= 1) {
                ids.add(m.getString("provider_id"));
                cached = m;
            }
        }
        if (ids.size() > 1) return null;
        if (cached != null) {
            String id = cached.getString("provider_id"),
                    root = cached.getString("provider_show_id");
            JSONObject p = detail(id);
            return matches(p, id, root, l, duration) ? p : null;
        }
        JSONObject active = store.get("active"),
                prior = active == null ? null : active.optJSONObject("mapping");
        if (!known(prior)) return null;
        String root = prior.getString("provider_show_id");
        JSONArray paths = listing(root, l.getInt("season"), now);
        HashSet<String> candidates = new HashSet<>();
        for (int i = 0; i < paths.length(); i++) {
            String id = episodeId(paths.getString(i), root, l);
            if (!id.isEmpty()) candidates.add(id);
        }
        if (candidates.size() > 3) return null;
        JSONObject found = null;
        for (String id : candidates) {
            JSONObject p = detail(id);
            if (matches(p, id, root, l, duration)) {
                if (found != null && !found.getString("canonical_episode_id").equals(id))
                    return null;
                found = p;
            }
        }
        return found;
    }

    JSONObject recover(String uri, String title, JSONObject cast) throws Exception {
        String asset;
        try {
            asset = asset(uri);
        } catch (Exception invalid) {
            return null;
        }
        double now = cast.optDouble("time"),
                duration = cast.optDouble("duration"),
                position = cast.optDouble("position");
        String state = cast.optString("state"), supplied = cast.optString("provider_id");
        if (asset.isEmpty()
                || !supplied.isEmpty() && !supplied.matches("[0-9]{8,12}")
                || cast.optBoolean("ad_break")
                || !cast.optBoolean("seek_available")
                || cast.optString("session_id").isEmpty()
                || !("PLAYING".equals(state) || "PAUSED".equals(state))
                || !Double.isFinite(now)
                || !Double.isFinite(duration)
                || duration <= 0
                || !Double.isFinite(position)
                || position < 0
                || position > duration + 3) {
            reason = "hotstar_public_identity_unavailable";
            return null;
        }
        String key = asset + "|" + title + "|" + cast.getString("session_id") + "|" + supplied;
        if (key.equals(checked) && accepted != null) {
            if (Math.abs(duration - acceptedDuration) > 1) return null;
            return new JSONObject(accepted.toString());
        }
        if (key.equals(checked) && now < retryAt) return null;
        checked = key;
        accepted = null;
        retryAt = now + 60;
        stage = "known_series_context";
        JSONObject p;
        Http.beginCatalog();
        try {
            p = discover(title, label(title), duration, now, supplied);
        } catch (Exception unavailable) {
            reason = "hotstar_public_episode_discovery_unavailable";
            report(unavailable.getClass().getSimpleName());
            return null;
        } finally {
            Http.endCatalog();
        }
        if (p == null) {
            reason = "hotstar_public_episode_missing_or_ambiguous";
            report("");
            return null;
        }
        acceptedDuration = duration;
        accepted =
                new JSONObject()
                        .put("show_id", p.getString("provider_show_id"))
                        .put("episode_id", p.getString("canonical_episode_id"));
        reason = "hotstar_public_episode_verified";
        report("");
        return new JSONObject(accepted.toString());
    }
}
