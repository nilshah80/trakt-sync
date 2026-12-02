package dev.watchsync.apple;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;

import org.json.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Synthetic parser/security tests only. Never contacts an account or changes TV playback. */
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

    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    void test(String name, Test body) {
        try {
            body.run();
            passed++;
        } catch (Throwable e) {
            failed++;
            errors.append(name).append(": ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    static JSONObject episode() throws Exception {
        return new JSONObject()
                .put("type", "Episode")
                .put("id", "umc.cmc.aaaaaaaaaaaa")
                .put("showTitle", "Fixture Show")
                .put("title", "Pilot")
                .put("seasonNumber", 1)
                .put("episodeNumber", 1)
                .put("timestamp", 1000)
                .put(
                        "playable",
                        new JSONObject()
                                .put("duration", 3577)
                                .put("progress", new JSONObject().put("position", 120)));
    }

    static JSONObject candidate(String id, double duration, String context, int number)
            throws Exception {
        return episode()
                .put("id", id)
                .put("context", context)
                .put("episodeNumber", number)
                .put("playable", new JSONObject().put("canonicalId", id).put("duration", duration));
    }

    static final String A = "umc.cmc.aaaaaaaaaaaa",
            B = "umc.cmc.bbbbbbbbbbbb",
            SHOW = "umc.cmc.cccccccccccc";

    static void remove(File p) {
        File[] children = p.listFiles();
        if (children != null) for (File c : children) remove(c);
        p.delete();
    }

    final class Rig implements AutoCloseable {
        final File dir;
        final SessionStore store;
        final AccountClient client;
        final ArrayList<String> calls = new ArrayList<>();
        JSONArray items = new JSONArray();
        HashMap<String, JSONObject> details = new HashMap<>(), flags = new HashMap<>();
        JSONObject numberedEpisodes;
        String failId = "";
        boolean authFailure;

        Rig() throws Exception {
            dir = new File(getTargetContext().getFilesDir(), "reader-fixture-" + UUID.randomUUID());
            dir.mkdirs();
            Context context =
                    new ContextWrapper(getTargetContext()) {
                        public File getFilesDir() {
                            return dir;
                        }
                    };
            store = new SessionStore(context);
            store.save(new JSONObject().put("cookies", "media-user-token=fixture"));
            add(A, "asset-first");
            client =
                    new AccountClient(
                            context,
                            (path, authenticated) -> {
                                String clean = path.split("\\?", 2)[0];
                                calls.add(clean);
                                if (clean.equals("/in"))
                                    return "eyJ"
                                            + String.join("", Collections.nCopies(12, "a"))
                                            + "."
                                            + String.join("", Collections.nCopies(20, "b"))
                                            + "."
                                            + String.join("", Collections.nCopies(20, "c"));
                                if (clean.equals(AccountClient.CONFIG))
                                    return new JSONObject()
                                            .put(
                                                    "data",
                                                    new JSONObject()
                                                            .put(
                                                                    "userProps",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "activeUser",
                                                                                    true))
                                                            .put(
                                                                    "applicationProps",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "requiredParamsMap",
                                                                                    new JSONObject()
                                                                                            .put(
                                                                                                    "Default",
                                                                                                    new JSONObject()))))
                                            .toString();
                                if (clean.equals(AccountClient.SHELF))
                                    return new JSONObject()
                                            .put(
                                                    "data",
                                                    new JSONObject()
                                                            .put(
                                                                    "shelf",
                                                                    new JSONObject()
                                                                            .put("items", items)))
                                            .toString();
                                if (clean.equals("/api/uts/v3/shows/" + SHOW + "/episodes"))
                                    return new JSONObject()
                                            .put("data", numberedEpisodes)
                                            .toString();
                                if (clean.startsWith("/api/uts/v3/episodes/")
                                        || clean.startsWith("/api/uts/v3/movies/"))
                                    return details.get(clean.substring(clean.lastIndexOf('/') + 1))
                                            .toString();
                                if (clean.endsWith("/personalized-flags")) {
                                    String id =
                                            clean.substring(
                                                    "/api/uts/v3/contents/".length(),
                                                    clean.indexOf("/personalized-flags"));
                                    if (id.equals(failId)) {
                                        if (authFailure)
                                            throw new IllegalStateException("sign_in_required");
                                        throw new java.io.IOException("synthetic network failure");
                                    }
                                    return flags.get(id).toString();
                                }
                                throw new AssertionError("Unexpected route");
                            });
        }

        void add(String id, String asset) throws Exception {
            JSONObject i = candidate(id, 3577, "Continue", 1).put("showTitle", "Fixture Show");
            i.getJSONObject("playable").put("externalId", asset);
            items.put(i);
            JSONObject content =
                    new JSONObject()
                            .put("id", id)
                            .put("showId", SHOW)
                            .put("type", "Episode")
                            .put("title", "Pilot")
                            .put("seasonNumber", 1)
                            .put("episodeNumber", 1);
            details.put(id, new JSONObject().put("data", new JSONObject().put("content", content)));
            JSONObject event =
                    new JSONObject()
                            .put("externalPlayableId", asset)
                            .put("contentMediaLengthInSeconds", 3577)
                            .put("mediaLengthInSeconds", 3727)
                            .put("playCursorInSeconds", 900)
                            .put("contentPlayCursorInSeconds", 854)
                            .put("occurredAt", System.currentTimeMillis() - 10000);
            flags.put(
                    id,
                    new JSONObject()
                            .put(
                                    "data",
                                    new JSONObject()
                                            .put(
                                                    "contentPersonalizedInfo",
                                                    new JSONObject().put("lastPlayEvent", event))));
        }

        JSONObject event(String id) throws Exception {
            return flags.get(id)
                    .getJSONObject("data")
                    .getJSONObject("contentPersonalizedInfo")
                    .getJSONObject("lastPlayEvent");
        }

        void successor() throws Exception {
            add(B, "asset-next");
            JSONObject next = items.getJSONObject(1);
            next.put("episodeNumber", 2);
            next.getJSONObject("playable").put("duration", 1800).put("type", "Vod");
            JSONObject detail = details.get(B).getJSONObject("data").getJSONObject("content");
            detail.put("episodeNumber", 2);
            event(B).put("contentMediaLengthInSeconds", 1800)
                    .put("mediaLengthInSeconds", 1800)
                    .put("playCursorInSeconds", 120)
                    .put("contentPlayCursorInSeconds", 120);
            JSONObject priorRow =
                    new JSONObject(
                            details.get(A)
                                    .getJSONObject("data")
                                    .getJSONObject("content")
                                    .toString());
            JSONObject nextRow = new JSONObject(detail.toString()).put("showTitle", "Fixture Show");
            numberedEpisodes =
                    new JSONObject()
                            .put("episodes", new JSONArray().put(priorRow).put(nextRow))
                            .put(
                                    "playables",
                                    new JSONObject()
                                            .put("next-asset", next.getJSONObject("playable")));
            items = new JSONArray().put(items.getJSONObject(0));
        }

        void directDetail() throws Exception {
            JSONObject data = details.get(A).getJSONObject("data");
            if ("Episode".equals(data.getJSONObject("content").optString("type")))
                data.getJSONObject("content").put("showTitle", "Fixture Show");
            JSONObject playable =
                    new JSONObject(items.getJSONObject(0).getJSONObject("playable").toString())
                            .put("type", "Vod");
            data.put("playables", new JSONObject().put("asset", playable));
            items = new JSONArray();
        }

        public void close() {
            store.clear();
            remove(dir);
        }
    }

    void movie(Rig r) throws Exception {
        JSONObject item = r.items.getJSONObject(0);
        item.put("type", "Movie").put("title", "Test Movie");
        for (String key : new String[] {"seasonNumber", "episodeNumber", "showTitle"})
            item.remove(key);
        JSONObject content = r.details.get(A).getJSONObject("data").getJSONObject("content");
        content.put("type", "Movie").put("title", "Test Movie").put("releaseDate", 1792108800000L);
        for (String key : new String[] {"showId", "seasonNumber", "episodeNumber"})
            content.remove(key);
    }

    public void onStart() {
        test(
                "HTTPS Date clock sample handles slow and fast device clocks",
                () -> {
                    check(
                            AccountClient.clockSample(1006, 0, 1000, 1002, 2) == 5.5
                                    && AccountClient.clockSample(1000, 0, 1005, 1007, 2) == -5.5);
                });
        test(
                "Clock calibration rejects cached slow stepped and unbounded samples",
                () -> {
                    check(
                            Double.isNaN(AccountClient.clockSample(1006, 1, 1000, 1002, 2))
                                    && Double.isNaN(
                                            AccountClient.clockSample(1006, -1, 1000, 1002, 2))
                                    && Double.isNaN(AccountClient.clockSample(0, 0, 1000, 1001, 1))
                                    && Double.isNaN(
                                            AccountClient.clockSample(1006, 0, 1000, 1003, 3))
                                    && Double.isNaN(
                                            AccountClient.clockSample(1006, 0, 1000, 1002, 1))
                                    && Double.isNaN(
                                            AccountClient.clockSample(1400, 0, 1000, 1001, 1)));
                });
        test(
                "Signed event timestamps normalize without altering the original response or asset"
                        + " proof",
                () -> {
                    try (Rig r = new Rig()) {
                        double at = System.currentTimeMillis() / 1000.0;
                        r.event(A).put("occurredAt", (at + 6) * 1000);
                        JSONObject f =
                                new JSONObject(r.flags.get(A).toString())
                                        .put(
                                                "_watchsync_clock",
                                                new JSONObject().put("offset", 6).put("at", at));
                        JSONObject m =
                                AccountClient.clockedEvent(
                                        AccountClient.identity(
                                                r.items.getJSONObject(0), r.details.get(A)),
                                        f,
                                        at);
                        check(
                                Math.abs(m.getDouble("engaged_at") - at) < .001
                                        && Math.abs(m.getDouble("source_event_at") - at - 6) < .001
                                        && m.getDouble("clock_offset") == 46
                                        && !m.has("expected_external_id")
                                        && r.event(A).getDouble("occurredAt") == (at + 6) * 1000);
                    }
                });
        test(
                "Server response bodies cannot inject a clock calibration",
                () -> {
                    try (Rig r = new Rig()) {
                        r.flags
                                .get(A)
                                .put(
                                        "_watchsync_clock",
                                        new JSONObject()
                                                .put("offset", 6)
                                                .put("at", System.currentTimeMillis() / 1000.0));
                        JSONObject m =
                                r.client
                                        .readTracking(null, 0, null, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(!m.has("event_time_basis") && !m.has("server_clock_offset_seconds"));
                    }
                });
        test(
                "Expired or excessive calibration falls back to strict uncorrected timestamps",
                () -> {
                    try (Rig r = new Rig()) {
                        double at = System.currentTimeMillis() / 1000.0;
                        JSONObject identity =
                                AccountClient.identity(r.items.getJSONObject(0), r.details.get(A));
                        for (JSONObject sample :
                                new JSONObject[] {
                                    new JSONObject().put("offset", 6).put("at", at - 31),
                                    new JSONObject().put("offset", 301).put("at", at)
                                }) {
                            JSONObject m =
                                    AccountClient.clockedEvent(
                                            identity,
                                            new JSONObject(r.flags.get(A).toString())
                                                    .put("_watchsync_clock", sample),
                                            at);
                            check(
                                    !m.has("event_time_basis")
                                            && m.getDouble("engaged_at")
                                                    == r.event(A).getDouble("occurredAt") / 1000);
                        }
                    }
                });
        test(
                "Calibrated zero start preserves unknown content position",
                () -> {
                    try (Rig r = new Rig()) {
                        double at = System.currentTimeMillis() / 1000.0;
                        r.event(A)
                                .put("occurredAt", (at + 6) * 1000)
                                .put("playCursorInSeconds", 0)
                                .remove("contentPlayCursorInSeconds");
                        JSONObject m =
                                AccountClient.clockedEvent(
                                        AccountClient.identity(
                                                r.items.getJSONObject(0), r.details.get(A)),
                                        new JSONObject(r.flags.get(A).toString())
                                                .put(
                                                        "_watchsync_clock",
                                                        new JSONObject()
                                                                .put("offset", 6)
                                                                .put("at", at)),
                                        at);
                        check(
                                m.optBoolean("content_cursor_pending")
                                        && !m.has("content_bookmark")
                                        && !m.has("clock_offset")
                                        && m.getDouble("bookmark") == 0);
                    }
                });
        test(
                "Movie reader acquires typed canonical identity without episode fields",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        JSONObject d = r.client.readTracking(null, 3700, null, null),
                                m = d.getJSONArray("native_metadata").getJSONObject(0);
                        check(
                                m.getString("movie_id").equals(A)
                                        && m.getString("media_type").equals("movie")
                                        && m.getInt("year") == 2026
                                        && !m.has("episode_id")
                                        && !m.has("season")
                                        && r.calls.contains("/api/uts/v3/movies/" + A));
                    }
                });
        test(
                "Movie progress uses signed content duration when shelf rounds one second",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.items.getJSONObject(0).getJSONObject("playable").put("duration", 3578);
                        check(
                                r.client
                                                .readTracking(null, 3700, null, null)
                                                .getJSONArray("native_metadata")
                                                .getJSONObject(0)
                                                .getDouble("duration")
                                        == 3577);
                    }
                });
        test(
                "Movie completed reset is explicit completion, not a zero-start guess",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .put("contentPlayCursorInSeconds", 0)
                                .put("isDone", true);
                        JSONObject m =
                                r.client
                                        .readTracking(null, 3700, null, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(
                                m.optBoolean("account_completed")
                                        && !m.optBoolean("content_cursor_pending")
                                        && m.getDouble("bookmark") == 0
                                        && m.getDouble("clock_offset") == 0);
                    }
                });
        test(
                "Movie reader known identity uses one signed event read",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.client.readTracking(null, 3700, null, null);
                        int n = r.calls.size();
                        check(
                                r.client
                                                        .readTracking(A, 3700, null, null)
                                                        .getJSONArray("native_metadata")
                                                        .length()
                                                == 1
                                        && r.calls.size() - n == 1);
                    }
                });
        test(
                "Movie candidate runtime range is discovery only and stays bounded",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        check(
                                AccountClient.candidates(r.items, null, 4000).length() == 1
                                        && AccountClient.candidates(r.items, null, 5000).length()
                                                == 0
                                        && AccountClient.candidates(r.items, null, 3500).length()
                                                == 0);
                    }
                });
        test(
                "Movie detail requires exact canonical ID type and shelf title",
                () -> {
                    for (int mode = 0; mode < 3; mode++)
                        try (Rig r = new Rig()) {
                            movie(r);
                            JSONObject c =
                                    r.details.get(A).getJSONObject("data").getJSONObject("content");
                            if (mode == 0) c.put("id", B);
                            if (mode == 1) c.put("type", "Episode");
                            if (mode == 2) c.put("title", "Other");
                            check(
                                    r.client
                                                    .readTracking(null, 3700, null, null)
                                                    .getString("phase")
                                                    .equals("read_failed")
                                            && !r.client.identities.containsKey(A));
                        }
                });
        test(
                "Movie metadata requires a valid published year",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.details
                                .get(A)
                                .getJSONObject("data")
                                .getJSONObject("content")
                                .remove("releaseDate");
                        check(
                                r.client
                                        .readTracking(null, 3700, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                    }
                });
        test(
                "Movie zero-start retains signed asset binding without guessed cursor",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .remove("contentPlayCursorInSeconds");
                        JSONObject m =
                                r.client
                                        .readTracking(null, 3700, null, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(
                                m.optBoolean("content_cursor_pending")
                                        && !m.has("clock_offset")
                                        && !m.has("expected_external_id")
                                        && !m.toString().contains("asset-first"));
                    }
                });
        test(
                "Movie signed asset mismatch remains rejected even at matching runtime",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.event(A).put("externalPlayableId", "other");
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                    }
                });
        test(
                "Movie cached metadata cannot switch media type",
                () -> {
                    try (Rig r = new Rig()) {
                        movie(r);
                        r.client.readTracking(null, 3700, null, null);
                        JSONObject saved = r.client.identities.get(A);
                        check(
                                !AccountClient.cachedAgrees(
                                        saved, r.items.getJSONObject(0).put("type", "Episode")));
                    }
                });
        test(
                "Movie allowlist supports canonical detail GET only",
                () -> {
                    check(
                            AccountClient.allowed(
                                            AccountClient.ORIGIN + "/api/uts/v3/movies/" + A, "GET")
                                    && !AccountClient.allowed(
                                            AccountClient.ORIGIN + "/api/uts/v3/movies/" + A,
                                            "POST")
                                    && !AccountClient.allowed(
                                            AccountClient.ORIGIN + "/api/uts/v3/movies/not-an-id",
                                            "GET"));
                });

        test(
                "Cold reader acquires metadata without a known item or controls",
                () -> {
                    try (Rig r = new Rig()) {
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getString("phase").equals("account_metadata")
                                        && d.getJSONArray("native_metadata").length() == 1
                                        && d.getJSONArray("native_metadata")
                                                .getJSONObject(0)
                                                .getString("episode_id")
                                                .equals(A)
                                        && r.calls.size() == 5);
                    }
                });
        test(
                "Verified known episode needs only one personalized read",
                () -> {
                    try (Rig r = new Rig()) {
                        r.client.readTracking(null, 3577, null, null);
                        int n = r.calls.size();
                        check(
                                r.client
                                                        .readTracking(A, 3577, null, null)
                                                        .getJSONArray("native_metadata")
                                                        .length()
                                                == 1
                                        && r.calls.size() - n == 1);
                    }
                });
        test(
                "Stale cached asset revalidates once without restarting the reader",
                () -> {
                    try (Rig r = new Rig()) {
                        r.client.readTracking(null, 3577, null, null);
                        r.items
                                .getJSONObject(0)
                                .getJSONObject("playable")
                                .put("externalId", "asset-new");
                        r.event(A).put("externalPlayableId", "asset-new");
                        int n = r.calls.size();
                        JSONObject d = r.client.readTracking(A, 3577, null, null);
                        check(
                                d.getString("phase").equals("account_metadata")
                                        && d.getJSONArray("native_metadata").length() == 1
                                        && d.getInt("cache_revalidations") == 1
                                        && r.calls.size() - n == 3
                                        && !d.toString().contains("asset-new"));
                    }
                });
        test(
                "Fresh shelf changes refresh cached metadata before validation",
                () -> {
                    try (Rig r = new Rig()) {
                        r.client.readTracking(null, 3577, null, null);
                        r.items
                                .getJSONObject(0)
                                .getJSONObject("playable")
                                .put("externalId", "asset-new");
                        r.event(A).put("externalPlayableId", "asset-new");
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getJSONArray("native_metadata").length() == 1
                                        && d.getInt("cache_revalidations") == 1);
                    }
                });
        test(
                "A failed first event cannot poison the identity cache",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A).put("externalPlayableId", "unbound");
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getString("phase").equals("read_failed")
                                        && !r.client.identities.containsKey(A));
                        r.event(A).put("externalPlayableId", "asset-first");
                        check(
                                r.client
                                                .readTracking(null, 3577, null, null)
                                                .getJSONArray("native_metadata")
                                                .length()
                                        == 1);
                    }
                });
        test(
                "One rejected candidate cannot discard another valid episode",
                () -> {
                    try (Rig r = new Rig()) {
                        r.add(B, "asset-second");
                        r.event(B).put("contentMediaLengthInSeconds", 3999);
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getString("phase").equals("account_metadata")
                                        && d.getJSONArray("native_metadata").length() == 1
                                        && d.getJSONArray("candidate_rejections").length() == 1
                                        && !r.client.identities.containsKey(B));
                    }
                });
        test(
                "Missing play events remain unverified and uncached",
                () -> {
                    try (Rig r = new Rig()) {
                        r.flags.put(
                                A,
                                new JSONObject()
                                        .put(
                                                "data",
                                                new JSONObject()
                                                        .put(
                                                                "contentPersonalizedInfo",
                                                                new JSONObject())));
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getJSONArray("native_metadata").length() == 0
                                        && !r.client.identities.containsKey(A));
                    }
                });
        test(
                "Identical duplicate shelf copies need no duplicate requests",
                () -> {
                    try (Rig r = new Rig()) {
                        r.items.put(new JSONObject(r.items.getJSONObject(0).toString()));
                        JSONObject d = r.client.readTracking(null, 3577, null, null);
                        check(
                                d.getJSONArray("native_metadata").length() == 1
                                        && r.calls.size() == 5);
                    }
                });
        test(
                "Expired authentication cannot become a successful partial batch",
                () -> {
                    try (Rig r = new Rig()) {
                        r.add(B, "asset-second");
                        r.failId = B;
                        r.authFailure = true;
                        boolean failed = false;
                        try {
                            r.client.readTracking(null, 3577, null, null);
                        } catch (IllegalStateException e) {
                            failed =
                                    AccountClient.failure(e, "event")
                                            .getString("phase")
                                            .equals("sign_in_required");
                        }
                        check(failed);
                    }
                });
        test(
                "Invalid cached parameters are cleared before the next read",
                () -> {
                    try (Rig r = new Rig()) {
                        r.client.readTracking(null, 3577, null, null);
                        r.client.parameters.put("unsupported", new JSONObject());
                        boolean failed = false;
                        try {
                            r.client.readTracking(A, 3577, null, null);
                        } catch (SecurityException e) {
                            failed = true;
                        }
                        check(
                                failed
                                        && r.client.parameters == null
                                        && r.client
                                                        .readTracking(A, 3577, null, null)
                                                        .getJSONArray("native_metadata")
                                                        .length()
                                                == 1);
                    }
                });
        test(
                "Metadata HTTP budget blocks an extra request before transport",
                () -> {
                    try (Rig r = new Rig()) {
                        r.client.readDeadline = android.os.SystemClock.elapsedRealtime() + 10000;
                        r.client.readRequests = 12;
                        boolean failed = false;
                        try {
                            r.client.get("/in", false);
                        } catch (java.io.IOException e) {
                            failed = true;
                        }
                        check(failed && r.calls.isEmpty());
                    }
                });
        test(
                "Reader diagnostics never echo an unknown exception message",
                () -> {
                    JSONObject d =
                            AccountClient.failure(
                                    new SecurityException(
                                            "cookie=private-secret"
                                                    + " https://example.invalid/signed-url"),
                                    "event");
                    check(
                            d.getString("failure_reason").equals("security_validation_failed")
                                    && !d.toString().contains("private-secret")
                                    && !d.toString().contains("signed-url"));
                });
        test(
                "Event failure diagnostics expose membership checks without asset IDs",
                () -> {
                    JSONObject
                            m =
                                    new JSONObject()
                                            .put("duration", 3577)
                                            .put("expected_external_id", "private-expected-asset"),
                            e =
                                    new JSONObject()
                                            .put("externalPlayableId", "private-actual-asset")
                                            .put("contentMediaLengthInSeconds", 3577)
                                            .put("mediaLengthInSeconds", 3727)
                                            .put("playCursorInSeconds", 900)
                                            .put("contentPlayCursorInSeconds", 854)
                                            .put("occurredAt", 1000000);
                    try {
                        AccountClient.event(
                                m,
                                new JSONObject()
                                        .put(
                                                "data",
                                                new JSONObject()
                                                        .put(
                                                                "contentPersonalizedInfo",
                                                                new JSONObject()
                                                                        .put("lastPlayEvent", e))),
                                1020);
                        throw new AssertionError();
                    } catch (AccountClient.ValidationFailure f) {
                        JSONObject d = AccountClient.failure(f, "event");
                        check(
                                d.getString("failure_reason").equals("event_asset_conflict")
                                        && !d.toString().contains("private-expected")
                                        && !d.toString().contains("private-actual")
                                        && !d.getJSONObject("validation")
                                                .getBoolean("asset_id_matches"));
                    }
                });
        test(
                "Recovery permits bounded faster reads without removing steady throttle",
                () -> {
                    check(
                            AccountProvider.refreshDue(100, 80, true)
                                    && !AccountProvider.refreshDue(100, 81, true)
                                    && !AccountProvider.refreshDue(100, 80, false)
                                    && AccountProvider.refreshDue(100, 45, false));
                });
        test(
                "Acquisition skips an older first shelf item with another runtime",
                () -> {
                    JSONArray items =
                            new JSONArray()
                                    .put(candidate("umc.cmc.aaaaaaaaaaaa", 3577, "Continue", 1))
                                    .put(candidate("umc.cmc.bbbbbbbbbbbb", 3141, "Continue", 2));
                    JSONArray found = AccountClient.candidates(items, null, 3141);
                    check(
                            found.length() == 1
                                    && found.getJSONObject(0)
                                            .getString("id")
                                            .equals("umc.cmc.bbbbbbbbbbbb"));
                });
        test(
                "Empty discovery diagnostics stay bounded and exclude private payload fields",
                () -> {
                    JSONArray items = new JSONArray();
                    for (int i = 0; i < 45; i++)
                        items.put(
                                candidate("umc.cmc.aaaaaaaaaaaa", 3577, "Continue", 1)
                                        .put("cookies", "private-cookie")
                                        .put("intent", "https://example.invalid/private-playback"));
                    JSONObject d = AccountClient.discoverySummary(items, null, 3141);
                    check(
                            d.getJSONArray("items").length() == 40
                                    && d.getInt("shelf_items") == 45
                                    && d.getDouble("expected_duration") == 3141
                                    && !d.toString().contains("private-cookie")
                                    && !d.toString().contains("private-playback"));
                });
        test(
                "New-season shelf discovery requires signed playback evidence, not a Continue"
                        + " label",
                () -> {
                    for (String label : new String[] {"NewSeason", "NextSeason", "NewEpisode"})
                        try (Rig r = new Rig()) {
                            r.items.getJSONObject(0).put("context", label);
                            check(
                                    r.client
                                                    .readTracking(null, 3577, null, null)
                                                    .getJSONArray("native_metadata")
                                                    .length()
                                            == 1);
                        }
                    try (Rig r = new Rig()) {
                        r.items.getJSONObject(0).put("context", "NewSeason");
                        r.flags.put(
                                A,
                                new JSONObject()
                                        .put(
                                                "data",
                                                new JSONObject()
                                                        .put(
                                                                "contentPersonalizedInfo",
                                                                new JSONObject())));
                        JSONObject result = r.client.readTracking(null, 3577, null, null);
                        check(
                                result.getJSONArray("native_metadata").length() == 0
                                        && result.getJSONObject("discovery")
                                                        .getInt("selected_candidates")
                                                == 1);
                    }
                    for (String label : new String[] {"Trailer", "Preview", "Recommendation"})
                        try (Rig r = new Rig()) {
                            r.items.getJSONObject(0).put("context", label);
                            check(
                                    r.client
                                                    .readTracking(null, 3577, null, null)
                                                    .getJSONArray("native_metadata")
                                                    .length()
                                            == 0);
                        }
                });
        test(
                "Known predecessor nominates a missing same-season successor without trusting the"
                        + " catalog clock",
                () -> {
                    try (Rig r = new Rig()) {
                        r.successor();
                        check(
                                r.client
                                                .readTracking(null, 1800, null, null)
                                                .getJSONArray("native_metadata")
                                                .length()
                                        == 0);
                        JSONObject row =
                                r.client
                                        .readTracking(null, 1800, A, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(
                                B.equals(row.getString("episode_id"))
                                        && row.getInt("episode") == 2
                                        && row.getDouble("duration") == 1800);
                        check(r.calls.contains("/api/uts/v3/shows/" + SHOW + "/episodes"));
                    }
                    try (Rig r = new Rig()) {
                        r.successor();
                        r.flags.put(
                                B,
                                new JSONObject()
                                        .put(
                                                "data",
                                                new JSONObject()
                                                        .put(
                                                                "contentPersonalizedInfo",
                                                                new JSONObject())));
                        check(
                                r.client
                                                .readTracking(null, 1800, A, null)
                                                .getJSONArray("native_metadata")
                                                .length()
                                        == 0);
                        check(!r.client.identities.containsKey(B));
                    }
                });
        test(
                "Known episode and movie can refresh after a reader restart with an empty shelf",
                () -> {
                    for (String type : new String[] {"episode", "movie"})
                        try (Rig r = new Rig()) {
                            if (type.equals("movie")) movie(r);
                            r.directDetail();
                            check(
                                    r.client
                                                    .readTracking(A, 3577, null, null)
                                                    .getJSONArray("native_metadata")
                                                    .length()
                                            == 0);
                            r.calls.clear();
                            JSONObject row =
                                    r.client
                                            .readTracking(A, 3577, null, type)
                                            .getJSONArray("native_metadata")
                                            .getJSONObject(0);
                            check(
                                    A.equals(AccountClient.contentId(row))
                                            && !r.calls.contains(AccountClient.SHELF));
                            int calls = r.calls.size();
                            r.client.readTracking(A, 3577, null, type);
                            check(r.calls.size() - calls == 1);
                            r.event(A).put("externalPlayableId", "replacement-asset");
                            r.details
                                    .get(A)
                                    .getJSONObject("data")
                                    .getJSONObject("playables")
                                    .getJSONObject("asset")
                                    .put("externalId", "replacement-asset");
                            check(
                                    r.client
                                                    .readTracking(A, 3577, null, type)
                                                    .getJSONArray("native_metadata")
                                                    .length()
                                            == 1);
                        }
                });
        test(
                "Direct known reads reject conflicting canonical type assets and missing events"
                    + " without poisoning cache",
                () -> {
                    for (String invalid :
                            new String[] {
                                "id", "type", "asset", "duplicate", "event_asset", "missing_event"
                            })
                        try (Rig r = new Rig()) {
                            r.directDetail();
                            JSONObject data = r.details.get(A).getJSONObject("data"),
                                    playable =
                                            data.getJSONObject("playables").getJSONObject("asset");
                            switch (invalid) {
                                case "id":
                                    data.getJSONObject("content").put("id", B);
                                    break;
                                case "type":
                                    data.getJSONObject("content").put("type", "Preview");
                                    break;
                                case "asset":
                                    playable.put("canonicalId", B);
                                    break;
                                case "duplicate":
                                    data.getJSONObject("playables")
                                            .put("other", new JSONObject(playable.toString()));
                                    break;
                                case "event_asset":
                                    r.event(A).put("externalPlayableId", "other-asset");
                                    break;
                                case "missing_event":
                                    r.flags.put(
                                            A,
                                            new JSONObject()
                                                    .put(
                                                            "data",
                                                            new JSONObject()
                                                                    .put(
                                                                            "contentPersonalizedInfo",
                                                                            new JSONObject())));
                                    break;
                            }
                            check(
                                    r.client
                                                    .readTracking(A, 3577, null, "episode")
                                                    .getJSONArray("native_metadata")
                                                    .length()
                                            == 0);
                            check(!r.client.identities.containsKey(A));
                        }
                });
        test(
                "Published successor remains discoverable when its predecessor leaves the shelf",
                () -> {
                    try (Rig r = new Rig()) {
                        r.successor();
                        JSONObject current = candidate(B, 1800, "Continue", 2);
                        current.getJSONObject("playable")
                                .put("externalId", "asset-next")
                                .put("type", "Vod");
                        r.items = new JSONArray().put(current);
                        JSONObject row =
                                r.client
                                        .readTracking(null, 1800, A, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(B.equals(row.getString("episode_id")));
                        check(!r.calls.contains("/api/uts/v3/shows/" + SHOW + "/episodes"));
                        check(
                                r.client
                                                .readTracking(A, 1800, A, null)
                                                .getJSONArray("native_metadata")
                                                .length()
                                        == 0);
                    }
                });
        test(
                "Numbered successors reject conflicting series numbers assets types and runtime",
                () -> {
                    for (String conflict :
                            new String[] {
                                "series",
                                "number",
                                "missing_prior",
                                "duplicate",
                                "asset",
                                "runtime",
                                "preview",
                                "season"
                            })
                        try (Rig r = new Rig()) {
                            r.successor();
                            JSONObject before =
                                    AccountClient.identity(
                                            r.items.getJSONObject(0), r.details.get(A));
                            JSONArray episodes = r.numberedEpisodes.getJSONArray("episodes");
                            JSONObject next = episodes.getJSONObject(1),
                                    playable =
                                            r.numberedEpisodes
                                                    .getJSONObject("playables")
                                                    .getJSONObject("next-asset");
                            switch (conflict) {
                                case "series":
                                    next.put("showId", B);
                                    break;
                                case "number":
                                    next.put("episodeNumber", 3);
                                    break;
                                case "missing_prior":
                                    episodes.remove(0);
                                    break;
                                case "duplicate":
                                    episodes.put(new JSONObject(next.toString()));
                                    break;
                                case "asset":
                                    playable.put("canonicalId", A);
                                    break;
                                case "runtime":
                                    playable.put("duration", 1805);
                                    break;
                                case "preview":
                                    next.put("type", "Preview");
                                    break;
                                case "season":
                                    next.put("seasonNumber", 2);
                                    break;
                            }
                            check(
                                    AccountClient.numberedSuccessor(
                                                    before, r.numberedEpisodes, 1800)
                                            == null);
                        }
                });
        test(
                "First episodes and NextEpisode pointers are eligible only as candidates",
                () -> {
                    JSONArray items =
                            new JSONArray()
                                    .put(candidate("umc.cmc.aaaaaaaaaaaa", 3577, "NextEpisode", 1));
                    check(AccountClient.candidates(items, null, 3577).length() == 1);
                    items.getJSONObject(0).put("episodeNumber", 0);
                    check(AccountClient.candidates(items, null, 3577).length() == 0);
                });
        test(
                "Acquisition returns all bounded runtime matches for independent clock checks",
                () -> {
                    JSONArray items =
                            new JSONArray()
                                    .put(candidate("umc.cmc.aaaaaaaaaaaa", 100, "Continue", 1))
                                    .put(
                                            candidate("umc.cmc.bbbbbbbbbbbb", 100, "Continue", 2)
                                                    .put("timestamp", 2000));
                    JSONArray found = AccountClient.candidates(items, null, 100);
                    check(
                            found.length() == 2
                                    && found.getJSONObject(0)
                                            .getString("id")
                                            .equals("umc.cmc.bbbbbbbbbbbb"));
                });
        test(
                "Acquisition merges identical shelf copies but rejects conflicting identity",
                () -> {
                    JSONObject a = candidate("umc.cmc.aaaaaaaaaaaa", 100, "Continue", 1);
                    check(
                            AccountClient.candidates(new JSONArray().put(a).put(a), null, 100)
                                            .length()
                                    == 1);
                    boolean duplicate = false, excessive = false;
                    try {
                        AccountClient.candidates(
                                new JSONArray()
                                        .put(a)
                                        .put(new JSONObject(a.toString()).put("episodeNumber", 2)),
                                null,
                                100);
                    } catch (SecurityException e) {
                        duplicate = true;
                    }
                    JSONArray many = new JSONArray();
                    for (char c = 'a'; c <= 'd'; c++)
                        many.put(
                                candidate(
                                        "umc.cmc."
                                                + String.join(
                                                        "",
                                                        java.util.Collections.nCopies(
                                                                12, String.valueOf(c))),
                                        100,
                                        "Continue",
                                        1));
                    try {
                        AccountClient.candidates(many, null, 100);
                    } catch (SecurityException e) {
                        excessive = true;
                    }
                    check(duplicate && excessive);
                });
        test(
                "Known ID cannot fall through to another show or a non-episode",
                () -> {
                    JSONObject a = candidate("umc.cmc.aaaaaaaaaaaa", 100, "Continue", 1),
                            b = candidate("umc.cmc.bbbbbbbbbbbb", 100, "Continue", 1);
                    check(
                            AccountClient.candidates(
                                                    new JSONArray().put(a).put(b),
                                                    "umc.cmc.bbbbbbbbbbbb",
                                                    100)
                                            .length()
                                    == 1);
                    a.put("type", "Movie");
                    check(
                            AccountClient.candidates(new JSONArray().put(a), null, 100).length()
                                    == 0);
                });
        test(
                "Reader duration hints reject non-finite and unbounded values",
                () -> {
                    Bundle b = new Bundle();
                    b.putDouble("expected_duration", 3141);
                    check(AccountProvider.expectedDuration(b) == 3141);
                    boolean bad = false;
                    try {
                        b.putDouble("expected_duration", Double.NaN);
                        AccountProvider.expectedDuration(b);
                    } catch (IllegalArgumentException e) {
                        bad = true;
                    }
                    check(bad && AccountProvider.expectedDuration(null) == 0);
                });
        test(
                "Fresh account storage permits its first read and rate limits repeats",
                () -> {
                    check(
                            AccountProvider.refreshDue(100, Double.NaN)
                                    && AccountProvider.refreshDue(100, 0)
                                    && !AccountProvider.refreshDue(100, 90)
                                    && AccountProvider.refreshDue(100, 101));
                });
        test(
                "An in-flight read cannot restore a forgotten or replaced session",
                () -> {
                    final File dir = new File(getTargetContext().getFilesDir(), "rotation-test");
                    dir.mkdirs();
                    Context context =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return dir;
                                }
                            };
                    SessionStore s = new SessionStore(context);
                    try {
                        s.save(new JSONObject().put("cookies", "media-user-token=first"));
                        s.rotateCookies("media-user-token=first", "media-user-token=second");
                        check(s.load().getString("cookies").equals("media-user-token=second"));
                        s.clear();
                        boolean refused = false;
                        try {
                            s.rotateCookies("media-user-token=second", "media-user-token=stale");
                        } catch (InterruptedException e) {
                            refused = true;
                        }
                        check(refused && !s.sessionFile().exists());
                        s.save(new JSONObject().put("cookies", "media-user-token=relinked"));
                        refused = false;
                        try {
                            s.rotateCookies("media-user-token=second", "media-user-token=stale");
                        } catch (InterruptedException e) {
                            refused = true;
                        }
                        check(
                                refused
                                        && s.load()
                                                .getString("cookies")
                                                .equals("media-user-token=relinked"));
                    } finally {
                        s.clear();
                        dir.delete();
                    }
                });
        test(
                "Canonical account identity requires exact IDs and regular numbering",
                () -> {
                    JSONObject item =
                            episode()
                                    .put(
                                            "playable",
                                            new JSONObject()
                                                    .put("canonicalId", "umc.cmc.aaaaaaaaaaaa")
                                                    .put("duration", 3577)
                                                    .put("externalId", "fixture-asset"));
                    JSONObject content =
                            new JSONObject()
                                    .put("id", "umc.cmc.aaaaaaaaaaaa")
                                    .put("showId", "umc.cmc.bbbbbbbbbbbb")
                                    .put("type", "Episode")
                                    .put("title", "Pilot")
                                    .put("seasonNumber", 1)
                                    .put("episodeNumber", 1);
                    JSONObject d =
                            new JSONObject().put("data", new JSONObject().put("content", content));
                    JSONObject m = AccountClient.identity(item, d);
                    check(m.getString("series_id").equals("umc.cmc.bbbbbbbbbbbb"));
                    content.put("episodeNumber", 2);
                    boolean failed = false;
                    try {
                        AccountClient.identity(item, d);
                    } catch (SecurityException e) {
                        failed = true;
                    }
                    check(failed);
                });
        test(
                "Account event binds public asset and strips internal lookup material",
                () -> {
                    JSONObject m =
                            new JSONObject()
                                    .put("duration", 3577)
                                    .put("expected_external_id", "fixture-asset");
                    JSONObject e =
                            new JSONObject()
                                    .put("externalPlayableId", "fixture-asset")
                                    .put("contentMediaLengthInSeconds", 3577)
                                    .put("mediaLengthInSeconds", 3727)
                                    .put("playCursorInSeconds", 900)
                                    .put("contentPlayCursorInSeconds", 854)
                                    .put("occurredAt", 1000000);
                    JSONObject response =
                            new JSONObject()
                                    .put(
                                            "data",
                                            new JSONObject()
                                                    .put(
                                                            "contentPersonalizedInfo",
                                                            new JSONObject()
                                                                    .put("lastPlayEvent", e)));
                    JSONObject p = AccountClient.event(m, response, 1020);
                    check(
                            p.getDouble("clock_offset") == 46
                                    && p.getBoolean("account_event_bound")
                                    && !p.has("expected_external_id"));
                    e.put("externalPlayableId", "different");
                    boolean failed = false;
                    try {
                        AccountClient.event(m, response, 1020);
                    } catch (SecurityException ex) {
                        failed = true;
                    }
                    check(failed);
                });
        test(
                "Zero start retains bound identity without inventing a content cursor",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .remove("contentPlayCursorInSeconds");
                        JSONObject d = r.client.readTracking(null, 3577, null, null),
                                m = d.getJSONArray("native_metadata").getJSONObject(0);
                        check(
                                d.getString("phase").equals("account_metadata")
                                        && m.getBoolean("content_cursor_pending")
                                        && !m.has("clock_offset")
                                        && !m.has("content_bookmark")
                                        && !m.toString().contains("asset-first"));
                    }
                });
        test(
                "Explicit zero before promos is pending rather than an exact offset",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .put("contentPlayCursorInSeconds", 0);
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0)
                                        .getBoolean("content_cursor_pending"));
                    }
                });
        test(
                "Pending zero identity uses one known read and upgrades to a precise cursor",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .remove("contentPlayCursorInSeconds");
                        r.client.readTracking(null, 3577, null, null);
                        int n = r.calls.size();
                        r.client.readTracking(A, 3577, null, null);
                        check(r.calls.size() - n == 1);
                        r.event(A)
                                .put("playCursorInSeconds", 900)
                                .put("contentPlayCursorInSeconds", 854);
                        JSONObject m =
                                r.client
                                        .readTracking(A, 3577, null, null)
                                        .getJSONArray("native_metadata")
                                        .getJSONObject(0);
                        check(
                                !m.optBoolean("content_cursor_pending")
                                        && m.getDouble("clock_offset") == 46);
                    }
                });
        test(
                "Nonzero missing or malformed content cursors remain rejected",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A).remove("contentPlayCursorInSeconds");
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .put("contentPlayCursorInSeconds", "bad");
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                    }
                });
        test(
                "Invalid asset and future zero-start events still fail closed",
                () -> {
                    try (Rig r = new Rig()) {
                        r.event(A)
                                .put("playCursorInSeconds", 0)
                                .remove("contentPlayCursorInSeconds");
                        r.event(A).put("externalPlayableId", "different");
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                        r.event(A)
                                .put("externalPlayableId", "asset-first")
                                .put("occurredAt", System.currentTimeMillis() + 30000);
                        check(
                                r.client
                                        .readTracking(null, 3577, null, null)
                                        .getString("phase")
                                        .equals("read_failed"));
                    }
                });
        test(
                "Future or mismatched-duration account events fail closed",
                () -> {
                    JSONObject
                            m =
                                    new JSONObject()
                                            .put("duration", 3577)
                                            .put("expected_external_id", "fixture-asset"),
                            e =
                                    new JSONObject()
                                            .put("externalPlayableId", "fixture-asset")
                                            .put("contentMediaLengthInSeconds", 3590)
                                            .put("mediaLengthInSeconds", 3727)
                                            .put("playCursorInSeconds", 900)
                                            .put("contentPlayCursorInSeconds", 854)
                                            .put("occurredAt", 1000000),
                            response =
                                    new JSONObject()
                                            .put(
                                                    "data",
                                                    new JSONObject()
                                                            .put(
                                                                    "contentPersonalizedInfo",
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "lastPlayEvent",
                                                                                    e)));
                    boolean failed = false;
                    try {
                        AccountClient.event(m, response, 1020);
                    } catch (SecurityException ex) {
                        failed = true;
                    }
                    check(failed);
                    e.put("contentMediaLengthInSeconds", 3577).put("occurredAt", 1030000);
                    failed = false;
                    try {
                        AccountClient.event(m, response, 1020);
                    } catch (SecurityException ex) {
                        failed = true;
                    }
                    check(failed);
                });
        test(
                "Detailed reads bind exact public episode IDs and GET only",
                () -> {
                    check(
                            AccountClient.allowed(
                                            AccountClient.ORIGIN
                                                    + "/api/uts/v3/episodes/umc.cmc.aaaaaaaaaaaa",
                                            "GET")
                                    && AccountClient.allowed(
                                            AccountClient.ORIGIN
                                                    + "/api/uts/v3/contents/umc.cmc.aaaaaaaaaaaa/personalized-flags",
                                            "GET"));
                    check(
                            !AccountClient.allowed(
                                            AccountClient.ORIGIN
                                                    + "/api/uts/v3/contents/umc.cmc.aaaaaaaaaaaa/personalized-flags",
                                            "POST")
                                    && !AccountClient.allowed(
                                            AccountClient.ORIGIN
                                                    + "/api/uts/v3/episodes/../../../play",
                                            "GET")
                                    && !AccountClient.allowed(
                                            AccountClient.ORIGIN + "/api/uts/v3/episodes/not-an-id",
                                            "GET"));
                });
        test(
                "Anonymous false activeUser cannot masquerade as signed in",
                () -> {
                    check(
                            !AccountClient.signedIn(
                                            new JSONObject()
                                                    .put(
                                                            "userProps",
                                                            new JSONObject()
                                                                    .put("activeUser", false)))
                                    && !AccountClient.signedIn(new JSONObject())
                                    && !AccountClient.signedIn(
                                            new JSONObject()
                                                    .put(
                                                            "userProps",
                                                            new JSONObject()
                                                                    .put(
                                                                            "activeUser",
                                                                            new JSONObject()))));
                    check(
                            AccountClient.signedIn(
                                    new JSONObject()
                                            .put(
                                                    "userProps",
                                                    new JSONObject().put("activeUser", true))));
                });
        test(
                "Only exact read-only account routes",
                () -> {
                    check(
                            AccountClient.allowed(
                                            AccountClient.ORIGIN
                                                    + AccountClient.CONFIG
                                                    + "?caller=web",
                                            "GET")
                                    && AccountClient.allowed(
                                            AccountClient.ORIGIN + AccountClient.SHELF, "GET"));
                    check(
                            !AccountClient.allowed(
                                            AccountClient.ORIGIN + "/api/uts/v3/play-history",
                                            "POST")
                                    && !AccountClient.allowed(
                                            AccountClient.ORIGIN + AccountClient.SHELF, "POST")
                                    && !AccountClient.allowed(
                                            "https://api.trakt.tv/scrobble/start", "POST"));
                });
        test(
                "No credentials to lookalike or redirected hosts",
                () -> {
                    check(
                            !AccountClient.allowed("http://tv.apple.com/in", "GET")
                                    && !AccountClient.allowed(
                                            "https://tv.apple.com.evil.example/in", "GET")
                                    && !AccountClient.allowed(
                                            "https://tv.apple.com@evil.example/in", "GET")
                                    && !AccountClient.allowed("https://tv.apple.com:444/in", "GET")
                                    && !AccountClient.allowed(
                                            "https://tv.apple.com/in#fragment", "GET"));
                });
        test(
                "Sign-in navigation only Apple HTTPS",
                () -> {
                    check(
                            SignInActivity.apple("https://idmsa.apple.com/appleauth/auth/authorize")
                                    && SignInActivity.apple("https://tv.apple.com/in"));
                    check(
                            !SignInActivity.apple("https://apple.com.evil.example/login")
                                    && !SignInActivity.apple("javascript:alert(1)")
                                    && !SignInActivity.resource("file:///data/local/tmp/x")
                                    && !SignInActivity.resource(
                                            "https://mzstatic.com.evil.example/x"));
                });
        test(
                "Cookie lookup never guesses a neighboring name",
                () -> {
                    check(
                            AccountClient.cookie(
                                                    "not-media-user-token=bad;"
                                                            + " media-user-token=fixture==",
                                                    "media-user-token")
                                            .equals("fixture==")
                                    && AccountClient.cookie(null, "media-user-token").isEmpty());
                });
        test(
                "Cookie refresh rejects unrelated domain",
                () -> {
                    String c =
                            AccountClient.mergeCookies(
                                    "media-user-token=old; device=fixture",
                                    java.util.Arrays.asList(
                                            "media-user-token=new; Domain=.apple.com; Secure",
                                            "evil=secret; Domain=evil.example"));
                    check(
                            c.contains("media-user-token=new")
                                    && c.contains("device=fixture")
                                    && !c.contains("evil="));
                });
        test(
                "Expired cookies removed",
                () -> {
                    check(
                            !AccountClient.mergeCookies(
                                            "expired=fixture",
                                            java.util.Arrays.asList(
                                                    "expired=gone; Max-Age=0; Domain=tv.apple.com"))
                                    .contains("expired="));
                });
        test(
                "Query values encoded instead of becoming destinations",
                () -> {
                    String q =
                            AccountClient.query(
                                    new JSONObject().put("p", "&https://evil.example/"));
                    check(q.contains("%26https%3A%2F%2Fevil.example%2F"));
                    boolean refused = false;
                    try {
                        AccountClient.query(new JSONObject().put("p", new JSONObject()));
                    } catch (SecurityException e) {
                        refused = true;
                    }
                    check(refused);
                });
        test(
                "Session encrypted and separate from other apps",
                () -> {
                    final File dir = new File(getTargetContext().getFilesDir(), "session-test");
                    dir.mkdirs();
                    Context context =
                            new ContextWrapper(getTargetContext()) {
                                public File getFilesDir() {
                                    return dir;
                                }
                            };
                    SessionStore s = new SessionStore(context);
                    try {
                        s.save(
                                new JSONObject()
                                        .put("cookies", "media-user-token=test-secret-never-log"));
                        check(
                                !new String(
                                                        Files.readAllBytes(
                                                                s.sessionFile().toPath()),
                                                        StandardCharsets.ISO_8859_1)
                                                .contains("test-secret-never-log")
                                        && new SessionStore(context)
                                                .load()
                                                .getString("cookies")
                                                .contains("test-secret-never-log"));
                    } finally {
                        s.clear();
                        dir.delete();
                    }
                });
        Bundle b = new Bundle();
        b.putInt("passed", passed);
        b.putInt("failed", failed);
        b.putString(
                "stream",
                "Apple read-only probe: " + passed + " passed, " + failed + " failed\n" + errors);
        finish(failed == 0 ? -1 : 0, b);
    }
}
