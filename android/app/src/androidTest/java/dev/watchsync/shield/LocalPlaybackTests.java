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
                "Local paused and seeking playback precedes unrelated Plex safety reads",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar"}) {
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
                                            () -> "JioHotstar".equals(app) ? local : null);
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
                                                    () -> "JioHotstar".equals(app) ? old : null)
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
                                            })
                                    == plex,
                            "Active Plex receiver was replaced");
                });
        r.test(
                "Absent Cast routes local Prime and Hotstar without replacing another owner",
                () -> {
                    for (String app : new String[] {"Prime Video", "JioHotstar"}) {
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
