package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Known movie resume corroboration; all records and clocks are synthetic. */
final class AppleMovieRecordTests {
    static void check(boolean ok, String why) {
        SelfTestRunner.check(ok, why);
    }

    static JSONObject event() throws Exception {
        JSONObject m =
                AppleMovieTests.row()
                        .put("bookmark", 600)
                        .put("content_bookmark", 549)
                        .put("clock_offset", 51)
                        .put("engaged_at", 1000)
                        .put("account_read_at", 3000);
        m.remove("content_cursor_pending");
        return m;
    }

    static JSONObject record() throws Exception {
        return new JSONObject()
                .put("movie_id", AppleMovieTests.ID)
                .put("title", "Test Movie")
                .put("duration", 7533)
                .put("bookmark", 962)
                .put("engaged_at", 2000);
    }

    static JSONObject anchor() throws Exception {
        return AppleMovieTests.anchor(3000)
                .put("position", 962)
                .put("anchor_at", 2000)
                .put("updated_elapsed_ms", 2000000);
    }

    static JSONObject known(SelfTestRunner r) throws Exception {
        return new JSONObject()
                .put("mapping", AppleMovieTests.mapping(r))
                .put("duration", 7533)
                .put("completed", false);
    }

    static JSONObject select(
            JSONObject known, JSONObject rec, JSONObject event, JSONObject local, JSONObject anchor)
            throws Exception {
        return AppleResumeAnchor.select(
                known,
                AppleMovieRecord.corroborate(
                        new JSONArray(), new JSONArray().put(rec), known, event, local),
                new JSONArray().put(event),
                local,
                anchor,
                1995);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple local movie record retains public identity and discards raw intent",
                () -> {
                    android.database.MatrixCursor c =
                            new android.database.MatrixCursor(AppleTVSource.COLUMNS);
                    c.addRow(
                            new Object[] {
                                AppleTVSource.PACKAGE,
                                "Test Movie",
                                null,
                                null,
                                null,
                                7533000,
                                962000,
                                2000000,
                                0,
                                0,
                                "https://tv.apple.com/movie/"
                                        + AppleMovieTests.ID
                                        + "?token=secret",
                                AppleMovieTests.ID
                            });
                    try {
                        c.moveToFirst();
                        JSONObject m = AppleMovieRecord.read(c);
                        check(
                                m.getString("movie_id").equals(AppleMovieTests.ID)
                                        && !m.toString().contains("secret")
                                        && !m.has("year"),
                                "Raw capability retained or year invented");
                    } finally {
                        c.close();
                    }
                });
        r.test(
                "Apple local movie resume recovers with a lagging signed account event",
                () -> {
                    r.fresh();
                    JSONObject k = known(r),
                            p = select(k, record(), event(), AppleMovieTests.local(3000), anchor());
                    check(
                            !AppleAccountBridge.clockAgrees(event(), AppleMovieTests.local(3000))
                                    && p != null
                                    && p.optBoolean("resume_anchor_verified")
                                    && p.getDouble("clock_offset") == 51,
                            "Known local movie did not corroborate original resume");
                });
        r.test(
                "Apple movie local record cannot acquire an unknown or completed viewing",
                () -> {
                    r.fresh();
                    JSONObject k = known(r);
                    check(
                            AppleMovieRecord.corroborate(
                                                            new JSONArray(),
                                                            new JSONArray().put(record()),
                                                            null,
                                                            event(),
                                                            AppleMovieTests.local(3000))
                                                    .length()
                                            == 0
                                    && select(
                                                    new JSONObject(k.toString())
                                                            .put("completed", true),
                                                    record(),
                                                    event(),
                                                    AppleMovieTests.local(3000),
                                                    anchor())
                                            == null,
                            "Unknown/completed movie borrowed local proof");
                });
        r.test(
                "Apple movie local corroboration rejects changed ID title and duration",
                () -> {
                    r.fresh();
                    JSONObject k = known(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                record().put("movie_id", "umc.cmc.bbbbbbbbbbbb"),
                                record().put("title", "Other Movie"),
                                record().put("duration", 7600)
                            })
                        check(
                                select(k, bad, event(), AppleMovieTests.local(3000), anchor())
                                        == null,
                                "Conflicting movie record acquired");
                });
        r.test(
                "Apple movie old records and wrong original clocks cannot confirm resume",
                () -> {
                    r.fresh();
                    JSONObject k = known(r);
                    check(
                            select(
                                                    k,
                                                    record().put("engaged_at", 1900),
                                                    event(),
                                                    AppleMovieTests.local(3000),
                                                    anchor())
                                            == null
                                    && select(
                                                    k,
                                                    record(),
                                                    event(),
                                                    AppleMovieTests.local(3000),
                                                    anchor().put("position", 1000))
                                            == null,
                            "Old or incoherent record accepted");
                });
        r.test(
                "Apple movie local resume retains signed freshness asset and offset guards",
                () -> {
                    r.fresh();
                    JSONObject k = known(r);
                    for (JSONObject bad :
                            new JSONObject[] {
                                event().put("account_read_at", 2800),
                                event().put("reader_package", "other"),
                                event().put("asset_duration", 9000),
                                event().put("clock_offset", 52)
                            })
                        check(
                                select(k, record(), bad, AppleMovieTests.local(3000), anchor())
                                        == null,
                                "Invalid signed event accepted through local record");
                });
        r.test(
                "Apple movie later local resume still rejects movement beyond elapsed time",
                () -> {
                    r.fresh();
                    JSONObject k = known(r),
                            l = AppleMovieTests.local(3000).put("position", 4000),
                            a = anchor().put("position", 3000);
                    check(
                            select(k, record().put("bookmark", 3000), event(), l, a) == null,
                            "Local record bypassed bounded signed movement");
                });
        r.test(
                "Apple movie source confirms local resume twice without controls",
                () -> {
                    r.fresh();
                    JSONObject k = known(r);
                    r.db.put("active", k);
                    AppleTVSource source = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    source.movieRows = new JSONArray().put(record());
                    source.lastBoundaryAt = 1995;
                    check(
                            source.observeLocal(
                                            AppleMovieTests.local(3000),
                                            new JSONArray().put(event()),
                                            null,
                                            anchor())
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "Movie resumed from one frame");
                    JSONObject p =
                            source.observeLocal(
                                    AppleMovieTests.local(3005),
                                    new JSONArray().put(event()),
                                    null,
                                    anchor());
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getDouble("position") == 1916
                                    && p.getJSONObject("apple_tv_metadata")
                                            .optBoolean("resume_anchor_verified"),
                            "Movie source failed confirmed local recovery");
                });
        r.test(
                "Apple movie local corroboration never changes episode records",
                () -> {
                    JSONArray episodes = new JSONArray().put(AppleTVTests.meta());
                    check(
                            AppleMovieRecord.corroborate(
                                            episodes,
                                            new JSONArray().put(record()),
                                            null,
                                            AppleAccountTests.metadata(),
                                            AppleTVTests.local(1100, 200, "PLAYING"))
                                    == episodes,
                            "Movie corroboration changed TV path");
                });
    }
}
