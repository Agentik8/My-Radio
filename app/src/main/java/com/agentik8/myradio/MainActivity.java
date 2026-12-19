package com.agentik8.myradio;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.content.*;
import android.net.Uri;
import android.widget.*;
import android.text.InputType;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import com.bumptech.glide.Glide;
import org.json.*;
import java.util.*;

public class MainActivity extends Activity {
    static class Station {
        String name, url, image;
        Station(String n, String u, String i) { name=n; url=u; image=i; }
        JSONObject json() throws Exception { JSONObject o=new JSONObject(); o.put("name",name); o.put("url",url); o.put("image",image); return o; }
    }

    private final ArrayList<Station> stations = new ArrayList<>();
    private ExoPlayer player;
    private LinearLayout root, stationList;
    private ImageView artwork;
    private TextView nowTitle, status, timeLabel;
    private Button playButton;
    private SeekBar seekBar;
    private int currentIndex=-1;
    private boolean userSeeking=false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (player != null && !userSeeking) {
                long duration=player.getDuration(), position=player.getCurrentPosition();
                boolean seekable=duration > 0 && duration != C.TIME_UNSET;
                seekBar.setEnabled(seekable);
                if (seekable) {
                    seekBar.setMax((int)Math.min(duration, Integer.MAX_VALUE));
                    seekBar.setProgress((int)Math.min(position, Integer.MAX_VALUE));
                    timeLabel.setText(clock(position)+" / "+clock(duration));
                } else {
                    seekBar.setProgress(0);
                    timeLabel.setText("Прямой эфир · перемотка недоступна");
                }
                playButton.setText(player.isPlaying() ? "Пауза" : "Слушать");
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        player = new ExoPlayer.Builder(this).build();
        loadStations();
        buildUi();
        renderStations();
        handler.post(ticker);
    }

    private int dp(float v) { return (int)(v*getResources().getDisplayMetrics().density); }
    private TextView text(String s, int size) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(Color.rgb(238,242,248)); return t;
    }
    private LinearLayout vertical() {
        LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h)); }

    private void buildUi() {
        root=vertical(); root.setPadding(dp(18),dp(18),dp(18),dp(18)); root.setBackgroundColor(Color.rgb(12,15,22));
        ScrollView scroll=new ScrollView(this); scroll.addView(root); setContentView(scroll);
        TextView heading=text("MY RADIO",25); heading.setTypeface(null,Typeface.BOLD); root.addView(heading);
        TextView sub=text("Твои станции · твои ссылки",14); sub.setTextColor(Color.rgb(153,164,180)); root.addView(sub,lp(-1,34));

        LinearLayout playerCard=vertical(); playerCard.setPadding(dp(14),dp(14),dp(14),dp(14)); playerCard.setBackgroundColor(Color.rgb(25,30,40));
        root.addView(playerCard,lp(-1,-2));
        artwork=new ImageView(this); artwork.setScaleType(ImageView.ScaleType.CENTER_CROP); artwork.setBackgroundColor(Color.rgb(39,47,61));
        LinearLayout.LayoutParams artLp=lp(-1,190); artLp.bottomMargin=dp(12); playerCard.addView(artwork,artLp);
        nowTitle=text("Выбери радиостанцию",20); nowTitle.setTypeface(null,Typeface.BOLD); playerCard.addView(nowTitle);
        status=text("Готово к воспроизведению",13); status.setTextColor(Color.rgb(153,164,180)); playerCard.addView(status,lp(-1,30));
        playButton=new Button(this); playButton.setText("Слушать"); playButton.setOnClickListener(v -> togglePlayback());
        playerCard.addView(playButton,lp(-1,48));
        seekBar=new SeekBar(this); seekBar.setEnabled(false); playerCard.addView(seekBar,lp(-1,40));
        timeLabel=text("Прямой эфир · перемотка недоступна",12); timeLabel.setTextColor(Color.rgb(153,164,180)); playerCard.addView(timeLabel);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar b) { userSeeking=true; }
            @Override public void onStopTrackingTouch(SeekBar b) {
                if(player!=null && player.getDuration()>0 && player.getDuration()!=C.TIME_UNSET) player.seekTo(b.getProgress());
                userSeeking=false;
            }
            @Override public void onProgressChanged(SeekBar b,int progress,boolean fromUser) {}
        });

        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0,dp(20),0,dp(8));
        TextView label=text("МОИ СТАНЦИИ",16); label.setTypeface(null,Typeface.BOLD); row.addView(label,new LinearLayout.LayoutParams(0,dp(44),1));
        Button add=new Button(this); add.setText("+ Добавить"); add.setOnClickListener(v -> showStationDialog(null,-1)); row.addView(add);
        root.addView(row);
        stationList=vertical(); root.addView(stationList,lp(-1,-2));
    }

    private void renderStations() {
        stationList.removeAllViews();
        if(stations.isEmpty()) { TextView empty=text("Пока нет станций. Нажми «Добавить» и вставь ссылку на аудиопоток.",14); empty.setPadding(dp(8),dp(18),dp(8),dp(18)); stationList.addView(empty); return; }
        for(int i=0;i<stations.size();i++) {
            final int index=i; Station s=stations.get(i);
            LinearLayout item=new LinearLayout(this); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(dp(10),dp(8),dp(6),dp(8)); item.setBackgroundColor(Color.rgb(25,30,40));
            LinearLayout.LayoutParams itemLp=lp(-1,76); itemLp.bottomMargin=dp(7); stationList.addView(item,itemLp);
            ImageView thumb=new ImageView(this); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP); thumb.setBackgroundColor(Color.rgb(48,58,74)); item.addView(thumb,lp(58,58));
            if(!s.image.isEmpty()) Glide.with(this).load(s.image).centerCrop().into(thumb);
            LinearLayout info=vertical(); info.setPadding(dp(10),0,0,0); item.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView n=text(s.name,15); n.setTypeface(null,Typeface.BOLD); info.addView(n);
            TextView u=text(s.url,10); u.setTextColor(Color.rgb(153,164,180)); u.setMaxLines(1); u.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(u);
            Button more=new Button(this); more.setText("⋮"); more.setMinWidth(dp(42)); more.setOnClickListener(v -> stationMenu(index)); item.addView(more);
            item.setOnClickListener(v -> playStation(index));
        }
    }

    private void stationMenu(int i) {
        new AlertDialog.Builder(this).setItems(new String[]{"Воспроизвести","Изменить","Удалить"},(d,w)->{
            if(w==0) playStation(i); else if(w==1) showStationDialog(stations.get(i),i);
            else new AlertDialog.Builder(this).setMessage("Удалить станцию?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(x,y)->{if(currentIndex==i) stopPlayback(); stations.remove(i); saveStations(); renderStations();}).show();
        }).show();
    }

    private void showStationDialog(Station old,int editIndex) {
        LinearLayout form=vertical(); form.setPadding(dp(18),dp(8),dp(18),0);
        EditText name=field("Название станции"); EditText url=field("Ссылка на поток (https://...)"); EditText image=field("URL обложки / логотипа (необязательно)");
        form.addView(name,lp(-1,52)); form.addView(url,lp(-1,52)); form.addView(image,lp(-1,52));
        if(old!=null){name.setText(old.name);url.setText(old.url);image.setText(old.image);}
        new AlertDialog.Builder(this).setTitle(old==null?"Добавить радио":"Изменить станцию").setView(form)
            .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(d,w)->{
                String n=name.getText().toString().trim(), u=url.getText().toString().trim(), im=image.getText().toString().trim();
                Uri parsed=Uri.parse(u);
                if(n.isEmpty() || !(u.startsWith("http://")||u.startsWith("https://")) || parsed.getHost()==null) { Toast.makeText(this,"Укажи название и корректную HTTP(S)-ссылку",Toast.LENGTH_LONG).show(); return; }
                Station s=new Station(n,u,im);
                if(editIndex>=0) stations.set(editIndex,s); else stations.add(s);
                saveStations(); renderStations();
            }).show();
    }
    private EditText field(String hint) { EditText e=new EditText(this); e.setSingleLine(true); e.setTextSize(14); e.setHint(hint); return e; }

    private void playStation(int i) {
        currentIndex=i; Station s=stations.get(i); nowTitle.setText(s.name); status.setText("Подключение…");
        if(s.image.isEmpty()) artwork.setImageResource(android.R.drawable.ic_media_play); else Glide.with(this).load(s.image).centerCrop().placeholder(android.R.drawable.ic_media_play).into(artwork);
        try {
            player.setMediaItem(MediaItem.fromUri(Uri.parse(s.url))); player.prepare(); player.play();
            player.addListener(new Player.Listener(){
                @Override public void onPlaybackStateChanged(int state) {
                    if(currentIndex!=i) return;
                    if(state==Player.STATE_READY) status.setText(player.isPlaying()?"В эфире":"Готово");
                    else if(state==Player.STATE_BUFFERING) status.setText("Буферизация…");
                    else if(state==Player.STATE_ENDED) status.setText("Воспроизведение завершено");
                }
                @Override public void onPlayerError(PlaybackException error) { if(currentIndex==i) status.setText("Ошибка потока: "+error.getMessage()); }
            });
            renderStations();
        } catch(Exception e) { status.setText("Не удалось открыть поток"); }
    }

    private void togglePlayback() {
        if(player==null) return;
        if(player.isPlaying()) { player.pause(); status.setText("На паузе"); }
        else if(currentIndex>=0) { player.play(); status.setText("Воспроизведение"); }
        else Toast.makeText(this,"Сначала добавь или выбери станцию",Toast.LENGTH_SHORT).show();
    }
    private void stopPlayback() { player.stop(); currentIndex=-1; nowTitle.setText("Выбери радиостанцию"); status.setText("Остановлено"); artwork.setImageResource(android.R.drawable.ic_media_play); }
    private String clock(long ms) { long sec=Math.max(0,ms/1000); return String.format(Locale.getDefault(),"%02d:%02d",sec/60,sec%60); }

    private void loadStations() {
        try { JSONArray a=new JSONArray(getSharedPreferences("radio",0).getString("stations","[]")); for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);stations.add(new Station(o.optString("name"),o.optString("url"),o.optString("image")));} } catch(Exception ignored) {}
    }
    private void saveStations() {
        JSONArray a=new JSONArray(); try { for(Station s:stations)a.put(s.json()); } catch(Exception ignored) {}
        getSharedPreferences("radio",0).edit().putString("stations",a.toString()).apply();
    }
    @Override protected void onDestroy() { handler.removeCallbacks(ticker); if(player!=null) player.release(); super.onDestroy(); }
}
