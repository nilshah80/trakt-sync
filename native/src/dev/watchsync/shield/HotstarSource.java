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
    final Context context;JSONObject programme;
    HotstarSource(Context c){context=c;}
    static JSONObject ids(String value)throws Exception{
        URI uri=new URI(value==null?"":value);String host=uri.getHost();
        if(!"https".equals(uri.getScheme())||host==null||!host.toLowerCase(Locale.ROOT).endsWith(".cdn.hotstar.com")||uri.getUserInfo()!=null)throw new IllegalArgumentException("Unrecognized Hotstar media origin");
        Matcher m=Pattern.compile("/hotstarint/v3/([0-9]{8,12})/([0-9]{8,12})/").matcher(uri.getPath()==null?"":uri.getPath());
        if(!m.find()||m.group(1).equals(m.group(2)))throw new IllegalArgumentException("Hotstar canonical episode path unavailable");
        return new JSONObject().put("show_id",m.group(1)).put("episode_id",m.group(2));
    }
    static boolean labelsAgree(String castId,String castTitle,String localId,String localTitle){return (castId.isEmpty()||castId.equals(localId))&&(castTitle.isEmpty()||Catalog.normalized(castTitle).equals(Catalog.normalized(localTitle)));}
    JSONObject hold(JSONObject cast,String reason)throws Exception{return new JSONObject(cast.toString()).put("state","IDENTITY_HOLD").put("hold_reason",reason);}
    JSONObject poll(JSONObject cast)throws Exception{
        if(!cast.optString("provider_id").isEmpty()&&!cast.optString("title").isEmpty()){programme=new JSONObject(cast.toString());return cast;}
        if("IDLE".equals(cast.optString("state"))){if(programme!=null&&programme.optString("session_id").equals(cast.optString("session_id"))&&Math.abs(programme.optDouble("duration")-cast.optDouble("duration"))<=1)return new JSONObject(programme.toString()).put("time",cast.getDouble("time")).put("state","IDLE").put("idle_reason",cast.optString("idle_reason"));return hold(cast,"hotstar_unverified_terminal_identity");}
        if(cast.optBoolean("ad_break")||!cast.optBoolean("seek_available"))return hold(cast,"hotstar_ad_or_nonseekable");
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
        if(result==null)return hold(cast,"hotstar_local_metadata_unavailable");programme=result;return result;
    }
}
