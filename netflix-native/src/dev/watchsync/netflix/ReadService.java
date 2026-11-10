package dev.watchsync.netflix;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** User-triggered bounded checks; no boot receiver, wake lock or recurring poll. */
public final class ReadService extends Service {
    final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();boolean started,browse,viewed;long target,knownEpisode;volatile boolean stopped;
    public void onCreate(){super.onCreate();NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);n.createNotificationChannel(new NotificationChannel("netflix-account-read","Read-only Netflix account checks",NotificationManager.IMPORTANCE_LOW));PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);startForeground(1,new Notification.Builder(this,"netflix-account-read").setSmallIcon(R.drawable.icon).setContentTitle("Netflix Account Probe").setContentText("Read-only account check · No Trakt writes").setContentIntent(open).setOngoing(true).build());}
    public int onStartCommand(Intent i,int flags,int id){if(started)return START_NOT_STICKY;started=true;target=i==null?0:i.getLongExtra("inspect_netflix_id",0);browse=i!=null&&i.getBooleanExtra("browse_probe",false);viewed=i!=null&&i.getBooleanExtra("viewed_probe",false);boolean scheduled=i!=null&&i.getBooleanExtra("scheduled",false);try{SessionStore.status(this,new JSONObject().put("phase",scheduled?"scheduled":"reading").put("message",scheduled?"Three read-only checks scheduled. Resume your episode in Netflix.":"Reading Netflix account activity…").put("scheduled_checks",scheduled?3:1));}catch(Exception ignored){}
        knownEpisode=i==null?0:i.getLongExtra("known_episode_id",0);int count=scheduled?3:1;for(int k=0;k<count;k++){final int index=k;worker.schedule(()->read(index+1,count),scheduled?30+k*60:0,TimeUnit.SECONDS);}return START_NOT_STICKY;
    }
    void read(int number,int total){if(stopped)return;long start=android.os.SystemClock.elapsedRealtime(),cpu=android.os.Debug.threadCpuTimeNanos();JSONObject result;
        try{AccountClient client=new AccountClient(this);result=target>0?client.targetRead(target):viewed?client.viewedRead():browse?client.browseRead():client.read(knownEpisode);}catch(AccountClient.Failure e){result=new JSONObject();try{result.put("phase",e.phase).put("message",e.getMessage());}catch(Exception ignored){}}
        catch(Exception e){result=new JSONObject();try{result.put("phase","read_failed").put("message","Account read could not be completed ("+e.getClass().getSimpleName()+"). No response body or credentials were logged.");}catch(Exception ignored){}}
        if(stopped)return;try{result.put("check",number).put("scheduled_checks",total).put("elapsed_ms",android.os.SystemClock.elapsedRealtime()-start).put("thread_cpu_ms",(android.os.Debug.threadCpuTimeNanos()-cpu)/1_000_000).put("webview_running_in_reader",false);SessionStore.status(this,result);File f=new File(getFilesDir(),"observations.json");JSONArray observations=f.exists()?new JSONArray(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8)):new JSONArray();JSONArray bounded=new JSONArray();for(int i=Math.max(0,observations.length()-11);i<observations.length();i++)bounded.put(observations.getJSONObject(i));bounded.put(result);SessionStore.write(f,bounded.toString(2).getBytes(StandardCharsets.UTF_8));}catch(Exception ignored){}if(number==total||"sign_in_required".equals(result.optString("phase")))stopSelf();
    }
    public IBinder onBind(Intent i){return null;}
    public void onDestroy(){stopped=true;worker.shutdownNow();stopForeground(true);super.onDestroy();}
}
