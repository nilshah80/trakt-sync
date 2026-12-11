package dev.watchsync.shield;

import android.media.session.PlaybackState;

import org.json.JSONObject;

final class LocalPlaybackTests {
    static JSONObject row() throws Exception {
        return new JSONObject()
                .put("time", 100)
                .put("session_id", "fixture-local-session")
                .put("state_code", PlaybackState.STATE_PLAYING)
                .put("raw_position", 95)
                .put("projected_position", 95)
                .put("duration", 100)
                .put("seek_available", true)
                .put("media_id", PrimeTerminalTests.GTI)
                .put("alexa_id", PrimeTerminalTests.GTI)
                .put("package", "in.startv.hotstar")
                .put("uri", HotstarTests.URL)
                .put("title", "S1 E1 Test");
    }

    static void run(SelfTestRunner r) {
        r.test(
                "Hotstar local-only recovery reuses independently enrolled assets after restart",
                () -> {
                    r.fresh();
                    HotstarIdentityTests.bound(r, 13);
                    for (int process = 0; process < 2; process++) {
                        HotstarIdentity identity =
                                new HotstarIdentity(
                                        r.db,
                                        id -> {
                                            throw new AssertionError(
                                                    "Bound asset repeated public catalog lookup");
                                        });
                        HotstarSource source = new HotstarSource(null, identity);
                        JSONObject local =
                                HotstarIdentityTests.local(13, 30 + process * 5)
                                        .put("time", 1000 + process * 5)
                                        .put("seek_available", true)
                                        .put("session_id", "fixture-restarted-local-" + process);
                        JSONObject p = source.local(local);
                        SelfTestRunner.check(
                                "PLAYING".equals(p.optString("state"))
                                        && HotstarIdentityTests.E13.equals(
                                                p.optString("provider_id"))
                                        && !p.has("uri")
                                        && !p.toString().contains("example=ignored"),
                                "Restarted local-only asset lost its verified identity or leaked"
                                        + " URI");
                        JSONObject stopped =
                                new HotstarSource(
                                                null,
                                                new HotstarIdentity(
                                                        r.db,
                                                        id -> {
                                                            throw new AssertionError(
                                                                    "Terminal repeated public"
                                                                            + " catalog lookup");
                                                        }))
                                        .local(
                                                new JSONObject(local.toString())
                                                        .put(
                                                                "state_code",
                                                                PlaybackState.STATE_STOPPED));
                        SelfTestRunner.check(
                                HotstarIdentityTests.E13.equals(stopped.optString("provider_id"))
                                        && "BUFFERING".equals(stopped.optString("state")),
                                "Terminal identity was lost or accepted as playing after restart");
                        JSONObject unknown =
                                source.local(
                                        HotstarIdentityTests.local(14, 30)
                                                .put("time", 1010 + process * 5)
                                                .put("seek_available", true)
                                                .put(
                                                        "session_id",
                                                        "fixture-next-local-" + process));
                        SelfTestRunner.check(
                                "IDENTITY_HOLD".equals(unknown.optString("state")),
                                "Unknown next asset inherited a prior show's identity");
                    }
                });
        r.test(
                "Prime and Hotstar preserve qualified standby terminals across worker restart",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar"}) {
                        for (boolean removed : new boolean[] {true, false}) {
                            r.fresh();
                            double now = Store.now();
                            PrimeSource prime = new PrimeSource(null);
                            HotstarSource hotstar = new HotstarSource(null);
                            boolean isPrime = "Prime Video".equals(app);
                            JSONObject mapping =
                                    isPrime ? PrimeTerminalTests.map(r) : r.mapping("87654321");
                            JSONObject saved = null;
                            for (int i = 0; i < 2; i++) {
                                JSONObject raw = row().put("time", now - 15 + i * 5);
                                saved = isPrime ? prime.local(raw) : hotstar.local(raw);
                                if (isPrime) PrimeCatalog.enrich(saved, mapping);
                                r.engine.observe(saved, mapping);
                            }
                            r.db.put("last_source", saved);
                            double coverage = r.engine.coverage();
                            r.engine.standby();
                            r.engine = new Engine(r.db);
                            SelfTestRunner.check(
                                    LocalPlayback.mayProbeStandby(
                                            r.engine.active, r.db.get("last_source"), 0, now),
                                    "Restart lost recent standby probe");
                            for (int i = 0; i < 2; i++) {
                                JSONObject known =
                                        LocalPlayback.checkpoint(
                                                r.engine.active, saved, now + i * 5);
                                JSONObject raw =
                                        removed
                                                ? null
                                                : row().put("time", now + i * 5)
                                                        .put(
                                                                "session_id",
                                                                "new-process-local-token")
                                                        .put(
                                                                "state_code",
                                                                PlaybackState.STATE_STOPPED);
                                JSONObject decoded =
                                        raw == null
                                                ? null
                                                : isPrime
                                                        ? new PrimeSource(null).local(raw)
                                                        : new HotstarSource(null).local(raw);
                                JSONObject end =
                                        LocalPlayback.terminal(
                                                known, raw, decoded, false, now + i * 5);
                                SelfTestRunner.check(end != null, "Qualified local end was lost");
                                r.engine.observe(end, mapping);
                                r.engine.standby();
                            }
                            SelfTestRunner.check(
                                    r.actions("stop") == 1
                                            && r.engine.active.optBoolean("completed")
                                            && r.engine.progress() == 95
                                            && r.engine.coverage() == coverage,
                                    "Standby changed evidence or failed completion");
                            r.engine = new Engine(r.db);
                            SelfTestRunner.check(
                                    LocalPlayback.checkpoint(r.engine.active, saved, now + 15)
                                                    == null
                                            && r.actions("stop") == 1,
                                    "Restart repeated a completed viewing");
                        }
                    }
                });
        r.test(
                "Standby probes reject pauses, partial stale conflicting and advertisement"
                        + " evidence",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar"}) {
                        r.fresh();
                        double now = Store.now();
                        boolean prime = "Prime Video".equals(app);
                        JSONObject mapping =
                                prime ? PrimeTerminalTests.map(r) : r.mapping("87654321");
                        JSONObject saved = null;
                        for (int i = 0; i < 2; i++) {
                            JSONObject raw = row().put("time", now - 15 + i * 5);
                            saved =
                                    prime
                                            ? new PrimeSource(null).local(raw)
                                            : new HotstarSource(null).local(raw);
                            if (prime) PrimeCatalog.enrich(saved, mapping);
                            r.engine.observe(saved, mapping);
                        }
                        for (String invalid :
                                new String[] {"partial", "stale", "hold", "ad", "id", "seek"}) {
                            JSONObject active = new JSONObject(r.engine.active.toString());
                            JSONObject point = new JSONObject(saved.toString());
                            if ("partial".equals(invalid)) active.put("position", 84.99);
                            if ("stale".equals(invalid)) point.put("time", now - 121);
                            if ("hold".equals(invalid)) point.put("state", "AD_HOLD");
                            if ("ad".equals(invalid)) point.put("ad_break", true);
                            if ("id".equals(invalid)) point.put("provider_id", "unknown");
                            if ("seek".equals(invalid)) point.put("seek_available", false);
                            SelfTestRunner.check(
                                    LocalPlayback.checkpoint(active, point, now) == null,
                                    "Invalid standby checkpoint: " + app + " " + invalid);
                        }
                        JSONObject known = LocalPlayback.checkpoint(r.engine.active, saved, now);
                        for (int state :
                                new int[] {
                                    PlaybackState.STATE_PLAYING,
                                    PlaybackState.STATE_PAUSED,
                                    PlaybackState.STATE_BUFFERING,
                                    PlaybackState.STATE_FAST_FORWARDING
                                }) {
                            JSONObject raw = row().put("state_code", state);
                            SelfTestRunner.check(
                                    LocalPlayback.terminal(known, raw, saved, false, now) == null,
                                    "Nonterminal local playback became watched");
                        }
                        SelfTestRunner.check(
                                LocalPlayback.terminal(known, null, null, true, now) == null
                                        && LocalPlayback.terminal(
                                                        known,
                                                        row().put(
                                                                        "state_code",
                                                                        PlaybackState.STATE_STOPPED)
                                                                .put("ad_break", true),
                                                        saved,
                                                        false,
                                                        now)
                                                == null
                                        && !LocalPlayback.mayProbeStandby(
                                                r.engine.active, saved, now - 60, now)
                                        && !LocalPlayback.mayProbeStandby(
                                                r.engine.active, saved, now + 10, now),
                                "Competing/ad/expired evidence extended standby observation");
                        SelfTestRunner.check(
                                r.actions("stop") == 0, "A rejection queued watched history");
                    }
                });
        r.test(
                "Local paused and seeking playback precedes unrelated Plex safety reads",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar", "Sony LIV"}) {
                        for (String state :
                                new String[] {
                                    "PLAYING", "PAUSED", "BUFFERING", "AD_HOLD", "IDENTITY_HOLD"
                                }) {
                            JSONObject local = new JSONObject().put("app", app).put("state", state);
                            JSONObject preferred =
                                    LocalPlayback.prefer(
                                            null,
                                            "",
                                            app,
                                            () -> "Prime Video".equals(app) ? local : null,
                                            () -> "JioHotstar".equals(app) ? local : null,
                                            () -> "Sony LIV".equals(app) ? local : null);
                            SelfTestRunner.check(
                                    preferred == local
                                            && !PlexServerSource.eligible(preferred, "")
                                            && !PlexServerSource.webhookEligible(preferred, false),
                                    "Plex poll/webhook replaced exclusive local "
                                            + app
                                            + " "
                                            + state);
                            SelfTestRunner.check(
                                    PlexServerSource.webhookEligible(preferred, true),
                                    "Verified active local Plex could not reclaim an old paused"
                                            + " owner");
                        }
                        for (String stale : new String[] {"PAUSED", "IDLE"}) {
                            JSONObject old = new JSONObject().put("app", app).put("state", stale);
                            SelfTestRunner.check(
                                    LocalPlayback.prefer(
                                                    null,
                                                    "",
                                                    "Plex",
                                                    () -> "Prime Video".equals(app) ? old : null,
                                                    () -> "JioHotstar".equals(app) ? old : null,
                                                    () -> "Sony LIV".equals(app) ? old : null)
                                            == null,
                                    "Old paused/terminal local player replaced current Plex"
                                            + " ownership");
                        }
                    }
                    for (int code :
                            new int[] {
                                PlaybackState.STATE_PAUSED,
                                PlaybackState.STATE_STOPPED,
                                PlaybackState.STATE_NONE
                            }) {
                        SelfTestRunner.check(
                                LocalPlayback.displaced(code, true)
                                        && !LocalPlayback.displaced(code, false),
                                "Old inactive player masked the newly active source");
                    }
                    for (int code :
                            new int[] {
                                PlaybackState.STATE_PLAYING,
                                PlaybackState.STATE_FAST_FORWARDING,
                                PlaybackState.STATE_REWINDING,
                                PlaybackState.STATE_BUFFERING
                            }) {
                        SelfTestRunner.check(
                                !LocalPlayback.displaced(code, true),
                                "Competing active playback lost its conflict hold");
                    }
                    JSONObject plex = new JSONObject().put("app", "Plex");
                    SelfTestRunner.check(
                            LocalPlayback.prefer(
                                            plex,
                                            "Plex",
                                            "Plex",
                                            () -> {
                                                throw new AssertionError(
                                                        "Prime read over active Plex");
                                            },
                                            () -> {
                                                throw new AssertionError(
                                                        "Hotstar read over active Plex");
                                            },
                                            () -> {
                                                throw new AssertionError(
                                                        "Sony read over active Plex");
                                            })
                                    == plex,
                            "Active Plex receiver was replaced");
                });
        r.test(
                "Unrelated local holds cannot mask the current provider's completion",
                () -> {
                    for (String owner : new String[] {"Prime Video", "JioHotstar"}) {
                        for (String hold : new String[] {"AD_HOLD", "IDENTITY_HOLD"}) {
                            JSONObject unrelatedHold =
                                    new JSONObject().put("app", "Sony LIV").put("state", hold);
                            SelfTestRunner.check(
                                    LocalPlayback.prefer(
                                                    null,
                                                    "",
                                                    owner,
                                                    () -> null,
                                                    () -> null,
                                                    () -> unrelatedHold)
                                            == unrelatedHold,
                                    "Fresh acquisition lost a hold without a terminal");
                            JSONObject ownHold =
                                    new JSONObject().put("app", owner).put("state", hold);
                            SelfTestRunner.check(
                                    LocalPlayback.prefer(
                                                    new JSONObject()
                                                            .put("app", owner)
                                                            .put("state", "IDLE"),
                                                    "",
                                                    owner,
                                                    () ->
                                                            owner.equals("Prime Video")
                                                                    ? ownHold
                                                                    : null,
                                                    () ->
                                                            owner.equals("JioHotstar")
                                                                    ? ownHold
                                                                    : null,
                                                    () -> null)
                                            == ownHold,
                                    "Current provider's hold lost its ad/identity protection");
                            for (double position : new double[] {79.13, 99.13}) {
                                r.fresh();
                                String id =
                                        owner.equals("Prime Video") ? "prime:asset" : "87654321";
                                JSONObject mapping = r.mapping(id);
                                for (int i = 0; i < 3; i++)
                                    r.engine.observe(
                                            r.point(i * 5, position - 10 + i * 5, "PLAYING", id)
                                                    .put("app", owner),
                                            mapping);
                                double trusted = r.engine.active.getDouble("position");
                                double coverage = r.engine.coverage();
                                for (int i = 0; i < 3; i++) {
                                    JSONObject terminal =
                                            r.point(15 + i * 5, position, "IDLE", id)
                                                    .put("app", owner);
                                    JSONObject unrelated =
                                            new JSONObject()
                                                    .put("app", "Sony LIV")
                                                    .put("state", hold)
                                                    .put("time", 15 + i * 5);
                                    JSONObject selected =
                                            LocalPlayback.prefer(
                                                    null,
                                                    "",
                                                    owner,
                                                    () ->
                                                            owner.equals("Prime Video")
                                                                    ? terminal
                                                                    : null,
                                                    () ->
                                                            owner.equals("JioHotstar")
                                                                    ? terminal
                                                                    : null,
                                                    () -> unrelated);
                                    SelfTestRunner.check(
                                            selected == terminal,
                                            "Unrelated hold hid " + owner + " terminal: " + hold);
                                    r.engine.observe(selected, mapping);
                                }
                                SelfTestRunner.check(
                                        r.engine.active.optBoolean("ended")
                                                && r.engine.active.optBoolean("completed")
                                                        == (position >= Engine.WATCHED_PERCENT)
                                                && r.actions("stop")
                                                        == (position >= Engine.WATCHED_PERCENT ? 1 : 0)
                                                && r.engine.active.getDouble("position") == trusted
                                                && r.engine.coverage() == coverage,
                                        "Terminal was delayed, duplicated or inflated evidence");
                            }
                        }
                    }
                });
        r.test(
                "Ended source yields to exclusive local playback without a Cast owner",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar", "Sony LIV"}) {
                        for (String prior :
                                new String[] {"Netflix", "Apple TV", "Plex", "Sony LIV"}) {
                            if (prior.equals(app)) continue;
                            JSONObject ended =
                                    new JSONObject().put("app", prior).put("state", "IDLE");
                            JSONObject local =
                                    new JSONObject().put("app", app).put("state", "PLAYING");
                            JSONObject preferred =
                                    LocalPlayback.prefer(
                                            ended,
                                            "",
                                            prior,
                                            () -> "Prime Video".equals(app) ? local : null,
                                            () -> "JioHotstar".equals(app) ? local : null,
                                            () -> "Sony LIV".equals(app) ? local : null);
                            SelfTestRunner.check(
                                    preferred == local && !PlexServerSource.eligible(preferred, ""),
                                    "Ended " + prior + " blocked exclusive local " + app);
                            for (String state :
                                    new String[] {"PLAYING", "PAUSED", "BUFFERING", "AD_HOLD"}) {
                                JSONObject owned =
                                        new JSONObject().put("app", prior).put("state", state);
                                SelfTestRunner.check(
                                        !LocalPlayback.eligible(owned, "", app),
                                        "Local fallback bypassed a nonterminal owner: " + state);
                            }
                            SelfTestRunner.check(
                                    !LocalPlayback.eligible(ended, prior, app),
                                    "Local fallback bypassed a different Cast receiver");
                            SelfTestRunner.check(
                                    !LocalPlayback.eligible(
                                            new JSONObject().put("app", app).put("state", "IDLE"),
                                            app,
                                            app),
                                    "Local fallback replaced its own Cast terminal evidence");
                        }
                    }
                });
        r.test(
                "Plex reported local player routes through its guarded adapter",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar", "Sony LIV"}) {
                        JSONObject reported =
                                new JSONObject()
                                        .put("app", PlaybackApplicationBoundary.packageFor(app))
                                        .put("time", Store.now());
                        JSONObject local = new JSONObject().put("app", app).put("state", "PLAYING");
                        LocalPlayback.Reader prime = () -> "Prime Video".equals(app) ? local : null;
                        LocalPlayback.Reader hotstar =
                                () -> "JioHotstar".equals(app) ? local : null;
                        LocalPlayback.Reader sony = () -> "Sony LIV".equals(app) ? local : null;
                        SelfTestRunner.check(
                                LocalPlayback.reportedPlayer(reported, "Plex", prime, hotstar, sony)
                                        == local,
                                "Plex reported player remained an unsupported package: " + app);
                        SelfTestRunner.check(
                                !LocalPlayback.eligible(reported, "Plex", app),
                                "Reported-player recovery weakened the ordinary receiver guard");
                        for (String state : new String[] {"PLAYING", "IDLE", "AD_HOLD"}) {
                            JSONObject normal =
                                    new JSONObject()
                                            .put("app", "Plex")
                                            .put("state", state)
                                            .put("time", Store.now());
                            LocalPlayback.Reader noRead =
                                    () -> {
                                        throw new AssertionError(
                                                "Read over an ordinary Plex sample");
                                    };
                            SelfTestRunner.check(
                                    LocalPlayback.reportedPlayer(
                                                    normal, "Plex", noRead, noRead, noRead)
                                            == normal,
                                    "Recovery replaced normal Plex playback/terminal data");
                        }
                        for (String invalid :
                                new String[] {"stale", "future", "state", "unknown"}) {
                            JSONObject rejected = new JSONObject(reported.toString());
                            if ("stale".equals(invalid)) rejected.put("time", Store.now() - 60);
                            if ("future".equals(invalid)) rejected.put("time", Store.now() + 60);
                            if ("state".equals(invalid)) rejected.put("state", "PLAYING");
                            if ("unknown".equals(invalid)) rejected.put("app", "unrelated.player");
                            LocalPlayback.Reader noRead =
                                    () -> {
                                        throw new AssertionError("Read an unverified handoff");
                                    };
                            SelfTestRunner.check(
                                    LocalPlayback.reportedPlayer(
                                                    rejected, "Plex", noRead, noRead, noRead)
                                            == rejected,
                                    "Recovery accepted an unverified reported player");
                        }
                        JSONObject conflict =
                                new JSONObject()
                                        .put("app", app)
                                        .put("state", "AD_HOLD")
                                        .put("hold_reason", "competing_local_playback");
                        SelfTestRunner.check(
                                LocalPlayback.reportedPlayer(
                                                reported,
                                                "Plex",
                                                () -> "Prime Video".equals(app) ? conflict : null,
                                                () -> "JioHotstar".equals(app) ? conflict : null,
                                                () -> "Sony LIV".equals(app) ? conflict : null)
                                        == conflict,
                                "Reported-player recovery bypassed the local conflict hold");
                        SelfTestRunner.check(
                                LocalPlayback.reportedPlayer(
                                                reported,
                                                "Plex",
                                                () -> null,
                                                () -> null,
                                                () -> null)
                                        == reported,
                                "Missing local proof fabricated a provider sample");
                    }
                });
        r.test(
                "Absent Cast routes local providers without replacing another owner",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar", "Sony LIV"}) {
                        SelfTestRunner.check(
                                LocalPlayback.eligible(null, "", app)
                                        && LocalPlayback.eligible(
                                                new JSONObject()
                                                        .put(
                                                                "app",
                                                                PlaybackApplicationBoundary
                                                                        .packageFor(app)),
                                                "",
                                                app),
                                "Local player returned by Plex ownership probe was discarded");
                        for (String other :
                                new String[] {"Plex", "Apple TV", "Netflix", "Jellyfin"}) {
                            SelfTestRunner.check(
                                    !LocalPlayback.eligible(
                                                    new JSONObject().put("app", other), "", app)
                                            && !LocalPlayback.eligible(null, other, app),
                                    "Fallback replaced another receiver/player owner");
                        }
                        SelfTestRunner.check(
                                !LocalPlayback.eligible(
                                        new JSONObject().put("app", app).put("state", "AD_HOLD"),
                                        app,
                                        app),
                                "Fallback bypassed existing Cast identity/ad hold");
                    }
                });
        r.test(
                "Prime exact local GTI acquires missing runtime and uses the shared completion"
                        + " engine",
                () -> {
                    r.fresh();
                    PrimeSource source = new PrimeSource(null);
                    JSONObject mapping = PrimeTerminalTests.map(r);
                    for (int i = 0; i < 2; i++) {
                        JSONObject p =
                                source.local(row().put("duration", -1).put("time", 100 + i * 5));
                        SelfTestRunner.check(
                                p.getDouble("duration") == 0, "Missing duration was guessed");
                        PrimeCatalog.enrich(p, mapping);
                        source.remember(p);
                        r.engine.observe(p, mapping);
                    }
                    JSONObject paused =
                            source.local(
                                    row().put("time", 110)
                                            .put("state_code", PlaybackState.STATE_PAUSED));
                    PrimeCatalog.enrich(paused, mapping);
                    source.remember(paused);
                    r.engine.observe(paused, mapping);
                    SelfTestRunner.check(
                            r.actions("pause") == 1 && r.actions("stop") == 0,
                            "Pause completed local Prime playback");
                    for (int i = 0; i < 3; i++) {
                        JSONObject p =
                                source.local(
                                        row().put("time", 115 + i * 5)
                                                .put("state_code", PlaybackState.STATE_STOPPED));
                        r.engine.observe(p, mapping);
                    }
                    SelfTestRunner.check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Bound local terminal did not complete through the existing writer"
                                    + " queue");
                });
        r.test(
                "Local Prime identity, ads and canonical runtime reject contradictory evidence",
                () -> {
                    for (String invalid :
                            new String[] {
                                "id",
                                "conflict",
                                "ad",
                                "nonseekable",
                                "session",
                                "position",
                                "competing"
                            }) {
                        JSONObject local = row();
                        switch (invalid) {
                            case "id":
                                local.put("media_id", "unknown");
                                break;
                            case "conflict":
                                local.put("alexa_id", PrimeTerminalTests.GTI + "x");
                                break;
                            case "ad":
                                local.put("ad_break", true);
                                break;
                            case "nonseekable":
                                local.put("seek_available", false);
                                break;
                            case "session":
                                local.put("session_id", "");
                                break;
                            case "position":
                                local.put("raw_position", -1);
                                break;
                            case "competing":
                                local =
                                        new JSONObject()
                                                .put("hold_reason", "competing_local_playback");
                                break;
                        }
                        SelfTestRunner.check(
                                "AD_HOLD"
                                        .equals(
                                                new PrimeSource(null)
                                                        .local(local)
                                                        .optString("state")),
                                "Invalid local Prime evidence: " + invalid);
                    }
                    JSONObject p =
                            new PrimeSource(null)
                                    .local(row().put("duration", -1).put("raw_position", 105));
                    boolean rejected = false;
                    try {
                        PrimeCatalog.enrich(p, PrimeTerminalTests.map(r));
                    } catch (IllegalArgumentException expected) {
                        rejected = true;
                    }
                    SelfTestRunner.check(
                            rejected, "Local clock exceeded independently resolved runtime");
                });
        r.test(
                "Hotstar without Cast keeps canonical IDs and never persists a signed URI",
                () -> {
                    HotstarSource source = new HotstarSource(null);
                    JSONObject p = source.local(row());
                    SelfTestRunner.check(
                            "PLAYING".equals(p.optString("state"))
                                    && "87654321".equals(p.optString("provider_id"))
                                    && "native_hotstar_verified_local_mediasession"
                                            .equals(p.optString("source"))
                                    && !p.has("uri")
                                    && !p.toString().contains("example=ignored"),
                            "Local Hotstar identity was guessed or stream URI leaked");
                    for (String invalid :
                            new String[] {
                                "asset",
                                "ad",
                                "clock",
                                "title",
                                "session",
                                "nonseekable",
                                "competing"
                            }) {
                        JSONObject local = row();
                        switch (invalid) {
                            case "asset":
                                local.put(
                                        "uri", "https://assets.cdn.hotstar.com/unbound/master.mpd");
                                break;
                            case "ad":
                                local.put("ad_break", true);
                                break;
                            case "clock":
                                local.put("raw_position", 110);
                                break;
                            case "title":
                                local.put("title", "Unknown");
                                break;
                            case "session":
                                local.put("session_id", "");
                                break;
                            case "nonseekable":
                                local.put("seek_available", false);
                                break;
                            case "competing":
                                local =
                                        new JSONObject()
                                                .put("hold_reason", "multiple_local_sessions");
                                break;
                        }
                        SelfTestRunner.check(
                                "IDENTITY_HOLD"
                                        .equals(
                                                new HotstarSource(null)
                                                        .local(local)
                                                        .optString("state")),
                                "Invalid local Hotstar evidence: " + invalid);
                    }
                });
        r.test(
                "Local Hotstar pause cannot complete; fresh same-target stop can",
                () -> {
                    r.fresh();
                    HotstarSource source = new HotstarSource(null);
                    JSONObject mapping = r.mapping("87654321");
                    for (int i = 0; i < 2; i++)
                        r.engine.observe(source.local(row().put("time", 100 + i * 5)), mapping);
                    r.engine.observe(
                            source.local(
                                    row().put("time", 110)
                                            .put("state_code", PlaybackState.STATE_PAUSED)),
                            mapping);
                    SelfTestRunner.check(
                            r.actions("stop") == 0, "Pause marked local Hotstar watched");
                    for (int i = 0; i < 3; i++)
                        r.engine.observe(
                                source.local(
                                        row().put("time", 115 + i * 5)
                                                .put("state_code", PlaybackState.STATE_STOPPED)),
                                mapping);
                    SelfTestRunner.check(
                            r.actions("stop") == 1 && r.engine.active.optBoolean("completed"),
                            "Fresh exact Hotstar terminal was not finalized");
                });
    }
}
