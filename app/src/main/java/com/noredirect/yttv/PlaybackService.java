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

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.google.android.exoplayer2.ExoPlayer;

/**
 * Foreground media playback service that keeps audio running smoothly when the
 * screen turns off or the user switches to another app (Android 4.4 - Android 15+).
 */
public class PlaybackService extends Service {

    private static final String CHANNEL_ID = "mirans_yt_playback";
    private static final int NOTIFICATION_ID = 1007;

    public static final String ACTION_SYNC = "com.noredirect.yttv.ACTION_SYNC";
    public static final String ACTION_TOGGLE_PLAY = "com.noredirect.yttv.ACTION_TOGGLE_PLAY";
    public static final String ACTION_STOP = "com.noredirect.yttv.ACTION_STOP";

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
                p.setPlayWhenReady(!p.isPlaying());
            }
        }

        if (!PlayerHolder.hasActiveSession()) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notif = buildNotification();
        startForegroundCompat(notif);
        return START_NOT_STICKY;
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
                && player.getPlaybackState() != ExoPlayer.STATE_ENDED;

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

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
