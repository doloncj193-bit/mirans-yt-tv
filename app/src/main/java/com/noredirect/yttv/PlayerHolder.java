package com.noredirect.yttv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;

/**
 * Holds a single shared ExoPlayer session for seamless mobile transition between
 * the full watch screen (PlayerActivity) and the floating corner mini-player (MainActivity).
 */
public final class PlayerHolder {

    private static final String PREFS_NAME = "noredirect_yt_prefs";
    private static final String KEY_BACKGROUND_PLAY = "pref_background_play";
    private static final String STREAM_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static ExoPlayer player;
    private static DefaultTrackSelector trackSelector;
    private static ProgressiveMediaSource.Factory mediaSourceFactory;
    private static HlsMediaSource.Factory hlsMediaSourceFactory;

    private static String currentUrl;
    private static String currentTitle;
    private static YouTubeRepository.PlayableVideo currentVideo;
    private static int currentQualityIndex = 0;
    private static int volumePercent = 100;
    private static boolean minimized = false;
    private static final List<YouTubeRepository.VideoItem> previousStack = new ArrayList<>();

    private PlayerHolder() {}

    public static synchronized ExoPlayer getOrCreatePlayer(Context context, boolean lowRam) {
        if (player == null) {
            Context appCtx = context.getApplicationContext();
            OkHttpExoDataSource.Factory okHttpFactory = new OkHttpExoDataSource.Factory(
                    YtApp.getSharedHttpClient(),
                    STREAM_USER_AGENT
            );
            mediaSourceFactory = new ProgressiveMediaSource.Factory(okHttpFactory);

            OkHttpExoDataSource.Factory hlsOkHttpFactory = new OkHttpExoDataSource.Factory(
                    YtApp.getSharedHttpClient(),
                    STREAM_USER_AGENT,
                    true
            );
            hlsMediaSourceFactory = new HlsMediaSource.Factory(hlsOkHttpFactory);

            DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(appCtx)
                    .setEnableDecoderFallback(true);

            boolean useLowRam = lowRam || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP;
            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                            useLowRam ? 15_000 : 20_000,
                            useLowRam ? 25_000 : 40_000,
                            1_500,
                            2_500
                    )
                    .build();

            trackSelector = new DefaultTrackSelector(appCtx);
            trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                            .setPreferredVideoMimeType("video/avc")
                            .setMaxVideoSize(1920, 1080)
            );

            player = new ExoPlayer.Builder(appCtx, renderersFactory)
                    .setTrackSelector(trackSelector)
                    .setLoadControl(loadControl)
                    .build();
            AudioAttributes audioAttrs = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.CONTENT_TYPE_MOVIE)
                    .build();
            player.setAudioAttributes(audioAttrs, true);
            player.setWakeMode(C.WAKE_MODE_NETWORK);
        }
        return player;
    }

    public static boolean isBackgroundPlayEnabled(Context context) {
        if (context == null) {
            return true;
        }
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_BACKGROUND_PLAY, true);
    }

    public static void setBackgroundPlayEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_BACKGROUND_PLAY, enabled).apply();
    }

    public static ExoPlayer getPlayer() {
        return player;
    }

    public static DefaultTrackSelector getTrackSelector() {
        return trackSelector;
    }

    public static ProgressiveMediaSource.Factory getMediaSourceFactory() {
        return mediaSourceFactory;
    }

    public static HlsMediaSource.Factory getHlsMediaSourceFactory() {
        return hlsMediaSourceFactory;
    }

    public static void setSessionMeta(String url, String title) {
        currentUrl = url;
        currentTitle = title;
        currentVideo = null;
        currentQualityIndex = 0;
        minimized = false;
    }

    public static void setLoadedVideo(YouTubeRepository.PlayableVideo video, int qualityIndex) {
        currentVideo = video;
        currentQualityIndex = qualityIndex;
        if (video != null && video.title != null) {
            currentTitle = video.title;
        }
    }

    public static void setQualityIndex(int qualityIndex) {
        currentQualityIndex = qualityIndex;
    }

    public static void setVolumePercent(int pct) {
        volumePercent = pct;
        if (player != null) {
            player.setVolume(pct / 100f);
        }
    }

    public static int getVolumePercent() {
        return volumePercent;
    }

    public static String getCurrentUrl() {
        return currentUrl;
    }

    public static String getCurrentTitle() {
        return currentTitle;
    }

    public static YouTubeRepository.PlayableVideo getCurrentVideo() {
        return currentVideo;
    }

    public static int getCurrentQualityIndex() {
        return currentQualityIndex;
    }

    public static boolean hasActiveSession() {
        return player != null && currentUrl != null && !currentUrl.isEmpty();
    }

    public static boolean isMinimized() {
        return minimized && hasActiveSession();
    }

    public static void markMinimized() {
        if (hasActiveSession()) {
            minimized = true;
        }
    }

    public static void clearMinimized() {
        minimized = false;
    }

    public static void pauseIfPlaying() {
        if (player != null && player.isPlaying()) {
            player.pause();
        }
    }

    public static void pushPreviousVideo(String url, String title) {
        if (url == null || url.isEmpty()) {
            return;
        }
        if (!previousStack.isEmpty()) {
            YouTubeRepository.VideoItem top = previousStack.get(previousStack.size() - 1);
            if (url.equals(top.url)) {
                return;
            }
        }
        previousStack.add(new YouTubeRepository.VideoItem(
                title != null ? title : "", "", url, null, 0, -1
        ));
        if (previousStack.size() > 25) {
            previousStack.remove(0);
        }
    }

    public static YouTubeRepository.VideoItem popPreviousVideo(String excludeUrl) {
        while (!previousStack.isEmpty()) {
            YouTubeRepository.VideoItem item = previousStack.remove(previousStack.size() - 1);
            if (item.url != null && !item.url.equals(excludeUrl)) {
                return item;
            }
        }
        return null;
    }

    public static synchronized void clearAndRelease() {
        minimized = false;
        previousStack.clear();
        currentUrl = null;
        currentTitle = null;
        currentVideo = null;
        currentQualityIndex = 0;
        if (player != null) {
            player.stop();
            player.release();
            player = null;
        }
        trackSelector = null;
        mediaSourceFactory = null;
        hlsMediaSourceFactory = null;
    }
}
