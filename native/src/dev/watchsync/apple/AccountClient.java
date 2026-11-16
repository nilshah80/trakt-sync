package dev.watchsync.apple;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Account identity and playback-event reads. Shield must independently verify its live clock. */
final class AccountClient {
    static final String ORIGIN="https://tv.apple.com",CONFIG="/api/uts/v3/configurations",SHELF="/api/uts/v3/shelves/uts.col.UpNext";
    static final String AGENT="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    final SessionStore store;String cookies,developerToken="";JSONObject parameters;long configuredAt,requests,bytes;final LinkedHashMap<String,JSONObject> identities=new LinkedHashMap<>();static AccountClient shared;
    AccountClient(Context c)throws Exception{store=new SessionStore(c);cookies=store.load().optString("cookies");}
    static synchronized AccountClient shared(Context c)throws Exception{String current=new SessionStore(c).load().optString("cookies");if(shared==null||!shared.cookies.equals(current))shared=new AccountClient(c);return shared;}
    static boolean allowed(String address,String method){try{URI u=new URI(address);return "GET".equals(method)&&"https".equals(u.getScheme())&&"tv.apple.com".equals(u.getHost())&&(u.getPort()==-1||u.getPort()==443)&&u.getUserInfo()==null&&u.getFragment()==null&&(u.getPath().equals("/in")||u.getPath().equals(CONFIG)||u.getPath().equals(SHELF)||u.getPath().matches("/api/uts/v3/episodes/umc\\.cmc\\.[a-z0-9]{10,64}")||u.getPath().matches("/api/uts/v3/contents/umc\\.cmc\\.[a-z0-9]{10,64}/personalized-flags"));}catch(Exception e){return false;}}
    static String cookie(String header,String key){if(header!=null)for(String pair:header.split(";")){int equal=pair.indexOf('=');if(equal>0&&pair.substring(0,equal).trim().equals(key))return pair.substring(equal+1).trim();}return "";}
    static boolean signedIn(JSONObject data){JSONObject user=data.optJSONObject("userProps");return user!=null&&Boolean.TRUE.equals(user.opt("activeUser"));}
    static String mergeCookies(String original,List<String> updates){Map<String,String> map=new LinkedHashMap<>();if(original!=null)for(String p:original.split(";")){int i=p.indexOf('=');if(i>0)map.put(p.substring(0,i).trim(),p.substring(i+1).trim());}if(updates!=null)for(String update:updates){String[] parts=update.split(";");boolean safe=true,expired=false;for(int i=1;i<parts.length;i++){String attr=parts[i].trim().toLowerCase(java.util.Locale.US);if(attr.startsWith("domain=")){String host=attr.substring(7).replaceFirst("^\\.","");safe&=host.equals("apple.com")||host.equals("tv.apple.com");}expired|=attr.equals("max-age=0");}int i=parts[0].indexOf('=');if(safe&&i>0){String k=parts[0].substring(0,i).trim(),v=parts[0].substring(i+1).trim();if(k.matches("[A-Za-z0-9_.-]{1,128}")&&!v.contains("\r")&&!v.contains("\n")){if(expired||v.isEmpty())map.remove(k);else map.put(k,v);}}}StringBuilder result=new StringBuilder();for(Map.Entry<String,String> e:map.entrySet()){if(result.length()>0)result.append("; ");result.append(e.getKey()).append('=').append(e.getValue());}return result.toString();}
    String get(String path,boolean authenticated)throws Exception{
        String address=ORIGIN+path;if(!allowed(address,"GET"))throw new SecurityException("Read destination refused");
        HttpURLConnection c=(HttpURLConnection)new URL(address).openConnection();c.setInstanceFollowRedirects(false);c.setUseCaches(false);c.setConnectTimeout(12000);c.setReadTimeout(15000);c.setRequestMethod("GET");c.setRequestProperty("Cache-Control","no-cache");c.setRequestProperty("User-Agent",AGENT);c.setRequestProperty("Accept",path.equals("/in")?"text/html":"application/json");
        if(authenticated){if(cookie(cookies,"media-user-token").isEmpty())throw new IllegalStateException("sign_in_required");c.setRequestProperty("Cookie",cookies);c.setRequestProperty("media-user-token",cookie(cookies,"media-user-token"));c.setRequestProperty("Authorization","Bearer "+developerToken);c.setRequestProperty("Origin",ORIGIN);c.setRequestProperty("Referer",ORIGIN+"/");}
        requests++;try{int code=c.getResponseCode();if(code==401||code==403)throw new IllegalStateException("sign_in_required");if(code!=200)throw new IllegalStateException("Account GET HTTP "+code);
            if(authenticated){java.util.ArrayList<String> values=new java.util.ArrayList<>();for(Map.Entry<String,List<String>> h:c.getHeaderFields().entrySet())if("Set-Cookie".equalsIgnoreCase(h.getKey()))values.addAll(h.getValue());String merged=mergeCookies(cookies,values);if(!merged.equals(cookies)){store.rotateCookies(cookies,merged);cookies=merged;}}
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] chunk=new byte[8192];int n;while((n=in.read(chunk))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedException();bytes+=n;if(out.size()+n>4*1024*1024)throw new IllegalStateException("Response exceeded bounded read");out.write(chunk,0,n);}return new String(out.toByteArray(),StandardCharsets.UTF_8);}
        }finally{c.disconnect();}
    }
    static String query(JSONObject parameters)throws Exception{StringBuilder b=new StringBuilder("?");java.util.Iterator<String> keys=parameters.keys();while(keys.hasNext()){String k=keys.next();Object value=parameters.get(k);if(!(value instanceof String||value instanceof Number||value instanceof Boolean)||k.length()>80)throw new SecurityException("Invalid account parameter");if(b.length()>1)b.append('&');b.append(URLEncoder.encode(k,"UTF-8")).append('=').append(URLEncoder.encode(String.valueOf(value),"UTF-8"));}return b.toString();}
    void configure()throws Exception{
        if(cookie(cookies,"media-user-token").isEmpty())throw new IllegalStateException("sign_in_required");
        if(parameters==null||System.currentTimeMillis()-configuredAt>3600000){String page=get("/in",false);Matcher token=Pattern.compile("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}").matcher(page);if(!token.find())throw new IllegalStateException("Apple web configuration unavailable");developerToken=token.group();JSONObject defaults=new JSONObject().put("caller","web").put("locale","en-US").put("pfm","web").put("sf","143467").put("v","90");JSONObject conf=new JSONObject(get(CONFIG+query(defaults),true)).getJSONObject("data");if(!signedIn(conf))throw new IllegalStateException("sign_in_required");JSONObject required=conf.getJSONObject("applicationProps").getJSONObject("requiredParamsMap").getJSONObject("Default");java.util.Iterator<String> keys=required.keys();while(keys.hasNext()){String key=keys.next();defaults.put(key,required.get(key));}parameters=defaults;configuredAt=System.currentTimeMillis();}
    }
    static boolean publicId(String id){return id!=null&&id.matches("umc\\.cmc\\.[a-z0-9]{10,64}");}
    static JSONObject identity(JSONObject item,JSONObject detail)throws Exception{
        JSONObject content=detail.getJSONObject("data").getJSONObject("content"),playable=item.getJSONObject("playable");String id=item.optString("id"),series=content.optString("showId");int season=content.optInt("seasonNumber"),episode=content.optInt("episodeNumber");double duration=playable.optDouble("duration");
        if(!publicId(id)||!id.equals(content.optString("id"))||!id.equals(playable.optString("canonicalId"))||!publicId(series)||!"Episode".equals(item.optString("type"))||!"Episode".equals(content.optString("type"))||season<1||episode<1||season!=item.optInt("seasonNumber")||episode!=item.optInt("episodeNumber")||content.optDouble("fractionalEpisodeNumber",episode)!=episode||!Double.isFinite(duration)||duration<=0||duration>86400||item.optString("showTitle").trim().isEmpty()||content.optString("title").trim().isEmpty())throw new SecurityException("Canonical Apple episode metadata conflict");
        return new JSONObject().put("episode_id",id).put("series_id",series).put("series_name",item.getString("showTitle")).put("episode_name",content.getString("title")).put("season",season).put("episode",episode).put("duration",duration).put("expected_external_id",playable.optString("externalId"));
    }
    static JSONObject event(JSONObject identity,JSONObject response,double at)throws Exception{
        JSONObject event=response.getJSONObject("data").getJSONObject("contentPersonalizedInfo").getJSONObject("lastPlayEvent");String expected=identity.optString("expected_external_id"),actual=event.optString("externalPlayableId");double duration=event.optDouble("contentMediaLengthInSeconds"),assetDuration=event.optDouble("mediaLengthInSeconds"),asset=event.optDouble("playCursorInSeconds"),content=event.optDouble("contentPlayCursorInSeconds"),occurred=event.optDouble("occurredAt")/1000;
        if(expected.isEmpty()||!expected.equals(actual)||!Double.isFinite(duration)||!Double.isFinite(assetDuration)||!Double.isFinite(asset)||!Double.isFinite(content)||!Double.isFinite(occurred)||Math.abs(duration-identity.optDouble("duration"))>1||duration<=0||assetDuration<duration-1||assetDuration>duration+900||asset<0||content<0||asset>assetDuration+1||content>duration+1||asset-content< -1||asset-content>900||occurred<=0||occurred>at+2)throw new SecurityException("Apple playback event identity conflict");
        JSONObject result=new JSONObject(identity.toString());result.remove("expected_external_id");return result.put("bookmark",asset).put("content_bookmark",content).put("asset_duration",assetDuration).put("clock_offset",asset-content).put("engaged_at",occurred).put("account_read_at",at).put("account_event_bound",true).put("reader_package","dev.watchsync.shield").put("account_completed",event.optBoolean("isDone"));
    }
    static JSONArray candidates(JSONArray items,String known,double duration)throws Exception{
        java.util.ArrayList<JSONObject> found=new java.util.ArrayList<>();java.util.HashSet<String> ids=new java.util.HashSet<>();
        if(items!=null)for(int i=0;i<Math.min(items.length(),40);i++){
            JSONObject item=items.optJSONObject(i);if(item==null||!"Episode".equals(item.optString("type"))||!("Continue".equals(item.optString("context"))||"NextEpisode".equals(item.optString("context")))||!publicId(item.optString("id"))||item.optInt("seasonNumber")<1||item.optInt("episodeNumber")<1)continue;
            JSONObject playable=item.optJSONObject("playable");if(playable==null||!item.optString("id").equals(playable.optString("canonicalId"))||!Double.isFinite(playable.optDouble("duration"))||playable.optDouble("duration")<=0)continue;
            if(publicId(known)&&!known.equals(item.optString("id")))continue;
            if(duration>0&&Math.abs(playable.optDouble("duration")-duration)>1)continue;
            if(!ids.add(item.getString("id")))throw new SecurityException("Duplicate Apple shelf identity");found.add(item);
        }
        if(found.size()>3)throw new SecurityException("Apple acquisition candidates exceed bounded budget");
        java.util.Collections.sort(found,(a,b)->Long.compare(b.optLong("timestamp"),a.optLong("timestamp")));JSONArray result=new JSONArray();for(JSONObject item:found)result.put(item);return result;
    }
    synchronized JSONObject readTracking(String known,double duration)throws Exception{
        configure();JSONArray rows=new JSONArray();JSONObject cached=publicId(known)?identities.get(known):null;
        if(cached!=null&&(duration<=0||Math.abs(cached.optDouble("duration")-duration)<=1)){JSONObject flags=new JSONObject(get("/api/uts/v3/contents/"+known+"/personalized-flags"+query(parameters),true));rows.put(event(cached,flags,System.currentTimeMillis()/1000.0));}
        else {
            JSONObject shelf=new JSONObject(get(SHELF+query(parameters),true)),data=shelf.optJSONObject("data"),s=data==null?null:data.optJSONObject("shelf");JSONArray items=candidates(s==null?null:s.optJSONArray("items"),known,duration);
            for(int i=0;i<items.length();i++){
                JSONObject item=items.getJSONObject(i);String id=item.getString("id");JSONObject meta=identities.get(id);
                if(meta==null){meta=identity(item,new JSONObject(get("/api/uts/v3/episodes/"+id+query(parameters),true)));if(identities.size()>=32)identities.remove(identities.keySet().iterator().next());identities.put(id,meta);}
                JSONObject flags=new JSONObject(get("/api/uts/v3/contents/"+id+"/personalized-flags"+query(parameters),true));
                JSONObject personal=flags.optJSONObject("data");personal=personal==null?null:personal.optJSONObject("contentPersonalizedInfo");if(personal!=null&&personal.optJSONObject("lastPlayEvent")!=null)rows.put(event(meta,flags,System.currentTimeMillis()/1000.0));
            }
        }
        return new JSONObject().put("phase","account_metadata").put("message","Apple episode metadata read; Shield must verify the live clock before tracking.").put("native_metadata",rows).put("http_requests_this_process",requests).put("response_body_bytes_this_process",bytes).put("device_current_playback_verified",false);
    }
}
