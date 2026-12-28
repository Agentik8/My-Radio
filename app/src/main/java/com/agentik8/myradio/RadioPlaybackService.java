package com.agentik8.myradio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;

import org.json.JSONArray;
import org.json.JSONObject;

public class RadioPlaybackService extends Service {
    private static final String CHANNEL_ID = "radio_playback";
    private static final int NOTIFICATION_ID = 7101;
    private static final String ACTION_PREVIOUS = "com.agentik8.myradio.PREVIOUS";
    private static final String ACTION_TOGGLE = "com.agentik8.myradio.TOGGLE";
    private static final String ACTION_NEXT = "com.agentik8.myradio.NEXT";

    private final IBinder binder = new LocalBinder();
    private ExoPlayer player;
    private MediaSession mediaSession;

    public final class LocalBinder extends Binder {
        RadioPlaybackService getService() {
            return RadioPlaybackService.this;
        }
    }

    private final Player.Listener notificationListener = new Player.Listener() {
        @Override public void onIsPlayingChanged(boolean isPlaying) { updateNotification(); }
        @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) { updateNotification(); }
        @Override public void onMediaItemTransition(MediaItem item, int reason) {
            if (item != null && item.localConfiguration != null) {
                getSharedPreferences("radio", 0).edit()
                    .putString("last_station_url", item.localConfiguration.uri.toString()).apply();
            }
            updateNotification();
        }
        @Override public void onPlaybackStateChanged(int state) { updateNotification(); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000, 5 * 60 * 1000, 1000, 5000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build();

        player = new ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build();

        player.setAudioAttributes(audioAttributes, false);
        player.setHandleAudioBecomingNoisy(true);
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        player.addListener(notificationListener);

        mediaSession = new MediaSession.Builder(this, player).build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action)) {
            if (player.getPlayWhenReady()) player.pause();
            else if (player.getCurrentMediaItem() != null) player.play();
        } else if (ACTION_PREVIOUS.equals(action)) {
            playAdjacentStation(-1);
        } else if (ACTION_NEXT.equals(action)) {
            playAdjacentStation(1);
        }

        startForeground(NOTIFICATION_ID, buildNotification());
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public ExoPlayer getPlayer() {
        return player;
    }

    public void stopPlaybackAndClear() {
        if(player!=null) {
            player.pause();
            player.stop();
            player.clearMediaItems();
        }
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager!=null) manager.cancel(NOTIFICATION_ID);
        stopForeground(true);
        stopSelf();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Воспроизведение радио",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Управление воспроизведением радиостанции");
            channel.setShowBadge(false);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private PendingIntent actionIntent(String action, int requestCode) {
        Intent intent = new Intent(this, RadioPlaybackService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, requestCode, intent, flags);
    }

    private String currentStationName() {
        if (player == null || player.getCurrentMediaItem() == null) return "Выбери радиостанцию";
        CharSequence title = player.getCurrentMediaItem().mediaMetadata.title;
        if (title != null && title.length() > 0) return title.toString();
        if (player.getCurrentMediaItem().localConfiguration == null) return "My Radio";
        String currentUrl = player.getCurrentMediaItem().localConfiguration.uri.toString();
        try {
            JSONArray stations = new JSONArray(getSharedPreferences("radio", 0).getString("stations", "[]"));
            for (int i = 0; i < stations.length(); i++) {
                JSONObject station = stations.getJSONObject(i);
                if (currentUrl.equals(station.optString("url"))) return station.optString("name", "Радио");
            }
        } catch (Exception ignored) {}
        return "My Radio";
    }

    private void playAdjacentStation(int direction) {
        if (player == null) return;
        if (player.getMediaItemCount() > 1) {
            if (direction < 0) player.seekToPreviousMediaItem();
            else player.seekToNextMediaItem();
            player.play();
            updateNotification();
            return;
        }
        try {
            JSONArray stations = new JSONArray(getSharedPreferences("radio", 0).getString("stations", "[]"));
            if (stations.length() == 0) return;
            String currentUrl = player.getCurrentMediaItem() == null ||
                player.getCurrentMediaItem().localConfiguration == null ? "" :
                player.getCurrentMediaItem().localConfiguration.uri.toString();
            int current = -1;
            for (int i = 0; i < stations.length(); i++) {
                if (currentUrl.equals(stations.getJSONObject(i).optString("url"))) {
                    current = i;
                    break;
                }
            }
            int next = current < 0
                ? (direction > 0 ? 0 : stations.length() - 1)
                : (current + direction + stations.length()) % stations.length();
            JSONObject station = stations.getJSONObject(next);
            String url = station.optString("url");
            if (url.isEmpty()) return;
            getSharedPreferences("radio", 0).edit().putString("last_station_url", url).apply();
            MediaItem item = new MediaItem.Builder()
                .setUri(url)
                .setMediaMetadata(new androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(station.optString("name", "Радио"))
                    .build())
                .build();
            player.setMediaItem(item);
            player.prepare();
            player.play();
            updateNotification();
        } catch (Exception ignored) {}
    }

    private void updateNotification() {
        if (player == null) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private Notification buildNotification() {
        boolean playing = player != null && player.getPlayWhenReady();
        String station = currentStationName();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(station)
            .setContentText(playing ? "Сейчас в эфире" : "Воспроизведение приостановлено")
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)
            ))
            .addAction(android.R.drawable.ic_media_previous, "Предыдущая", actionIntent(ACTION_PREVIOUS, 1))
            .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "Пауза" : "Продолжить", actionIntent(ACTION_TOGGLE, 2))
            .addAction(android.R.drawable.ic_media_next, "Следующая", actionIntent(ACTION_NEXT, 3))
            .setStyle(new androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(mediaSession)
                .setShowActionsInCompactView(0, 1, 2));
        return builder.build();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Explicitly terminate playback when the user dismisses the app task
        // from Android's recent-apps screen.
        if (player != null) {
            player.pause();
            player.stop();
        }
        stopForeground(true);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (player != null) {
            player.removeListener(notificationListener);
        }
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
