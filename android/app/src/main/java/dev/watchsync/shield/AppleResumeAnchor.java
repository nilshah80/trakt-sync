package dev.watchsync.shield;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Original Apple playback-state anchors only; never changes a session or reads account secrets. */
final class AppleResumeAnchor {
    // Android's UID namespace allocates this range per OS user, on every device.
    static final int UIDS_PER_ANDROID_USER = 100_000;
    final Context context;
    double lastRead = -1000;
    int reads;
    JSONObject cached, status = new JSONObject();

    AppleResumeAnchor(Context c) {
        context = c;
    }

    static JSONObject parse(String dump, int expectedUid, long elapsed, double now)
            throws Exception {
        if (dump == null
                || dump.length() > 65536
                || expectedUid <= 0
                || elapsed <= 0
                || !Double.isFinite(now)) return null;
        Pattern blocks =
                Pattern.compile(
                        "(?ms)^\\s*\\S+\\s+"
                                + Pattern.quote(AppleTVSource.PACKAGE)
                                + "/[^\\r"
                                + "\\n"
                                + "]+\\(userId=([0-9]+)\\)\\s*\\n"
                                + "(.*?)(?=^\\s*\\S+\\s+[A-Za-z0-9_.]+/[^\\r"
                                + "\\n"
                                + "]+\\(userId=[0-9]+\\)|\\z)");
        Matcher block = blocks.matcher(dump);
        JSONObject found = null;
        String expectedUser = Integer.toString(expectedUid / UIDS_PER_ANDROID_USER);
        while (block.find()) {
            String text = block.group(2);
            if (!Pattern.compile("(?m)^\\s*active=true\\s*$").matcher(text).find()) continue;
            Matcher
                    owner =
                            Pattern.compile("ownerPid=([0-9]+), ownerUid=([0-9]+), userId=([0-9]+)")
                                    .matcher(text),
                    state =
                            Pattern.compile(
                                            "state=PlaybackState \\{state=([0-9]+),"
                                                + " position=(-?[0-9]+),.*?speed=([0-9.eE+\\-]+),"
                                                + " updated=([0-9]+),")
                                    .matcher(text);
            if (!Pattern.compile(
                                    "(?m)^\\s*package="
                                            + Pattern.quote(AppleTVSource.PACKAGE)
                                            + "\\s*$")
                            .matcher(text)
                            .find()
                    || !owner.find()) return null;
            if (Integer.parseInt(owner.group(2)) != expectedUid) continue;
            if (!expectedUser.equals(owner.group(3))
                    || !expectedUser.equals(block.group(1))
                    || !state.find()
                    || found != null) return null;
            int code = Integer.parseInt(state.group(1));
            double position = Long.parseLong(state.group(2)) / 1000.0,
                    speed = Double.parseDouble(state.group(3));
            long updated = Long.parseLong(state.group(4));
            if ((code != 2 && code != 3)
                    || !Double.isFinite(position)
                    || position < 0
                    || position > 86405
                    || !Double.isFinite(speed)
                    || speed < 0
                    || speed > 4
                    || code == 3 && speed <= 0
                    || updated <= 0
                    || updated > elapsed + 2000
                    || elapsed - updated > 86400000) return null;
            found =
                    new JSONObject()
                            .put("package", AppleTVSource.PACKAGE)
                            .put("owner_uid", expectedUid)
                            .put("owner_pid", Integer.parseInt(owner.group(1)))
                            .put("state", code == 3 ? "PLAYING" : "PAUSED")
                            .put("position", position)
                            .put("speed", speed)
                            .put("updated_elapsed_ms", updated)
                            .put("anchor_at", now - (elapsed - updated) / 1000.0)
                            .put("read_at", now);
        }
        return found;
    }

    JSONObject read(double interval) throws Exception {
        double now = Store.now();
        boolean permission =
                context.checkSelfPermission(Manifest.permission.DUMP)
                        == PackageManager.PERMISSION_GRANTED;
        if (!permission) {
            status =
                    new JSONObject()
                            .put("phase", "permission_required")
                            .put("permission", Manifest.permission.DUMP)
                            .put("at", now)
                            .put("reads", reads);
            return null;
        }
        interval = Math.max(20, interval);
        if (now - lastRead < interval) return cached;
        lastRead = now;
        reads++;
        cached = null;
        java.lang.Process process = null;
        try {
            int uid = context.getPackageManager().getApplicationInfo(AppleTVSource.PACKAGE, 0).uid;
            process =
                    new ProcessBuilder("/system/bin/dumpsys", "-t", "2", "media_session")
                            .redirectErrorStream(true)
                            .start();
            try (InputStream in = process.getInputStream();
                    ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[4096];
                int count;
                while ((count = in.read(bytes)) != -1) {
                    if (out.size() + count > 65536)
                        throw new IllegalArgumentException("Bounded playback-state read exceeded");
                    out.write(bytes, 0, count);
                }
                cached =
                        parse(
                                new String(out.toByteArray(), StandardCharsets.UTF_8),
                                uid,
                                SystemClock.elapsedRealtime(),
                                Store.now());
            }
            status =
                    new JSONObject()
                            .put(
                                    "phase",
                                    cached == null
                                            ? "original_state_unavailable"
                                            : "original_state_read")
                            .put("at", Store.now())
                            .put("reads", reads)
                            .put("minimum_interval_seconds", interval)
                            .put("local_only", true);
        } catch (Exception e) {
            status =
                    new JSONObject()
                            .put("phase", "original_state_unavailable")
                            .put("at", Store.now())
                            .put("reads", reads)
                            .put("error_type", e.getClass().getSimpleName());
        } finally {
            if (process != null) process.destroy();
        }
        return cached;
    }

    static boolean live(JSONObject anchor, JSONObject local) {
        if (anchor == null
                || !AppleTVSource.PACKAGE.equals(anchor.optString("package"))
                || !("PLAYING".equals(anchor.optString("state"))
                        || "PAUSED".equals(anchor.optString("state")))
                || !anchor.optString("state").equals(local.optString("state"))) return false;
        double elapsed = local.optDouble("elapsed_realtime_ms"),
                age = (elapsed - anchor.optDouble("updated_elapsed_ms")) / 1000.0,
                now = local.optDouble("time"),
                read = anchor.optDouble("read_at"),
                position = anchor.optDouble("position"),
                speed = anchor.optDouble("speed");
        if (!Double.isFinite(age)
                || age < -2
                || age > 86400
                || !Double.isFinite(now)
                || !Double.isFinite(read)
                || now - read < -2
                || now - read > 20
                || !Double.isFinite(position)
                || position < 0
                || !Double.isFinite(speed)
                || speed < 0
                || speed > 4
                || "PLAYING".equals(anchor.optString("state")) && speed <= 0) return false;
        if ("PLAYING".equals(anchor.optString("state"))) {
            position += Math.max(0, age) * speed;
            double duration = local.optDouble("duration");
            if (Double.isFinite(duration) && duration > 0) position = Math.min(position, duration);
        }
        return Double.isFinite(local.optDouble("position"))
                && Math.abs(position - local.optDouble("position")) <= 5;
    }

    static boolean known(JSONObject viewing, JSONObject row) {
        try {
            return viewing != null
                    && !viewing.optBoolean("completed")
                    && MediaTarget.mapping(viewing.getJSONObject("mapping")).id > 0
                    && "Apple TV".equals(CatalogBoundary.app(viewing.getJSONObject("mapping")))
                    && AppleTVSource.identityAgrees(
                            AppleTVCatalog.verify(viewing.getJSONObject("mapping")), row)
                    && Math.abs(viewing.optDouble("duration") - row.optDouble("duration")) <= 1;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean seekCheckpoint(JSONObject accepted, JSONObject event) throws Exception {
        JSONObject prior = accepted.optJSONObject("apple_tv_metadata");
        if ("native_apple_tv_signed_account_and_mediasession".equals(accepted.optString("source")))
            return AppleAccountBridge.sameCheckpoint(prior, event);
        if (!"native_apple_tv_watch_next_and_mediasession".equals(accepted.optString("source"))
                || AppleTVSource.movie(prior)
                || !AppleTVSource.identityAgrees(prior, event)) return false;
        boolean calibrated = AppleAccountBridge.calibrated(event);
        if ("https_response_date".equals(event.optString("event_time_basis")) && !calibrated)
            return false;
        double recordAt = prior.optDouble("engaged_at"),
                eventAt = event.optDouble(calibrated ? "source_event_at" : "engaged_at"),
                bookmark = prior.optDouble("bookmark");
        if (!Double.isFinite(recordAt)
                || recordAt <= 0
                || !Double.isFinite(eventAt)
                || eventAt <= 0
                || Math.abs(recordAt - eventAt) > 5
                || !Double.isFinite(bookmark)
                || Math.abs(bookmark - event.optDouble("bookmark")) > 3) return false;
        // Match the observed Watch Next checkpoint, not a projected post-seek clock.
        // The caller separately requires a fresh signed response and live seek anchor.
        JSONObject record =
                new JSONObject()
                        .put("time", recordAt)
                        .put("position", bookmark)
                        .put("duration", prior.getDouble("duration"))
                        .put("state", "PLAYING");
        return AppleAccountBridge.clockMatches(event, record);
    }

    /** A fresh device seek anchor can rebind an independently matched signed checkpoint. */
    static JSONObject seek(
            JSONObject accepted,
            JSONObject previous,
            JSONObject local,
            JSONArray events,
            JSONObject anchor,
            double boundary)
            throws Exception {
        if (accepted == null
                || previous == null
                || !live(anchor, local)
                || !"PLAYING".equals(local.optString("state"))
                || !("native_apple_tv_signed_account_and_mediasession"
                                .equals(accepted.optString("source"))
                        || "native_apple_tv_watch_next_and_mediasession"
                                .equals(accepted.optString("source")))
                || !accepted.optString("session_id").equals(local.optString("session_id"))
                || !previous.optString("session_id").equals(local.optString("session_id"))
                || AppleTVSource.boundary(previous, local)
                || Math.abs(AppleTVSource.playerDuration(accepted) - local.optDouble("duration"))
                        > 1) return null;
        double at = anchor.optDouble("anchor_at"),
                now = local.optDouble("time"),
                elapsed = now - previous.optDouble("time"),
                movement = local.optDouble("position") - previous.optDouble("position");
        if (!Double.isFinite(boundary)
                || boundary <= 0
                || !Double.isFinite(at)
                || at < boundary - 2
                || at > now + 2
                || now - at > 120
                || elapsed <= 0
                || elapsed > 30
                || movement <= 0
                || Math.abs(movement - elapsed * local.optDouble("speed", 1)) > 3) return null;
        JSONObject prior = accepted.optJSONObject("apple_tv_metadata"), selected = null;
        if (!AppleTVSource.canonical(prior)) return null;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            if (!AppleAccountBridge.fresh(event, now) || event.optBoolean("account_completed"))
                continue;
            if (AppleTVSource.durationAgrees(event, local)
                    && !AppleTVSource.identityAgrees(prior, event)) return null;
            if (!seekCheckpoint(accepted, event) || !AppleTVSource.durationAgrees(event, local))
                continue;
            selected = event;
        }
        return selected == null
                ? null
                : new JSONObject(selected.toString())
                        .put("seek_anchor_verified", true)
                        .put("seek_anchor_at", at);
    }

    static JSONObject prior(JSONObject viewing) throws Exception {
        JSONObject meta = viewing.optJSONObject("last_apple_tv_metadata");
        return meta == null
                ? viewing.getJSONObject("mapping").getJSONObject("apple_tv_metadata")
                : meta;
    }

    static boolean publishedEvent(JSONObject viewing, JSONObject row, JSONObject anchor) {
        try {
            if (!known(viewing, row)
                    || Math.abs(anchor.getDouble("anchor_at") - row.getDouble("engaged_at")) > 5
                    || Math.abs(anchor.getDouble("position") - row.getDouble("bookmark")) > 3)
                return false;
            JSONObject prior = viewing.optJSONObject("last_apple_tv_metadata");
            if (prior == null)
                prior = viewing.getJSONObject("mapping").getJSONObject("apple_tv_metadata");
            if (!prior.optBoolean("account_event_bound")
                    || !AppleTVSource.identityAgrees(prior, row)) return false;
            if (!AppleAccountBridge.sameEventTime(prior, row)) return false;
            for (String key :
                    new String[] {
                        "bookmark", "content_bookmark", "asset_duration", "clock_offset"
                    }) {
                double a = prior.optDouble(key), b = row.optDouble(key);
                if (!Double.isFinite(a) || !Double.isFinite(b) || Math.abs(a - b) > .001)
                    return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Fresh bound initial events can establish identity before a content cursor. */
    static JSONObject zeroStart(
            JSONArray events, JSONObject local, JSONObject anchor, double boundary)
            throws Exception {
        boolean paused = "PAUSED".equals(local.optString("state"));
        if (events == null
                || !Double.isFinite(boundary)
                || !Double.isFinite(local.optDouble("duration"))
                || !live(anchor, local)
                || !("PLAYING".equals(local.optString("state")) || paused)
                || Math.abs(local.optDouble("speed", 1) - (paused ? 0 : 1)) > .001
                || Math.abs(anchor.optDouble("speed") - (paused ? 0 : 1)) > .001
                || paused
                        && !(local.optDouble("position") >= 0
                                && local.optDouble("position") <= 30
                                && anchor.optDouble("position") <= 30)) return null;
        JSONObject selected = null;
        double origin = anchor.optDouble("anchor_at") - anchor.optDouble("position"),
                now = local.optDouble("time");
        // A later original state can reaffirm the same start after a bootstrap
        // clock correction. Old anchors still cannot cross a real boundary;
        // the signed event must independently agree with this origin below.
        if (!Double.isFinite(origin)
                || origin < boundary - 30 && anchor.optDouble("anchor_at") < boundary - 2)
            return null;
        for (int i = 0; i < events.length(); i++) {
            JSONObject row = events.getJSONObject(i);
            double duration = row.optDouble("duration"),
                    asset = row.optDouble("asset_duration"),
                    at = row.optDouble("engaged_at"),
                    padding = asset - duration,
                    upper = padding + 7;
            boolean movie = AppleTVSource.movie(row),
                    trimmed = movie && Math.abs(duration - local.optDouble("duration")) > 1;
            double shift = trimmed ? asset - local.optDouble("duration") : 0, lag = at - origin;
            boolean originMatches =
                    trimmed
                            ? Double.isFinite(shift)
                                    && shift >= 0
                                    && shift <= padding
                                    && Math.abs(lag + shift) <= 7
                            : lag >= -2 && lag <= 30;
            if (!row.optBoolean("content_cursor_pending")
                    || row.optBoolean("account_completed")
                    || row.has("content_bookmark")
                    || row.has("clock_offset")
                    || !AppleAccountBridge.fresh(row, now)
                    || !AppleTVSource.canonical(row)
                    || row.optDouble("bookmark") != 0
                    || !Double.isFinite(duration)
                    || duration <= 0
                    || duration > 86400
                    || (!trimmed && Math.abs(duration - local.optDouble("duration")) > 1)
                    || !Double.isFinite(asset)
                    || padding < 0
                    || upper > Math.min(900, duration * (1 - Engine.WATCHED_FRACTION))
                    || !Double.isFinite(at)
                    || at <= 0
                    || at > now + 2
                    || now - origin > asset + 7
                    || !originMatches
                    || anchor.optDouble("position") > asset + 2
                    || local.optDouble("position") > asset + 2) continue;
            if (selected != null && !AppleTVSource.identityAgrees(selected, row)) return null;
            selected =
                    new JSONObject(row.toString())
                            .put("zero_start_verified", true)
                            .put("content_offset_upper_bound", upper)
                            .put("initial_event_lag_seconds", at - origin);
            if (movie)
                selected.put("movie_clock_verified", true)
                        .put("player_duration", local.getDouble("duration"))
                        .put("initial_player_trim", shift);
        }
        return selected;
    }

    static JSONObject select(
            JSONObject viewing,
            JSONArray records,
            JSONArray events,
            JSONObject local,
            JSONObject anchor,
            double boundary)
            throws Exception {
        if (!live(anchor, local)) return null;
        JSONObject selected = null;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            if (AppleTVSource.movie(event) && known(viewing, event))
                event = AppleTVSource.inheritMovieClock(event, prior(viewing), local);
            double at = event.optDouble("engaged_at"),
                    origin = anchor.optDouble("anchor_at"),
                    bookmark = event.optDouble("bookmark"),
                    content = event.optDouble("content_bookmark"),
                    duration = event.optDouble("duration"),
                    asset = event.optDouble("asset_duration"),
                    offset = event.optDouble("clock_offset");
            if (!AppleAccountBridge.fresh(event, local.optDouble("time"))
                    || !Double.isFinite(origin)
                    || !Double.isFinite(at)
                    || at <= 0
                    || at > local.optDouble("time") + 2
                    || origin < at - 5
                    || origin < boundary - 2
                    || !Double.isFinite(duration)
                    || duration <= 0
                    || !Double.isFinite(bookmark)
                    || bookmark < 0
                    || !Double.isFinite(content)
                    || content < 0
                    || content > duration + 1
                    || !Double.isFinite(offset)
                    || offset < -1
                    || offset > 900
                    || !Double.isFinite(asset)
                    || asset < duration - 1
                    || asset > duration + 900
                    || bookmark > asset + 1
                    || Math.abs(bookmark - content - offset) > .01
                    || !Double.isFinite(local.optDouble("duration"))
                    || !AppleTVSource.durationAgrees(event, local)
                    || local.optDouble("position") > asset + 2) continue;
            boolean corroborated = false;
            for (int j = 0; j < records.length(); j++) {
                JSONObject row = records.getJSONObject(j);
                double recordAt = row.optDouble("engaged_at"), raw = anchor.optDouble("position");
                if (!AppleTVSource.identityAgrees(row, event) || !Double.isFinite(recordAt))
                    continue;
                boolean sameBookmark =
                        Math.abs(raw - bookmark) <= 3
                                && recordAt >= at - 5
                                && recordAt <= origin + 5
                                && (Math.abs(row.optDouble("bookmark") - bookmark) <= 3
                                        || Math.abs(row.optDouble("bookmark") - content) <= 3);
                // Apple may leave its account checkpoint behind a later local
                // pause/resume. Require the exact new local anchor and a live
                // local clock proof; progress since the signed checkpoint must
                // fit elapsed time, so a jump/rewind cannot create this proof.
                boolean localResume =
                        AppleTVSource.clockAgrees(row, local)
                                && Math.abs(recordAt - origin) <= 5
                                && Math.abs(row.optDouble("bookmark") - raw) <= 3
                                && raw >= bookmark - 3
                                && raw - bookmark <= origin - at + 5;
                if (sameBookmark || localResume) corroborated = true;
            }
            if (!corroborated && !publishedEvent(viewing, event, anchor)) continue;
            if (selected != null && !AppleTVSource.identityAgrees(selected, event)) return null;
            selected = event;
        }
        if (selected == null || !known(viewing, selected)) return null;
        return new JSONObject(selected.toString())
                .put("resume_anchor_verified", true)
                .put("resume_anchor_at", anchor.getDouble("anchor_at"))
                .put("resume_anchor_position", anchor.getDouble("position"));
    }
}
