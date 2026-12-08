package dev.watchsync.shield;

import org.json.JSONObject;

/** Device-bound content identity can end a known viewing before the next Trakt match exists. */
final class CatalogBoundary {
    static String app(JSONObject mapping) {
        String id = mapping.optString("provider_id");
        if (id.matches("[0-9]{8,12}")) return "JioHotstar";
        if (id.matches("hotstar_trakt:[1-9][0-9]*")) return "JioHotstar";
        for (String[] pair :
                new String[][] {
                    {"prime:", "Prime Video"},
                    {"sony:", "Sony LIV"},
                    {"netflix:", "Netflix"},
                    {"plex:", "Plex"},
                    {"apple_tv:", "Apple TV"}
                }) if (id.startsWith(pair[0])) return pair[1];
        return "";
    }

    static String identity(JSONObject p) throws Exception {
        String app = p.optString("app"),
                id = p.optString("provider_id"),
                source = p.optString("source"),
                state = p.optString("reported_state", p.optString("state"));
        if (!("PLAYING".equals(state) || "PAUSED".equals(state))
                || p.optBoolean("ad_break")
                || p.optBoolean("same_episode_seek_pending")
                || p.optString("session_id").isEmpty()) return "";
        double at = p.optDouble("time"),
                pos = p.optDouble("position"),
                duration = p.optDouble("duration"),
                age = Store.now() - at;
        if (!Double.isFinite(at)
                || !Double.isFinite(pos)
                || pos < 0
                || pos > 86405
                || !Double.isFinite(age)
                || age < -5
                || age > 30) return "";
        boolean prime = "Prime Video".equals(app);
        if (prime
                && (!Double.isFinite(duration)
                        || duration < 0
                        || duration > 86400
                        || duration > 0 && pos > duration + 5)) return "";
        if (!prime
                && (!Double.isFinite(duration)
                        || duration <= 0
                        || duration > 86400
                        || pos > duration + 5)) return "";
        if (("JioHotstar".equals(app)
                        || prime
                        || "Sony LIV".equals(app)
                        || "native_plex_matching_mediasession_and_pinned_cast".equals(source))
                && !p.optBoolean("seek_available")) return "";
        if ("JioHotstar".equals(app))
            if (HotstarAssetCatalog.SOURCE.equals(source)) {
                JSONObject meta = p.optJSONObject("hotstar_asset_metadata");
                return meta != null
                                && meta.optLong("episode_id") > 0
                                && meta.optLong("show_id") > 0
                                && !HotstarAssetCatalog.asset(p).isEmpty()
                                && HotstarAssetCatalog.METHOD.equals(meta.optString("method"))
                                && id.equals("hotstar_trakt:" + meta.optLong("episode_id"))
                                && p.optString("hotstar_asset_hash")
                                        .equals(meta.optString("asset_hash"))
                        ? id
                        : "";
            }
        if ("JioHotstar".equals(app))
            return id.matches("[0-9]{8,12}")
                            && !p.optString("title").isEmpty()
                            && ("native_hotstar_pinned_cast".equals(source)
                                    || "native_hotstar_matching_mediasession_and_cast"
                                            .equals(source)
                                    || "native_hotstar_bound_asset_and_mediasession_and_cast"
                                            .equals(source)
                                    || "native_hotstar_verified_local_mediasession".equals(source))
                    ? id
                    : "";
        if (prime)
            return PrimeCatalog.validGti(p.optString("prime_gti"))
                            && id.equals("prime:" + p.optString("prime_gti"))
                            && ("native_prime_matching_mediasession_and_pinned_cast".equals(source)
                                    || "native_prime_exact_local_mediasession".equals(source))
                    ? id
                    : "";
        if ("Sony LIV".equals(app))
            return p.optString("asset_stem").matches("(?i)Show_.+_Ep[0-9]+")
                            && id.equals("sony:" + p.optString("asset_stem"))
                            && ("native_media_session_and_cast".equals(source)
                                    || SonySource.LOCAL_SOURCE.equals(source))
                    ? id
                    : "";
        if ("Netflix".equals(app)) {
            JSONObject m = p.optJSONObject("netflix_metadata");
            if ("movie".equals(p.optString("media_type"))) {
                try {
                    NetflixMovieCatalog.live(p, m);
                    return id;
                } catch (Exception invalid) {
                    return "";
                }
            }
            return m != null
                            && m.optLong("netflix_id") > 0
                            && id.equals("netflix:" + m.optLong("netflix_id"))
                            && m.optBoolean("metadata_exact_episode_id")
                            && "native_netflix_mediasession_and_signed_account_metadata"
                                    .equals(source)
                    ? id
                    : "";
        }
        if ("Plex".equals(app)) {
            String guid = p.optString("plex_guid");
            if (PlexSource.episodeGuid(guid))
                return id.equals(PlexSource.providerId(guid))
                                && ("native_plex_bound_server_session".equals(source)
                                        || "native_plex_matching_mediasession_and_pinned_cast"
                                                .equals(source))
                        ? id
                        : "";
            if (!PlexSource.movieGuid(guid) || !"native_plex_bound_server_session".equals(source))
                return "";
            try {
                PlexMovieCatalog.live(p, p.getJSONObject("plex_metadata"));
                return id;
            } catch (Exception invalid) {
                return "";
            }
        }
        if ("Apple TV".equals(app)) {
            JSONObject m = p.optJSONObject("apple_tv_metadata");
            if (m == null
                    || !("native_apple_tv_signed_account_and_mediasession".equals(source)
                            || "native_apple_tv_player_label_and_mediasession".equals(source)
                            || "native_apple_tv_watch_next_and_mediasession".equals(source)))
                return "";
            if (AppleTVSource.movie(m)) {
                try {
                    AppleMovieCatalog.live(p, m);
                    return id;
                } catch (Exception invalid) {
                    return "";
                }
            }
            boolean canonical =
                    AppleTVSource.publicId(m.optString("episode_id"))
                            && AppleTVSource.publicId(m.optString("series_id"));
            return canonical && id.equals("apple_tv:" + m.optString("episode_id"))
                            || (canonical || ApplePlayerLabel.verifiedMetadata(m))
                                    && id.equals(ApplePlayerLabel.key(m))
                    ? id
                    : "";
        }
        return "";
    }

    static String change(JSONObject active, JSONObject p) throws Exception {
        if (active == null
                || active.optBoolean("ended")
                || !"IDENTITY_HOLD".equals(p.optString("state"))) return "";
        String asset = HotstarSource.assetBoundary(active, p);
        if (!asset.isEmpty()) return asset;
        if (!p.optBoolean("catalog_pending")) return "";
        JSONObject mapping = active.getJSONObject("mapping");
        String priorApp = app(mapping), next = identity(p);
        if (priorApp.isEmpty()
                || next.isEmpty()
                || p.optDouble("time") < active.optDouble("last_seen")) return "";
        if (priorApp.equals(p.optString("app"))) {
            if (next.equals(mapping.optString("provider_id"))) return "";
            if ("Apple TV".equals(priorApp)
                    && AppleTVSource.identityAgrees(
                            mapping.optJSONObject("apple_tv_metadata"),
                            p.optJSONObject("apple_tv_metadata"))) return "";
        }
        return active.getString("viewing")
                + "|"
                + p.getString("app")
                + "|"
                + next
                + "|"
                + p.getString("session_id");
    }
}
