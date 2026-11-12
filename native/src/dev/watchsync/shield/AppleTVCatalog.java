package dev.watchsync.shield;

import java.net.URLEncoder;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Automatic unique exact Trakt match from correlated, local Apple TV episode metadata. */
final class AppleTVCatalog {
    final Store store;final Http http;
    AppleTVCatalog(Store s,Http h){store=s;http=h;}
    static String matchMethod(JSONObject meta,JSONObject episode,boolean uniqueShow){return EpisodeMatch.method(meta,episode,uniqueShow,AppleTVSource.publicId(meta.optString("episode_id"))&&AppleTVSource.publicId(meta.optString("series_id")),false);}
    static boolean matches(JSONObject meta,JSONObject episode){return !matchMethod(meta,episode,false).isEmpty();}

    static JSONObject verify(JSONObject mapping)throws Exception{
        JSONObject m=mapping.getJSONObject("apple_tv_metadata");if(!AppleTVSource.publicId(m.optString("episode_id"))||!AppleTVSource.publicId(m.optString("series_id"))||!("apple_tv:"+m.getString("episode_id")).equals(mapping.optString("provider_id"))||m.optInt("season")!=mapping.optInt("season")||m.optInt("episode")!=mapping.optInt("episode")||!Catalog.normalized(m.optString("series_name")).equals(Catalog.normalized(mapping.optString("show")))||!Catalog.normalized(m.optString("episode_name")).equals(Catalog.normalized(mapping.optString("episode_name")))||Math.abs(m.optDouble("duration")-mapping.optDouble("duration"))>1)throw new IllegalArgumentException("Apple saved episode identity conflict");return m;
    }
    JSONObject resolve(JSONObject point)throws Exception{
        JSONObject meta=point.getJSONObject("apple_tv_metadata");String id=point.getString("provider_id");if(!AppleTVSource.publicId(meta.optString("episode_id"))||!("apple_tv:"+meta.getString("episode_id")).equals(id))throw new IllegalArgumentException("Apple episode identity unavailable");
        JSONObject cached=store.mapping(id);if(cached!=null){if(AppleTVSource.identityAgrees(meta,verify(cached))&&point.optString("title").equals(cached.optString("cast_title")))return cached;store.review(point,"Apple cached identity conflict");return null;}
        String name=meta.getString("series_name");int season=meta.getInt("season"),number=meta.getInt("episode");Http.Reply search=http.trakt("/search/show?query="+URLEncoder.encode(name,"UTF-8")+"&fields=title&limit=100",null,false);if(search.code!=200)throw new IllegalStateException("Trakt Apple search HTTP "+search.code);JSONArray hits=new JSONArray(search.body);if(hits.length()>=100)throw new IllegalArgumentException("Trakt Apple search truncated");
        ArrayList<JSONObject> candidates=EpisodeMatch.shows(hits,name,0),exact=new ArrayList<>();JSONObject selected=null;String matchMethod="";
        for(JSONObject show:candidates){Http.Reply r=http.trakt("/shows/"+show.getJSONObject("ids").getLong("trakt")+"/seasons/"+season+"/episodes/"+number+"?extended=full",null,false);if(r.code==404)continue;if(r.code!=200)throw new IllegalStateException("Trakt Apple episode HTTP "+r.code);JSONObject ep=r.object();String method=matchMethod(meta,ep,candidates.size()==1);if(!method.isEmpty()){exact.add(ep);selected=show;matchMethod=method;}}
        if(exact.size()!=1){store.review(point,"Apple exact Trakt episode missing or ambiguous");return null;}
        JSONObject mapping=new JSONObject().put("provider","apple_tv").put("provider_id",id).put("show",selected.getString("title")).put("show_trakt_id",selected.getJSONObject("ids").getLong("trakt")).put("trakt_episode_id",exact.get(0).getJSONObject("ids").getLong("trakt")).put("season",season).put("episode",number).put("episode_name",meta.getString("episode_name")).put("cast_title",point.getString("title")).put("duration",point.getDouble("duration")).put("apple_tv_metadata",meta).put("provenance","Local Apple TV episode record correlated with this Shield playback clock and unique exact Trakt match").put("resolved_at",Store.now());EpisodeMatch.annotate(store,mapping,exact.get(0),matchMethod);store.mapping(mapping);store.event("identity_resolved",mapping);return mapping;
    }
}
