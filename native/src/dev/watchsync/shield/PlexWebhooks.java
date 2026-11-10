package dev.watchsync.shield;

import android.content.Context;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Enumeration;
import org.json.JSONObject;

/** Receiver lifecycle and one-time account registration; independent of the tracking loop. */
final class PlexWebhooks implements java.io.Closeable {
    static final int PORT=8766;
    final PlexAccount account;final Store store;final PlexWebhookJournal journal;final Runnable wake;
    PlexWebhookReceiver receiver;String activeKey="";volatile boolean configuring;double nextEnsure;
    PlexWebhooks(Context context,Store store,Runnable wake){this.account=new PlexAccount(context);this.store=store;this.wake=wake;journal=new PlexWebhookJournal(store);}
    static String newSecret(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);StringBuilder b=new StringBuilder();for(byte x:bytes)b.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return b.toString();}
    static String localHost()throws Exception{ArrayList<String> fallback=new ArrayList<>();Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();while(interfaces.hasMoreElements()){NetworkInterface n=interfaces.nextElement();if(!n.isUp()||n.isLoopback())continue;Enumeration<InetAddress> addresses=n.getInetAddresses();while(addresses.hasMoreElements()){InetAddress a=addresses.nextElement();if(a instanceof Inet4Address&&a.isSiteLocalAddress()){if(n.getName().matches("(?i)(eth|wlan|en).*"))return a.getHostAddress();fallback.add(a.getHostAddress());}}}if(fallback.isEmpty())throw new IllegalStateException("No private network address");return fallback.get(0);}
    synchronized void ensure(){if(Store.now()<nextEnsure)return;nextEnsure=Store.now()+10;try{JSONObject c=account.config(),h=c.optJSONObject("webhook"),binding=c.optJSONObject("binding");if(h==null||binding==null||!h.optBoolean("enabled")){close();store.put("plex_webhook_listener",new JSONObject().put("running",false));return;}String key=h.optString("secret")+"|"+binding.optString("player")+"|"+binding.optString("server");if(receiver==null||receiver.server.isClosed()||!key.equals(activeKey)){close();receiver=new PlexWebhookReceiver(journal,binding,h.getString("secret"),PORT,wake);receiver.start();activeKey=key;}store.put("plex_webhook_listener",receiver.status());}catch(Exception e){close();try{store.put("plex_webhook_listener",new JSONObject().put("running",false).put("error",e.getClass().getSimpleName()));}catch(Exception ignored){}}}
    void phase(String phase)throws Exception{JSONObject status=store.get("plex_webhook_setup");if(status==null)status=new JSONObject();store.put("plex_webhook_setup",status.put("phase",phase).put("at",Store.now()));wake.run();}
    void configure(){synchronized(this){if(configuring)return;configuring=true;}new Thread(()->{try{
        phase("configuring");JSONObject c=account.config();if(c.optString("token").isEmpty()||c.optJSONObject("binding")==null)throw new IllegalStateException("Link and identify Shield first");JSONObject old=c.optJSONObject("webhook"),h=old==null?new JSONObject():new JSONObject(old.toString());String host=localHost();if(!h.optString("secret").matches("[0-9a-f]{64}"))h.put("secret",newSecret());String url="http://"+host+":"+PORT+"/plex/"+h.getString("secret");h.put("enabled",true).put("host",host).put("url",url).put("registered",false);account.patch(new JSONObject().put("webhook",h),c.optDouble("linked_at"));nextEnsure=0;ensure();if(receiver==null)throw new IllegalStateException("Receiver unavailable");
        if(old==null||!url.equals(old.optString("url")))journal.resetDelivery();try(java.net.Socket socket=new java.net.Socket("127.0.0.1",PORT)){socket.setSoTimeout(3000);socket.getOutputStream().write(("GET /plex/"+h.getString("secret")+"/health HTTP/1.1\r\nHost: localhost\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));String line=PlexWebhookHttp.line(socket.getInputStream(),1024);if(!line.contains(" 200 "))throw new IllegalStateException("Receiver self check failed");JSONObject status=store.get("plex_webhook_setup");store.put("plex_webhook_setup",status.put("self_probe_http",200));}account.registerWebhook(url,old==null?"":old.optString("url"));h.put("registered",true).put("registered_at",Store.now());account.patch(new JSONObject().put("webhook",h),c.optDouble("linked_at"));phase("configured_waiting_for_plex_event");
    }catch(Exception e){try{java.util.regex.Matcher m=java.util.regex.Pattern.compile("HTTP ([0-9]{3})").matcher(e.getMessage()==null?"":e.getMessage());phase("setup_failed_"+(m.find()?"http_"+m.group(1):e.getClass().getSimpleName()));}catch(Exception ignored){}}finally{configuring=false;}},"PlexWebhookSetup").start();}
    JSONObject status()throws Exception{JSONObject c=account.config(),h=c.optJSONObject("webhook"),s=new JSONObject().put("implemented",true).put("enabled",h!=null&&h.optBoolean("enabled")).put("registered",h!=null&&h.optBoolean("registered")).put("events",journal.status()).put("steady_playback_poll_seconds",60).put("idle_poll_seconds",300);JSONObject setup=store.get("plex_webhook_setup");if(setup!=null)s.put("setup",setup);s.put("listener",store.get("plex_webhook_listener"));return s;}
    public synchronized void close(){if(receiver!=null)receiver.close();receiver=null;activeKey="";}
}
