package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;

/** Explicit public Movie classification; never guess a movie from missing episode numbers. */
final class PrimeMovieCatalog {
    final Store store;
    final PrimeCatalog.Gateway gateway;

    PrimeMovieCatalog(Store store, PrimeCatalog.Gateway gateway) {
        this.store = store;
        this.gateway = gateway;
    }

    static JSONObject parsePublic(String html, String id) throws Exception {
        JSONObject init = PrimeCatalog.hydration(html, id),
                body = init.getJSONObject("preparations").getJSONObject("body"),
                atf = body.getJSONObject("atf").getJSONObject("state"),
                btf = body.getJSONObject("btf").getJSONObject("state");
        JSONObject self = atf.getJSONObject("self").getJSONObject(id),
                movie = btf.getJSONObject("detail").getJSONObject("detail").getJSONObject(id);
        String title = movie.optString("title").trim();
        int year = movie.optInt("releaseYear");
        double duration = movie.optDouble("duration");
        if (!id.equals(atf.optString("pageTitleId"))
                || !id.equals(btf.optString("pageTitleId"))
                || !id.equals(self.optString("gti"))
                || !"movie".equals(self.optString("titleType"))
                || !"movie".equals(movie.optString("titleType"))
                || !"Movie".equals(movie.optString("entityType"))
                || movie.optBoolean("isAd")
                || title.isEmpty()
                || year < 1888
                || year > 2100
                || !Double.isFinite(duration)
                || duration <= 0
                || duration > 86400)
            throw new IllegalArgumentException("Prime exact movie fields conflict");
        JSONObject result =
                new JSONObject()
                        .put("media_type", "movie")
                        .put("gti", id)
                        .put("title", title)
                        .put("year", year)
                        .put("duration", duration)
                        .put("duration_source", "public_prime_catalog")
                        .put(
                                "provenance",
                                "Canonical exact GTI and explicit Movie type in Prime public hydration");
        result.put("original_versions", originalVersions(btf, id, year));
        if (movie.optJSONArray("audioTracks") != null)
            result.put("audio_tracks", movie.getJSONArray("audioTracks"));
        if (movie.optJSONArray("subtitles") != null)
            result.put("subtitles", movie.getJSONArray("subtitles"));
        return result;
    }

    /** Only the current GTI's explicit variant carousel establishes an edition relationship. */
    static JSONArray originalVersions(JSONObject state, String owner, int year) throws Exception {
        JSONArray empty = new JSONArray();
        JSONObject containers = state.optJSONObject("containers");
        JSONArray groups = containers == null ? null : containers.optJSONArray(owner);
        if (groups == null || groups.length() > 32) return empty;
        java.util.LinkedHashMap<String, JSONObject> found = new java.util.LinkedHashMap<>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group == null || !"VariantCarousel".equals(group.optString("containerType")))
                continue;
            JSONArray cards = group.optJSONArray("entities");
            if (cards == null || cards.length() > 16) return empty;
            for (int j = 0; j < cards.length(); j++) {
                JSONObject card = cards.optJSONObject(j);
                if (card == null) continue;
                JSONArray messages = card.optJSONArray("variantMessages");
                boolean original = false;
                if (messages != null && messages.length() <= 8)
                    for (int k = 0; k < messages.length(); k++)
                        original |=
                                "Original version".equalsIgnoreCase(messages.optString(k).trim());
                if (!original) continue;
                String id = MovieMatch.text(card, "titleID"),
                        title = MovieMatch.text(card, "title"),
                        release = String.valueOf(card.opt("releaseYear"));
                if (!PrimeCatalog.validGti(id)
                        || owner.equals(id)
                        || !"Movie".equals(card.optString("entityType"))
                        || title.isEmpty()
                        || !release.matches("[0-9]{4}")
                        || Integer.parseInt(release) != year) return empty;
                JSONObject previous = found.get(id);
                if (previous != null && !MovieMatch.name(title, previous.getString("title")))
                    return empty;
                found.put(
                        id,
                        new JSONObject()
                                .put("gti", id)
                                .put("title", title)
                                .put("year", year)
                                .put("relation", "original_version"));
                if (found.size() > 3) return empty;
            }
        }
        return new JSONArray(new java.util.ArrayList<>(found.values()));
    }

    /** Multiple offers may share one original title; competing original titles remain unresolved. */
    static JSONObject originalLink(JSONObject metadata, String expected) throws Exception {
        if (!"movie".equals(metadata.optString("media_type"))
                || !PrimeCatalog.validGti(metadata.optString("gti"))) return null;
        JSONArray versions = metadata.optJSONArray("original_versions");
        if (versions == null || versions.length() == 0 || versions.length() > 3) return null;
        JSONObject selected = null;
        String name = "";
        for (int i = 0; i < versions.length(); i++) {
            JSONObject v = versions.optJSONObject(i);
            if (v == null
                    || !PrimeCatalog.validGti(v.optString("gti"))
                    || v.optString("gti").equals(metadata.optString("gti"))
                    || !"original_version".equals(v.optString("relation"))
                    || v.optInt("year") != metadata.optInt("year")
                    || MovieMatch.text(v, "title").isEmpty()) return null;
            String key = MediaNames.normalized(v.getString("title"));
            if (!name.isEmpty() && !name.equals(key)) return null;
            name = key;
            if (expected == null && selected == null || v.getString("gti").equals(expected))
                selected = v;
        }
        return selected;
    }

    static boolean boundOriginal(JSONObject metadata, JSONObject original) throws Exception {
        if (original == null
                || !"movie".equals(original.optString("media_type"))
                || !Double.isFinite(original.optDouble("duration"))
                || original.optDouble("duration") <= 0
                || original.optDouble("duration") > 86400) return false;
        JSONObject link = originalLink(metadata, original.optString("gti"));
        return link != null
                && original.optInt("year") == metadata.optInt("year")
                && MovieMatch.name(link.getString("title"), MovieMatch.text(original, "title"));
    }

    static JSONObject verify(JSONObject metadata, JSONObject mapping) throws Exception {
        return verify(metadata, mapping, mapping.optJSONObject("prime_original_metadata"));
    }

    static JSONObject verify(JSONObject metadata, JSONObject mapping, JSONObject original)
            throws Exception {
        String id = metadata.optString("gti");
        double duration = metadata.optDouble("duration");
        if (!"movie".equals(metadata.optString("media_type"))
                || !PrimeCatalog.validGti(id)
                || !id.equals(mapping.optString("prime_gti"))
                || !("prime:" + id).equals(mapping.optString("provider_id"))
                || !"movie".equals(mapping.optString("media_type"))
                || !Double.isFinite(duration)
                || duration <= 0
                || !Double.isFinite(mapping.optDouble("duration"))
                || Math.abs(duration - mapping.optDouble("duration")) > 1
                || !MovieMatch.name(metadata.optString("title"), mapping.optString("cast_title"))
                || metadata.optInt("year") != mapping.optInt("year"))
            throw new IllegalArgumentException("Prime saved movie conflict");
        JSONObject identity = metadata, saved = mapping.optJSONObject("prime_original_metadata");
        if (saved != null) {
            if (!boundOriginal(metadata, original)
                    || !saved.optString("gti").equals(original.optString("gti"))
                    || saved.optInt("year") != original.optInt("year")
                    || !MovieMatch.name(saved.optString("title"), original.optString("title")))
                throw new IllegalArgumentException(
                        "Prime saved original-version relationship conflict");
            identity = original;
        }
        if (!MovieMatch.mappingMatches(identity, mapping)
                || !"movie".equals(MediaTarget.mapping(mapping).type))
            throw new IllegalArgumentException("Prime saved Trakt movie conflict");
        return metadata;
    }

    JSONArray search(JSONObject metadata) throws Exception {
        Http.Reply reply =
                gateway.trakt(
                        "/search/movie?query="
                                + URLEncoder.encode(metadata.getString("title"), "UTF-8")
                                + "&years="
                                + metadata.getInt("year")
                                + "&limit=100");
        if (reply.code != 200)
            throw new IllegalStateException("Trakt movie search HTTP " + reply.code);
        JSONArray hits = new JSONArray(reply.body);
        if (hits.length() >= 100) throw new IllegalArgumentException("Movie search truncated");
        JSONArray exact = new JSONArray();
        for (int i = 0; i < hits.length(); i++) {
            JSONObject movie = hits.getJSONObject(i).optJSONObject("movie");
            if (movie != null && MovieMatch.matches(metadata, movie)) exact.put(movie);
        }
        return exact;
    }

    JSONObject resolve(JSONObject point, JSONObject metadata) throws Exception {
        String id = metadata.getString("gti"), title = metadata.getString("title");
        if (!"movie".equals(metadata.optString("media_type"))
                || !PrimeCatalog.validGti(id)
                || !id.equals(point.optString("prime_gti"))
                || !("prime:" + id).equals(point.optString("provider_id")))
            throw new IllegalArgumentException("Prime movie local identity conflict");
        JSONObject identity = metadata, original = null;
        JSONArray hits = search(metadata);
        if (hits.length() == 0) {
            JSONObject link = originalLink(metadata, null);
            if (link != null) {
                original = gateway.title(link.getString("gti"));
                if (!boundOriginal(metadata, original))
                    throw new IllegalArgumentException("Prime original-version catalog conflict");
                original = new JSONObject(original.toString());
                original.remove("original_versions");
                identity = original;
                hits = search(identity);
            }
        }
        if (hits.length() != 1) {
            store.review(
                    point,
                    "Prime exact or published original-version Trakt movie missing or ambiguous");
            return null;
        }
        JSONObject selected = hits.getJSONObject(0);
        long trakt = selected.getJSONObject("ids").getLong("trakt");
        Http.Reply full = gateway.trakt("/movies/" + trakt + "?extended=full");
        if (full.code != 200
                || !MovieMatch.matches(identity, full.object())
                || full.object().getJSONObject("ids").getLong("trakt") != trakt)
            throw new IllegalArgumentException("Trakt movie detail identity conflict");
        JSONObject movie = full.object(),
                mapping =
                        new JSONObject()
                                .put("provider", "prime")
                                .put("media_type", "movie")
                                .put("provider_id", "prime:" + id)
                                .put("prime_gti", id)
                                .put("title", movie.getString("title"))
                                .put("year", movie.getInt("year"))
                                .put("trakt_movie_id", trakt)
                                .put("movie_ids", movie.getJSONObject("ids"))
                                .put(
                                        "movie_match_method",
                                        (original == null ? "" : "prime_original_version_")
                                                + MovieMatch.method(identity, movie))
                                .put("cast_title", title)
                                .put("duration", metadata.getDouble("duration"))
                                .put("prime_metadata", metadata)
                                .put(
                                        "provenance",
                                        "Matching local Prime GTI, explicit public Movie and unique Trakt name/year; original-edition fallback requires the same GTI's published VariantCarousel and a verified original Movie page")
                                .put("resolved_at", Store.now());
        if (original != null) mapping.put("prime_original_metadata", original);
        verify(metadata, mapping);
        PrimeCatalog.enrich(point, mapping);
        store.mapping(mapping);
        double seconds = movie.optDouble("runtime", 0) * 60;
        if (Double.isFinite(seconds) && seconds > 0 && seconds <= 86400)
            store.put(
                    "trakt_runtime:movie:" + trakt,
                    new JSONObject().put("at", Store.now()).put("seconds", seconds));
        store.event("identity_resolved", mapping);
        return mapping;
    }
}
