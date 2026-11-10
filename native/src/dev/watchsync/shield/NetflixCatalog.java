package dev.watchsync.shield;

import java.net.URLEncoder;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Netflix exact-ID member metadata -> unique exact Trakt series/season/episode/title. */
final class NetflixCatalog {
    final Store store;final Http http;
    NetflixCatalog(Store store,Http http){this.store=store;this.http=http;}
    JSONObject resolve(JSONObject p)throws Exception{
        String id=p.getString("provider_id");JSONObject cached=store.mapping(id);if(cached!=null){if(cached.optString("cast_title").equals(p.optString("title"))&&Math.abs(cached.optDouble("duration")-p.optDouble("duration"))<=1)return cached;store.review(p,"Netflix cached identity conflict");return null;}
        JSONObject meta=p.getJSONObject("netflix_metadata");if(!meta.optBoolean("metadata_exact_episode_id")||meta.optBoolean("hidden_episode_numbers")||meta.optInt("season")<1||meta.optInt("episode")<1){store.review(p,"Netflix exact season/episode metadata unavailable");return null;}
        String showTitle=meta.getString("show"),episodeTitle=meta.getString("episode_title");int season=meta.getInt("season"),number=meta.getInt("episode");Http.Reply search=http.trakt("/search/show?query="+URLEncoder.encode(showTitle,"UTF-8")+"&fields=title&limit=100",null,false);if(search.code!=200)throw new IllegalStateException("Trakt Netflix search HTTP "+search.code);JSONArray hits=new JSONArray(search.body);if(hits.length()>=100)throw new IllegalArgumentException("Trakt search truncated");ArrayList<JSONObject> exact=new ArrayList<>();JSONObject selected=null;
        for(int i=0;i<hits.length();i++){JSONObject show=hits.getJSONObject(i).optJSONObject("show");if(show==null||!Catalog.normalized(showTitle).equals(Catalog.normalized(show.optString("title")))||(meta.optInt("year")>0&&show.optInt("year")!=meta.optInt("year")))continue;Http.Reply r=http.trakt("/shows/"+show.getJSONObject("ids").getLong("trakt")+"/seasons/"+season+"/episodes/"+number+"?extended=full",null,false);if(r.code==404)continue;if(r.code!=200)throw new IllegalStateException("Trakt Netflix episode HTTP "+r.code);JSONObject ep=r.object();if(ep.optInt("season")==season&&ep.optInt("number")==number&&Catalog.normalized(episodeTitle).equals(Catalog.normalized(ep.optString("title")))){exact.add(ep);selected=show;}}
        if(exact.size()!=1){store.review(p,"Netflix exact Trakt series/season/episode/title missing or ambiguous");return null;}
        JSONObject m=new JSONObject().put("provider","netflix").put("provider_id",id).put("show",selected.getString("title")).put("show_trakt_id",selected.getJSONObject("ids").getLong("trakt")).put("trakt_episode_id",exact.get(0).getJSONObject("ids").getLong("trakt")).put("season",season).put("episode",number).put("episode_name",episodeTitle).put("cast_title",p.getString("title")).put("duration",p.getDouble("duration")).put("netflix_metadata",meta).put("provenance","Fresh signed Netflix account metadata, exact episode ID and unique exact Trakt match").put("resolved_at",Store.now());store.mapping(m);store.event("identity_resolved",m);return m;
    }
}
