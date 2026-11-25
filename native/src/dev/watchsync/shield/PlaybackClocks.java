package dev.watchsync.shield;

/** Some players publish an already-advancing position with a coarse update timestamp. */
final class PlaybackClocks {
    static double matchedCast(double cast,double raw,double projected){
        if(!Double.isFinite(cast)||cast<0||!Double.isFinite(raw)||raw<0)return Double.NaN;
        return PlexSource.clocksAgree(cast,raw)||PlexSource.clocksAgree(cast,projected)?cast:Double.NaN;
    }
    /** Return an Android clock observed now; a Cast packet only corroborates it. */
    static double matchedLocal(double cast,double raw,double projected){
        if(!Double.isFinite(cast)||cast<0||!Double.isFinite(raw)||raw<0)return Double.NaN;
        boolean r=PlexSource.clocksAgree(cast,raw),p=PlexSource.clocksAgree(cast,projected);
        if(p&&(!r||Math.abs(projected-cast)<Math.abs(raw-cast)))return projected;
        return r?raw:Double.NaN;
    }
}
