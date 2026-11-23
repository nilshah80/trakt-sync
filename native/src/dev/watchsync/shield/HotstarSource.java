package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Recover missing Cast identity from local metadata. Never fetch or retain a stream URI. */
final class HotstarSource {
    final Context context;JSONObject programme;boolean held;
    HotstarSource(Context c){context=c;}
    static JSONObject ids(String value)throws Exception{
        URI uri=new URI(value==null?"":value);String host=uri.getHost();
        if(!"https".equals(uri.getScheme())||host==null||!host.toLowerCase(Locale.ROOT).endsWith(".cdn.hotstar.com")||uri.getUserInfo()!=null)throw new IllegalArgumentException("Unrecognized Hotstar media origin");
        String path=uri.getRawPath()==null?"":uri.getRawPath();
        Matcher m=Pattern.compile("^/(?:videos/)?hotstarint/v3/([0-9]{8,12})/([0-9]{8,12})/").matcher(path);
        // The alternate CDN layout keeps the same public show/episode pair
        // before its version marker. Ignore the asset suffix and signed query.
        if(!m.find())m=Pattern.compile("^/videos/hotstar/[A-Za-z0-9_-]{1,128}/([0-9]{8,12})/([0-9]{8,12})/v3/").matcher(path);
        else return pair(m);
        if(!m.find())throw new IllegalArgumentException("Hotstar canonical episode path unavailable");
        return pair(m);
    }
    private static JSONObject pair(Matcher m)throws Exception{
        if(m.group(1).equals(m.group(2)))throw new IllegalArgumentException("Hotstar series reused as episode");
        return new JSONObject().put("show_id",m.group(1)).put("episode_id",m.group(2));
    }
    static boolean labelsAgree(String castId,String castTitle,String localId,String localTitle){return (castId.isEmpty()||castId.equals(localId))&&(castTitle.isEmpty()||Catalog.normalized(castTitle).equals(Catalog.normalized(localTitle)));}
    static boolean confirmedFinished(JSONObject p){
        if(p==null||!"JioHotstar".equals(p.optString("app"))||!"IDLE".equals(p.optString("state"))||!"FINISHED".equals(p.optString("idle_reason"))||!"native_hotstar_bound_cast_terminal".equals(p.optString("source"))||p.optBoolean("ad_break")||p.optString("session_id").isEmpty()||!p.optString("provider_id").matches("[0-9]{8,12}"))return false;
        double duration=p.optDouble("duration"),position=p.optDouble("position"),time=p.optDouble("time");return Double.isFinite(duration)&&duration>0&&duration<=86400&&Double.isFinite(position)&&position>=0&&position<=duration+3&&Double.isFinite(time)&&time>0;
    }
    JSONObject hold(JSONObject cast,String reason)throws Exception{held=true;return new JSONObject(cast.toString()).put("state","IDENTITY_HOLD").put("hold_reason",reason);}
    JSONObject poll(JSONObject cast)throws Exception{
        if("IDLE".equals(cast.optString("state"))){if(!held&&!cast.optBoolean("ad_break")&&programme!=null&&cast.optDouble("time")>=programme.optDouble("time")&&cast.optDouble("time")-programme.optDouble("time")<=30&&programme.optString("session_id").equals(cast.optString("session_id"))&&Math.abs(programme.optDouble("duration")-cast.optDouble("duration"))<=1&&Double.isFinite(cast.optDouble("position",programme.optDouble("position")))&&cast.optDouble("position",programme.optDouble("position"))>=0&&cast.optDouble("position",programme.optDouble("position"))<=programme.optDouble("duration")+3&&labelsAgree(cast.optString("provider_id"),cast.optString("title"),programme.optString("provider_id"),programme.optString("title")))return new JSONObject(programme.toString()).put("time",cast.getDouble("time")).put("position",cast.optDouble("position",programme.optDouble("position"))).put("state","IDLE").put("idle_reason",cast.optString("idle_reason")).put("source","native_hotstar_bound_cast_terminal");return hold(cast,"hotstar_unverified_terminal_identity");}
        if(cast.optBoolean("ad_break")||!cast.optBoolean("seek_available"))return hold(cast,"hotstar_ad_or_nonseekable");
        if(!cast.optString("provider_id").isEmpty()&&!cast.optString("title").isEmpty()){held=false;cast.put("source","native_hotstar_pinned_cast");programme=new JSONObject(cast.toString());return cast;}
        MediaSessionManager manager=(MediaSessionManager)context.getSystemService(Context.MEDIA_SESSION_SERVICE);JSONObject result=null;
        for(MediaController c:manager.getActiveSessions(new ComponentName(context,PlaybackAccess.class))){
            if(!"in.startv.hotstar".equals(c.getPackageName()))continue;MediaMetadata meta=c.getMetadata();PlaybackState state=c.getPlaybackState();if(meta==null||state==null)continue;
            if(meta.getLong("android.media.metadata.ADVERTISEMENT")==1)return hold(cast,"hotstar_local_advertisement");
            JSONObject identity;try{identity=ids(meta.getString(MediaMetadata.METADATA_KEY_MEDIA_URI));}catch(Exception e){return hold(cast,"hotstar_local_episode_id_unavailable");}
            String title=meta.getString(MediaMetadata.METADATA_KEY_TITLE),id=identity.getString("episode_id");
            if(title==null||!title.matches("S[1-9][0-9]*\\s+E[1-9][0-9]*\\s+.+")||!labelsAgree(cast.optString("provider_id"),cast.optString("title"),id,title))return hold(cast,"hotstar_local_identity_conflict");
            double raw=state.getPosition()/1000.0,projected=PrimeSource.project(raw,state.getState(),state.getPlaybackSpeed(),android.os.SystemClock.elapsedRealtime()-state.getLastPositionUpdateTime());
            if(!Double.isFinite(PlaybackClocks.matchedCast(cast.optDouble("position"),raw,projected))||Math.abs(meta.getLong(MediaMetadata.METADATA_KEY_DURATION)/1000.0-cast.optDouble("duration"))>1||!PlexSource.stateAgrees(cast.optString("state"),state.getState()))return hold(cast,"hotstar_local_clock_or_state_conflict");
            if(result!=null)return hold(cast,"hotstar_ambiguous_local_sessions");
            result=new JSONObject(cast.toString()).put("provider_id",id).put("hotstar_show_id",identity.getString("show_id")).put("title",title).put("source","native_hotstar_matching_mediasession_and_cast");
        }
        if(result==null)return hold(cast,"hotstar_local_metadata_unavailable");held=false;programme=result;return result;
    }
}
