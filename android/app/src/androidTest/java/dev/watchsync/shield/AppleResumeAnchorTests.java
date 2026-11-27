package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Saved-position standby replays; no live account, diagnostic grants or player controls. */
final class AppleResumeAnchorTests {
    static JSONObject event() throws Exception {
        return AppleAccountTests.metadata()
                .put("duration", 3449)
                .put("asset_duration", 3675)
                .put("bookmark", 1042)
                .put("content_bookmark", 928)
                .put("clock_offset", 114)
                .put("engaged_at", 1000)
                .put("account_read_at", 3000);
    }

    static JSONObject record() throws Exception {
        return AppleTVTests.meta()
                .put("duration", 3449)
                .put("bookmark", 1042)
                .put("engaged_at", 1000);
    }

    static JSONObject local(double time) throws Exception {
        return AppleTVTests.local(time, 1042 + time - 2000, "PLAYING")
                .put("app", "Apple TV")
                .put("duration", 3449)
                .put("elapsed_realtime_ms", 2000000 + time * 1000);
    }

    static String dump(String state) {
        return "Sessions Stack - have 1 sessions:\n    lunaMediaSessionCompat "
                + AppleTVSource.PACKAGE
                + "/lunaMediaSessionCompat (userId=0)\n"
                + "      ownerPid=9344, ownerUid=10035, userId=0\n"
                + "      package="
                + AppleTVSource.PACKAGE
                + "\n      active=true\n      state=PlaybackState {"
                + state
                + "}\n      metadata: private-unrelated-data\n";
    }

    static String dump() {
        return dump(
                "state=3, position=1042000, buffered position=0, speed=1.0, updated=4000000,"
                        + " actions=1049471, custom actions=[], active item id=-1, error=null");
    }

    static JSONObject anchor() throws Exception {
        return AppleResumeAnchor.parse(dump(), 10035, 5000000, 3000);
    }

    static JSONObject mapping() throws Exception {
        JSONObject m = record();
        return new JSONObject()
                .put("provider_id", "apple_tv:" + AppleTVTests.EP)
                .put("trakt_episode_id", 12)
                .put("cast_title", "S2 E4 Test Episode")
                .put("duration", 3449)
                .put("show", "Test Show")
                .put("episode_name", "Test Episode")
                .put("season", 2)
                .put("episode", 4)
                .put("apple_tv_metadata", m);
    }

    static JSONObject known() throws Exception {
        return new JSONObject()
                .put("mapping", mapping())
                .put("duration", 3449)
                .put("position", 928)
                .put("completed", false);
    }

    static JSONObject select(
            JSONObject known,
            JSONObject record,
            JSONObject event,
            JSONObject local,
            JSONObject anchor,
            double boundary)
            throws Exception {
        return AppleResumeAnchor.select(
                known,
                new JSONArray().put(record),
                new JSONArray().put(event),
                local,
                anchor,
                boundary);
    }

    static JSONObject select() throws Exception {
        return select(known(), record(), event(), local(3000), anchor(), 1995);
    }

    static void check(boolean value, String message) {
        SelfTestRunner.check(value, message);
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Apple original-state anchors use the expected package UID across Android users",
                () -> {
                    String secondary =
                            dump().replace("userId=0", "userId=10")
                                    .replace("ownerUid=10035", "ownerUid=1010035");
                    JSONObject anchor = AppleResumeAnchor.parse(secondary, 1010035, 5000000, 3000);
                    check(
                            anchor != null && anchor.getInt("owner_uid") == 1010035,
                            "Resume recovery assumes the primary Android user");
                    check(
                            AppleResumeAnchor.parse(dump() + secondary, 1010035, 5000000, 3000)
                                    != null,
                            "Another Android user's Apple session masked the expected owner");
                    check(
                            AppleResumeAnchor.parse(
                                            secondary.replace("(userId=10)", "(userId=0)"),
                                            1010035,
                                            5000000,
                                            3000)
                                    == null,
                            "Contradictory session user fields were accepted");
                });
        r.test(
                "Apple original-state parser keeps only playback anchor fields",
                () -> {
                    JSONObject a = anchor();
                    check(
                            a != null
                                    && a.getDouble("position") == 1042
                                    && a.getDouble("anchor_at") == 2000
                                    && a.getLong("owner_pid") == 9344
                                    && !a.toString().contains("private-unrelated-data"),
                            "Original state or privacy filter wrong");
                });
        r.test(
                "Apple anchor rejects absent inactive and wrong-owner sessions",
                () -> {
                    check(
                            AppleResumeAnchor.parse("", 10035, 5000000, 3000) == null
                                    && AppleResumeAnchor.parse(
                                                    dump().replace("active=true", "active=false"),
                                                    10035,
                                                    5000000,
                                                    3000)
                                            == null
                                    && AppleResumeAnchor.parse(dump(), 10036, 5000000, 3000)
                                            == null,
                            "Wrong session accepted");
                });
        r.test(
                "Apple anchor rejects wrong package user and ambiguous sessions",
                () -> {
                    check(
                            AppleResumeAnchor.parse(
                                                    dump().replace(
                                                                    "package="
                                                                            + AppleTVSource.PACKAGE,
                                                                    "package=other"),
                                                    10035,
                                                    5000000,
                                                    3000)
                                            == null
                                    && AppleResumeAnchor.parse(
                                                    dump().replace("userId=0", "userId=10"),
                                                    10035,
                                                    5000000,
                                                    3000)
                                            == null
                                    && AppleResumeAnchor.parse(
                                                    dump() + dump(), 10035, 5000000, 3000)
                                            == null,
                            "Unbound or ambiguous state accepted");
                });
        r.test(
                "Apple anchor rejects invalid state position speed and original time",
                () -> {
                    for (String bad :
                            new String[] {
                                "state=1, position=1042000, speed=1.0, updated=4000000,",
                                "state=3, position=-1, speed=1.0, updated=4000000,",
                                "state=3, position=1042000, speed=0.0, updated=4000000,",
                                "state=3, position=1042000, speed=9.0, updated=4000000,",
                                "state=3, position=1042000, speed=1.0, updated=5003000,",
                                "state=3, position=1042000, speed=1.0, updated=0,"
                            })
                        check(
                                AppleResumeAnchor.parse(dump(bad), 10035, 5000000, 3000) == null,
                                "Invalid original state accepted");
                });
        r.test(
                "Apple anchor projection agrees with fresh local clock",
                () -> {
                    check(
                            AppleResumeAnchor.live(anchor(), local(3000))
                                    && !AppleResumeAnchor.live(
                                            anchor(), local(3000).put("position", 2100))
                                    && !AppleResumeAnchor.live(anchor(), local(3021)),
                            "Projection or read expiry wrong");
                });
        r.test(
                "Apple resume anchor repairs long standby timestamp projection",
                () -> {
                    JSONObject selected = select();
                    check(
                            !AppleAccountBridge.clockAgrees(event(), local(3000))
                                    && selected != null
                                    && selected.getBoolean("resume_anchor_verified")
                                    && selected.getDouble("clock_offset") == 114,
                            "Standby did not use original resume anchor");
                });
        r.test(
                "Apple resume accepts local asset or content bookmark formats",
                () -> {
                    check(
                            select(
                                            known(),
                                            record().put("bookmark", 928),
                                            event(),
                                            local(3000),
                                            anchor(),
                                            1995)
                                    != null,
                            "Apple content bookmark rejected");
                });
        r.test(
                "Apple local resume timestamp may follow the signed pause event",
                () -> {
                    check(
                            select(
                                            known(),
                                            record().put("engaged_at", 2000),
                                            event(),
                                            local(3000),
                                            anchor(),
                                            1995)
                                    != null,
                            "Resume engagement was confused with the old pause timestamp");
                });
        r.test(
                "Apple local record cannot follow a different later playback anchor",
                () -> {
                    check(
                            select(
                                            known(),
                                            record().put("engaged_at", 2006),
                                            event(),
                                            local(3000),
                                            anchor(),
                                            1995)
                                    == null,
                            "Later mismatched record confirmed an earlier anchor");
                });
        r.test(
                "Apple resume needs a previously matched unfinished canonical episode",
                () -> {
                    check(
                            select(null, record(), event(), local(3000), anchor(), 0) == null
                                    && select(
                                                    known().put("completed", true),
                                                    record(),
                                                    event(),
                                                    local(3000),
                                                    anchor(),
                                                    0)
                                            == null,
                            "Unknown or completed viewing was guessed");
                    JSONObject k = known();
                    k.getJSONObject("mapping")
                            .getJSONObject("apple_tv_metadata")
                            .put("episode_id", AppleTVTests.OTHER);
                    check(
                            select(k, record(), event(), local(3000), anchor(), 0) == null,
                            "Conflicting mapping reused");
                });
        r.test(
                "Apple same-duration different episode cannot borrow resume proof",
                () -> {
                    JSONObject other =
                            event().put("episode_id", AppleTVTests.OTHER)
                                    .put("episode", 5)
                                    .put("episode_name", "Next");
                    check(
                            select(known(), record(), other, local(3000), anchor(), 0) == null,
                            "Old bookmark identified another episode");
                });
        r.test(
                "Apple saved-position proof cannot authorize a different seek position",
                () -> {
                    check(
                            select(
                                            known(),
                                            record(),
                                            event(),
                                            local(3000),
                                            anchor().put("position", 1100),
                                            0)
                                    == null,
                            "Seek accepted as saved resume");
                });
        r.test(
                "Apple resume needs fresh signed metadata from the trusted reader",
                () -> {
                    for (JSONObject e :
                            new JSONObject[] {
                                event().put("account_read_at", 2874),
                                event().put("account_read_at", 3003),
                                event().put("reader_package", "other"),
                                event().put("account_event_bound", false)
                            })
                        check(
                                select(known(), record(), e, local(3000), anchor(), 0) == null,
                                "Stale or unsigned event accepted");
                });
        r.test(
                "Apple resume needs a current original anchor after the boundary",
                () -> {
                    check(
                            select(known(), record(), event(), local(3000), anchor(), 2003) == null
                                    && select(
                                                    known(),
                                                    record(),
                                                    event().put("engaged_at", 3003),
                                                    local(3000),
                                                    anchor(),
                                                    0)
                                            == null,
                            "Old or future anchor crossed boundary");
                });
        r.test(
                "Apple resume rejects incoherent asset and content clocks",
                () -> {
                    for (JSONObject e :
                            new JSONObject[] {
                                event().put("clock_offset", 113),
                                event().put("asset_duration", 5000),
                                event().put("content_bookmark", -1),
                                event().put("duration", -1)
                            })
                        check(
                                select(known(), record(), e, local(3000), anchor(), 0) == null,
                                "Invalid asset/content proof accepted");
                });
        r.test(
                "Apple resume requires independent matching local episode record",
                () -> {
                    for (JSONObject row :
                            new JSONObject[] {
                                record().put("bookmark", 500),
                                record().put("engaged_at", 900),
                                record().put("episode_id", AppleTVTests.OTHER)
                            })
                        check(
                                select(known(), row, event(), local(3000), anchor(), 0) == null,
                                "Uncorroborated account event accepted");
                });
        r.test(
                "Apple conflicting coherent account episodes hold resume",
                () -> {
                    JSONObject
                            other =
                                    event().put("episode_id", AppleTVTests.OTHER)
                                            .put("episode", 5)
                                            .put("episode_name", "Next"),
                            row =
                                    record().put("episode_id", AppleTVTests.OTHER)
                                            .put("episode", 5)
                                            .put("episode_name", "Next");
                    check(
                            AppleResumeAnchor.select(
                                            known(),
                                            new JSONArray().put(record()).put(row),
                                            new JSONArray().put(event()).put(other),
                                            local(3000),
                                            anchor(),
                                            0)
                                    == null,
                            "Ambiguous account identities accepted");
                });
        r.test(
                "Apple resume preserves signed offset in actual content progress",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = s.point(local(3000), select());
                    check(
                            p.getDouble("asset_position") == 2042
                                    && p.getDouble("position") == 1928
                                    && p.getDouble("duration") == 3449,
                            "Resume guessed or discarded content offset");
                });
        r.test(
                "Apple source confirms saved resume twice without controls",
                () -> {
                    r.fresh();
                    r.db.put("active", known());
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record());
                    check(
                            s.observeLocal(
                                            local(3000),
                                            new JSONArray().put(event()),
                                            null,
                                            anchor())
                                    .getString("state")
                                    .equals("IDENTITY_HOLD"),
                            "One sample acquired resume");
                    JSONObject p =
                            s.observeLocal(
                                    local(3005), new JSONArray().put(event()), null, anchor());
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getDouble("position") == 1933
                                    && p.getJSONObject("apple_tv_metadata")
                                            .getBoolean("resume_anchor_verified"),
                            "Confirmed saved resume failed");
                });
        r.test(
                "Apple fresh signed offset wins when local resume record also agrees",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record().put("engaged_at", 2000));
                    JSONObject e = event().put("engaged_at", 2000);
                    s.observeLocal(local(3000), new JSONArray().put(e), null, anchor());
                    JSONObject p =
                            s.observeLocal(local(3005), new JSONArray().put(e), null, anchor());
                    check(
                            p.getDouble("position") == 1933
                                    && p.getJSONObject("apple_tv_metadata")
                                            .optBoolean("account_event_bound"),
                            "Local raw clock discarded signed content offset");
                });
        r.test(
                "Apple original resume proof upgrades a raw local clock to content time",
                () -> {
                    r.fresh();
                    r.db.put("active", known());
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record().put("engaged_at", 2000));
                    s.observeLocal(local(3000), new JSONArray().put(event()), null, anchor());
                    JSONObject p =
                            s.observeLocal(
                                    local(3005), new JSONArray().put(event()), null, anchor());
                    check(
                            p.getDouble("position") == 1933
                                    && p.getJSONObject("apple_tv_metadata")
                                            .optBoolean("resume_anchor_verified"),
                            "Correlated local resume lost the signed offset");
                });
        r.test(
                "Apple later local resume can corroborate a lagging signed checkpoint",
                () -> {
                    JSONObject a = anchor().put("position", 1304),
                            l = local(3000).put("position", 2304),
                            row = record().put("bookmark", 1304).put("engaged_at", 2000);
                    check(
                            select(known(), row, event(), l, a, 1995) != null,
                            "Later local resume discarded a verified signed offset");
                });
        r.test(
                "Apple local resume cannot turn a jump or rewind into account proof",
                () -> {
                    JSONObject a = anchor().put("position", 2100),
                            l = local(3000).put("position", 3100),
                            row = record().put("bookmark", 2100).put("engaged_at", 2000);
                    check(
                            select(known(), row, event(), l, a, 0) == null,
                            "Unwatched jump accepted");
                    a.put("position", 900);
                    l.put("position", 1900);
                    row.put("bookmark", 900);
                    check(
                            select(known(), row, event(), l, a, 0) == null,
                            "Rewind accepted as a later checkpoint");
                });
        r.test(
                "Apple later resume requires the independently correlated local clock",
                () -> {
                    JSONObject a = anchor().put("position", 1304),
                            l = local(3000).put("position", 2304),
                            row = record().put("bookmark", 1304).put("engaged_at", 1900);
                    check(
                            select(known(), row, event(), l, a, 0) == null,
                            "Old local time authorized a newer anchor");
                });
        r.test(
                "Apple known local playback still works without signed account proof",
                () -> {
                    r.fresh();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record().put("engaged_at", 2000));
                    s.observeLocal(local(3000), new JSONArray(), null, anchor());
                    JSONObject p = s.observeLocal(local(3005), new JSONArray(), null, anchor());
                    check(
                            p.getString("state").equals("PLAYING")
                                    && p.getString("source")
                                            .equals("native_apple_tv_watch_next_and_mediasession"),
                            "Independent local proof became account-dependent");
                });
        r.test(
                "Apple worker restart can use durable unfinished resume record",
                () -> {
                    r.fresh();
                    r.db.put("resume:apple_tv:" + AppleTVTests.EP, known().put("ended", true));
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record());
                    s.observeLocal(local(3000), new JSONArray().put(event()), null, anchor());
                    check(
                            s.observeLocal(
                                            local(3005),
                                            new JSONArray().put(event()),
                                            null,
                                            anchor())
                                    .getString("state")
                                    .equals("PLAYING"),
                            "Durable partial viewing did not recover");
                });
        r.test(
                "Apple resume recovers an existing post-standby identity hold",
                () -> {
                    r.fresh();
                    r.db.put("active", known());
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    s.rows = new JSONArray().put(record());
                    s.previous = local(2995);
                    s.lastBoundaryAt = 1995;
                    s.acquisitionStarted = true;
                    s.observeLocal(local(3000), new JSONArray().put(event()), null, anchor());
                    check(
                            s.observeLocal(
                                            local(3005),
                                            new JSONArray().put(event()),
                                            null,
                                            anchor())
                                    .getString("state")
                                    .equals("PLAYING"),
                            "Old signed event stayed blocked after matching the resume anchor");
                });
        r.test(
                "Apple resumed progress adds no standby coverage or watched action",
                () -> {
                    r.fresh();
                    JSONObject m = mapping(),
                            old =
                                    AppleTVTests.local(1000, 923, "PLAYING")
                                            .put("app", "Apple TV")
                                            .put("duration", 3449)
                                            .put("provider_id", m.getString("provider_id"))
                                            .put("title", m.getString("cast_title"));
                    r.engine.observe(old, m);
                    r.engine.observe(
                            new JSONObject(old.toString()).put("time", 1005).put("position", 928),
                            m);
                    r.engine.standby();
                    double coverage = r.engine.coverage();
                    AppleTVSource s = new AppleTVSource(r.getTargetContext(), r.db, () -> {});
                    JSONObject p = s.point(local(3000), select());
                    r.engine = new Engine(r.db);
                    r.engine.observe(p, m);
                    check(
                            r.engine.coverage() == coverage
                                    && r.actions("stop") == 0
                                    && r.engine.active.getDouble("position") == 1928,
                            "Standby became watched coverage");
                });
        r.test(
                "Apple resume remains paused when the real player is paused",
                () -> {
                    JSONObject a = anchor().put("state", "PAUSED").put("speed", 0),
                            l = local(3000).put("state", "PAUSED").put("position", 1042);
                    check(
                            select(known(), record(), event(), l, a, 0) != null
                                    && !AppleResumeAnchor.live(a, local(3000)),
                            "Pause was projected or marked playing");
                });
        r.test(
                "Apple missing diagnostic grant safely leaves resume unverified",
                () -> {
                    AppleResumeAnchor reader = new AppleResumeAnchor(r.getTargetContext());
                    check(
                            reader.read(20) == null
                                    && reader.status
                                            .getString("phase")
                                            .equals("permission_required")
                                    && reader.reads == 0,
                            "Missing permission attempted diagnostics");
                });
        r.test(
                "Apple known published event survives sparse account data and hidden TV rows",
                () -> {
                    JSONObject e = event().put("engaged_at", 2000).put("account_read_at", 4100),
                            k = known().put("last_apple_tv_metadata", new JSONObject(e.toString()));
                    JSONObject p =
                            AppleResumeAnchor.select(
                                    k,
                                    new JSONArray(),
                                    new JSONArray().put(e),
                                    local(4100),
                                    anchor().put("read_at", 4100),
                                    0);
                    check(
                            !AppleAccountBridge.clockAgrees(e, local(4100))
                                    && p != null
                                    && p.optBoolean("resume_anchor_verified"),
                            "Warm restart lost the previously verified original event");
                });
        r.test(
                "Apple older full signed mappings can recover without a new checkpoint field",
                () -> {
                    JSONObject e = event().put("engaged_at", 2000).put("account_read_at", 4100),
                            k = known();
                    k.getJSONObject("mapping")
                            .put("apple_tv_metadata", new JSONObject(e.toString()));
                    check(
                            AppleResumeAnchor.select(
                                            k,
                                            new JSONArray(),
                                            new JSONArray().put(e),
                                            local(4100),
                                            anchor().put("read_at", 4100),
                                            0)
                                    != null,
                            "Legacy signed mapping could not reacquire its published event");
                });
        r.test(
                "Published-event recovery requires the same durable proof and original time",
                () -> {
                    JSONObject e = event().put("engaged_at", 2000).put("account_read_at", 4100),
                            k = known().put("last_apple_tv_metadata", new JSONObject(e.toString()));
                    check(
                            AppleResumeAnchor.select(
                                            k,
                                            new JSONArray(),
                                            new JSONArray().put(e),
                                            local(4100),
                                            anchor().put("read_at", 4100).put("anchor_at", 2010),
                                            0)
                                    == null,
                            "Another original event borrowed a durable identity");
                    k.getJSONObject("last_apple_tv_metadata").put("clock_offset", 113);
                    check(
                            AppleResumeAnchor.select(
                                            k,
                                            new JSONArray(),
                                            new JSONArray().put(e),
                                            local(4100),
                                            anchor().put("read_at", 4100),
                                            0)
                                    == null,
                            "Changed durable clock tuple was trusted");
                });
    }
}
