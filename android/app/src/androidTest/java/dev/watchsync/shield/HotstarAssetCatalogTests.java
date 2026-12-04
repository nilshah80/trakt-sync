package dev.watchsync.shield;

import android.media.session.PlaybackState;

import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic cold-asset matching and its ordinary playback lifecycle. */
final class HotstarAssetCatalogTests {
    static JSONObject raw(double at, double position) throws Exception {
        return LocalPlaybackTests.row()
                .put("time", at)
                .put("raw_position", position)
                .put("projected_position", position)
                .put("title", "S1 E2 Next")
                .put("uri", HotstarIdentityTests.ASSET14);
    }

    static JSONObject episode(long id) throws Exception {
        return new JSONObject()
                .put("title", "Next")
                .put("season", 1)
                .put("number", 2)
                .put("runtime", 75)
                .put("ids", new JSONObject().put("trakt", id));
    }

    static JSONObject row(long id, long show) throws Exception {
        return new JSONObject()
                .put("type", "episode")
                .put("episode", episode(id))
                .put(
                        "show",
                        new JSONObject()
                                .put("title", "Synthetic Series")
                                .put("ids", new JSONObject().put("trakt", show)));
    }

    static final class Gateway implements HotstarCatalog.Gateway {
        JSONArray rows = new JSONArray();
        JSONObject canonical;
        int pages = 1, items = 1, calls;

        Gateway() throws Exception {
            rows.put(row(11, 7));
            canonical = episode(11);
        }

        public JSONObject title(String id) {
            throw new AssertionError("Unbound asset guessed a Hotstar ID");
        }

        public Http.Reply trakt(String path) throws Exception {
            calls++;
            if (path.startsWith("/search/episode?")) {
                SelfTestRunner.check(
                        path.contains("query=Next&") && path.endsWith("&limit=100&page=1"),
                        "Search was narrowed to a prior show or was not bounded");
                return new Http.Reply(200, rows.toString(), 60, pages, items);
            }
            SelfTestRunner.check(
                    path.equals("/shows/7/seasons/1/episodes/2?extended=full"),
                    "Canonical verification did not use the unique parent and coordinates");
            return new Http.Reply(200, canonical.toString(), 60);
        }
    }

    static JSONObject resolve(
            SelfTestRunner r, HotstarSource source, Gateway gateway, JSONObject raw)
            throws Exception {
        JSONObject p = source.local(raw);
        JSONObject m = new HotstarCatalog(r.db, gateway).resolve(p);
        SelfTestRunner.check(
                m != null && HotstarAssetCatalog.SOURCE.equals(p.optString("source")),
                "Complete unique episode did not resolve");
        source.remember(p, m);
        r.engine.observe(p, m);
        return m;
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar cold unique asset uses canonical identity and cached pause resume"
                        + " terminal",
                () -> {
                    r.fresh();
                    double now = Store.now() - 25;
                    HotstarSource source = HotstarAssetBoundaryTests.source(r);
                    Gateway gateway = new Gateway();
                    JSONObject m = null;
                    for (int i = 0; i < 2; i++)
                        m = resolve(r, source, gateway, raw(now + i * 5, 85 + i * 5));
                    SelfTestRunner.check(
                            gateway.calls == 2
                                    && r.actions("start") == 1
                                    && m.getDouble("duration") == 100
                                    && m.getLong("trakt_episode_id") == 11,
                            "Cold matching repeated network reads or substituted Trakt runtime");
                    String viewing = r.engine.active.getString("viewing");
                    resolve(
                            r,
                            source,
                            gateway,
                            raw(now + 10, 90).put("state_code", PlaybackState.STATE_PAUSED));
                    SelfTestRunner.check(
                            r.actions("pause") == 1 && r.actions("stop") == 0,
                            "Pause failed or completed the viewing");
                    for (int i = 0; i < 2; i++)
                        resolve(r, source, gateway, raw(now + 15 + i * 5, 90 + i * 5));
                    // The service persists the enriched frame; reproduce that boundary here.
                    JSONObject known = new JSONObject(source.programme.toString());
                    SelfTestRunner.check(
                            LocalPlayback.checkpoint(r.engine.active, known, now + 25) != null,
                            "Global-identity source could not restore a qualified standby"
                                    + " checkpoint");
                    double coverage = r.engine.coverage();
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                source.local(
                                        raw(now + 25 + i * 5, 100)
                                                .put("state_code", PlaybackState.STATE_STOPPED)),
                                m);
                    SelfTestRunner.check(
                            r.actions("stop") == 1
                                    && r.actions("start") == 2
                                    && r.engine.active.optBoolean("completed")
                                    && viewing.equals(r.engine.active.getString("viewing"))
                                    && r.engine.progress() == 95
                                    && r.engine.coverage() == coverage
                                    && gateway.calls == 2
                                    && !m.toString().contains(".mpd"),
                            "Cached lifecycle lost identity, progress, privacy or single"
                                    + " completion");
                });
        r.test(
                "Hotstar global asset search holds incomplete ambiguous and conflicting results",
                () -> {
                    for (String invalid :
                            new String[] {
                                "missing_headers",
                                "pages",
                                "truncated",
                                "oversized",
                                "ambiguous",
                                "conflicting_parent",
                                "missing_id",
                                "different_title",
                                "different_coordinates",
                                "canonical_id",
                                "canonical_title",
                                "canonical_coordinates"
                            }) {
                        r.fresh();
                        Gateway gateway = new Gateway();
                        if ("missing_headers".equals(invalid)) gateway.pages = gateway.items = -1;
                        if ("pages".equals(invalid)) gateway.pages = 2;
                        if ("truncated".equals(invalid)) gateway.items = 2;
                        if ("oversized".equals(invalid)) gateway.items = 101;
                        if ("ambiguous".equals(invalid)) {
                            gateway.rows.put(row(12, 8));
                            gateway.items = 2;
                        }
                        if ("conflicting_parent".equals(invalid)) {
                            gateway.rows.put(row(11, 8));
                            gateway.items = 2;
                        }
                        if ("missing_id".equals(invalid))
                            gateway.rows.getJSONObject(0).getJSONObject("episode").remove("ids");
                        if ("different_title".equals(invalid))
                            gateway.rows
                                    .getJSONObject(0)
                                    .getJSONObject("episode")
                                    .put("title", "Other");
                        if ("different_coordinates".equals(invalid))
                            gateway.rows.getJSONObject(0).getJSONObject("episode").put("season", 2);
                        if ("canonical_id".equals(invalid)) gateway.canonical = episode(12);
                        if ("canonical_title".equals(invalid))
                            gateway.canonical.put("title", "Other");
                        if ("canonical_coordinates".equals(invalid))
                            gateway.canonical.put("number", 3);
                        JSONObject p =
                                HotstarAssetBoundaryTests.source(r).local(raw(Store.now(), 30));
                        SelfTestRunner.check(
                                new HotstarCatalog(r.db, gateway).resolve(p) == null
                                        && "IDENTITY_HOLD".equals(p.optString("state"))
                                        && r.db.get(
                                                        "hotstar_trakt_asset:"
                                                                + HotstarAssetCatalog.asset(p))
                                                == null,
                                "Unsafe search result accepted: " + invalid);
                    }
                });
        r.test(
                "Hotstar global cache rejects changed playback proof and untrusted source",
                () -> {
                    for (String invalid :
                            new String[] {
                                "ad",
                                "nonseekable",
                                "stale",
                                "origin",
                                "label",
                                "runtime",
                                "hash",
                                "mapping_id"
                            }) {
                        r.fresh();
                        Gateway gateway = new Gateway();
                        HotstarSource source = HotstarAssetBoundaryTests.source(r);
                        JSONObject p = source.local(raw(Store.now(), 30));
                        JSONObject m = new HotstarCatalog(r.db, gateway).resolve(p);
                        JSONObject next = raw(Store.now(), 35);
                        if ("ad".equals(invalid)) next.put("ad_break", true);
                        if ("nonseekable".equals(invalid)) next.put("seek_available", false);
                        if ("stale".equals(invalid)) next.put("time", Store.now() - 40);
                        if ("origin".equals(invalid))
                            next.put("uri", "https://untrusted.invalid/item.mpd");
                        JSONObject held = source.local(next);
                        if ("label".equals(invalid)) held.put("unverified_title", "S1 E2 Other");
                        if ("runtime".equals(invalid)) held.put("duration", 120);
                        if ("hash".equals(invalid))
                            m.getJSONObject("hotstar_asset_metadata")
                                    .put(
                                            "asset_hash",
                                            "0000000000000000000000000000000000000000000000000000000000000000");
                        if ("mapping_id".equals(invalid)) m.put("trakt_episode_id", 12);
                        boolean rejected = !HotstarAssetCatalog.eligible(held);
                        if (!rejected) {
                            try {
                                HotstarAssetCatalog.enrich(held, m);
                            } catch (IllegalArgumentException expected) {
                                rejected = true;
                            }
                        }
                        SelfTestRunner.check(
                                rejected, "Unsafe cached identity accepted: " + invalid);
                    }
                });
        r.test(
                "Hotstar provider identity routes and renditions preserve viewing and completed"
                        + " guard",
                () -> {
                    r.fresh();
                    double now = Store.now() - 25;
                    HotstarSource source = HotstarAssetBoundaryTests.source(r);
                    Gateway gateway = new Gateway();
                    JSONObject m = null;
                    for (int i = 0; i < 2; i++)
                        m = resolve(r, source, gateway, raw(now + i * 5, 90 + i * 5));
                    String viewing = r.engine.active.getString("viewing");
                    JSONObject otherAsset =
                            raw(now + 10, 95)
                                    .put(
                                            "uri",
                                            HotstarIdentityTests.ASSET14.replace(
                                                    "1234568_1", "9876543_1"));
                    JSONObject other = resolve(r, source, gateway, otherAsset);
                    SelfTestRunner.check(
                            gateway.calls == 4
                                    && m.getString("provider_id")
                                            .equals(other.getString("provider_id"))
                                    && viewing.equals(r.engine.active.getString("viewing"))
                                    && r.actions("stop") == 0,
                            "A rendition created another viewing or reused an unbound asset cache");
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                new JSONObject(source.programme.toString())
                                        .put("time", now + 15 + i * 5)
                                        .put("state", "IDLE"),
                                other);
                    JSONObject own =
                            new JSONObject(other.toString())
                                    .put("provider_id", "87654321")
                                    .put("provider", "hotstar");
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(
                                new JSONObject(source.programme.toString())
                                        .put("time", now + 25 + i * 5)
                                        .put("provider_id", "87654321")
                                        .put("state", "PLAYING")
                                        .put(
                                                "source",
                                                "native_hotstar_verified_local_mediasession"),
                                own);
                    SelfTestRunner.check(
                            r.actions("start") == 1
                                    && r.actions("stop") == 1
                                    && r.engine.active.optBoolean("completed")
                                    && viewing.equals(r.engine.active.getString("viewing")),
                            "Late canonical provider identity replayed a completed item");
                });
    }
}
