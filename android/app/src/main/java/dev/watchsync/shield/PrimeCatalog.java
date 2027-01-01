package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public, unauthenticated exact GTI metadata. No Amazon account/session is used. */
final class PrimeCatalog {
    interface Gateway {
        JSONObject title(String id) throws Exception;

        Http.Reply trakt(String path) throws Exception;
    }

    final Store store;
    final Gateway gateway;

    PrimeCatalog(Store s, Http h) {
        this(
                s,
                new Gateway() {
                    public JSONObject title(String id) throws Exception {
                        return publicTitle(id);
                    }

                    public Http.Reply trakt(String path) throws Exception {
                        return h.trakt(path, null, false);
                    }
                });
    }

    PrimeCatalog(Store s, Gateway g) {
        store = s;
        gateway = g;
    }

    static boolean validGti(String id) {
        return id != null
                && id.matches(
                        "amzn1\\.dv\\.gti\\.[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    static String seriesTitle(String title, int season) {
        if (title == null || season < 1)
            throw new IllegalArgumentException("Prime series title unavailable");
        String separator = "(?:\\s*[-–:]\\s*|\\s+)", label = "(?:Season\\s+|S\\s*)";
        String value =
                title.trim()
                        .replaceFirst("(?i)" + separator + label + "0*" + season + "\\s*$", "")
                        .trim();
        if (value.isEmpty()
                || Pattern.compile("(?i)(?:^|" + separator + ")" + label + "[0-9]+\\s*$")
                        .matcher(value)
                        .find())
            throw new IllegalArgumentException(
                    "Prime season label conflicts with structured season number");
        return value;
    }

    /** Only legacy pending labels may adopt a fresh, independently published parent title. */
    static boolean sameSeries(JSONObject a, JSONObject b) {
        String left = MediaNames.normalized(a.optString("series_name")),
                right = MediaNames.normalized(b.optString("series_name"));
        if (left.isEmpty() || right.isEmpty()) return false;
        if (left.equals(right)) return true;
        JSONObject old, fresh;
        if (!a.has("season_title") && b.has("season_title")) {
            old = a;
            fresh = b;
        } else if (!b.has("season_title") && a.has("season_title")) {
            old = b;
            fresh = a;
        } else return false;
        if (!(fresh.opt("parent_series_title") instanceof String)
                || !(fresh.opt("season_title") instanceof String)
                || !MediaNames.normalized(fresh.optString("series_name"))
                        .equals(MediaNames.normalized(fresh.optString("parent_series_title"))))
            return false;
        try {
            return MediaNames.normalized(old.optString("series_name"))
                    .equals(MediaNames.normalized(
                            seriesTitle(fresh.getString("season_title"), fresh.optInt("season"))));
        } catch (Exception invalid) {
            return false;
        }
    }

    static JSONObject hydration(String html, String id) throws Exception {
        if (!validGti(id)) throw new IllegalArgumentException("Invalid Prime GTI");
        Matcher script =
                Pattern.compile(
                                "<script\\b[^>]*\\bid=[\"']dv-web-page-hydration-data[\"'][^>]*>(.*?)</script>",
                                Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                        .matcher(html);
        if (!script.find()) throw new IllegalArgumentException("Prime public metadata unavailable");
        JSONObject init = new JSONObject(script.group(1)).getJSONObject("init");
        if (!("/detail/" + id).equals(init.optString("path")))
            throw new IllegalArgumentException("Prime canonical title conflict");
        return init;
    }

    static JSONObject parsePublic(String html, String id) throws Exception {
        JSONObject init = hydration(html, id);
        JSONObject body = init.getJSONObject("preparations").getJSONObject("body"),
                atf = body.getJSONObject("atf").getJSONObject("state"),
                state = body.getJSONObject("btf").getJSONObject("state");
        String parent = state.getString("pageTitleId");
        if (!validGti(parent) || !parent.equals(atf.optString("pageTitleId")))
            throw new IllegalArgumentException("Prime season identity conflict");
        JSONObject self = state.getJSONObject("self").getJSONObject(id),
                head = atf.getJSONObject("self").getJSONObject(id),
                details = state.getJSONObject("detail").getJSONObject("detail"),
                ep = details.getJSONObject(id),
                season = details.getJSONObject(parent);
        int number = ep.optInt("episodeNumber"), seasonNumber = season.optInt("seasonNumber");
        double duration = ep.optDouble("duration");
        if (!id.equals(self.optString("gti"))
                || !id.equals(head.optString("gti"))
                || !"episode".equals(self.optString("titleType"))
                || !"episode".equals(ep.optString("titleType"))
                || !"season".equals(season.optString("titleType"))
                || number < 1
                || seasonNumber < 1
                || self.optInt("sequenceNumber") != number
                || head.optInt("sequenceNumber") != number
                || !Double.isFinite(duration)
                || duration <= 0)
            throw new IllegalArgumentException("Prime exact episode fields conflict");
        JSONArray ids = state.getJSONObject("episodeList").getJSONArray("cardTitleIds");
        int count = 0;
        for (int i = 0; i < ids.length(); i++) if (id.equals(ids.optString(i))) count++;
        if (count != 1)
            throw new IllegalArgumentException("Prime episode is not uniquely in this season");
        String title = ep.getString("title").trim(), seasonTitle = season.getString("title").trim();
        String series = seriesTitle(seasonTitle, seasonNumber), parentTitle = "";
        Object parentName = season.opt("parentTitle");
        if (parentName != null && parentName != JSONObject.NULL) {
            if (!(parentName instanceof String)
                    || ((String) parentName).trim().isEmpty()
                    || ((String) parentName).length() > 500
                    || !parent.equals(season.optString("gti")))
                throw new IllegalArgumentException("Prime published parent series unavailable");
            parentTitle = ((String) parentName).trim();
            series = parentTitle;
        }
        if (title.isEmpty()) throw new IllegalArgumentException("Prime series title unavailable");
        return new JSONObject()
                .put("gti", id)
                .put("season_gti", parent)
                .put("series_name", series)
                .put("season_title", seasonTitle)
                .put("parent_series_title", parentTitle.isEmpty() ? null : parentTitle)
                .put("season", seasonNumber)
                .put("episode", number)
                .put("episode_name", title)
                .put("duration", duration)
                .put("release_date", PrimeEpisodeMatch.releaseDate(ep.optString("releaseDate")))
                .put("season_release_year", season.optInt("releaseYear"))
                .put("duration_source", "public_prime_catalog")
                .put(
                        "provenance",
                        "Exact GTI in Prime public hydration, canonical path, episode sequence and"
                                + " season membership");
    }

    static JSONObject publicTitle(String id) throws Exception {
        if (!validGti(id)) throw new IllegalArgumentException("Invalid Prime GTI");
        Http.Reply r =
                Http.call(
                        "https://www.primevideo.com/detail/" + id,
                        new JSONObject()
                                .put("User-Agent", "Mozilla/5.0")
                                .put("Accept-Language", "en-US,en;q=0.8"),
                        null,
                        3_000_000);
        if (r.code != 200) throw new IllegalStateException("Prime public catalog HTTP " + r.code);
        JSONObject init = hydration(r.body, id);
        String type =
                init.getJSONObject("preparations")
                        .getJSONObject("body")
                        .getJSONObject("atf")
                        .getJSONObject("state")
                        .getJSONObject("self")
                        .getJSONObject(id)
                        .optString("titleType");
        if ("movie".equals(type)) return PrimeMovieCatalog.parsePublic(r.body, id);
        if (!"episode".equals(type))
            throw new IllegalArgumentException("Unsupported Prime title type");
        return parsePublic(r.body, id);
    }

    JSONObject verify(JSONObject mapping) throws Exception {
        JSONObject p = gateway.title(mapping.getString("prime_gti"));
        if ("movie".equals(mapping.optString("media_type"))) {
            JSONObject original = mapping.optJSONObject("prime_original_metadata");
            if (original != null) {
                if (!PrimeMovieCatalog.boundOriginal(p, original))
                    throw new IllegalArgumentException(
                            "Prime original-version relationship changed");
                original = gateway.title(original.getString("gti"));
            }
            return PrimeMovieCatalog.verify(p, mapping, original);
        }
        if ("movie".equals(p.optString("media_type"))
                || p.getInt("season") != mapping.getInt("season")
                || p.getInt("episode") != mapping.getInt("episode")
                || !MediaNames.normalized(p.getString("series_name"))
                        .equals(MediaNames.normalized(mapping.getString("show")))
                || !MediaNames.normalized(p.getString("episode_name"))
                        .equals(MediaNames.normalized(mapping.getString("episode_name")))
                || Math.abs(p.getDouble("duration") - mapping.getDouble("duration")) > 1)
            throw new IllegalArgumentException("Prime saved identity conflict");
        return p;
    }

    static void enrich(JSONObject point, JSONObject mapping) throws Exception {
        double reported = point.optDouble("reported_duration", -1);
        if (reported > 0 && Math.abs(reported - mapping.getDouble("duration")) > 3)
            throw new IllegalArgumentException("Prime live and catalog runtimes disagree");
        if ("native_prime_exact_local_mediasession".equals(point.optString("source"))
                && (!Double.isFinite(point.optDouble("position"))
                        || point.optDouble("position") < 0
                        || point.optDouble("position") > mapping.getDouble("duration") + 3))
            throw new IllegalArgumentException("Prime local clock exceeds canonical runtime");
        point.put("title", mapping.getString("cast_title"))
                .put("duration", mapping.getDouble("duration"))
                .put("duration_source", "public_prime_catalog")
                .put("media_type", mapping.optString("media_type", "episode"));
    }

    JSONObject resolve(JSONObject point) throws Exception {
        String id = point.getString("prime_gti"), key = "prime:" + id;
        if (!validGti(id) || !key.equals(point.optString("provider_id")))
            throw new IllegalArgumentException("Prime local identity conflict");
        JSONObject cached = store.mapping(key);
        if (cached != null) {
            if (!id.equals(cached.optString("prime_gti")))
                throw new IllegalArgumentException("Prime cached GTI conflict");
            if ("movie".equals(cached.optString("media_type")))
                PrimeMovieCatalog.verify(cached.getJSONObject("prime_metadata"), cached);
            enrich(point, cached);
            return cached;
        }
        JSONObject saved = store.get(PendingCatalog.providerKey(id));
        JSONObject p =
                PendingCatalog.verified(saved)
                                && saved.getJSONObject("prime_metadata").has("season_title")
                        ? saved.getJSONObject("prime_metadata")
                        : gateway.title(id);
        if (!id.equals(p.optString("gti")))
            throw new IllegalArgumentException("Prime public GTI conflict");
        if ("movie".equals(p.optString("media_type")))
            return new PrimeMovieCatalog(store, gateway).resolve(point, p);
        JSONObject provider = PendingCatalog.provisional(p);
        store.put(PendingCatalog.providerKey(id), provider);
        p = provider.getJSONObject("prime_metadata");
        enrich(point, provider);
        String showTitle = p.getString("series_name"), title = p.getString("episode_name");
        int season = p.getInt("season"), number = p.getInt("episode");
        Http.Reply search =
                gateway.trakt(
                        "/search/show?query="
                                + URLEncoder.encode(showTitle, "UTF-8")
                                + "&fields=title&limit=100");
        if (search.code != 200)
            throw new IllegalStateException("Trakt Prime search HTTP " + search.code);
        JSONArray hits = new JSONArray(search.body);
        if (hits.length() >= 100)
            throw new IllegalArgumentException("Trakt Prime search truncated");
        // A storefront season release year is not the original series premiere year.
        ArrayList<JSONObject> candidates = EpisodeMatch.shows(hits, showTitle, 0),
                numberedShows = new ArrayList<>(),
                numberedEpisodes = new ArrayList<>(),
                exact = new ArrayList<>();
        JSONObject selected = null;
        String matchMethod = "";
        for (JSONObject show : candidates) {
            Http.Reply r =
                    gateway.trakt(
                            "/shows/"
                                    + show.getJSONObject("ids").getLong("trakt")
                                    + "/seasons/"
                                    + season
                                    + "/episodes/"
                                    + number
                                    + "?extended=full");
            if (r.code == 404) continue;
            if (r.code != 200)
                throw new IllegalStateException("Trakt Prime episode HTTP " + r.code);
            numberedShows.add(show);
            numberedEpisodes.add(r.object());
        }
        // A same-name series without this canonical episode cannot make it ambiguous.
        // Only 404 removes a candidate; failed reads above keep the whole lookup held.
        for (int i = 0; i < numberedEpisodes.size(); i++) {
            JSONObject ep = numberedEpisodes.get(i);
            String method = PrimeEpisodeMatch.method(p, ep, numberedEpisodes.size() == 1);
            if (!method.isEmpty()) {
                exact.add(ep);
                selected = numberedShows.get(i);
                matchMethod = method;
            }
        }
        if (exact.size() != 1) {
            store.review(
                    point, "Prime exact Trakt series/season/episode/title missing or ambiguous");
            return cachedPlayback(point);
        }
        JSONObject m =
                new JSONObject()
                        .put("provider", "prime")
                        .put("provider_id", key)
                        .put("prime_gti", id)
                        .put("show", selected.getString("title"))
                        .put("show_trakt_id", selected.getJSONObject("ids").getLong("trakt"))
                        .put("trakt_episode_id", exact.get(0).getJSONObject("ids").getLong("trakt"))
                        .put("season", season)
                        .put("episode", number)
                        .put("episode_name", title)
                        .put("trakt_episode_name", exact.get(0).optString("title"))
                        .put("episode_match_method", matchMethod)
                        .put("cast_title", "S" + season + " E" + number + " " + title)
                        .put("duration", p.getDouble("duration"))
                        .put("prime_metadata", p)
                        .put(
                                "provenance",
                                "Matching local Prime GTI, canonical numbered public episode and"
                                        + " unique Trakt match: "
                                        + matchMethod)
                        .put("resolved_at", Store.now());
        EpisodeMatch.annotate(store, m, exact.get(0), matchMethod);
        enrich(point, m);
        store.mapping(m);
        store.put(PendingCatalog.providerKey(id), null);
        store.event("identity_resolved", m);
        return m;
    }

    JSONObject cachedPlayback(JSONObject point) throws Exception {
        if (!"Prime Video".equals(point.optString("app"))
                || !("PLAYING".equals(point.optString("state"))
                        || "PAUSED".equals(point.optString("state")))
                || !CatalogBoundary.identity(point).equals(point.optString("provider_id")))
            return null;
        String id = point.optString("prime_gti");
        if (store.mapping("prime:" + id) != null) {
            try {
                return resolve(point);
            } catch (IllegalArgumentException conflict) {
                return null;
            }
        }
        JSONObject m = store.get(PendingCatalog.providerKey(id));
        if (!PendingCatalog.verified(m) || !id.equals(m.optString("prime_gti"))) return null;
        try {
            enrich(point, m);
        } catch (IllegalArgumentException conflict) {
            return null;
        }
        return m;
    }
}
