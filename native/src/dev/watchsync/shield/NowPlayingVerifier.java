package dev.watchsync.shield;

import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded readback of accepted starts; never creates watched history. */
final class NowPlayingVerifier {
    interface Gateway {Http.Reply watching()throws Exception;}
    final Store store;final Gateway gateway;
    String viewing="";JSONObject state;
    NowPlayingVerifier(Store store,Gateway gateway){this.store=store;this.gateway=gateway;}
    void save()throws Exception{
        store.put("watching_check:"+viewing,state);
        store.put("now_playing_verification_status",new JSONObject(state.toString()).put("viewing",viewing).put("maximum_repairs_per_viewing",2).put("maximum_reads_per_start",4));
    }
    void suspend()throws Exception{
        if(state!=null&&(state.optInt("misses")>0||state.has("repair_source_time"))){state.remove("repair_source_time");state.put("misses",0).put("phase","suspended");save();}
    }
    boolean tick(Engine engine,String phase,boolean enabled)throws Exception{return tick(engine,phase,enabled,Store.now());}
    boolean tick(Engine engine,String phase,boolean enabled,double now)throws Exception{
        JSONObject active=engine.active;
        if(!NowPlayingLease.eligible(active,phase,enabled,now)){suspend();return false;}
        String current=active.getString("viewing");
        if(!current.equals(viewing)){viewing=current;state=store.get("watching_check:"+viewing);}
        JSONArray sent=store.rows("SELECT id,created,response,status FROM outbox WHERE viewing=? AND action='start' ORDER BY id DESC LIMIT 1",viewing);
        if(sent.length()!=1||!"sent".equals(sent.getJSONObject(0).optString("status")))return false;
        JSONObject start=sent.getJSONObject(0);long startId=start.getLong("id");double accepted=start.getDouble("created");
        try{double at=new JSONObject(start.optString("response","{}")).optDouble("accepted_at");if(Double.isFinite(at)&&at>0)accepted=at;}catch(Exception ignored){}
        if(!Double.isFinite(accepted)||accepted>now+2)return false;
        if(state==null||state.optLong("start_id")!=startId){
            int repairs=state==null?0:state.optInt("repairs");
            state=new JSONObject().put("start_id",startId).put("accepted_at",accepted).put("reads",0).put("matches",0).put("misses",0).put("repairs",repairs).put("next_at",accepted+15).put("phase","waiting_for_confirmation");save();
        }
        if(state.optBoolean("complete"))return false;
        if(state.has("repair_source_time")){
            // A new local observation must still be playing AFTER both GETs.
            // A stop/pause during network I/O is consumed before this can queue.
            double checked=state.optDouble("checked_at"),observed=state.optDouble("repair_source_time");
            if(now-checked>30){state.remove("repair_source_time");state.put("misses",0).put("next_at",now+15).put("phase","missing_confirmation_expired");save();return false;}
            if(active.optDouble("last_seen")<=observed)return false;
            store.db.beginTransaction();try{
                active.put("last_action",JSONObject.NULL);engine.queue("start");store.put("active",active);
                state.remove("repair_source_time");state.put("repairs",state.optInt("repairs")+1).put("complete",true).put("phase","repair_queued");save();
                store.event("now_playing_missing_repair_queued",MediaTarget.mapping(active.getJSONObject("mapping")).proof(new JSONObject().put("progress",engine.progress()).put("accepted_start_id",startId).put("missing_readbacks",2)));
                store.db.setTransactionSuccessful();
            }finally{store.db.endTransaction();}
            return true;
        }
        if(now<state.optDouble("next_at")||state.optInt("misses")>0&&active.optDouble("last_seen")<=state.optDouble("missing_source_time"))return false;
        if(state.optInt("reads")>=4){state.put("phase","verification_budget_exhausted").put("complete",true);save();return false;}
        state.put("reads",state.optInt("reads")+1).put("checked_at",now);
        Http.Reply reply;try{reply=gateway.watching();}catch(Exception e){failed(now,0,60);return false;}
        state.put("http_status",reply.code);MediaTarget target=MediaTarget.mapping(active.getJSONObject("mapping"));
        if(reply.code==200){
            JSONObject body;try{body=reply.object();if(!MediaTarget.known(body))throw new IllegalArgumentException();}catch(Exception e){failed(now,200,60);return false;}
            if(!target.matches(body)){state.put("phase","another_item_is_watching").put("complete",true).put("misses",0);save();return false;}
            int matches=state.optInt("matches")+1;state.remove("missing_source_time");state.put("matches",matches).put("misses",0).put("phase",matches>=2?"confirmed":"confirmed_waiting_for_settle_check").put("complete",matches>=2).put("next_at",Math.max(now+15,accepted+120));save();return false;
        }
        if(reply.code==204){
            if(state.optInt("repairs")>=2){state.put("phase","repair_budget_exhausted").put("complete",true);save();return false;}
            int misses=state.optInt("misses")+1;state.put("misses",misses).put("missing_source_time",active.getDouble("last_seen")).put("phase",misses>=2?"missing_confirmed_waiting_for_local_playback":"missing_waiting_for_second_read").put("next_at",now+15);
            if(misses>=2)state.put("repair_source_time",active.getDouble("last_seen"));
            save();return false;
        }
        failed(now,reply.code,reply.retryAfter);return false;
    }
    void failed(double now,int code,int retry)throws Exception{
        int reads=state.optInt("reads");state.put("http_status",code).put("misses",0).put("phase",reads>=4?"verification_budget_exhausted":"read_failed").put("complete",reads>=4).put("next_at",now+Math.max(code==429?retry:60,Math.min(300,60*Math.pow(2,reads-1))));save();
    }
}
