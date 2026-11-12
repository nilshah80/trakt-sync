package dev.watchsync.shield;

import java.net.URLEncoder;
import org.json.JSONArray;
import org.json.JSONObject;

/** Explicit public Movie classification; never guess a movie from missing episode numbers. */
final class PrimeMovieCatalog {
    final Store store;final Http http;
    PrimeMovieCatalog(Store store,Http http){this.store=store;this.http=http;}
    static JSONObject parsePublic(String html,String id)throws Exception{
        JSONObject init=PrimeCatalog.hydration(html,id),body=init.getJSONObject("preparations").getJSONObject("body"),atf=body.getJSONObject("atf").getJSONObject("state"),btf=body.getJSONObject("btf").getJSONObject("state");
        JSONObject self=atf.getJSONObject("self").getJSONObject(id),movie=btf.getJSONObject("detail").getJSONObject("detail").getJSONObject(id);
        String title=movie.optString("title").trim();int year=movie.optInt("releaseYear");double duration=movie.optDouble("duration");
        if(!id.equals(atf.optString("pageTitleId"))||!id.equals(btf.optString("pageTitleId"))||!id.equals(self.optString("gti"))||!"movie".equals(self.optString("titleType"))||!"movie".equals(movie.optString("titleType"))||!"Movie".equals(movie.optString("entityType"))||movie.optBoolean("isAd")||title.isEmpty()||year<1888||year>2100||!Double.isFinite(duration)||duration<=0||duration>86400)throw new IllegalArgumentException("Prime exact movie fields conflict");
        JSONObject result=new JSONObject().put("media_type","movie").put("gti",id).put("title",title).put("year",year).put("duration",duration).put("duration_source","public_prime_catalog").put("provenance","Canonical exact GTI and explicit Movie type in Prime public hydration");
        if(movie.optJSONArray("audioTracks")!=null)result.put("audio_tracks",movie.getJSONArray("audioTracks"));if(movie.optJSONArray("subtitles")!=null)result.put("subtitles",movie.getJSONArray("subtitles"));return result;
    }
    static boolean matches(JSONObject metadata,JSONObject movie){return "movie".equals(metadata.optString("media_type"))&&metadata.optInt("year")>0&&metadata.optInt("year")==movie.optInt("year")&&Catalog.normalized(metadata.optString("title")).equals(Catalog.normalized(movie.optString("title")))&&movie.optJSONObject("ids")!=null&&movie.optJSONObject("ids").optLong("trakt")>0;}
    static JSONObject verify(JSONObject metadata,JSONObject mapping)throws Exception{
        if(!"movie".equals(metadata.optString("media_type"))||!metadata.optString("gti").equals(mapping.optString("prime_gti"))||!Catalog.normalized(metadata.optString("title")).equals(Catalog.normalized(mapping.optString("title")))||metadata.optInt("year")!=mapping.optInt("year")||Math.abs(metadata.getDouble("duration")-mapping.getDouble("duration"))>1)throw new IllegalArgumentException("Prime saved movie conflict");MediaTarget.mapping(mapping);return metadata;
    }
    JSONObject resolve(JSONObject point,JSONObject metadata)throws Exception{
        String id=metadata.getString("gti"),title=metadata.getString("title");
        if(!PrimeCatalog.validGti(id)||!id.equals(point.optString("prime_gti"))||!("prime:"+id).equals(point.optString("provider_id")))throw new IllegalArgumentException("Prime movie local identity conflict");
        Http.Reply reply=http.trakt("/search/movie?query="+URLEncoder.encode(title,"UTF-8")+"&years="+metadata.getInt("year")+"&limit=100",null,false);if(reply.code!=200)throw new IllegalStateException("Trakt movie search HTTP "+reply.code);JSONArray hits=new JSONArray(reply.body);if(hits.length()>=100)throw new IllegalArgumentException("Movie search truncated");
        JSONObject selected=null;int count=0;
        for(int i=0;i<hits.length();i++){JSONObject movie=hits.getJSONObject(i).optJSONObject("movie");if(movie!=null&&matches(metadata,movie)){count++;selected=movie;}}
        if(count!=1){store.review(point,"Prime exact Trakt movie title/year missing or ambiguous");return null;}
        long trakt=selected.getJSONObject("ids").getLong("trakt");Http.Reply full=http.trakt("/movies/"+trakt+"?extended=full",null,false);if(full.code!=200||!matches(metadata,full.object())||full.object().getJSONObject("ids").getLong("trakt")!=trakt)throw new IllegalArgumentException("Trakt movie detail identity conflict");
        JSONObject movie=full.object(),mapping=new JSONObject().put("provider","prime").put("media_type","movie").put("provider_id","prime:"+id).put("prime_gti",id).put("title",movie.getString("title")).put("year",movie.getInt("year")).put("trakt_movie_id",trakt).put("movie_ids",movie.getJSONObject("ids")).put("cast_title",metadata.getString("title")).put("duration",metadata.getDouble("duration")).put("prime_metadata",metadata).put("provenance","Matching local Prime GTI, explicit public movie type and unique exact Trakt title/year").put("resolved_at",Store.now());
        PrimeCatalog.enrich(point,mapping);store.mapping(mapping);double seconds=movie.optDouble("runtime",0)*60;if(Double.isFinite(seconds)&&seconds>0&&seconds<=86400)store.put("trakt_runtime:movie:"+trakt,new JSONObject().put("at",Store.now()).put("seconds",seconds));store.event("identity_resolved",mapping);return mapping;
    }
}
