package dev.watchsync.netflix;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** No real account or network calls; exercises permission boundaries and metadata ambiguity. */
public final class AccountClientTests extends Instrumentation {
    interface Test {
        void run() throws Exception;
    }

    int passed, failed;
    StringBuilder errors = new StringBuilder();

    public void onCreate(Bundle b) {
        super.onCreate(b);
        start();
    }

    void test(String name, Test run) {
        try {
            run.run();
            passed++;
        } catch (Throwable e) {
            failed++;
            errors.append(name).append(": ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    static JSONObject seasonVideo() throws Exception {
        JSONArray previous = new JSONArray();
        for (int n = 1; n <= 6; n++)
            previous.put(
                    new JSONObject()
                            .put("id", n + 6)
                            .put("seq", n)
                            .put("title", "Episode " + n)
                            .put("runtime", 2700));
        return new JSONObject()
                .put("id", 100)
                .put("type", "show")
                .put("title", "Synthetic Series")
                .put(
                        "seasons",
                        new JSONArray()
                                .put(new JSONObject().put("seq", 1).put("episodes", previous))
                                .put(
                                        new JSONObject()
                                                .put("seq", 2)
                                                .put(
                                                        "episodes",
                                                        new JSONArray()
                                                                .put(
                                                                        new JSONObject()
                                                                                .put("id", 13)
                                                                                .put("seq", 1)
                                                                                .put(
                                                                                        "title",
                                                                                        "New season")
                                                                                .put(
                                                                                        "runtime",
                                                                                        2700)
                                                                                .put(
                                                                                        "bookmark",
                                                                                        new JSONObject()
                                                                                                .put(
                                                                                                        "offset",
                                                                                                        60))))));
    }

    public void onStart() {
        test(
                "Canonical season metadata links the next premiere to the prior finale",
                () -> {
                    JSONObject x =
                            AccountClient.identify(
                                    new JSONObject().put("movieID", 13), seasonVideo());
                    check(
                            x.optBoolean("metadata_exact_episode_id")
                                    && x.optLong("metadata_series_id") == 100
                                    && x.optLong("metadata_previous_episode_id") == 12);
                    JSONObject previous = AccountClient.knownCandidate(seasonVideo(), 12);
                    check(previous != null && previous.optLong("metadata_series_id") == 100);
                });
        test(
                "Canonical same-season predecessor uses complete numbering without relying on array"
                        + " order",
                () -> {
                    JSONObject video = seasonVideo();
                    JSONObject x =
                            AccountClient.identify(new JSONObject().put("movieID", 12), video);
                    check(x.optLong("metadata_previous_episode_id") == 11);
                    JSONArray episodes =
                            video.getJSONArray("seasons").getJSONObject(0).getJSONArray("episodes");
                    JSONObject first = episodes.getJSONObject(0), last = episodes.getJSONObject(5);
                    episodes.put(0, last).put(5, first);
                    x = AccountClient.identify(new JSONObject().put("movieID", 12), video);
                    check(x.optLong("metadata_previous_episode_id") == 11);
                    episodes.remove(2);
                    x = AccountClient.identify(new JSONObject().put("movieID", 12), video);
                    check(x.optLong("metadata_previous_episode_id") == 0);
                });
        test(
                "Season linkage rejects incomplete duplicate hidden and non-premiere metadata",
                () -> {
                    for (String invalid :
                            new String[] {
                                "no-previous", "gap", "duplicate-sequence", "duplicate-id",
                                "duplicate-season", "not-first", "hidden", "no-series"
                            }) {
                        JSONObject video = seasonVideo();
                        JSONArray seasons = video.getJSONArray("seasons");
                        JSONArray previous = seasons.getJSONObject(0).getJSONArray("episodes");
                        switch (invalid) {
                            case "no-previous":
                                seasons.remove(0);
                                break;
                            case "gap":
                                previous.remove(2);
                                break;
                            case "duplicate-sequence":
                                previous.getJSONObject(0).put("seq", 2);
                                break;
                            case "duplicate-id":
                                previous.getJSONObject(0).put("id", 12);
                                break;
                            case "duplicate-season":
                                seasons.put(new JSONObject(seasons.getJSONObject(0).toString()));
                                break;
                            case "not-first":
                                seasons.getJSONObject(1)
                                        .getJSONArray("episodes")
                                        .getJSONObject(0)
                                        .put("seq", 2);
                                break;
                            case "hidden":
                                video.put("hiddenEpisodeNumbers", true);
                                break;
                            case "no-series":
                                video.remove("id");
                                break;
                        }
                        JSONObject x =
                                AccountClient.identify(new JSONObject().put("movieID", 13), video);
                        check(x.optLong("metadata_previous_episode_id") == 0);
                    }
                });
        test(
                "Netflix account-read allowlist",
                () -> {
                    String history =
                            AccountClient.ORIGIN
                                    + "/api/aui/pathEvaluator/web/%5E2.0.0?method=call&callPath="
                                    + AccountClient.encode("[\"aui\",\"viewingActivity\",0,50]")
                                    + "&falcor_server=0.1.0";
                    check(
                            AccountClient.allowed(
                                    AccountClient.ORIGIN + AccountClient.VIEWED, "GET", null));
                    check(
                            AccountClient.allowed(
                                    history,
                                    "POST",
                                    "param=" + AccountClient.encode("{\"guid\":\"fixture\"}")));
                    check(
                            !AccountClient.allowed(
                                    history,
                                    "POST",
                                    "param=" + AccountClient.encode("{\"delete\":\"fixture\"}")));
                    check(
                            !AccountClient.allowed(
                                    history.replace("viewingActivity", "hideActivity"),
                                    "POST",
                                    "param=x"));
                    check(
                            !AccountClient.allowed(
                                    "https://api.trakt.tv/scrobble/start", "POST", "{}"));
                    check(
                            !AccountClient.allowed(
                                    AccountClient.ORIGIN + "/api/ratings", "POST", "{}"));
                });
        test(
                "Cookie and request destination boundaries",
                () -> {
                    check(
                            !AccountClient.allowed(
                                    "http://www.netflix.com/settings/viewed/", "GET", null));
                    check(
                            !AccountClient.allowed(
                                    "https://www.netflix.com.evil.example/settings/viewed/",
                                    "GET",
                                    null));
                    check(
                            !AccountClient.allowed(
                                    "https://www.netflix.com@evil.example/settings/viewed/",
                                    "GET",
                                    null));
                    check(
                            !AccountClient.allowed(
                                    "https://www.netflix.com:444/settings/viewed/", "GET", null));
                    check(
                            AccountClient.allowed(
                                    AccountClient.ORIGIN
                                            + "/nq/website/memberapi/release/metadata?languages=en-US&movieid=12",
                                    "GET",
                                    null));
                    check(
                            !AccountClient.allowed(
                                    AccountClient.ORIGIN
                                            + "/nq/website/memberapi/release/metadata?redirect=https://evil.example",
                                    "GET",
                                    null));
                });
        test(
                "Sign-in page host and scheme boundaries",
                () -> {
                    check(SignInActivity.netflix("https://www.netflix.com/login"));
                    check(!SignInActivity.netflix("https://www.netflix.com.evil.example/login"));
                    check(!SignInActivity.netflix("javascript:alert(1)"));
                    check(!SignInActivity.resource("file:///data/local/tmp/x"));
                    check(SignInActivity.resource("https://assets.nflxext.com/ui/a.js"));
                    check(!SignInActivity.resource("https://user@assets.nflxext.com/ui/a.js"));
                    check(!SignInActivity.resource("https://assets.nflxext.com:8443/ui/a.js"));
                    check(!SignInActivity.resource("https://nflxext.com.evil.example/a.js"));
                });
        test(
                "Escaped account-session fields and Unicode",
                () -> {
                    String html =
                            "{\"authURL\":\"fixture\\x3D\\x3D\",\"BUILD_IDENTIFIER\":\"release-a\",\"userInfo\":{\"data\":{\"name\":\"日本語プロフィール\",\"userGuid\":\"fixture-guid\"}}}";
                    JSONObject x = AccountClient.parseSession(html);
                    check(x.getString("authUrl").equals("fixture=="));
                    check(x.getString("profileName").equals("日本語プロフィール"));
                    check(x.getString("userGuid").equals("fixture-guid"));
                });
        test(
                "Exact episode-ID matching, not currentEpisode guess",
                () -> {
                    JSONObject item =
                            new JSONObject()
                                    .put("movieID", 12)
                                    .put("seriesTitle", "日本の番組")
                                    .put("episodeTitle", "第二話");
                    JSONObject ep =
                            new JSONObject()
                                    .put("id", 12)
                                    .put("seq", 2)
                                    .put("title", "第二話")
                                    .put("runtime", 100)
                                    .put("bookmark", new JSONObject().put("offset", 42));
                    JSONObject video =
                            new JSONObject()
                                    .put("type", "show")
                                    .put("title", "日本の番組")
                                    .put("currentEpisode", 99)
                                    .put(
                                            "seasons",
                                            new JSONArray()
                                                    .put(
                                                            new JSONObject()
                                                                    .put("seq", 1)
                                                                    .put(
                                                                            "episodes",
                                                                            new JSONArray()
                                                                                    .put(ep))));
                    JSONObject x = AccountClient.identify(item, video);
                    check(
                            x.getInt("episode") == 2
                                    && x.getInt("season") == 1
                                    && x.getDouble("account_progress_percent") == 42
                                    && !x.getBoolean("device_current_playback_verified"));
                });
        test(
                "Exact movie metadata supplies its own runtime and bookmark",
                () -> {
                    JSONObject video =
                            new JSONObject()
                                    .put("type", "movie")
                                    .put("id", 12)
                                    .put("title", "Test Movie")
                                    .put("year", 2026)
                                    .put("runtime", 7200)
                                    .put("bookmark", new JSONObject().put("offset", 180));
                    JSONObject x =
                            AccountClient.identify(
                                    new JSONObject()
                                            .put("movieID", 12)
                                            .put("date", 1000000)
                                            .put("bookmark", 10)
                                            .put("duration", 100),
                                    video);
                    check(
                            x.optBoolean("metadata_exact_movie_id")
                                    && !x.optBoolean("metadata_exact_episode_id")
                                    && "movie".equals(x.optString("content_type"))
                                    && x.getDouble("metadata_bookmark_raw") == 180
                                    && x.getDouble("metadata_duration_raw") == 7200
                                    && x.getDouble("account_progress_percent") == 2.5
                                    && !x.has("season")
                                    && !x.has("episode"));
                    check(
                            AccountClient.knownCandidate(video, 12) != null
                                    && AccountClient.knownCandidate(video, 13) == null);
                });
        test(
                "Movie metadata cannot use another ID or an unclassified extra",
                () -> {
                    for (String type : new String[] {"trailer", "episode", ""}) {
                        JSONObject x =
                                AccountClient.identify(
                                        new JSONObject().put("movieID", 12),
                                        new JSONObject().put("type", type).put("id", 12));
                        check(!x.optBoolean("metadata_exact_movie_id"));
                    }
                    JSONObject x =
                            AccountClient.identify(
                                    new JSONObject().put("movieID", 12),
                                    new JSONObject().put("type", "movie").put("id", 13));
                    check(!x.optBoolean("metadata_exact_movie_id"));
                });
        test(
                "Ambiguous episode IDs held",
                () -> {
                    JSONObject item = new JSONObject().put("movieID", 12),
                            ep = new JSONObject().put("id", 12).put("seq", 2),
                            video =
                                    new JSONObject()
                                            .put("type", "show")
                                            .put(
                                                    "seasons",
                                                    new JSONArray()
                                                            .put(
                                                                    new JSONObject()
                                                                            .put("seq", 1)
                                                                            .put(
                                                                                    "episodes",
                                                                                    new JSONArray()
                                                                                            .put(ep)
                                                                                            .put(
                                                                                                    ep))));
                    JSONObject x = AccountClient.identify(item, video);
                    check(
                            !x.has("season")
                                    && !x.has("episode")
                                    && !x.optBoolean("metadata_exact_episode_id"));
                });
        test(
                "Unknown completion remains unknown",
                () -> {
                    JSONObject x =
                            AccountClient.identify(new JSONObject().put("movieID", 12), null);
                    check(
                            !x.has("account_progress_percent")
                                    && !x.has("season")
                                    && !x.optBoolean("device_current_playback_verified"));
                });
        test(
                "Cookie updates reject unrelated domains",
                () -> {
                    String x =
                            AccountClient.mergeCookies(
                                    "NetflixId=fixture-old; nfvdid=fixture-device",
                                    java.util.Arrays.asList(
                                            "NetflixId=fixture-new; Domain=.netflix.com; Path=/;"
                                                    + " Secure",
                                            "evil=secret; Domain=evil.example; Path=/"));
                    check(
                            x.contains("NetflixId=fixture-new")
                                    && !x.contains("evil=")
                                    && x.contains("nfvdid=fixture-device"));
                });
        test(
                "Session encrypted at rest and readable after restart",
                () -> {
                    final File directory =
                            new File(getTargetContext().getFilesDir(), "session-test");
                    directory.mkdirs();
                    Context c =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return directory;
                                }
                            };
                    SessionStore s = new SessionStore(c);
                    s.save(new JSONObject().put("cookies", "NetflixId=test-secret-never-log"));
                    check(
                            !new String(
                                            Files.readAllBytes(s.sessionFile().toPath()),
                                            StandardCharsets.ISO_8859_1)
                                    .contains("test-secret-never-log"));
                    check(
                            new SessionStore(c)
                                    .load()
                                    .getString("cookies")
                                    .equals("NetflixId=test-secret-never-log"));
                    s.clear();
                    directory.delete();
                });
        test(
                "Embedded current activity decodes JavaScript spaces",
                () -> {
                    String html =
                            "{\"viewedItems\":[{\"movieID\":123,\"seriesTitle\":\"Japanese\\x20Show\",\"episodeTitle\":\"Episode\\x204\"}]}";
                    JSONArray a = AccountClient.embeddedActivity(html);
                    check(
                            a.getJSONObject(0).getString("seriesTitle").equals("Japanese Show")
                                    && a.getJSONObject(0)
                                            .getString("episodeTitle")
                                            .equals("Episode 4"));
                });
        test(
                "Known episode remains available after series currentEpisode advances",
                () -> {
                    JSONObject ep =
                            new JSONObject()
                                    .put("id", 12)
                                    .put("seq", 2)
                                    .put("title", "Episode 2")
                                    .put("runtime", 100)
                                    .put("bookmark", new JSONObject().put("offset", 94));
                    JSONObject meta =
                            new JSONObject()
                                    .put("type", "show")
                                    .put("title", "Fixture")
                                    .put("currentEpisode", 13)
                                    .put(
                                            "seasons",
                                            new JSONArray()
                                                    .put(
                                                            new JSONObject()
                                                                    .put("seq", 1)
                                                                    .put(
                                                                            "episodes",
                                                                            new JSONArray()
                                                                                    .put(ep))));
                    JSONObject c = AccountClient.knownCandidate(meta, 12);
                    check(
                            c != null
                                    && c.getLong("netflix_id") == 12
                                    && c.getDouble("metadata_bookmark_raw") == 94
                                    && c.getInt("episode") == 2);
                });
        test(
                "Known candidate cannot invent an episode outside fetched series metadata",
                () -> {
                    JSONObject meta =
                            new JSONObject().put("type", "show").put("seasons", new JSONArray());
                    check(
                            AccountClient.knownCandidate(meta, 999) == null
                                    && AccountClient.knownCandidate(null, 12) == null
                                    && AccountClient.knownCandidate(meta, 0) == null);
                });
        test(
                "Metadata bridge accepts numeric IDs only",
                () -> {
                    check(
                            AccountProvider.knownId("82182268") == 82182268L
                                    && AccountProvider.knownId(null) == 0
                                    && AccountProvider.knownId("-1") == 0
                                    && AccountProvider.knownId("https://example.invalid") == 0
                                    && AccountProvider.knownId("999999999999999999999999") == 0);
                });
        Bundle out = new Bundle();
        out.putInt("passed", passed);
        out.putInt("failed", failed);
        out.putString(
                "stream",
                "Netflix connector: " + passed + " passed, " + failed + " failed\n" + errors);
        finish(failed == 0 ? -1 : 0, out);
    }
}
