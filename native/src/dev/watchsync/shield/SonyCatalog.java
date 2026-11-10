package dev.watchsync.shield;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Public, credential-free discovery. No per-show or per-episode mapping constants. */
final class SonyCatalog {
    static final String BASE="https://apiv2.sonyliv.com/AGL/4.8/A/ENG/WEB/IN/MH/";
    final Store store;final Http http;final HashMap<String,Double> failed=new HashMap<>();
    SonyCatalog(Store store,Http http){this.store=store;this.http=http;}
    JSONObject get(String path)throws Exception{Http.Reply r=Http.call(BASE+path,new JSONObject().put("Accept","application/json"),null,5_000_000);if(r.code!=200)throw new IllegalStateException("Sony catalog HTTP "+r.code);return r.object().getJSONObject("resultObj");}
    static void metadata(Object value,ArrayList<JSONObject> out)throws Exception{
        if(value instanceof JSONObject){JSONObject o=(JSONObject)value;JSONObject m=o.optJSONObject("metadata");if(m!=null)out.add(m);java.util.Iterator<String> keys=o.keys();while(keys.hasNext()){String k=keys.next();if(!k.equals("metadata"))metadata(o.opt(k),out);}}
        else if(value instanceof JSONArray){JSONArray a=(JSONArray)value;for(int i=0;i<a.length();i++)metadata(a.opt(i),out);}
    }
    static String titleKey(String s){return Catalog.normalized(s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\b(the|a|an|in|on|at)\\b",""));}
    static boolean assetMatches(JSONObject metadata,String stem){return metadata.optJSONObject("emfAttributes")!=null&&metadata.optJSONObject("emfAttributes").optString("tv_sprite_image_url").contains("/"+stem+"_");}
    JSONObject verify(JSONObject mapping)throws Exception{
        JSONObject old=mapping.getJSONObject("public_catalog_metadata");ArrayList<JSONObject> values=new ArrayList<>();metadata(get("CONTENT/DETAIL/VOD/"+old.getLong("content_id")),values);int matches=0;
        for(JSONObject m:values)if(m.optLong("contentId")==old.getLong("content_id")&&m.optInt("episodeNumber")==old.getInt("episode")&&Catalog.normalized(m.optString("title")).equals(Catalog.normalized(old.getString("series_name")))&&m.optString("episodeTitle").equals(old.getString("episode_name"))&&Math.abs(m.optDouble("duration")-old.getDouble("duration"))<=1&&assetMatches(m,old.getString("asset_stem")))matches++;
        if(matches!=1)throw new IllegalArgumentException("Sony restart catalog identity conflict");return old;
    }
    JSONObject provider(JSONObject p)throws Exception{
        String series=p.getString("series_title"),stem=p.getString("asset_stem");Matcher n=Pattern.compile("_Ep([0-9]+)$",Pattern.CASE_INSENSITIVE).matcher(stem);if(!n.find())throw new IllegalArgumentException("No episode number");int number=Integer.parseInt(n.group(1));
        JSONObject cached=store.get("sony-series:"+Catalog.normalized(series));long showId;
        if(cached!=null)showId=cached.getLong("id");else{
            ArrayList<JSONObject> hits=new ArrayList<>();metadata(get("TRAY/SEARCH?query="+URLEncoder.encode(series,"UTF-8")),hits);java.util.HashSet<Long> ids=new java.util.HashSet<>();
            for(JSONObject m:hits)if("SHOW".equals(m.optString("objectSubtype"))&&Catalog.normalized(series).equals(Catalog.normalized(m.optString("title"))))ids.add(m.getLong("contentId"));
            if(ids.size()!=1)throw new IllegalArgumentException("Sony series missing or ambiguous");showId=ids.iterator().next();store.put("sony-series:"+Catalog.normalized(series),new JSONObject().put("id",showId));
        }
        ArrayList<JSONObject> bundles=new ArrayList<>();metadata(get("TRAY/SEARCH/VOD?filter_parentId="+showId+"&filter_contentType=BUNDLE&from=0&to=49"),bundles);
        ArrayList<JSONObject> exact=new ArrayList<>();String bundle=p.optString("sony_bundle");
        for(JSONObject b:bundles){if(!bundle.isEmpty()&&!bundle.equals(String.valueOf(b.optInt("season"))))continue;
            long id=b.optLong("contentId");if(id==0)continue;
            for(int from=0;from<1000;from+=15){JSONObject result=get("TRAY/SEARCH/VOD?filter_parentId="+id+"&filter_contentType=VOD&from="+from+"&to="+(from+14));ArrayList<JSONObject> eps=new ArrayList<>();metadata(result,eps);
                for(JSONObject m:eps)if("EPISODE".equals(m.optString("objectSubtype"))&&m.optInt("episodeNumber")==number&&Catalog.normalized(series).equals(Catalog.normalized(m.optString("title")))&&Math.abs(m.optDouble("duration")-p.getDouble("duration"))<=2&&assetMatches(m,stem))exact.add(m);
                if(from+15>=result.optInt("total")||eps.isEmpty())break;
            }
        }
        if(exact.size()!=1)throw new IllegalArgumentException("Sony asset/episode/title/duration missing or ambiguous");
        JSONObject m=exact.get(0);JSONArray cues=new JSONArray();JSONArray ads=m.optJSONArray("advertisingInfoList");if(ads!=null)for(int i=0;i<ads.length();i++){JSONArray a=ads.getJSONObject(i).optJSONArray("cuePointList");if(a!=null)for(int k=0;k<a.length();k++)cues.put(a.getJSONObject(k).optDouble("contentTimePosition"));}
        return new JSONObject().put("provider_show_id",showId).put("content_id",m.getLong("contentId")).put("series_name",series).put("episode",number).put("episode_name",m.getString("episodeTitle")).put("duration",m.getDouble("duration")).put("ad_cues",cues).put("asset_stem",stem).put("sony_bundle",m.optInt("season")).put("catalog_url",BASE+"CONTENT/DETAIL/VOD/"+m.getLong("contentId"));
    }
    JSONObject resolve(JSONObject p)throws Exception{
        String id=p.getString("provider_id");JSONObject old=store.mapping(id);if(old!=null){if(Math.abs(old.optDouble("duration")-p.optDouble("duration"))<=1&&Catalog.normalized(old.optString("show")).equals(Catalog.normalized(p.optString("series_title"))))return old;store.review(p,"Sony cached identity conflict");return null;}
        if(failed.containsKey(id)&&failed.get(id)>Store.now())return null;failed.put(id,Store.now()+60);
        JSONObject meta=provider(p);String series=meta.getString("series_name");Http.Reply search=http.trakt("/search/show?query="+URLEncoder.encode(series,"UTF-8")+"&fields=title&limit=100",null,false);if(search.code!=200)throw new IllegalStateException("Trakt search HTTP "+search.code);JSONArray hits=new JSONArray(search.body);if(hits.length()>=100)throw new IllegalArgumentException("Trakt search truncated");
        ArrayList<JSONObject> matches=new ArrayList<>();JSONObject selected=null;int number=meta.getInt("episode");
        for(int i=0;i<hits.length();i++){JSONObject show=hits.getJSONObject(i).optJSONObject("show");if(show==null||!Catalog.normalized(series).equals(Catalog.normalized(show.optString("title"))))continue;long showId=show.getJSONObject("ids").getLong("trakt");Http.Reply seasons=http.trakt("/shows/"+showId+"/seasons",null,false);if(seasons.code!=200)throw new IllegalStateException("Trakt seasons HTTP "+seasons.code);JSONArray ss=new JSONArray(seasons.body);
            for(int k=0;k<ss.length();k++){int season=ss.getJSONObject(k).optInt("number");if(season<=0)continue;Http.Reply ep=http.trakt("/shows/"+showId+"/seasons/"+season+"/episodes/"+number+"?extended=full",null,false);if(ep.code==404)continue;if(ep.code!=200)throw new IllegalStateException("Trakt episode HTTP "+ep.code);JSONObject e=ep.object();if(e.optInt("number")==number&&e.optInt("season")==season&&titleKey(e.optString("title")).equals(titleKey(meta.getString("episode_name")))&&Math.abs(e.optDouble("runtime")*60-meta.getDouble("duration"))<=180){matches.add(e);selected=show;}}
        }
        if(matches.size()!=1){store.review(p,"Sony exact series/number/title/runtime match missing or ambiguous");return null;}
        JSONObject e=matches.get(0);JSONObject mapping=new JSONObject().put("provider","sonyliv").put("provider_id",id).put("provider_show_id",meta.getLong("provider_show_id")).put("show",selected.getString("title")).put("year",selected.optInt("year")).put("show_trakt_id",selected.getJSONObject("ids").getLong("trakt")).put("trakt_episode_id",e.getJSONObject("ids").getLong("trakt")).put("season",e.getInt("season")).put("episode",number).put("episode_name",e.getString("title")).put("cast_title",p.getString("title")).put("duration",p.getDouble("duration")).put("public_catalog_metadata",meta).put("catalog_url",meta.getString("catalog_url")).put("provenance","Native Sony session asset matched to public sprite/episode/title/duration; unique Trakt episode/title/runtime across seasons").put("resolved_at",Store.now());store.mapping(mapping);store.event("identity_resolved",mapping);return mapping;
    }
}
