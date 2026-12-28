package com.agentik8.myradio;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.content.*;
import androidx.media3.common.Metadata;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import android.net.Uri;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.DefaultLoadControl;
import org.json.*;
import java.util.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;
import android.text.*;

public class MainActivity extends Activity {
    static class Station {
        String name, url, image;
        Station(String n, String u, String i) { name=n; url=u; image=i; }
        JSONObject json() throws Exception { JSONObject o=new JSONObject(); o.put("name",name); o.put("url",url); o.put("image",image); return o; }
    }

    private static final int BUFFER_MAX_MS = 5 * 60 * 1000;
    private static final int MAX_STATIONS = 200;
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_STATION_NAME_LENGTH = 80;
    private final ArrayList<Station> stations = new ArrayList<>();
    private ExoPlayer player;
    private RadioPlaybackService playbackService;
    private boolean serviceBound=false;
    private boolean serviceBindingRequested=false;
    private boolean activityDestroyed=false;
    private int pendingStationIndex=-1;
    private final ServiceConnection playbackConnection=new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            playbackService=((RadioPlaybackService.LocalBinder)binder).getService();
            player=playbackService.getPlayer();
            logEvent("Подключение к службе воспроизведения установлено");
            player.addListener(playerListener);
            serviceBound=true;
            if(pendingStationIndex>=0) { int index=pendingStationIndex; pendingStationIndex=-1; playStationNow(index); }
            else {
                // Reconnect the UI to a stream that survived an Activity restart.
                if(player.getCurrentMediaItem()!=null && player.getCurrentMediaItem().localConfiguration!=null) {
                    String activeUrl=player.getCurrentMediaItem().localConfiguration.uri.toString();
                    for(int i=0;i<stations.size();i++) if(stations.get(i).url.equals(activeUrl)) {
                        showSelectedStation(i);
                        break;
                    }
                }
                updatePlayerUi();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (player != null) player.removeListener(playerListener);
            logEvent("Соединение со службой воспроизведения потеряно");
            serviceBound=false; playbackService=null; player=null;
        }
    };
    private LinearLayout root, stationList;
    private ImageView artwork;
    private TextView nowTitle, trackLine, status, timeLabel, stationCount;
    private LinearLayout historyList;
    private String currentArtist="", currentTrack="";
    private TextView playButton;
    private SeekBar seekBar;
    private TextView logsTextView;
    private AlertDialog logsDialog;
    private final ArrayDeque<String> diagnosticLogs = new ArrayDeque<>();
    private boolean loggingEnabled = true;
    private static final int MAX_LOG_LINES = 300;
    private int currentIndex=-1;
    private boolean userSeeking=false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Timeline.Window timelineWindow = new Timeline.Window();
    private final ExecutorService artworkExecutor = Executors.newFixedThreadPool(2);
    private float swipeStartX, swipeStartY;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
            logEvent("Состояние плеера: " + playbackStateName(state));
            updatePlayerUi();
        }
        @Override public void onIsPlayingChanged(boolean isPlaying) {
            logEvent(isPlaying ? "Воспроизведение началось" : "Воспроизведение приостановлено");
            updatePlayerUi();
        }
        @Override public void onTimelineChanged(Timeline timeline, int reason) { syncCurrentStationFromPlayer(); updatePlayerUi(); }
        @Override public void onMediaItemTransition(MediaItem item, int reason) { syncCurrentStationFromPlayer(); updatePlayerUi(); }
        @Override public void onMetadata(Metadata metadata) { handleMetadata(metadata); }
        @Override public void onPlayerError(PlaybackException error) {
            logEvent("Ошибка потока: " + error.getErrorCodeName() + " (" + error.errorCode + ")");
            status.setText("Не удалось воспроизвести поток");
            Toast.makeText(MainActivity.this, error.getMessage()==null ? "Ошибка аудиопотока" : error.getMessage(), Toast.LENGTH_LONG).show();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() { updatePlayerUi(); handler.postDelayed(this, 500); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7102);
        }
        android.content.SharedPreferences prefs=getSharedPreferences("radio",0);
        loggingEnabled=prefs.getBoolean("diagnostic_logging_enabled",true);
        loadDiagnosticLogs();
        logEvent("Приложение запущено");
        loadStations();
        buildUi();
        restoreLastStationSelection();
        renderStations();
        // Reconnect to an existing service without starting audio.

    }

    private void bindPlaybackService() {
        if (serviceBindingRequested || activityDestroyed) return;
        serviceBindingRequested=bindService(new Intent(this,RadioPlaybackService.class),
            playbackConnection,Context.BIND_AUTO_CREATE);
    }

    private void unbindPlaybackService() {
        if (!serviceBindingRequested) return;
        try { unbindService(playbackConnection); } catch(IllegalArgumentException ignored) {}
        serviceBindingRequested=false;
        serviceBound=false;
        if (player!=null) player.removeListener(playerListener);
        playbackService=null;
        player=null;
    }

    @Override protected void onStart() {
        super.onStart();
        bindPlaybackService();
        if (!activityDestroyed) { handler.removeCallbacks(ticker); handler.post(ticker); }
    }

    @Override protected void onStop() {
        handler.removeCallbacks(ticker);
        unbindPlaybackService();
        super.onStop();
    }

    private int dp(float v) { return (int)(v*getResources().getDisplayMetrics().density); }

    private void loadDiagnosticLogs() {
        diagnosticLogs.clear();
        String saved=getSharedPreferences("radio",0).getString("diagnostic_logs","");
        if(saved==null || saved.isEmpty()) return;
        if(saved.length()>65536) saved=saved.substring(saved.length()-65536);
        for(String line:saved.split("\n")) {
            if(!line.isEmpty()) diagnosticLogs.addLast(line);
            while(diagnosticLogs.size()>MAX_LOG_LINES) diagnosticLogs.removeFirst();
        }
    }

    private void logEvent(String message) {
        if(!loggingEnabled) return;
        String stamp=new java.text.SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new Date());
        if(message==null) return;
        if(message.length()>180) message=message.substring(0,180);
        diagnosticLogs.addLast(stamp+"  "+message);
        while(diagnosticLogs.size()>MAX_LOG_LINES) diagnosticLogs.removeFirst();
        StringBuilder saved=new StringBuilder();
        for(String line:diagnosticLogs) { if(saved.length()>0) saved.append('\n'); saved.append(line); }
        getSharedPreferences("radio",0).edit().putString("diagnostic_logs",saved.toString()).apply();
        refreshLogsView();
    }

    private String playbackStateName(int state) {
        switch(state) {
            case Player.STATE_IDLE: return "IDLE";
            case Player.STATE_BUFFERING: return "BUFFERING";
            case Player.STATE_READY: return "READY";
            case Player.STATE_ENDED: return "ENDED";
            default: return "UNKNOWN("+state+")";
        }
    }

    private String getDiagnosticLogText() {
        StringBuilder out=new StringBuilder();
        for(String line:diagnosticLogs) { if(out.length()>0) out.append('\n'); out.append(line); }
        return out.length()==0 ? "Журнал пуст." : out.toString();
    }

    private void refreshLogsView() {
        if(logsTextView!=null) logsTextView.setText(getDiagnosticLogText());
    }

    private void showLogsDialog() {
        LinearLayout content=vertical();
        content.setPadding(dp(18),dp(8),dp(18),dp(8));
        Switch loggingSwitch=new Switch(this);
        loggingSwitch.setText("Ведение журнала");
        loggingSwitch.setTextColor(Color.rgb(238,242,248));
        loggingSwitch.setChecked(loggingEnabled);
        content.addView(loggingSwitch,lp(-1,48));
        loggingSwitch.setOnCheckedChangeListener((button,enabled) -> {
            loggingEnabled=enabled;
            getSharedPreferences("radio",0).edit().putBoolean("diagnostic_logging_enabled",enabled).apply();
            if(enabled) logEvent("Ведение журнала включено");
            else refreshLogsView();
        });
        ScrollView logScroll=new ScrollView(this);
        logScroll.setBackground(shape(Color.rgb(16,21,30),12));
        logsTextView=text(getDiagnosticLogText(),11,Color.rgb(190,201,216));
        logsTextView.setTextIsSelectable(true);
        logsTextView.setTypeface(Typeface.MONOSPACE);
        logsTextView.setPadding(dp(12),dp(10),dp(12),dp(10));
        logScroll.addView(logsTextView);
        content.addView(logScroll,lp(-1,260));
        LinearLayout buttons=new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(0,dp(12),0,0);
        TextView clear=action("ОЧИСТИТЬ",Color.rgb(49,54,67),Color.WHITE);
        TextView copy=action("КОПИРОВАТЬ",Color.rgb(28,57,59),Color.rgb(89,225,196));
        LinearLayout.LayoutParams buttonLp=new LinearLayout.LayoutParams(0,dp(42),1);
        buttonLp.rightMargin=dp(8); buttons.addView(clear,buttonLp);
        buttons.addView(copy,new LinearLayout.LayoutParams(0,dp(42),1));
        content.addView(buttons);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Диагностический журнал")
            .setView(content).setNegativeButton("ЗАКРЫТЬ",null).create();
        clear.setOnClickListener(v -> {
            diagnosticLogs.clear();
            getSharedPreferences("radio",0).edit().remove("diagnostic_logs").apply();
            refreshLogsView();
        });
        copy.setOnClickListener(v -> {
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("My Radio — журнал",getDiagnosticLogText()));
            Toast.makeText(this,"Журнал скопирован",Toast.LENGTH_SHORT).show();
        });
        logsDialog=dialog;
        dialog.setOnDismissListener(d -> { logsTextView=null; logsDialog=null; });
        dialog.show();
    }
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
        scroll.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                swipeStartX = event.getX();
                swipeStartY = event.getY();
                return false;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float dx = event.getX() - swipeStartX;
                float dy = event.getY() - swipeStartY;
                if (Math.abs(dx) > dp(72) && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                    playAdjacentStation(dx < 0 ? 1 : -1);
                }
            }
            return false;
        });

        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand=text("RADIO",25,Color.rgb(241,245,250)); brand.setTypeface(null,Typeface.BOLD);
        TextView dot=text("  ●",12,Color.rgb(53,208,176)); dot.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brand); header.addView(dot);
        View headerSpacer=new View(this);
        header.addView(headerSpacer,new LinearLayout.LayoutParams(0,1,1));
        TextView logsButton=action("ЛОГИ",Color.rgb(28,57,59),Color.rgb(89,225,196));
        header.addView(logsButton,lp(-2,36));
        logsButton.setOnClickListener(v -> showLogsDialog());
        root.addView(header);
        TextView subtitle=text("ТВОЯ МУЗЫКА. ТВОИ СТАНЦИИ.",10,Color.rgb(132,145,164));
        subtitle.setLetterSpacing(0.12f); LinearLayout.LayoutParams subLp=lp(-1,34); subLp.bottomMargin=dp(16); root.addView(subtitle,subLp);

        LinearLayout playerCard=vertical(); playerCard.setPadding(dp(12),dp(10),dp(12),dp(12));
        playerCard.setBackground(shape(Color.rgb(25,31,43),24)); root.addView(playerCard,lp(-1,-2));
        artwork=new ImageView(this); artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artwork.setBackground(shape(Color.rgb(35,47,62),18)); artwork.setClipToOutline(true);
        LinearLayout.LayoutParams artLp=lp(-1,112); artLp.bottomMargin=dp(10); playerCard.addView(artwork,artLp);
        nowTitle=text("Выбери радиостанцию",18,Color.rgb(245,247,251)); nowTitle.setTypeface(null,Typeface.BOLD);
        playerCard.addView(nowTitle);
        trackLine=text("Исполнитель и название появятся из метаданных эфира",12,Color.rgb(190,201,216));
        trackLine.setPadding(0,dp(3),0,dp(3));
        trackLine.setOnLongClickListener(v -> { copyNowPlaying(); return true; });
        playerCard.addView(trackLine);
        status=text("ГОТОВО К ВОСПРОИЗВЕДЕНИЮ",10,Color.rgb(53,208,176)); status.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams statusLp=lp(-1,22); statusLp.bottomMargin=dp(4); playerCard.addView(status,statusLp);

        seekBar=new SeekBar(this); seekBar.setMax(1000); seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.rgb(53,208,176)));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.rgb(53,208,176)));
        seekBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(65,76,94)));
        playerCard.addView(seekBar,lp(-1,28));
        timeLabel=text("Буфер до 5 минут · перемотка зависит от потока",10,Color.rgb(150,162,180));
        playerCard.addView(timeLabel);
        TextView historyTitle=text("НЕДАВНИЕ ТРЕКИ · 10",10,Color.rgb(150,162,180));
        historyTitle.setTypeface(null,Typeface.BOLD);
        historyTitle.setPadding(0,dp(7),0,dp(3));
        playerCard.addView(historyTitle);
        historyList=vertical();
        playerCard.addView(historyList,lp(-1,-2));
        renderTrackHistory();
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

        LinearLayout controls=new LinearLayout(this); controls.setGravity(Gravity.CENTER); controls.setPadding(0,dp(8),0,0);
        playButton=action("СЛУШАТЬ",Color.rgb(28,57,59),Color.rgb(89,225,196));
        playButton.setCompoundDrawablePadding(dp(10));
        setPlayButtonIcon(false);
        controls.addView(playButton,new LinearLayout.LayoutParams(0,dp(44),1));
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
        int index=player.getCurrentMediaItemIndex();
        if(index<0 || index>=player.getCurrentTimeline().getWindowCount()) return false;
        player.getCurrentTimeline().getWindow(index,timelineWindow);
        return timelineWindow.isSeekable && currentDuration()>0;
    }
    private long currentDuration() {
        if(player==null || player.getCurrentTimeline().isEmpty()) return 0;
        int index=player.getCurrentMediaItemIndex();
        if(index<0 || index>=player.getCurrentTimeline().getWindowCount()) return 0;
        player.getCurrentTimeline().getWindow(index,timelineWindow);
        long duration = timelineWindow.getDurationMs();
        return duration==C.TIME_UNSET ? 0 : duration;
    }
    private void updatePlayerUi() {
        if(seekBar==null) return;
        if(player==null) {
            seekBar.setEnabled(false);
            boolean starting=pendingStationIndex>=0;
            playButton.setText(starting ? "ПАУЗА" : "СЛУШАТЬ");
            setPlayButtonIcon(starting);
            if(starting) status.setText("ПОДКЛЮЧЕНИЕ…");
            else if(currentIndex>=0) status.setText("ГОТОВО К ВОСПРОИЗВЕДЕНИЮ");
            return;
        }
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
        // isPlaying() stays false during network buffering. Use playWhenReady
        // so the control reflects the user's request immediately, not after audio arrives.
        boolean playbackRequested=player.getPlayWhenReady();
        playButton.setText(playbackRequested ? "ПАУЗА" : "СЛУШАТЬ");
        setPlayButtonIcon(playbackRequested);
    }

    private void handleMetadata(Metadata metadata) {
        for(int i=0;i<metadata.length();i++) {
            Metadata.Entry entry=metadata.get(i);
            if(entry instanceof IcyInfo) {
                String title=((IcyInfo)entry).title;
                if(title!=null && !title.trim().isEmpty()) updateNowPlaying(title.trim());
            }
        }
    }

    private void updateNowPlaying(String rawTitle) {
        if(rawTitle==null || rawTitle.trim().isEmpty()) return;
        if(rawTitle.length()>160) rawTitle=rawTitle.substring(0,160);
        String artist="", track=rawTitle;
        int split=rawTitle.indexOf(" - ");
        int delimiterLength=3;
        if(split<0) { split=rawTitle.indexOf(" — "); delimiterLength=3; }
        if(split>0 && split<rawTitle.length()-delimiterLength) {
            artist=rawTitle.substring(0,split).trim();
            track=rawTitle.substring(split+delimiterLength).trim();
        }
        if(track.isEmpty()) return;
        currentArtist=artist; currentTrack=track;
        String display=artist.isEmpty()?track:artist+" — "+track;
        trackLine.setText(display);
        trackLine.setTextColor(Color.rgb(245,247,251));
        saveTrackToHistory(display);
        renderTrackHistory();
    }

    private void copyNowPlaying() {
        String value=trackLine==null?"":trackLine.getText().toString();
        if(value.isEmpty() || value.startsWith("Исполнитель и название") || value.startsWith("Ожидание метаданных")) return;
        android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Сейчас играет",value));
        Toast.makeText(this,"Скопировано: "+value,Toast.LENGTH_SHORT).show();
    }

    private String historyKey() {
        if(currentIndex<0 || currentIndex>=stations.size()) return "";
        try {
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(stations.get(currentIndex).url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder key=new StringBuilder("sha256:");
            for(byte b:digest) key.append(String.format(Locale.ROOT,"%02x",b&0xff));
            return key.toString();
        } catch(Exception e) { return ""; }
    }

    private JSONArray getHistory() {
        try {
            String raw=getSharedPreferences("radio",0).getString("track_history","{}");
            if(raw.length()>262144) raw="{}";
            JSONObject all=new JSONObject(raw);
            JSONArray a=all.optJSONArray(historyKey());
            if(a==null && currentIndex>=0 && currentIndex<stations.size()) a=all.optJSONArray(stations.get(currentIndex).url);
            return a==null?new JSONArray():a;
        } catch(Exception e) { return new JSONArray(); }
    }

    private void saveTrackToHistory(String title) {
        String key=historyKey();
        if(key.isEmpty()) return;
        try {
            SharedPreferences prefs=getSharedPreferences("radio",0);
            String raw=prefs.getString("track_history","{}");
            if(raw.length()>1048576) return new JSONArray();
            JSONObject all=new JSONObject(raw);
            JSONArray old=all.optJSONArray(key);
            String legacyKey=stations.get(currentIndex).url;
            if(old==null) old=all.optJSONArray(legacyKey);
            JSONArray next=new JSONArray();
            if(old!=null && old.length()>0 && title.equals(old.optString(0))) return;
            next.put(title);
            if(old!=null) for(int i=0;i<old.length() && next.length()<10;i++) {
                String item=old.optString(i);
                if(!item.equals(title)) next.put(item);
            }
            all.remove(legacyKey);
            all.put(key,next);
            if(all.length()>100) { java.util.Iterator<String> keys=all.keys(); while(all.length()>100 && keys.hasNext()) { all.remove(keys.next()); } }
            prefs.edit().putString("track_history",all.toString()).apply();
        } catch(Exception ignored) {}
    }

    private void renderTrackHistory() {
        if(historyList==null) return;
        historyList.removeAllViews();
        JSONArray history=getHistory();
        for(int i=0;i<history.length();i++) {
            final String title=history.optString(i);
            TextView item=text((i+1)+".  "+title,12,Color.rgb(174,187,204));
            item.setMaxLines(1);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.setPadding(0,dp(4),0,dp(4));
            item.setOnLongClickListener(v -> {
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("Трек",title));
                Toast.makeText(this,"Название трека скопировано",Toast.LENGTH_SHORT).show();
                return true;
            });
            historyList.addView(item);
        }
        if(history.length()==0) {
            TextView empty=text("История появится, когда станция передаст название трека.",11,Color.rgb(125,139,158));
            empty.setPadding(0,dp(4),0,dp(4));
            historyList.addView(empty);
        }
    }

    private void clearStationListImages() {
        if (stationList == null) return;
        for (int i=0; i<stationList.getChildCount(); i++) {
            View row=stationList.getChildAt(i);
            if (row instanceof ViewGroup && ((ViewGroup)row).getChildCount()>0) {
                View image=((ViewGroup)row).getChildAt(0);
                if (image instanceof ImageView) ((ImageView)image).setTag(null);
            }
        }
    }

    // Artwork is user-supplied input: cap redirects, time, response bytes and decoded dimensions.
    private static final int MAX_ARTWORK_BYTES = 2 * 1024 * 1024;
    private void loadArtworkInto(ImageView target, String imageUrl, int maxDimension) {
        target.setTag(imageUrl);
        target.setImageResource(R.drawable.ic_radio_station);
        if(!isValidHttpUrl(imageUrl)) return;
        artworkExecutor.execute(() -> {
            Bitmap bitmap=null;
            HttpURLConnection connection=null;
            try {
                URL current=new URL(imageUrl);
                for(int redirects=0; redirects<=3; redirects++) {
                    String scheme=current.getProtocol();
                    if(!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) throw new IOException("Unsupported artwork scheme");
                    connection=(HttpURLConnection)current.openConnection();
                    connection.setConnectTimeout(7000);
                    connection.setReadTimeout(7000);
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestProperty("User-Agent","MyRadio/2.0");
                    int code=connection.getResponseCode();
                    if(code>=300 && code<400) {
                        String location=connection.getHeaderField("Location");
                        connection.disconnect(); connection=null;
                        if(location==null || redirects==3) throw new IOException("Too many artwork redirects");
                        current=new URL(current,location);
                        continue;
                    }
                    if(code<200 || code>=300) throw new IOException("Artwork HTTP "+code);
                    int declared=connection.getContentLength();
                    if(declared>MAX_ARTWORK_BYTES) throw new IOException("Artwork too large");
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    try(InputStream in=connection.getInputStream()) {
                        byte[] buffer=new byte[8192]; int count,total=0;
                        while((count=in.read(buffer))!=-1) {
                            total+=count;
                            if(total>MAX_ARTWORK_BYTES) throw new IOException("Artwork exceeds size limit");
                            bytes.write(buffer,0,count);
                        }
                    }
                    byte[] data=bytes.toByteArray();
                    BitmapFactory.Options bounds=new BitmapFactory.Options(); bounds.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                    if(bounds.outWidth<=0 || bounds.outHeight<=0) throw new IOException("Invalid artwork image");
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    int sample=1;
                    while(bounds.outWidth/sample>maxDimension*2 || bounds.outHeight/sample>maxDimension*2) sample*=2;
                    opts.inSampleSize=sample;
                    bitmap=BitmapFactory.decodeByteArray(data,0,data.length,opts);
                    break;
                }
            } catch(Exception ignored) {
                if(connection!=null) connection.disconnect();
            } finally { if(connection!=null) connection.disconnect(); }
            final Bitmap result=bitmap;
            runOnUiThread(() -> {
                if(target.getTag()!=null && target.getTag().equals(imageUrl)) {
                    if(result!=null) target.setImageBitmap(result);
                    else target.setImageResource(R.drawable.ic_radio_station);
                } else if(result!=null) result.recycle();
            });
        });
    }

    private void showArtwork(String imageUrl) {
        if (artwork == null) return;
        if(imageUrl==null || imageUrl.trim().isEmpty()) {
            artwork.setTag(null);
            artwork.setImageResource(R.drawable.ic_radio_station);
        } else loadArtworkInto(artwork,imageUrl.trim(),512);
    }

    private void renderStations() {
        clearStationListImages();
        stationList.removeAllViews(); stationCount.setText(String.valueOf(stations.size()));
        if(stations.isEmpty()) {
            TextView empty=text("Здесь пока пусто. Добавь первую радиостанцию — понадобится только название и ссылка на поток.",13,Color.rgb(150,162,180));
            empty.setPadding(dp(14),dp(18),dp(14),dp(18)); empty.setBackground(shape(Color.rgb(23,29,40),16)); stationList.addView(empty); return;
        }
        for(int i=0;i<stations.size();i++) {
            final int index=i; Station s=stations.get(i);
            LinearLayout item=new LinearLayout(this); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(dp(10),dp(9),dp(10),dp(9));
            item.setBackground(shape(index==currentIndex?Color.rgb(28,57,59):Color.rgb(23,29,40),18));
            LinearLayout.LayoutParams itemLp=lp(-1,78); itemLp.bottomMargin=dp(8); stationList.addView(item,itemLp);
            ImageView thumb=new ImageView(this); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(shape(Color.rgb(42,53,69),12)); thumb.setClipToOutline(true); item.addView(thumb,lp(58,58));
            if(!s.image.isEmpty() && isValidHttpUrl(s.image)) loadArtworkInto(thumb,s.image,160);
            else thumb.setImageResource(R.drawable.ic_radio_station);
            LinearLayout info=vertical(); info.setGravity(Gravity.CENTER_VERTICAL); info.setPadding(dp(12),0,dp(6),0);
            item.addView(info,new LinearLayout.LayoutParams(0,-1,1));
            TextView n=text(s.name,14,Color.rgb(239,243,249)); n.setTypeface(null,Typeface.BOLD); info.addView(n);
            TextView u=text(redactUrl(s.url),10,Color.rgb(135,148,167)); u.setMaxLines(1); u.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(u);
            TextView more=text("⋮",23,Color.rgb(171,184,201)); more.setGravity(Gravity.CENTER); item.addView(more,lp(32,54));
            more.setOnClickListener(v -> stationMenu(index));
            item.setOnClickListener(v -> playStation(index));
        }
    }

    private void stationMenu(int i) {
        new AlertDialog.Builder(this).setItems(new String[]{"Воспроизвести","Изменить","Удалить"},(d,w)->{
            if(w==0) playStation(i); else if(w==1) showStationDialog(stations.get(i),i);
            else new AlertDialog.Builder(this).setMessage("Удалить станцию?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(x,y)->{
                String removedUrl=stations.get(i).url;
                boolean removedCurrent=currentIndex==i;
                removeStationHistory(removedUrl); stations.remove(i); saveStations();
                if(removedCurrent) stopPlayback();
                else {
                    if(currentIndex>i) currentIndex--;
                    synchronizePlayerPlaylist();
                    renderStations();
                }
            }).show();
        }).show();
    }

    private void showStationDialog(Station old,int editIndex) {
        LinearLayout form=vertical(); form.setPadding(dp(18),dp(8),dp(18),0);
        EditText name=field("Название (определится автоматически)");
        EditText url=field("Ссылка на поток (https://...)");
        EditText image=field("URL обложки (необязательно)");
        url.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_URL_LENGTH)});
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_STATION_NAME_LENGTH)});
        image.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_URL_LENGTH)});
        form.addView(url,lp(-1,52)); form.addView(name,lp(-1,52)); form.addView(image,lp(-1,52));
        if(old!=null){name.setText(old.name);url.setText(old.url);image.setText(old.image);}
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(old==null?"Добавить станцию":"Изменить станцию")
            .setView(form).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n=name.getText().toString().trim();
            String u=url.getText().toString().trim();
            String im=image.getText().toString().trim();
            if(!isValidHttpUrl(u)){url.setError("Нужна корректная ссылка HTTP или HTTPS");return;}
            if(!im.isEmpty() && !isValidHttpUrl(im)){image.setError("Укажи корректный HTTP(S) URL изображения");return;}
            if(n.isEmpty()) n=stationNameFromUrl(u);
            if(n.length()>MAX_STATION_NAME_LENGTH){name.setError("Максимум 80 символов");return;}
            if(editIndex<0 && stations.size()>=MAX_STATIONS){Toast.makeText(this,"Достигнут лимит: 200 станций",Toast.LENGTH_LONG).show();return;}
            final String stationName=n, streamUrl=u, artworkUrl=im;
            Runnable save=() -> {
                Station station=new Station(stationName,streamUrl,artworkUrl);
                if(editIndex>=0 && editIndex<stations.size()) stations.set(editIndex,station);
                else if(editIndex<0) stations.add(station);
                saveStations();
                if(editIndex>=0 && editIndex==currentIndex && player!=null) playStationNow(editIndex);
                else { synchronizePlayerPlaylist(); renderStations(); }
                dialog.dismiss();
            };
            boolean insecureStream=u.regionMatches(true,0,"http://",0,7);
            boolean insecureArtwork=im.regionMatches(true,0,"http://",0,7);
            if(insecureStream || insecureArtwork) {
                String warning="HTTP не шифрует передачу данных. HTTPS предпочтительнее.";
                if(insecureStream) warning+=" Поток будет передаваться без шифрования.";
                if(insecureArtwork) warning+=" Обложка также будет загружаться по HTTP.";
                new AlertDialog.Builder(this).setTitle("Незащищённое HTTP-соединение")
                    .setMessage(warning+" Сохранить адреса?")
                    .setNegativeButton("Назад",null).setPositiveButton("Сохранить HTTP",(d,w)->save.run()).show();
            } else save.run();
        });
    }
    private boolean isValidHttpUrl(String value) {
        if(value==null || value.isEmpty() || value.length()>MAX_URL_LENGTH || value.indexOf(' ')>=0 || value.indexOf('\n')>=0 || value.indexOf('\r')>=0) return false;
        try { Uri uri=Uri.parse(value); String scheme=uri.getScheme(), host=uri.getHost(); return scheme!=null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) && host!=null && !host.trim().isEmpty() && (uri.getPort()==-1 || (uri.getPort()>0 && uri.getPort()<=65535)); } catch(Exception e) { return false; }
    }
    private String redactUrl(String value) {
        try { Uri uri=Uri.parse(value); String host=uri.getHost(); if(host==null) return "адрес скрыт"; String port=uri.getPort()==-1?"":":"+uri.getPort(); return uri.getScheme()+"://"+host+port+"/…"; } catch(Exception e) { return "адрес скрыт"; }
    }
    private EditText field(String hint) { EditText e=new EditText(this); e.setSingleLine(true); e.setTextSize(14); e.setHint(hint); return e; }
    private String stationNameFromUrl(String value) {
        try {
            String host=Uri.parse(value).getHost();
            if(host==null) return "Радиостанция";
            host=host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.","");
            String[] parts=host.split("\\.");
            String name=parts.length>1 ? parts[0] : host;
            name=name.replace('-', ' ').replace('_',' ').trim();
            if(name.isEmpty()) return "Радиостанция";
            String[] words=name.split("\\s+"); StringBuilder result=new StringBuilder();
            for(String word:words) {
                if(result.length()>0) result.append(' ');
                result.append(word.substring(0,1).toUpperCase(Locale.ROOT)).append(word.substring(1));
            }
            return result.substring(0,Math.min(MAX_STATION_NAME_LENGTH,result.length()));
        } catch(Exception e) { return "Радиостанция"; }
    }

    private void playAdjacentStation(int direction) {
        if (stations.isEmpty()) return;
        int next = currentIndex < 0 ? (direction > 0 ? 0 : stations.size()-1)
            : (currentIndex + direction + stations.size()) % stations.size();
        playStation(next);
    }

    private void playStation(int i) {
        if(i<0 || i>=stations.size()) return;
        // A bound-only service is not enough for reliable background playback.
        // Promote it to a started foreground service whenever playback is requested.
        Intent serviceIntent=new Intent(this,RadioPlaybackService.class);
        if(Build.VERSION.SDK_INT>=26) startForegroundService(serviceIntent); else startService(serviceIntent);
        if(player==null) {
            pendingStationIndex=i;
            if(!serviceBindingRequested) serviceBindingRequested=bindService(serviceIntent,playbackConnection,Context.BIND_AUTO_CREATE);
            return;
        }
        playStationNow(i);
    }

    private void showSelectedStation(int i) {
        if(i<0 || i>=stations.size()) return;
        currentIndex=i;
        Station s=stations.get(i);
        nowTitle.setText(s.name);
        trackLine.setText("Ожидание метаданных трека…");
        trackLine.setTextColor(Color.rgb(190,201,216));
        showArtwork(s.image);
        renderTrackHistory();
        renderStations();
    }

    private void restoreLastStationSelection() {
        String lastUrl=getSharedPreferences("radio",0).getString("last_station_url","");
        if(lastUrl.isEmpty()) return;
        for(int i=0;i<stations.size();i++) {
            if(stations.get(i).url.equals(lastUrl)) {
                showSelectedStation(i);
                status.setText("ПОСЛЕДНЯЯ СТАНЦИЯ");
                return;
            }
        }
    }

    private MediaItem mediaItemFor(Station station) {
        return new MediaItem.Builder().setUri(Uri.parse(station.url))
            .setMediaMetadata(new MediaMetadata.Builder().setTitle(station.name).build()).build();
    }

    // Mutate the existing queue in place. moveMediaItem preserves the active stream and its position.
    private void synchronizePlayerPlaylist() {
        if(player==null) return;
        for(int i=0;i<stations.size();i++) {
            MediaItem wanted=mediaItemFor(stations.get(i));
            String wantedUrl=stations.get(i).url;
            if(i<player.getMediaItemCount() && player.getMediaItemAt(i).localConfiguration!=null &&
                wantedUrl.equals(player.getMediaItemAt(i).localConfiguration.uri.toString())) {
                if(i!=player.getCurrentMediaItemIndex() &&
                    !stations.get(i).name.contentEquals(String.valueOf(player.getMediaItemAt(i).mediaMetadata.title)))
                    player.replaceMediaItem(i,wanted);
                continue;
            }
            int found=-1;
            for(int j=i+1;j<player.getMediaItemCount();j++) {
                MediaItem candidate=player.getMediaItemAt(j);
                if(candidate.localConfiguration!=null && wantedUrl.equals(candidate.localConfiguration.uri.toString())) { found=j; break; }
            }
            if(found>=0) player.moveMediaItem(found,i);
            else if(i<player.getMediaItemCount()) player.replaceMediaItem(i,wanted);
            else player.addMediaItem(wanted);
        }
        while(player.getMediaItemCount()>stations.size()) player.removeMediaItem(player.getMediaItemCount()-1);
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
    }

    private void playStationNow(int i) {
        if (i < 0 || i >= stations.size()) return;
        currentIndex=i; currentArtist=""; currentTrack="";
        getSharedPreferences("radio",0).edit().putString("last_station_url",stations.get(i).url).apply();
        Station s=stations.get(i); nowTitle.setText(s.name);
        trackLine.setText("Ожидание метаданных трека…"); trackLine.setTextColor(Color.rgb(190,201,216)); renderTrackHistory();
        status.setText("ПОДКЛЮЧЕНИЕ…");
        logEvent("Запрос запуска станции: "+s.name);
        showArtwork(s.image);

        ArrayList<MediaItem> playlist = new ArrayList<>();
        for (Station station : stations) playlist.add(mediaItemFor(station));
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        player.setMediaItems(playlist, i, C.TIME_UNSET);
        player.prepare();
        player.play();
        renderStations(); updatePlayerUi();
    }

    private void syncCurrentStationFromPlayer() {
        if (player == null || player.getCurrentMediaItem() == null ||
            player.getCurrentMediaItem().localConfiguration == null) return;
        String url = player.getCurrentMediaItem().localConfiguration.uri.toString();
        for (int i = 0; i < stations.size(); i++) {
            if (stations.get(i).url.equals(url)) {
                if (currentIndex != i) {
                    currentIndex = i;
                    currentArtist = ""; currentTrack = "";
                    nowTitle.setText(stations.get(i).name);
                    trackLine.setText("Ожидание метаданных трека…");
                    trackLine.setTextColor(Color.rgb(190,201,216));
                    renderTrackHistory();
                    Station station = stations.get(i);
                    showArtwork(station.image);
                    renderStations();
                }
                return;
            }
        }
    }

    private void togglePlayback() {
        if(stations.isEmpty()) {
            Toast.makeText(this,"Сначала добавь радиостанцию",Toast.LENGTH_SHORT).show();
            return;
        }
        int target=currentIndex>=0 && currentIndex<stations.size()?currentIndex:0;
        if(player==null || player.getCurrentMediaItem()==null) {
            playStation(target);
            return;
        }
        // Toggle the requested state, not the audible state: while buffering,
        // isPlaying() is false even though playback has already been requested.
        if(player.getPlayWhenReady()) {
            logEvent("Нажата пауза");
            player.pause();
        } else {
            if(player.getPlaybackState()==Player.STATE_IDLE || player.getPlaybackState()==Player.STATE_ENDED) {
                player.prepare();
            }
            logEvent("Нажат запуск воспроизведения");
            player.play();
        }
        updatePlayerUi();
    }
    private void stopPlayback() {
        logEvent("Воспроизведение остановлено");
        if(playbackService!=null) playbackService.stopPlaybackAndClear();
        else if(player!=null) { player.stop(); player.clearMediaItems(); }
        getSharedPreferences("radio",0).edit().remove("last_station_url").apply();
        currentIndex=-1; currentArtist=""; currentTrack=""; trackLine.setText("Исполнитель и название появятся из метаданных эфира"); renderTrackHistory(); nowTitle.setText("Выбери радиостанцию");
        status.setText("ГОТОВО К ВОСПРОИЗВЕДЕНИЮ"); showArtwork(null);
        updatePlayerUi();
    }
    private void setPlayButtonIcon(boolean playing) {
        if(playButton==null) return;
        android.graphics.drawable.Drawable icon=getDrawable(playing?R.drawable.ic_pause_pixel:R.drawable.ic_play_pixel);
        if(icon!=null) {
            icon.setTint(Color.rgb(53,208,176));
            playButton.setCompoundDrawablesRelativeWithIntrinsicBounds(icon,null,null,null);
        }
    }

    private String clock(long ms) { long sec=Math.max(0,ms/1000); return String.format(Locale.getDefault(),"%02d:%02d",sec/60,sec%60); }

    private void loadStations() {
        try { String raw=getSharedPreferences("radio",0).getString("stations","[]"); if(raw.length()>1048576) return; JSONArray a=new JSONArray(raw);
            for(int i=0;i<a.length() && stations.size()<MAX_STATIONS;i++) { JSONObject o=a.getJSONObject(i); String u=o.optString("url","").trim(); if(!isValidHttpUrl(u)) continue; String n=o.optString("name","").trim(); if(n.isEmpty()) n=stationNameFromUrl(u); if(n.length()>MAX_STATION_NAME_LENGTH) n=n.substring(0,MAX_STATION_NAME_LENGTH); String im=o.optString("image","").trim(); if(!im.isEmpty() && !isValidHttpUrl(im)) im=""; stations.add(new Station(n,u,im)); }
        } catch(Exception ignored) {}
    }
    private void saveStations() { JSONArray a=new JSONArray(); try { for(int i=0;i<stations.size() && i<MAX_STATIONS;i++) { Station s=stations.get(i); if(isValidHttpUrl(s.url)) a.put(s.json()); } } catch(Exception ignored) {} getSharedPreferences("radio",0).edit().putString("stations",a.toString()).apply(); }
    private void removeStationHistory(String url) { try { String raw=getSharedPreferences("radio",0).getString("track_history","{}"); if(raw.length()>262144) raw="{}"; JSONObject all=new JSONObject(raw); byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8)); StringBuilder key=new StringBuilder("sha256:"); for(byte b:digest) key.append(String.format(Locale.ROOT,"%02x",b&0xff)); all.remove(key.toString()); all.remove(url); getSharedPreferences("radio",0).edit().putString("track_history",all.toString()).apply(); } catch(Exception ignored) {} }

    @Override protected void onDestroy() {
        activityDestroyed=true;
        handler.removeCallbacksAndMessages(null);
        if(player!=null) player.removeListener(playerListener);
        unbindPlaybackService();
        artworkExecutor.shutdownNow();
        super.onDestroy();
    }
}
