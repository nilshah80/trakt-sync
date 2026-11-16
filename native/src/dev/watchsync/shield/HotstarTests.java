package dev.watchsync.shield;

import org.json.JSONObject;

final class HotstarTests {
    static final String URL="https://assets.cdn.hotstar.com/videos/hotstarint/v3/12345678/87654321/asset/master.mpd?example=ignored";
    static void check(boolean x,String why){SelfTestRunner.check(x,why);}
    static boolean rejected(String value){try{HotstarSource.ids(value);return false;}catch(Exception e){return true;}}
    static void run(SelfTestRunner r){
        r.test("Hotstar extracts only canonical public episode identifiers",()->{JSONObject m=HotstarSource.ids(URL);check(m.length()==2&&m.getString("show_id").equals("12345678")&&m.getString("episode_id").equals("87654321")&&!m.toString().contains("ignored"),"URI or query leaked into identity");});
        r.test("Hotstar fallback rejects non-HTTPS media origins",()->{check(rejected(URL.replace("https:","http:")),"Plain HTTP accepted");});
        r.test("Hotstar fallback rejects lookalike origins",()->{check(rejected(URL.replace("assets.cdn.hotstar.com","assets.cdn.hotstar.com.evil.invalid"))&&rejected(URL.replace("assets.cdn.hotstar.com","evilcdn.hotstar.com")),"Untrusted origin accepted");});
        r.test("Hotstar fallback rejects userinfo in origin",()->{check(rejected(URL.replace("https://","https://someone@")),"Origin userinfo accepted");});
        r.test("Hotstar fallback rejects unknown stream layout",()->{check(rejected(URL.replace("hotstarint/v3/","unknown/")),"Unknown path accepted");});
        r.test("Hotstar fallback rejects a series ID reused as episode ID",()->{check(rejected(URL.replace("87654321","12345678")),"Series mistaken for episode");});
        r.test("Hotstar fallback accepts missing Cast identity",()->{check(HotstarSource.labelsAgree("","","87654321","S1 E8 Test"),"Missing identity could not recover");});
        r.test("Hotstar fallback never replaces conflicting content identity",()->{check(!HotstarSource.labelsAgree("11111111","","87654321","S1 E8 Test"),"Conflicting Cast identity overwritten");});
        r.test("Hotstar fallback never replaces a conflicting title",()->{check(!HotstarSource.labelsAgree("","S1 E7 Other","87654321","S1 E8 Test"),"Conflicting title overwritten");});
        r.test("Hotstar rich episode transition replaces the fallback terminal context",()->{HotstarSource source=new HotstarSource(null);JSONObject a=new JSONObject().put("provider_id","12345678").put("title","S1 E1 First").put("duration",100).put("position",50).put("seek_available",true).put("session_id","same-player").put("time",1).put("state","PLAYING");source.poll(a);source.poll(new JSONObject(a.toString()).put("provider_id","87654321").put("title","S1 E2 Second"));JSONObject end=source.poll(new JSONObject().put("provider_id","").put("title","").put("duration",100).put("position",50).put("seek_available",true).put("session_id","same-player").put("time",2).put("state","IDLE"));check(end.getString("provider_id").equals("87654321"),"Old episode inherited a new item terminal event");});
        r.test("Clock matching accepts already-advancing raw playback position",()->{check(PlaybackClocks.matchedCast(200,200,228)==200,"Raw clock incorrectly extrapolated twice");});
        r.test("Clock matching accepts standard timestamp-projected position",()->{check(PlaybackClocks.matchedCast(228,200,228)==228,"Standard projected clock rejected");});
        r.test("Clock matching rejects both local clocks disagreeing with Cast",()->{check(Double.isNaN(PlaybackClocks.matchedCast(300,200,228)),"Clock conflict accepted");});
        r.test("Clock matching rejects invalid Cast or raw position",()->{check(Double.isNaN(PlaybackClocks.matchedCast(Double.NaN,0,0))&&Double.isNaN(PlaybackClocks.matchedCast(1,-1,1)),"Invalid local clock accepted");});
    }
}
