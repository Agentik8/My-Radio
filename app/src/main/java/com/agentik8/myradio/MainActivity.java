package com.agentik8.myradio;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.content.*;
import android.net.Uri;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.DefaultLoadControl;
import com.bumptech.glide.Glide;
import org.json.*;
import java.util.*;

public class MainActivity extends Activity {
    static class Station {
        String name, url, image;
        Station(String n, String u, String i) { name=n; url=u; image=i; }
        JSONObject json() throws Exception { JSONObject o=new JSONObject(); o.put("name",name); o.put("url",url); o.put("image",image); return o; }
    }

    private static final int BUFFER_MAX_MS = 5 * 60 * 1000;
    private final ArrayList<Station> stations = new ArrayList<>();
    private ExoPlayer player;
    private LinearLayout root, stationList;
    private ImageView artwork;
    private TextView nowTitle, status, timeLabel, stationCount;
    private TextView playButton;
    private SeekBar seekBar;
    private int currentIndex=-1;
    private boolean userSeeking=false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Timeline.Window timelineWindow = new Timeline.Window();

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) { updatePlayerUi(); }
        @Override public void onIsPlayingChanged(boolean isPlaying) { updatePlayerUi(); }
        @Override public void onTimelineChanged(Timeline timeline, int reason) { updatePlayerUi(); }
        @Override public void onPlayerError(PlaybackException error) {
            status.setText("Не удалось воспроизвести поток");
            Toast.makeText(MainActivity.this, error.getMessage()==null ? "Ошибка аудиопотока" : error.getMessage(), Toast.LENGTH_LONG).show();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() { updatePlayerUi(); handler.postDelayed(this, 500); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000, BUFFER_MAX_MS, 1000, 5000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build();
        player = new ExoPlayer.Builder(this).setLoadControl(loadControl).build();
        player.addListener(playerListener);
        loadStations();
        buildUi();
        renderStations();
        handler.post(ticker);
    }

    private int dp(float v) { return (int)(v*getResources().getDisplayMetrics().density); }
    private TextView text(String s, int size, int color) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t;
    }
    private LinearLayout vertical() { LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h)); }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private TextView action(String label, int bg, int fg) {
        TextView b=text(label,14,fg); b.setGravity(Gravity.CENTER); b.setTypeface(null,Typeface.BOLD);
        b.setBackground(shape(bg,16)); b.setPadding(dp(16),dp(10),dp(16),dp(10)); b.setClickable(true);
        b.setFocusable(true); return b;
    }

    private void buildUi() {
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        root=vertical(); root.setPadding(dp(20),dp(22),dp(20),dp(24)); root.setBackgroundColor(Color.rgb(10,13,20));
        scroll.addView(root); setContentView(scroll);

        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand=text("RADIO",25,Color.rgb(241,245,250)); brand.setTypeface(null,Typeface.BOLD);
        TextView dot=text("  ●",12,Color.rgb(53,208,176)); dot.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brand); header.addView(dot);
        root.addView(header);
        TextView subtitle=text("ТВОЯ МУЗЫКА. ТВОИ СТАНЦИИ.",10,Color.rgb(132,145,164));
        subtitle.setLetterSpacing(0.12f); LinearLayout.LayoutParams subLp=lp(-1,34); subLp.bottomMargin=dp(16); root.addView(subtitle,subLp);

        LinearLayout playerCard=vertical(); playerCard.setPadding(dp(14),dp(14),dp(14),dp(16));
        playerCard.setBackground(shape(Color.rgb(25,31,43),24)); root.addView(playerCard,lp(-1,-2));
        artwork=new ImageView(this); artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artwork.setBackground(shape(Color.rgb(35,47,62),18)); artwork.setClipToOutline(true);
        LinearLayout.LayoutParams artLp=lp(-1,210); artLp.bottomMargin=dp(16); playerCard.addView(artwork,artLp);
        nowTitle=text("Выбери радиостанцию",21,Color.rgb(245,247,251)); nowTitle.setTypeface(null,Typeface.BOLD);
        playerCard.addView(nowTitle);
        status=text("ГОТОВО К ВОСПРОИЗВЕДЕНИЮ",10,Color.rgb(53,208,176)); status.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams statusLp=lp(-1,28); statusLp.bottomMargin=dp(8); playerCard.addView(status,statusLp);

        seekBar=new SeekBar(this); seekBar.setMax(1000); seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.rgb(53,208,176)));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.rgb(53,208,176)));
        seekBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(65,76,94)));
        playerCard.addView(seekBar,lp(-1,34));
        timeLabel=text("Буфер до 5 минут · перемотка зависит от потока",10,Color.rgb(150,162,180));
        playerCard.addView(timeLabel);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar b) { userSeeking=true; }
            @Override public void onStopTrackingTouch(SeekBar b) {
                if (canSeek()) {
                    long duration=currentDuration();
                    player.seekTo((long)(duration*b.getProgress()/1000f));
                }
                userSeeking=false; updatePlayerUi();
            }
            @Override public void onProgressChanged(SeekBar b,int p,boolean fromUser) {}
        });

        LinearLayout controls=new LinearLayout(this); controls.setGravity(Gravity.CENTER); controls.setPadding(0,dp(14),0,dp(2));
        playButton=action("▶   СЛУШАТЬ",Color.rgb(53,208,176),Color.rgb(8,24,24));
        controls.addView(playButton,new LinearLayout.LayoutParams(0,dp(50),1));
        playButton.setOnClickListener(v -> togglePlayback());
        playerCard.addView(controls);

        LinearLayout section=new LinearLayout(this); section.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=text("МОИ СТАНЦИИ",15,Color.rgb(238,242,248)); heading.setTypeface(null,Typeface.BOLD);
        section.addView(heading,new LinearLayout.LayoutParams(0,dp(56),1));
        stationCount=text("0",11,Color.rgb(150,162,180)); section.addView(stationCount);
        TextView add=action("+ ДОБАВИТЬ",Color.rgb(28,57,59),Color.rgb(89,225,196));
        LinearLayout.LayoutParams addLp=lp(-2,40); addLp.leftMargin=dp(12); section.addView(add,addLp);
        add.setOnClickListener(v -> showStationDialog(null,-1));
        LinearLayout.LayoutParams sectionLp=lp(-1,58); sectionLp.topMargin=dp(10); root.addView(section,sectionLp);
        stationList=vertical(); root.addView(stationList,lp(-1,-2));
    }

    private boolean canSeek() {
        if(player==null || player.getCurrentTimeline().isEmpty()) return false;
        player.getCurrentTimeline().getWindow(0,timelineWindow);
        return timelineWindow.isSeekable && currentDuration()>0;
    }
    private long currentDuration() {
        if(player==null || player.getCurrentTimeline().isEmpty()) return 0;
        player.getCurrentTimeline().getWindow(0,timelineWindow);
        return timelineWindow.durationMs==C.TIME_UNSET ? 0 : timelineWindow.durationMs;
    }
    private void updatePlayerUi() {
        if(player==null || seekBar==null) return;
        boolean seekable=canSeek();
        seekBar.setEnabled(seekable);
        if(!userSeeking && seekable) {
            long duration=currentDuration(), position=player.getCurrentPosition();
            seekBar.setProgress((int)Math.max(0,Math.min(1000,position*1000/Math.max(1,duration))));
            long buffered=player.getBufferedPosition();
            seekBar.setSecondaryProgress((int)Math.max(0,Math.min(1000,buffered*1000/Math.max(1,duration))));
            timeLabel.setText(clock(position)+" / "+clock(duration)+"   ·   буфер до 5:00");
        } else if(!seekable) {
            if(!userSeeking) { seekBar.setProgress(0); seekBar.setSecondaryProgress(0); }
            timeLabel.setText("Буфер до 5 минут · источник не предоставляет окно перемотки");
        }
        if(player.getPlaybackState()==Player.STATE_BUFFERING) status.setText("БУФЕРИЗАЦИЯ…");
        else if(player.isPlaying()) status.setText("СЕЙЧАС В ЭФИРЕ");
        else if(currentIndex>=0) status.setText("ПАУЗА");
        playButton.setText(player.isPlaying() ? "Ⅱ   ПАУЗА" : "▶   СЛУШАТЬ");
    }

    private void renderStations() {
        stationList.removeAllViews(); stationCount.setText(String.valueOf(stations.size()));
        if(stations.isEmpty()) {
            TextView empty=text("Здесь пока пусто. Добавь первую радиостанцию — понадобится только название и ссылка на поток.",13,Color.rgb(150,162,180));
            empty.setPadding(dp(14),dp(18),dp(14),dp(18)); empty.setBackground(shape(Color.rgb(23,29,40),16)); stationList.addView(empty); return;
        }
        for(int i=0;i<stations.size();i++) {
            final int index=i; Station s=stations.get(i);
            LinearLayout item=new LinearLayout(this); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(dp(10),dp(9),dp(10),dp(9));
            item.setBackground(shape(Color.rgb(23,29,40),18));
            LinearLayout.LayoutParams itemLp=lp(-1,78); itemLp.bottomMargin=dp(8); stationList.addView(item,itemLp);
            ImageView thumb=new ImageView(this); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(shape(Color.rgb(42,53,69),12)); thumb.setClipToOutline(true); item.addView(thumb,lp(58,58));
            if(!s.image.isEmpty()) Glide.with(this).load(s.image).centerCrop().placeholder(android.R.drawable.ic_media_play).into(thumb);
            else thumb.setImageResource(android.R.drawable.ic_media_play);
            LinearLayout info=vertical(); info.setGravity(Gravity.CENTER_VERTICAL); info.setPadding(dp(12),0,dp(6),0);
            item.addView(info,new LinearLayout.LayoutParams(0,-1,1));
            TextView n=text(s.name,14,Color.rgb(239,243,249)); n.setTypeface(null,Typeface.BOLD); info.addView(n);
            TextView u=text(s.url,10,Color.rgb(135,148,167)); u.setMaxLines(1); u.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(u);
            TextView more=text("⋮",23,Color.rgb(171,184,201)); more.setGravity(Gravity.CENTER); item.addView(more,lp(32,54));
            more.setOnClickListener(v -> stationMenu(index));
            item.setOnClickListener(v -> playStation(index));
        }
    }

    private void stationMenu(int i) {
        new AlertDialog.Builder(this).setItems(new String[]{"Воспроизвести","Изменить","Удалить"},(d,w)->{
            if(w==0) playStation(i); else if(w==1) showStationDialog(stations.get(i),i);
            else new AlertDialog.Builder(this).setMessage("Удалить станцию?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(x,y)->{
                if(currentIndex==i) stopPlayback(); stations.remove(i); saveStations(); renderStations();
            }).show();
        }).show();
    }

    private void showStationDialog(Station old,int editIndex) {
        LinearLayout form=vertical(); form.setPadding(dp(18),dp(8),dp(18),0);
        EditText name=field("Название станции"), url=field("Ссылка на поток (https://...)"), image=field("URL обложки (необязательно)");
        form.addView(name,lp(-1,52)); form.addView(url,lp(-1,52)); form.addView(image,lp(-1,52));
        if(old!=null){name.setText(old.name);url.setText(old.url);image.setText(old.image);}
        new AlertDialog.Builder(this).setTitle(old==null?"Добавить станцию":"Изменить станцию").setView(form)
            .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(d,w)->{
                String n=name.getText().toString().trim(), u=url.getText().toString().trim(), im=image.getText().toString().trim();
                Uri parsed=Uri.parse(u);
                if(n.isEmpty() || !(u.startsWith("http://")||u.startsWith("https://")) || parsed.getHost()==null) {
                    Toast.makeText(this,"Укажи название и корректную HTTP(S)-ссылку",Toast.LENGTH_LONG).show(); return;
                }
                Station s=new Station(n,u,im);
                if(editIndex>=0) stations.set(editIndex,s); else stations.add(s);
                saveStations(); renderStations();
            }).show();
    }
    private EditText field(String hint) { EditText e=new EditText(this); e.setSingleLine(true); e.setTextSize(14); e.setHint(hint); return e; }

    private void playStation(int i) {
        currentIndex=i; Station s=stations.get(i); nowTitle.setText(s.name);
        status.setText("ПОДКЛЮЧЕНИЕ…");
        if(s.image.isEmpty()) artwork.setImageResource(android.R.drawable.ic_media_play);
        else Glide.with(this).load(s.image).centerCrop().placeholder(android.R.drawable.ic_media_play).into(artwork);
        player.setMediaItem(MediaItem.fromUri(Uri.parse(s.url))); player.prepare(); player.play();
        renderStations(); updatePlayerUi();
    }
    private void togglePlayback() {
        if(player==null) return;
        if(player.isPlaying()) player.pause();
        else if(currentIndex>=0) player.play();
        else Toast.makeText(this,"Сначала добавь или выбери станцию",Toast.LENGTH_SHORT).show();
        updatePlayerUi();
    }
    private void stopPlayback() {
        player.stop(); currentIndex=-1; nowTitle.setText("Выбери радиостанцию");
        status.setText("ГОТОВО К ВОСПРОИЗВЕДЕНИЮ"); artwork.setImageResource(android.R.drawable.ic_media_play);
        updatePlayerUi();
    }
    private String clock(long ms) { long sec=Math.max(0,ms/1000); return String.format(Locale.getDefault(),"%02d:%02d",sec/60,sec%60); }

    private void loadStations() {
        try {
            JSONArray a=new JSONArray(getSharedPreferences("radio",0).getString("stations","[]"));
            for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);stations.add(new Station(o.optString("name"),o.optString("url"),o.optString("image")));}
        } catch(Exception ignored) {}
    }
    private void saveStations() {
        JSONArray a=new JSONArray(); try { for(Station s:stations)a.put(s.json()); } catch(Exception ignored) {}
        getSharedPreferences("radio",0).edit().putString("stations",a.toString()).apply();
    }
    @Override protected void onDestroy() {
        handler.removeCallbacks(ticker); if(player!=null){player.removeListener(playerListener);player.release();}
        super.onDestroy();
    }
}
