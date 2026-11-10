package dev.watchsync.netflix;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    final Handler handler=new Handler();TextView status;boolean visible;
    final Runnable refresh=new Runnable(){public void run(){if(visible){render();handler.postDelayed(this,3000);}}};
    void button(LinearLayout layout,String title,android.view.View.OnClickListener action){Button b=new Button(this);b.setText(title);b.setOnClickListener(action);layout.addView(b);}
    public void onCreate(Bundle saved){super.onCreate(saved);ScrollView scroll=new ScrollView(this);LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(60,26,60,26);layout.setGravity(Gravity.CENTER_VERTICAL);layout.setBackgroundColor(Color.rgb(18,25,34));scroll.addView(layout);TextView title=new TextView(this);title.setText("Netflix Account Probe · Read only");title.setTextColor(Color.WHITE);title.setTextSize(27);layout.addView(title);status=new TextView(this);status.setTextSize(18);status.setTextColor(Color.LTGRAY);status.setPadding(0,16,0,16);layout.addView(status);
        button(layout,"1. Sign in to Netflix / choose profile",v->startActivity(new Intent(this,SignInActivity.class)));
        button(layout,"2. Read latest account activity",v->{startForegroundService(new Intent(this,ReadService.class));status.setText("Reading Netflix account activity…");});
        button(layout,"3. Run three checks and return to Netflix",v->{startForegroundService(new Intent(this,ReadService.class).putExtra("scheduled",true));Intent netflix=getPackageManager().getLaunchIntentForPackage("com.netflix.ninja");if(netflix!=null){startActivity(netflix);finish();}});
        button(layout,"Forget this connector's Netflix session",v->{stopService(new Intent(this,ReadService.class));new SessionStore(this).clear();startActivity(new Intent(this,SignInActivity.class).setAction("clear"));});
        TextView note=new TextView(this);note.setText("This probe reads your selected Netflix profile. It never sends anything to Trakt.\nThe sign-in window closes when you leave it. Account activity still needs verification against the episode playing on your Shield.");note.setTextColor(Color.LTGRAY);note.setTextSize(15);note.setPadding(0,14,0,0);layout.addView(note);setContentView(scroll);}
    void render(){try{File f=new File(getFilesDir(),"status.json");if(!f.exists()){status.setText("Sign in once, select your Netflix profile, then save the session.\nNo background checks are running.");return;}JSONObject s=new JSONObject(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));String text=s.optString("message",s.optString("note",s.optString("phase")));if(!s.optString("profile").isEmpty())text="Profile: "+s.optString("profile")+"\n"+text;JSONArray candidates=s.optJSONArray("candidates");if(candidates!=null)for(int i=0;i<candidates.length();i++){JSONObject c=candidates.getJSONObject(i);text+="\n\n"+c.optString("show",c.optString("title"));if(c.has("season"))text+=" · S"+c.optInt("season")+" E"+c.optInt("episode");if(!c.optString("episode_title").isEmpty())text+=" · "+c.optString("episode_title");if(c.has("account_progress_percent"))text+="\nAccount progress: "+c.optDouble("account_progress_percent")+"%";}text+="\n\nRead only · No Trakt writes";status.setText(text);}catch(Exception e){status.setText("Open sign-in or read account activity to continue.");}}
    public void onResume(){super.onResume();visible=true;handler.post(refresh);}
    public void onPause(){visible=false;handler.removeCallbacks(refresh);super.onPause();}
}
