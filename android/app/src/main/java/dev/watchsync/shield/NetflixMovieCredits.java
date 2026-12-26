package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Corroborates a changed movie subtitle with first-party and canonical published credits. */
final class NetflixMovieCredits {
    static String base(String title) {
        return title.trim().replaceFirst("\\s+\\([^()]{1,160}\\)$", "").trim();
    }

    static String prefix(String title) {
        return base(title).split("\\s*[:：]\\s*|\\s+[-–—]\\s+", 2)[0].trim();
    }

    static boolean candidate(JSONObject meta, JSONObject movie) {
        String source = base(meta.optString("title")), target = base(movie.optString("title"));
        String stem = MediaNames.normalized(source), other = MediaNames.normalized(target);
        if (!stem.equals(other)) {
            stem = MediaNames.normalized(prefix(source));
            other = MediaNames.normalized(prefix(target));
        }
        JSONObject ids = movie.optJSONObject("ids");
        return NetflixSource.movieIdentity(meta)
                && stem.length() >= 4
                && stem.length() <= 120
                && stem.equals(other)
                && meta.optInt("year") == movie.optInt("year")
                && ids != null
                && ids.optLong("trakt") > 0;
    }

    static Set<String> names(JSONArray values, int limit) {
        Set<String> result = new HashSet<>();
        if (values == null || values.length() > limit) return result;
        for (int i = 0; i < values.length(); i++) {
            Object raw = values.opt(i);
            if (!(raw instanceof String) || ((String) raw).length() > 160) return new HashSet<>();
            String name = MediaNames.normalized((String) raw);
            if (name.isEmpty()) return new HashSet<>();
            result.add(name);
        }
        return result;
    }

    static JSONArray persons(JSONObject item, String field, int limit) throws Exception {
        JSONArray source = item.optJSONArray(field), values = new JSONArray();
        if (source == null || source.length() > limit) return values;
        for (int i = 0; i < source.length(); i++) {
            JSONObject person = source.optJSONObject(i);
            if (person == null || !"Person".equals(person.optString("@type")))
                throw new IllegalArgumentException("Netflix public credits changed");
            values.put(MovieMatch.text(person, "name"));
        }
        return new JSONArray(names(values, limit));
    }

    static boolean publicId(String value, long id) {
        try {
            URI uri = new URI(value);
            return id > 0
                    && "https".equals(uri.getScheme())
                    && "www.netflix.com".equals(uri.getHost())
                    && (uri.getPort() == -1 || uri.getPort() == 443)
                    && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null
                    && uri.getRawPath().matches("/(?:[a-z]{2}(?:-[a-z]{2})?/)?title/" + id);
        } catch (Exception invalid) {
            return false;
        }
    }

    static JSONObject parse(String html, long id) throws Exception {
        Matcher scripts = Pattern.compile(
                        "<script\\b[^>]*\\btype\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
                        Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                .matcher(html);
        JSONObject found = null;
        int count = 0;
        while (scripts.find()) {
            if (++count > 12 || scripts.group(1).length() > 32768)
                throw new IllegalArgumentException("Netflix public metadata exceeds bounds");
            JSONObject item = new JSONObject(scripts.group(1));
            if (!"Movie".equals(item.optString("@type")) || !publicId(item.optString("url"), id))
                continue;
            if (found != null) throw new IllegalArgumentException("Ambiguous Netflix public movie");
            JSONArray actors = persons(item, "actors", 40), directors = persons(item, "directors", 8);
            if (actors.length() < 3 || directors.length() == 0
                    || MovieMatch.text(item, "name").isEmpty())
                throw new IllegalArgumentException("Netflix public credits unavailable");
            found = new JSONObject().put("netflix_id", id).put("title", item.getString("name"))
                    .put("actors", actors).put("directors", directors);
        }
        if (found == null) throw new IllegalArgumentException("Netflix public movie unavailable");
        return found;
    }

    static JSONObject read(long id) throws Exception {
        if (id <= 0) throw new IllegalArgumentException("Invalid Netflix movie ID");
        Http.Reply reply = Http.call("https://www.netflix.com/title/" + id,
                new JSONObject().put("User-Agent", "Mozilla/5.0")
                        .put("Accept-Language", "en-US,en;q=0.8"), null, 3_000_000);
        if (reply.code != 200)
            throw new IllegalStateException("Netflix public movie HTTP " + reply.code);
        return parse(reply.body, id);
    }

    static JSONArray credits(JSONArray rows, boolean director) throws Exception {
        JSONArray names = new JSONArray();
        if (rows == null || rows.length() > 200) return names;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || director && !"Director".equals(row.optString("job"))) continue;
            JSONObject person = row.optJSONObject("person");
            if (person != null && person.optJSONObject("ids") != null
                    && person.getJSONObject("ids").optLong("trakt") > 0)
                names.put(MovieMatch.text(person, "name"));
        }
        return new JSONArray(names(names, 200));
    }

    static int common(JSONArray a, int cap, JSONArray b) {
        Set<String> shared = names(a, cap);
        shared.retainAll(names(b, 200));
        return shared.size();
    }

    static boolean matches(JSONObject meta, JSONObject movie, JSONObject proof) {
        return proof != null
                && "netflix_public_credits".equals(proof.optString("kind"))
                && candidate(meta, movie)
                && proof.optLong("netflix_id") == meta.optLong("netflix_id")
                && proof.optLong("trakt_id") == movie.optJSONObject("ids").optLong("trakt")
                && proof.optInt("year") == meta.optInt("year")
                && MovieMatch.name(proof.optString("source_title"), meta.optString("title"))
                && MovieMatch.name(proof.optString("target_title"), movie.optString("title"))
                && common(proof.optJSONArray("source_actors"), 40,
                        proof.optJSONArray("target_actors")) >= 3
                && common(proof.optJSONArray("source_directors"), 8,
                        proof.optJSONArray("target_directors")) >= 1;
    }

    static JSONObject evidence(JSONObject meta, JSONObject movie, JSONObject published,
            JSONObject people) throws Exception {
        if (published == null || published.optLong("netflix_id") != meta.optLong("netflix_id"))
            return null;
        JSONObject crew = people.optJSONObject("crew");
        JSONObject proof = new JSONObject().put("kind", "netflix_public_credits")
                .put("netflix_id", published.optLong("netflix_id"))
                .put("trakt_id", movie.getJSONObject("ids").optLong("trakt"))
                .put("year", meta.optInt("year"))
                .put("source_title", published.optString("title"))
                .put("target_title", movie.optString("title"))
                .put("source_actors", published.optJSONArray("actors"))
                .put("source_directors", published.optJSONArray("directors"))
                .put("target_actors", credits(people.optJSONArray("cast"), false))
                .put("target_directors", credits(
                        crew == null ? null : crew.optJSONArray("directing"), true));
        return matches(meta, movie, proof) ? proof : null;
    }
}
