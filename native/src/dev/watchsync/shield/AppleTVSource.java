package dev.watchsync.shield;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local Apple TV episode identity; the playback clock never comes from Watch Next. */
final class AppleTVSource implements java.io.Closeable {
    static final String PACKAGE="com.apple.atve.androidtv.appletv";
    static final Uri PROGRAMS=Uri.parse("content://android.media.tv/watch_next_program");
    static final String PERMISSION="android.permission.READ_TV_LISTINGS";
    static final String[] COLUMNS={"package_name","title","episode_title","season_display_number","episode_display_number","duration_millis","last_playback_position_millis","last_engagement_time_utc_millis","watch_next_type","type","intent_uri","content_id"};
    final Context context;final Store store;final ContentObserver observer;
    volatile boolean dirty=true;boolean registered;double readAt;long queries;JSONArray rows=new JSONArray();
    JSONObject programme,previous,terminal;String candidate="";double candidateAt;int confirmations;
    AppleTVSource(Context c,Store s,Runnable wake){context=c;store=s;observer=new ContentObserver(null){public void onChange(boolean self){dirty=true;wake.run();}};}
    static boolean publicId(String id){return id!=null&&id.matches("umc\\.cmc\\.[a-z0-9]{10,64}");}
    static HashSet<String> ids(String text){HashSet<String> result=new HashSet<>();Matcher m=Pattern.compile("umc\\.cmc\\.[a-z0-9]{10,64}").matcher(text==null?"":text);while(m.find())result.add(m.group());return result;}
    static JSONObject metadata(String title,String episode,String season,String number,double duration,String intent,String content)throws Exception{
        HashSet<String> series=ids(content),episodes=ids(intent);if(series.size()!=1)throw new IllegalArgumentException("Apple series ID unavailable");episodes.removeAll(series);
        if(episodes.size()!=1||title==null||title.trim().isEmpty()||episode==null||episode.trim().isEmpty()||season==null||number==null||!season.matches("[1-9][0-9]{0,3}")||!number.matches("[1-9][0-9]{0,4}")||!Double.isFinite(duration)||duration<=0)throw new IllegalArgumentException("Apple regular TV identity unavailable");
        return new JSONObject().put("episode_id",episodes.iterator().next()).put("series_id",series.iterator().next()).put("series_name",title.trim()).put("episode_name",episode.trim()).put("season",Integer.parseInt(season)).put("episode",Integer.parseInt(number)).put("duration",duration);
    }
    static boolean identityAgrees(JSONObject a,JSONObject b){return a!=null&&b!=null&&a.optString("episode_id").equals(b.optString("episode_id"))&&a.optString("series_id").equals(b.optString("series_id"))&&a.optInt("season")==b.optInt("season")&&a.optInt("episode")==b.optInt("episode")&&Catalog.normalized(a.optString("series_name")).equals(Catalog.normalized(b.optString("series_name")))&&Catalog.normalized(a.optString("episode_name")).equals(Catalog.normalized(b.optString("episode_name")))&&Math.abs(a.optDouble("duration")-b.optDouble("duration"))<=1;}
    static boolean clockAgrees(JSONObject row,JSONObject local){
        double now=local.optDouble("time"),position=local.optDouble("position"),duration=local.optDouble("duration"),bookmark=row.optDouble("bookmark",-1),age=now-row.optDouble("engaged_at",0);String state=local.optString("state");
        if(!Double.isFinite(position)||!Double.isFinite(duration)||!Double.isFinite(bookmark)||!Double.isFinite(age)||position<0||duration<=0||bookmark<0||bookmark>duration+1||position>duration+2||Math.abs(duration-row.optDouble("duration"))>1||age< -2||age>1800)return false;
        if("PLAYING".equals(state))return Math.abs(bookmark+Math.max(0,age)-position)<=5;
        return "PAUSED".equals(state)&&age<=120&&Math.abs(bookmark-position)<=3;
    }
    static JSONObject select(JSONArray rows,JSONObject local)throws Exception{
        JSONObject selected=null;for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);if(!clockAgrees(row,local))continue;if(selected!=null&&!identityAgrees(selected,row))throw new IllegalArgumentException("Ambiguous Apple episode bookmarks");selected=row;}return selected;
    }
    static boolean boundary(JSONObject prior,JSONObject local){if(prior==null)return false;double elapsed=local.optDouble("time")-prior.optDouble("time"),expected="PLAYING".equals(prior.optString("state"))?Math.max(0,elapsed)*Math.max(0,prior.optDouble("speed",1)):0;return elapsed<0||elapsed>30||Math.abs(local.optDouble("position")-prior.optDouble("position")-expected)>8;}
    static boolean mayRetain(JSONObject programme,JSONObject previous,JSONObject local,JSONArray rows)throws Exception{
        if(programme==null||previous==null||!programme.optString("session_id").equals(local.optString("session_id"))||Math.abs(programme.optDouble("duration")-local.optDouble("duration"))>1||boundary(previous,local))return false;
        for(int i=0;i<rows.length();i++)if(identityAgrees(programme.optJSONObject("apple_tv_metadata"),rows.getJSONObject(i)))return true;return false;
    }
    static String text(Cursor c,String field){int i=c.getColumnIndex(field);return i<0||c.isNull(i)?null:c.getString(i);}
    static long number(Cursor c,String field){int i=c.getColumnIndex(field);return i<0||c.isNull(i)?-1:c.getLong(i);}
    void readRows()throws Exception{
        if(!dirty&&Store.now()-readAt<60)return;dirty=false;JSONArray result=new JSONArray();queries++;
        try(Cursor c=context.getContentResolver().query(PROGRAMS,COLUMNS,null,null,null)){
            if(c!=null)while(c.moveToNext()){
                if(!PACKAGE.equals(text(c,"package_name"))||number(c,"type")!=3||number(c,"watch_next_type")!=0)continue;
                try{result.put(metadata(text(c,"title"),text(c,"episode_title"),text(c,"season_display_number"),text(c,"episode_display_number"),number(c,"duration_millis")/1000.0,text(c,"intent_uri"),text(c,"content_id")).put("bookmark",number(c,"last_playback_position_millis")/1000.0).put("engaged_at",number(c,"last_engagement_time_utc_millis")/1000.0));}catch(IllegalArgumentException ignored){}
            }
        }catch(Exception e){dirty=true;rows=new JSONArray();throw e;}rows=result;readAt=Store.now();
    }
    void report(String phase,JSONObject local,JSONObject selected)throws Exception{
        JSONObject s=new JSONObject().put("phase",phase).put("at",Store.now()).put("local_only",true).put("tv_queries",queries).put("apple_episode_rows",rows.length()).put("safety_poll_seconds",60).put("change_observer",true);
        if(local!=null)s.put("state",local.optString("state")).put("position",local.optDouble("position")).put("duration",local.optDouble("duration"));
        if(selected!=null)s.put("episode_id",selected.optString("episode_id")).put("bookmark_age_seconds",Store.now()-selected.optDouble("engaged_at"));store.put("apple_tv_status",s);
    }
    JSONObject hold(JSONObject local,String reason)throws Exception{report(reason,local,null);return new JSONObject().put("app","Apple TV").put("time",Store.now()).put("state","IDENTITY_HOLD").put("hold_reason",reason);}
    JSONObject point(JSONObject local,JSONObject meta)throws Exception{return new JSONObject(local.toString()).put("provider_id","apple_tv:"+meta.getString("episode_id")).put("title","S"+meta.getInt("season")+" E"+meta.getInt("episode")+" "+meta.getString("episode_name")).put("apple_tv_metadata",new JSONObject(meta.toString())).put("source","native_apple_tv_watch_next_and_mediasession");}
    static boolean castTerminal(JSONObject cast,JSONObject programme){return cast!=null&&programme!=null&&"Apple TV".equals(cast.optString("app"))&&"IDLE".equals(cast.optString("state"))&&!programme.optString("cast_session_id").isEmpty()&&programme.optString("cast_session_id").equals(cast.optString("session_id"))&&Math.abs(programme.optDouble("duration")-cast.optDouble("duration"))<=1&&cast.optDouble("time")>=programme.optDouble("time")-2;}
    JSONObject ended(String reason)throws Exception{if(terminal==null)terminal=new JSONObject(programme.toString()).put("state","IDLE").put("idle_reason",reason);return new JSONObject(terminal.toString()).put("time",Store.now());}
    JSONObject poll(JSONObject cast)throws Exception{
        MediaSessionManager manager=(MediaSessionManager)context.getSystemService(Context.MEDIA_SESSION_SERVICE);MediaController apple=null;String other="";
        for(MediaController c:manager.getActiveSessions(new ComponentName(context,PlaybackAccess.class))){PlaybackState p=c.getPlaybackState();if(PACKAGE.equals(c.getPackageName())){if(apple!=null)return hold(null,"apple_multiple_local_sessions");apple=c;}else if(p!=null&&p.getState()==PlaybackState.STATE_PLAYING)other=c.getPackageName();}
        boolean explicit=cast!=null&&"Apple TV".equals(cast.optString("app"));
        if(!other.isEmpty()){programme=previous=terminal=null;candidate="";return explicit?new JSONObject().put("app",other).put("time",Store.now()):null;}
        if(apple==null){if(programme!=null){previous=null;return ended("LOCAL_APPLE_SESSION_REMOVED");}return explicit?hold(null,"apple_local_session_unavailable"):null;}
        PlaybackState state=apple.getPlaybackState();MediaMetadata media=apple.getMetadata();if(state==null)return explicit?hold(null,"apple_local_metadata_unavailable"):null;
        if(castTerminal(cast,programme))return ended("BOUND_APPLE_CAST_"+cast.optString("idle_reason","IDLE"));
        if(terminal!=null){if(state.getState()!=PlaybackState.STATE_PLAYING)return ended(terminal.optString("idle_reason"));programme=previous=terminal=null;candidate="";confirmations=0;}
        if(state.getState()==PlaybackState.STATE_STOPPED||state.getState()==PlaybackState.STATE_NONE){if(programme!=null)return ended("LOCAL_APPLE_SESSION_STOPPED");return explicit?hold(null,"apple_stopped_without_identity"):null;}
        if(media==null)return explicit?hold(null,"apple_local_metadata_unavailable"):null;
        if(!explicit&&state.getState()!=PlaybackState.STATE_PLAYING)return null;
        String playback=state.getState()==PlaybackState.STATE_PLAYING?"PLAYING":state.getState()==PlaybackState.STATE_PAUSED?"PAUSED":"BUFFERING";
        double duration=media.getLong(MediaMetadata.METADATA_KEY_DURATION)/1000.0,position=PrimeSource.project(state.getPosition()/1000.0,state.getState(),state.getPlaybackSpeed(),android.os.SystemClock.elapsedRealtime()-state.getLastPositionUpdateTime());
        JSONObject local=new JSONObject().put("app","Apple TV").put("time",Store.now()).put("state",playback).put("position",position).put("duration",duration).put("speed",state.getPlaybackSpeed()).put("session_id","apple:"+Integer.toHexString(apple.getSessionToken().hashCode()));
        if(context.checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED)return hold(local,"apple_tv_listing_permission_required");
        if(!registered){try{context.getContentResolver().registerContentObserver(PROGRAMS,true,observer);registered=true;}catch(SecurityException e){return hold(local,"apple_tv_observer_permission_required");}}
        if(!"PLAYING".equals(playback)&&!"PAUSED".equals(playback))return hold(local,"apple_buffering");
        if(cast!=null&&cast.has("duration")){double matched=PlaybackClocks.matchedCast(cast.optDouble("position"),state.getPosition()/1000.0,position);if(!Double.isFinite(matched)||Math.abs(cast.optDouble("duration")-duration)>1||!PlexSource.stateAgrees(cast.optString("state"),state.getState())||cast.optBoolean("ad_break")||!cast.optBoolean("seek_available"))return hold(local,"apple_cast_local_disagreement");local.put("position",matched).put("time",cast.optDouble("time",Store.now()));}
        try{readRows();}catch(Exception e){return hold(local,"apple_tv_records_unavailable");}
        JSONObject selected;try{selected=select(rows,local);}catch(IllegalArgumentException e){programme=previous=null;candidate="";return hold(local,"apple_ambiguous_bookmarks");}
        if(previous!=null&&(!previous.optString("session_id").equals(local.optString("session_id"))||boundary(previous,local)||Math.abs(previous.optDouble("duration")-duration)>1)){programme=null;candidate="";confirmations=0;}
        if(selected!=null){String key=selected.getString("episode_id")+"|"+local.getString("session_id");if(!candidate.equals(key)){candidate=key;confirmations=1;candidateAt=Store.now();}else confirmations++;
            if(programme!=null&&!identityAgrees(programme.optJSONObject("apple_tv_metadata"),selected))programme=null;
            if(confirmations>=2&&Store.now()-candidateAt>=4){JSONObject refreshed=point(local,selected);if(programme!=null&&identityAgrees(programme.optJSONObject("apple_tv_metadata"),selected)&&programme.has("cast_session_id"))refreshed.put("cast_session_id",programme.getString("cast_session_id"));programme=refreshed;}
        }
        if(programme!=null&&mayRetain(programme,previous==null?local:previous,local,rows)){
            JSONObject accepted=point(local,programme.getJSONObject("apple_tv_metadata"));if(cast!=null&&!cast.optString("session_id").isEmpty())accepted.put("cast_session_id",cast.optString("session_id"));else if(programme.has("cast_session_id"))accepted.put("cast_session_id",programme.getString("cast_session_id"));programme=accepted;previous=local;report("verified_local_episode",local,selected);return accepted;
        }
        previous=local;return hold(local,"apple_episode_clock_proof_pending");
    }
    public void close(){if(registered)context.getContentResolver().unregisterContentObserver(observer);}
}
