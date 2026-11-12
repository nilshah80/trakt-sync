package dev.watchsync.shield;

import java.net.URLEncoder;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Unique exact Trakt episode plus a matching Plex GUID when Trakt publishes it. */
final class PlexCatalog {
    final Store store;final Http http;
    PlexCatalog(Store s,Http h){store=s;http=h;}
    static String traktGuid(JSONObject episode){JSONObject ids=episode.optJSONObject("ids"),plex=ids==null?null:ids.optJSONObject("plex");return plex==null||plex.isNull("guid")?"":plex.optString("guid");}
    static boolean guidAgrees(String local,JSONObject episode){String published=traktGuid(episode);return PlexSource.episodeGuid(local)&&(published.isEmpty()||local.substring("plex://episode/".length()).equals(published));}
    static String matchMethod(JSONObject metadata,JSONObject episode,boolean uniqueShow){
        if(!guidAgrees(metadata.optString("plex_guid"),episode))return "";boolean shared=!traktGuid(episode).isEmpty();return EpisodeMatch.method(metadata,episode,uniqueShow,PlexSource.episodeGuid(metadata.optString("plex_guid")),shared);
    }
    static boolean matches(JSONObject metadata,JSONObject episode){return !matchMethod(metadata,episode,false).isEmpty();}

    static JSONObject verify(JSONObject mapping)throws Exception{
        JSONObject p=mapping.getJSONObject("plex_metadata");if(!PlexSource.episodeGuid(p.optString("plex_guid"))||!p.getString("plex_guid").equals(mapping.optString("plex_guid"))||p.getInt("season")!=mapping.getInt("season")||p.getInt("episode")!=mapping.getInt("episode")||!Catalog.normalized(p.getString("series_name")).equals(Catalog.normalized(mapping.getString("show")))||!Catalog.normalized(p.getString("episode_name")).equals(Catalog.normalized(mapping.getString("episode_name")))||Math.abs(p.getDouble("duration")-mapping.getDouble("duration"))>1)throw new IllegalArgumentException("Plex saved identity conflict");return p;
    }
    JSONObject resolve(JSONObject point)throws Exception{
        JSONObject meta=point.getJSONObject("plex_metadata");String guid=meta.getString("plex_guid"),id=point.getString("provider_id");
        if(!PlexSource.episodeGuid(guid)||!id.equals("plex:"+guid.substring("plex://episode/".length())))throw new IllegalArgumentException("Plex local GUID conflict");
        JSONObject cached=store.mapping(id);if(cached!=null){if(PlexSource.identityAgrees(meta,verify(cached))&&point.optString("title").equals(cached.optString("cast_title")))return cached;store.review(point,"Plex cached identity conflict");return null;}
        String name=meta.getString("series_name");int season=meta.getInt("season"),number=meta.getInt("episode");
        Http.Reply search=http.trakt("/search/show?query="+URLEncoder.encode(name,"UTF-8")+"&fields=title&limit=100",null,false);if(search.code!=200)throw new IllegalStateException("Trakt Plex search HTTP "+search.code);JSONArray hits=new JSONArray(search.body);if(hits.length()>=100)throw new IllegalArgumentException("Trakt Plex search truncated");
        ArrayList<JSONObject> candidates=EpisodeMatch.shows(hits,name,0),exact=new ArrayList<>();JSONObject selected=null;String matchMethod="";
        for(JSONObject show:candidates){Http.Reply r=http.trakt("/shows/"+show.getJSONObject("ids").getLong("trakt")+"/seasons/"+season+"/episodes/"+number+"?extended=full",null,false);if(r.code==404)continue;if(r.code!=200)throw new IllegalStateException("Trakt Plex episode HTTP "+r.code);JSONObject ep=r.object();String method=matchMethod(meta,ep,candidates.size()==1);if(!method.isEmpty()){exact.add(ep);selected=show;matchMethod=method;}}
        if(exact.size()!=1){store.review(point,"Plex exact Trakt episode missing, ambiguous or GUID conflict");return null;}
        JSONObject m=new JSONObject().put("provider","plex").put("provider_id",id).put("plex_guid",guid).put("show",selected.getString("title")).put("show_trakt_id",selected.getJSONObject("ids").getLong("trakt")).put("trakt_episode_id",exact.get(0).getJSONObject("ids").getLong("trakt")).put("season",season).put("episode",number).put("episode_name",meta.getString("episode_name")).put("cast_title",point.getString("title")).put("duration",point.getDouble("duration")).put("plex_metadata",meta).put("trakt_plex_guid_verified",!traktGuid(exact.get(0)).isEmpty()).put("provenance","Matching local Plex playback metadata, unique exact Trakt series/episode and published Plex GUID check").put("resolved_at",Store.now());EpisodeMatch.annotate(store,m,exact.get(0),matchMethod);store.mapping(m);store.event("identity_resolved",m);return m;
    }
}
