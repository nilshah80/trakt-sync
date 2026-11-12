package dev.watchsync.shield;

/** Some players publish an already-advancing position with a coarse update timestamp. */
final class PlaybackClocks {
    static double matchedCast(double cast,double raw,double projected){
        if(!Double.isFinite(cast)||cast<0||!Double.isFinite(raw)||raw<0)return Double.NaN;
        return PlexSource.clocksAgree(cast,raw)||PlexSource.clocksAgree(cast,projected)?cast:Double.NaN;
    }
}
