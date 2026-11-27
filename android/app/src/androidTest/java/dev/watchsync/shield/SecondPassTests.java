package dev.watchsync.shield;

import android.content.Context;

import org.json.JSONObject;

/** Cache, freshness and delivery interactions, using synthetic evidence only. */
final class SecondPassTests {
    static void run(SelfTestRunner r) {
        r.test(
                "Cached Plex episode rejects newly conflicting external IDs but tolerates missing"
                        + " IDs",
                () -> {
                    r.fresh();
                    JSONObject m = PlexSeriesLabelTests.mapping();
                    String id = PlexSource.providerId(m.getString("plex_guid"));
                    m.put("provider_id", id)
                            .put("trakt_episode_id", 1)
                            .put("cast_title", "S1 E2 Nanny McDead")
                            .put(
                                    "trakt_episode_ids",
                                    new JSONObject().put("trakt", 1).put("tmdb", 11));
                    m.getJSONObject("plex_metadata")
                            .put("external_ids", new JSONObject().put("tmdb", "11"));
                    r.db.mapping(m);
                    JSONObject p =
                            new JSONObject()
                                    .put("provider_id", id)
                                    .put("title", m.getString("cast_title"))
                                    .put(
                                            "plex_metadata",
                                            new JSONObject(
                                                    m.getJSONObject("plex_metadata").toString()));
                    PlexCatalog catalog = new PlexCatalog(r.db, null);
                    p.getJSONObject("plex_metadata").put("external_ids", new JSONObject());
                    SelfTestRunner.check(
                            catalog.resolve(p) != null,
                            "Missing optional IDs invalidated a known item");
                    p.getJSONObject("plex_metadata")
                            .put("external_ids", new JSONObject().put("tmdb", "12"));
                    SelfTestRunner.check(
                            catalog.resolve(p) == null,
                            "Conflicting fresh IDs bypassed the episode cache");
                });
        r.test(
                "Cached Plex movie rejects newly conflicting external IDs but tolerates missing"
                        + " IDs",
                () -> {
                    r.fresh();
                    JSONObject m = PlexMovieTests.mapping(r);
                    m.getJSONObject("trakt_movie_metadata").getJSONObject("ids").put("tmdb", 11);
                    m.getJSONObject("plex_metadata")
                            .put("external_ids", new JSONObject().put("tmdb", "11"));
                    r.db.mapping(m);
                    JSONObject p = PlexMovieTests.point(Store.now(), 20, "PLAYING");
                    PlexMovieCatalog catalog =
                            new PlexMovieCatalog(
                                    r.db,
                                    (String path) -> {
                                        throw new AssertionError(
                                                "Cached movie caused a catalog request");
                                    });
                    SelfTestRunner.check(
                            catalog.resolve(p) != null,
                            "Missing optional IDs invalidated a known movie");
                    p.getJSONObject("plex_metadata")
                            .put("external_ids", new JSONObject().put("tmdb", "12"));
                    boolean rejected = false;
                    try {
                        rejected = catalog.resolve(p) == null;
                    } catch (IllegalArgumentException expected) {
                        rejected = true;
                    }
                    SelfTestRunner.check(
                            rejected, "Conflicting fresh IDs bypassed the movie cache");
                });
        r.test(
                "Netflix same-ID hints still need canonical numbering and a nonfuture snapshot",
                () -> {
                    JSONObject accepted = netflix();
                    SelfTestRunner.check(
                            NetflixSource.eligibleHint(accepted, accepted, 200, 1000, 990, 0, ""),
                            "Valid hint rejected");
                    for (String mode :
                            new String[] {
                                "hidden", "inexact", "season", "episode", "future", "number_changed"
                            }) {
                        JSONObject hint = new JSONObject(accepted.toString());
                        double read = 990;
                        if (mode.equals("hidden")) hint.put("hidden_episode_numbers", true);
                        if (mode.equals("inexact")) hint.put("metadata_exact_episode_id", false);
                        if (mode.equals("season")) hint.put("season", 0);
                        if (mode.equals("episode")) hint.put("episode", 0);
                        if (mode.equals("number_changed")) hint.put("episode", 2);
                        if (mode.equals("future")) read = 1010;
                        SelfTestRunner.check(
                                !NetflixSource.eligibleHint(hint, accepted, 200, 1000, read, 0, ""),
                                "Unsafe hint accepted: " + mode);
                        SelfTestRunner.check(
                                !NetflixSource.continuousIdentity(hint, accepted, 200, 1000, read),
                                "Unsafe continuity accepted: " + mode);
                    }
                });
        r.test(
                "Netflix cached identity cannot bypass hidden or conflicting episode evidence",
                () -> {
                    r.fresh();
                    JSONObject m =
                            r.mapping("netflix:12")
                                    .put("show", "Synthetic Series")
                                    .put("season", 1)
                                    .put("episode", 1)
                                    .put("episode_name", "Chapter")
                                    .put("cast_title", "S1 E1 Chapter");
                    r.db.mapping(m);
                    for (String mode :
                            new String[] {
                                "valid",
                                "hidden",
                                "inexact",
                                "different_id",
                                "different_show",
                                "different_number"
                            }) {
                        JSONObject meta = netflix().put("metadata_duration_raw", 100);
                        if (mode.equals("hidden")) meta.put("hidden_episode_numbers", true);
                        if (mode.equals("inexact")) meta.put("metadata_exact_episode_id", false);
                        if (mode.equals("different_id")) meta.put("netflix_id", 13);
                        if (mode.equals("different_show")) meta.put("show", "Other Series");
                        if (mode.equals("different_number")) meta.put("episode", 2);
                        JSONObject p =
                                r.point(1000, 20, "PLAYING", "netflix:12")
                                        .put("app", "Netflix")
                                        .put("title", "S1 E1 Chapter")
                                        .put("netflix_metadata", meta);
                        JSONObject resolved = new NetflixCatalog(r.db, null).resolve(p);
                        SelfTestRunner.check(
                                (resolved != null) == mode.equals("valid"),
                                "Netflix cache guard failed: " + mode);
                    }
                });
        r.test(
                "OAuth Retry-After blocks every authenticated entry before another refresh",
                () -> {
                    Http http = new Http(null);
                    http.authenticationRetryAt = Store.now() + 1200;
                    boolean held = false;
                    try {
                        http.trakt("/users/settings", null, true);
                    } catch (Http.AuthorizationUnavailable expected) {
                        held = true;
                    }
                    SelfTestRunner.check(held, "OAuth retry deadline was bypassed");
                });
        r.test(
                "Unknown remote player state delays pause and stop without losing queued actions",
                () -> {
                    for (String action : new String[] {"pause", "stop"}) {
                        for (String mode :
                                new String[] {
                                    "unavailable", "limited", "malformed", "disconnected"
                                }) {
                            r.fresh();
                            Context context = CastAuthTests.folder(r, "second-pass-delivery");
                            CastAuthTests.erase(context);
                            context.getFilesDir().mkdirs();
                            try {
                                Vault vault = new Vault(context);
                                vault.save(new JSONObject().put("execute", true));
                                r.db.db.execSQL(
                                        "INSERT INTO"
                                            + " outbox(viewing,action,episode_id,progress,created,baseline)"
                                            + " VALUES('fixture',?,1,95,?,'[]')",
                                        new Object[] {action, Store.now()});
                                int[] writes = {0};
                                new Writer(
                                                r.db,
                                                vault,
                                                (path, payload, auth) -> {
                                                    if (payload == null) {
                                                        if (mode.equals("disconnected"))
                                                            throw new java.io.IOException(
                                                                    "Synthetic disconnection");
                                                        return new Http.Reply(
                                                                mode.equals("limited")
                                                                        ? 429
                                                                        : mode.equals("malformed")
                                                                                ? 200
                                                                                : 503,
                                                                "{}",
                                                                mode.equals("limited") ? 1200 : 60);
                                                    }
                                                    writes[0]++;
                                                    return new Http.Reply(201, "{}", 60);
                                                })
                                        .tick();
                                JSONObject saved =
                                        r.db.rows("SELECT * FROM outbox").getJSONObject(0);
                                SelfTestRunner.check(
                                        writes[0] == 0
                                                && saved.optString("status").equals("pending")
                                                && saved.optDouble("next_try") > Store.now(),
                                        "Unknown watching state permitted a clearing write");
                                if (mode.equals("limited"))
                                    SelfTestRunner.check(
                                            saved.optDouble("next_try") >= Store.now() + 1195
                                                    && r.db.get("trakt_writer_backoff")
                                                                    .optDouble("until")
                                                            >= Store.now() + 1195,
                                            "Remote-state rate limit lost its deadline");
                            } finally {
                                CastAuthTests.erase(context);
                            }
                        }
                    }
                });
        r.test(
                "Prime and Sony ad terminals cannot finish a near-end programme",
                () -> {
                    PrimeSource prime = new PrimeSource(null);
                    prime.programme = PrimeTerminalTests.point(r, 1000, 99, "PLAYING");
                    JSONObject cast =
                            PrimeTerminalTests.point(r, 1005, 100, "IDLE")
                                    .put("provider_id", PrimeTerminalTests.GTI)
                                    .put("ad_break", true);
                    SelfTestRunner.check(
                            !"IDLE".equals(prime.poll(cast).optString("state")),
                            "Prime ad terminal became content end");
                    SonySource sony = new SonySource(null);
                    sony.programme =
                            SonySourceTests.cast(1000, 990, "PLAYING")
                                    .put("series_title", "Test Show");
                    SelfTestRunner.check(
                            sony.terminal(
                                            SonySourceTests.cast(1005, 1000, "IDLE")
                                                    .put("ad_break", true))
                                    == null,
                            "Sony ad terminal became content end");
                    JSONObject localAd =
                            sony.bind(
                                    SonySourceTests.cast(1005, 1000, "IDLE"),
                                    SonySourceTests.metadata(true),
                                    SonySourceTests.state(
                                            android.media.session.PlaybackState.STATE_STOPPED,
                                            1000000,
                                            0));
                    SelfTestRunner.check(
                            "AD_HOLD".equals(localAd.optString("state")),
                            "Sony local-only ad lost to a Cast terminal");
                    sony.held = false;
                    JSONObject finished =
                            sony.bind(
                                    SonySourceTests.cast(1005, 1000, "IDLE"),
                                    SonySourceTests.metadata(false),
                                    SonySourceTests.state(
                                            android.media.session.PlaybackState.STATE_STOPPED,
                                            1000000,
                                            0));
                    SelfTestRunner.check(
                            "IDLE".equals(finished.optString("state")),
                            "Sony genuine terminal was lost");
                });
    }

    static JSONObject netflix() throws Exception {
        return new JSONObject()
                .put("netflix_id", 12)
                .put("metadata_exact_episode_id", true)
                .put("season", 1)
                .put("episode", 1)
                .put("show", "Synthetic Series")
                .put("episode_title", "Chapter")
                .put("metadata_duration_raw", 1000)
                .put("metadata_bookmark_raw", 200);
    }
}
