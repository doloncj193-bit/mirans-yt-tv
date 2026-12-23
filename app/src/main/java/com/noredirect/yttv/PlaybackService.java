package com.noredirect.yttv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.Player;

/**
 * Foreground media playback service with MediaSession + MediaStyle so background
 * playback appears in Android Dynamic Island / Live Alerts / Lock Screen / System Media Player.
 */
public class PlaybackService extends Service {

    private static final String CHANNEL_ID = "mirans_yt_playback";
    private static final int NOTIFICATION_ID = 1007;

    public static final String ACTION_SYNC = "com.noredirect.yttv.ACTION_SYNC";
    public static final String ACTION_TOGGLE_PLAY = "com.noredirect.yttv.ACTION_TOGGLE_PLAY";
    public static final String ACTION_STOP = "com.noredirect.yttv.ACTION_STOP";

    private MediaSessionCompat mediaSession;
    private ExoPlayer attachedPlayer;

    private final Player.Listener sessionPlayerListener = new Player.Listener() {
        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            refreshMediaSessionAndNotification();
        }

        @Override
        public void onPlaybackStateChanged(int playbackState) {
            refreshMediaSessionAndNotification();
        }
    };

    public static void sync(Context context) {
        if (context == null || !PlayerHolder.hasActiveSession()) {
            return;
        }
        Intent intent = new Intent(context.getApplicationContext(), PlaybackService.class);
        intent.setAction(ACTION_SYNC);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getApplicationContext().startForegroundService(intent);
            } else {
                context.getApplicationContext().startService(intent);
            }
        } catch (Throwable ignored) {
            // Device may block background FGS starts in rare restricted states.
        }
    }

    public static void stop(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context.getApplicationContext(), PlaybackService.class);
        try {
            context.getApplicationContext().stopService(intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannel();
        initMediaSession();
    }

    private void initMediaSession() {
        mediaSession = new MediaSessionCompat(this, "ZuZuTubeMediaSession");
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public void onPlay() {
                ExoPlayer p = PlayerHolder.getPlayer();
                if (p != null) {
                    p.setPlayWhenReady(true);
                    refreshMediaSessionAndNotification();
                }
            }

            @Override
            public void onPause() {
                ExoPlayer p = PlayerHolder.getPlayer();
                if (p != null) {
                    p.setPlayWhenReady(false);
                    refreshMediaSessionAndNotification();
                }
            }

            @Override
            public void onSeekTo(long pos) {
                ExoPlayer p = PlayerHolder.getPlayer();
                if (p != null) {
                    p.seekTo(Math.max(0L, pos));
                    refreshMediaSessionAndNotification();
                }
            }

            @Override
            public void onStop() {
                PlayerHolder.clearAndRelease();
                stopForegroundCompat();
                stopSelf();
            }
        });
        mediaSession.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_SYNC;

        if (ACTION_STOP.equals(action)) {
            PlayerHolder.clearAndRelease();
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE_PLAY.equals(action)) {
            ExoPlayer p = PlayerHolder.getPlayer();
            if (p != null) {
                p.setPlayWhenReady(!p.getPlayWhenReady());
            }
        }

        if (!PlayerHolder.hasActiveSession()) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }

        attachPlayerListenerIfNeeded();
        updateMediaSessionStateAndMetadata();
        Notification notif = buildNotification();
        startForegroundCompat(notif);
        return START_NOT_STICKY;
    }

    private void attachPlayerListenerIfNeeded() {
        ExoPlayer current = PlayerHolder.getPlayer();
        if (current != attachedPlayer) {
            if (attachedPlayer != null) {
                attachedPlayer.removeListener(sessionPlayerListener);
            }
            attachedPlayer = current;
            if (attachedPlayer != null) {
                attachedPlayer.addListener(sessionPlayerListener);
            }
        }
    }

    private void refreshMediaSessionAndNotification() {
        if (!PlayerHolder.hasActiveSession()) {
            return;
        }
        updateMediaSessionStateAndMetadata();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFICATION_ID, buildNotification());
            } catch (Throwable ignored) {
            }
        }
    }

    private void updateMediaSessionStateAndMetadata() {
        if (mediaSession == null) {
            return;
        }
        ExoPlayer player = PlayerHolder.getPlayer();
        boolean isPlaying = player != null && player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;
        long position = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
        long duration = player != null && player.getDuration() > 0 ? player.getDuration() : -1L;

        String title = PlayerHolder.getCurrentTitle();
        if (title == null || title.trim().isEmpty()) {
            title = getString(R.string.app_name);
        }
        String artist = getString(R.string.app_name);
        YouTubeRepository.PlayableVideo pv = PlayerHolder.getCurrentVideo();
        if (pv != null && pv.uploader != null && !pv.uploader.trim().isEmpty()) {
            artist = pv.uploader.trim();
        }

        MediaMetadataCompat.Builder metaBuilder = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist);
        if (duration > 0) {
            metaBuilder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration);
        }
        mediaSession.setMetadata(metaBuilder.build());

        long actions = PlaybackStateCompat.ACTION_PLAY
                | PlaybackStateCompat.ACTION_PAUSE
                | PlaybackStateCompat.ACTION_PLAY_PAUSE
                | PlaybackStateCompat.ACTION_STOP
                | PlaybackStateCompat.ACTION_SEEK_TO;
        int state = isPlaying ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED;
        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, position, isPlaying ? 1.0f : 0f)
                .build());
    }

    private void startForegroundCompat(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                );
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification() {
        ExoPlayer player = PlayerHolder.getPlayer();
        boolean isPlaying = player != null && player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;

        String title = PlayerHolder.getCurrentTitle();
        if (title == null || title.trim().isEmpty()) {
            title = getString(R.string.app_name);
        }
        String subtitle = isPlaying ? "Playing in background" : "Paused";
        YouTubeRepository.PlayableVideo pv = PlayerHolder.getCurrentVideo();
        if (pv != null && pv.uploader != null && !pv.uploader.isEmpty()) {
            subtitle = pv.uploader + " • " + subtitle;
        }

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }

        Intent openIntent = new Intent(this, PlayerActivity.class);
        openIntent.putExtra(PlayerActivity.EXTRA_RESUME_MINI, true);
        openIntent.putExtra(PlayerActivity.EXTRA_VIDEO_URL, PlayerHolder.getCurrentUrl());
        openIntent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, title);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent toggleIntent = new Intent(this, PlaybackService.class);
        toggleIntent.setAction(ACTION_TOGGLE_PLAY);
        PendingIntent togglePi = PendingIntent.getService(this, 1, toggleIntent, piFlags);

        Intent stopIntent = new Intent(this, PlaybackService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(isPlaying ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setContentIntent(contentPi)
                .setOngoing(isPlaying)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(
                        isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        isPlaying ? "Pause" : "Play",
                        togglePi
                )
                .addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        "Close",
                        stopPi
                );

        if (mediaSession != null) {
            builder.setStyle(new MediaStyle()
                    .setMediaSession(mediaSession.getSessionToken())
                    .setShowActionsInCompactView(0, 1));
        }

        return builder.build();
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "Background Playback",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("Controls for background audio playback");
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        PlayerHolder.clearAndRelease();
        stopForegroundCompat();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (attachedPlayer != null) {
            attachedPlayer.removeListener(sessionPlayerListener);
            attachedPlayer = null;
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
