package dev.watchsync.shield;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;

/** Internal metadata only; Apple credentials remain in a dedicated account vault. */
final class AppleAccountBridge {
    static final Uri URI=Uri.parse("content://dev.watchsync.shield.accounts.apple/status");final Context context;final Store store;double lastRefresh=-1000,retryAt,recoveryUntil;int failures,recoveryRequests;
    AppleAccountBridge(Context c,Store s){context=c;store=s;}
    void beginRecovery(double now){if(now>=recoveryUntil){recoveryUntil=now+120;recoveryRequests=0;}}
    void recovered(){recoveryUntil=0;}
    boolean recovering(double now){return now<recoveryUntil&&recoveryRequests<6;}
    double interval(JSONObject local,double now){return "PLAYING".equals(local.optString("state"))?(recovering(now)?20:60):180;}
    static boolean fresh(JSONObject m,double now){double at=m.optDouble("account_read_at");return m.optBoolean("account_event_bound")&&"dev.watchsync.shield".equals(m.optString("reader_package"))&&Double.isFinite(at)&&now-at>=-2&&now-at<=125;}
    static boolean eligible(JSONObject m,JSONObject local,double boundary){return clockAgrees(m,local)&&m.optDouble("engaged_at")>=boundary-2;}
    /** Renew only an already verified, uninterrupted viewing; this cannot acquire an episode. */
    static boolean continuesAccepted(JSONObject programme,JSONObject previous,JSONObject local,JSONObject row){
        if(programme==null||previous==null||!programme.optString("session_id").equals(local.optString("session_id"))||!previous.optString("session_id").equals(local.optString("session_id"))||AppleTVSource.boundary(previous,local)||Math.abs(programme.optDouble("duration")-local.optDouble("duration"))>1||!("PLAYING".equals(local.optString("state"))||"PAUSED".equals(local.optString("state")))||!fresh(row,local.optDouble("time")))return false;
        JSONObject accepted=programme.optJSONObject("apple_tv_metadata");if(accepted==null||!accepted.optBoolean("account_event_bound")||!AppleTVSource.identityAgrees(accepted,row))return false;
        for(String field:new String[]{"engaged_at","bookmark","content_bookmark","asset_duration","clock_offset"}){double a=accepted.optDouble(field),b=row.optDouble(field);if(!Double.isFinite(a)||!Double.isFinite(b)||Math.abs(a-b)>.001)return false;}
        return true;
    }
    static boolean clockAgrees(JSONObject m,JSONObject local){double now=local.optDouble("time"),duration=m.optDouble("duration"),assetDuration=m.optDouble("asset_duration"),offset=m.optDouble("clock_offset"),bookmark=m.optDouble("bookmark"),content=m.optDouble("content_bookmark"),at=m.optDouble("engaged_at"),position=local.optDouble("position"),age=now-at;String state=local.optString("state");if(!fresh(m,now)||!AppleTVSource.publicId(m.optString("episode_id"))||!AppleTVSource.publicId(m.optString("series_id"))||m.optInt("season")<1||m.optInt("episode")<1||m.optString("series_name").isEmpty()||m.optString("episode_name").isEmpty()||!Double.isFinite(duration)||!Double.isFinite(assetDuration)||!Double.isFinite(offset)||!Double.isFinite(bookmark)||!Double.isFinite(content)||!Double.isFinite(position)||!Double.isFinite(age)||duration<=0||Math.abs(local.optDouble("duration")-duration)>1||assetDuration<duration-1||assetDuration>duration+900||position<0||position>assetDuration+2||bookmark<0||bookmark>assetDuration+1||content<0||content>duration+1||offset< -1||offset>900||Math.abs(bookmark-content-offset)>.01||age< -2||age>1800)return false;return "PLAYING".equals(state)?Math.abs(bookmark+Math.max(0,age)-position)<=5:"PAUSED".equals(state)&&age<=120&&Math.abs(bookmark-position)<=3;}
    JSONArray poll(JSONObject local,String known)throws Exception{
        double now=Store.now();JSONObject data=new JSONObject();try{try(Cursor c=context.getContentResolver().query(URI,null,null,null,null)){if(c!=null&&c.moveToFirst())data=new JSONObject(c.getString(0));}
            String phase=data.optString("phase");if("account_metadata".equals(phase)||"session_saved".equals(phase)){failures=0;retryAt=0;}else if("sign_in_required".equals(phase))retryAt=Math.max(retryAt,data.optDouble("updated_at_epoch_ms")/1000+900);
            boolean recovery=recovering(now);double interval=interval(local,now);if(now-lastRefresh>=interval&&now>=retryAt){Bundle extras=new Bundle();extras.putDouble("expected_duration",local.optDouble("duration",0));extras.putBoolean("recovery",recovery);context.getContentResolver().call(URI,"refresh",known,extras);lastRefresh=now;if(recovery)recoveryRequests++;}
            store.put("apple_account_status",new JSONObject().put("phase",phase.isEmpty()?"waiting_for_account_metadata":phase).put("at",now).put("last_refresh",lastRefresh).put("retry_at",retryAt).put("playing_refresh_seconds",60).put("current_refresh_seconds",interval).put("recovery_until",recoveryUntil).put("recovery_requests",recoveryRequests).put("credentials_in_account_vault",true));
        }catch(Exception e){if(now>=retryAt){failures++;retryAt=now+Math.min(900,60*Math.pow(2,Math.min(failures-1,4)));}store.put("apple_account_status",new JSONObject().put("phase","account_reader_unavailable").put("at",now).put("retry_at",retryAt));return new JSONArray();}
        JSONArray rows=data.optJSONArray("native_metadata"),result=new JSONArray();if(rows!=null)for(int i=0;i<Math.min(rows.length(),4);i++){JSONObject m=rows.optJSONObject(i);if(m!=null&&fresh(m,local.optDouble("time")))result.put(m);}return result;
    }
}
