package com.noredirect.yttv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.BehindLiveWindowException;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.upstream.HttpDataSource;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * YouTube-style in-app ExoPlayer supporting 1080p merging, quality picker,
 * red SeekBar, D-pad remote shortcuts, and an Up Next thumbnail strip.
 */
public class PlayerActivity extends Activity {

    public static final String EXTRA_VIDEO_URL = "video_url";
    public static final String EXTRA_VIDEO_TITLE = "video_title";
    public static final String EXTRA_RESUME_MINI = "resume_mini";

    private static final String PREFS_NAME = "noredirect_yt_prefs";
    private static final String KEY_PREFERRED_HEIGHT = "pref_quality_height";
    private static final String KEY_TV_PREFERRED_HEIGHT = "pref_tv_quality_height";
    private static final String KEY_VOLUME_PERCENT = "pref_player_volume_pct";
    private static final int DEFAULT_PREFERRED_HEIGHT = 1080;
    private static final int DEFAULT_TV_PREFERRED_HEIGHT = 720;
    private static final int MAX_TRANSIENT_RETRIES = 2;
    private static final int VOLUME_STEP_PERCENT = 5;
    private static final long SEEK_STEP_MS = 10_000L;
    private static final long OVERLAY_AUTO_HIDE_MS = 4500L;
    private static final int GESTURE_NONE = 0;
    private static final int GESTURE_MINIMIZE = 1;
    private static final int GESTURE_BRIGHTNESS = 2;
    private static final int GESTURE_VOLUME = 3;
    private static final int GESTURE_SEEK = 4;

    private static final String STREAM_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private PlayerView playerView;
    private ProgressBar bufferingBar;
    private TextView seekHud;
    private View controlsOverlay;
    private TextView txtTitle;
    private TextView txtSubtitle;
    private TextView txtTime;
    private SeekBar seekBar;
    private View mobileTopBar;
    private View mobileBottomBar;
    private View btnMobileBack;
    private NavIconView iconMobileBack;
    private NavIconView iconMobilePrev;
    private NavIconView iconMobileNext;
    private NavIconView iconVolMute;
    private Button btnFullscreen;
    private Button btnPlayPause;
    private View btnRewind;
    private View btnForward;
    private Button btnVolDown;
    private View btnVolMute;
    private Button btnVolUp;
    private Button btnQuality;
    private Button btnNext;
    private Button btnRelated;
    private TextView relatedStripLabel;
    private HorizontalScrollView relatedScroll;
    private LinearLayout relatedContainer;
    private View mobilePlayerContainer;
    private View mobileWatchFeed;
    private ListView mobileRelatedList;
    private TextView watchTitle;
    private TextView watchChannel;
    private VideoAdapter mobileRelatedAdapter;

    private AudioManager audioManager;
    private int volumePercent = 100;
    private int lastUnmutedPercent = 100;
    private boolean isZoomed = false;
    private boolean mobileLandscapeFill = true;
    private ScaleGestureDetector pinchDetector;
    private GestureDetector tapDetector;
    private int activeGesture = GESTURE_NONE;
    private float gestureStartBrightness = 0.5f;
    private float gestureStartVolumeNorm = 0.5f;
    private int gestureLastVolumeStep = -1;
    private long gestureSeekStartMs = 0L;
    private long gestureSeekTargetMs = -1L;
    private boolean isTvMode = false;
    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private ProgressiveMediaSource.Factory mediaSourceFactory;
    private HlsMediaSource.Factory hlsMediaSourceFactory;
    private String activeMediaUrl;
    private SharedPreferences prefs;

    private YouTubeRepository.PlayableVideo currentVideo;
    private int currentQualityIndex = 0;
    private int transientRetryCount = 0;
    private boolean isUserSeeking = false;
    private boolean isMinimizing = false;
    private boolean isDragAnimating = false;
    private boolean isOpeningRelated = false;
    private Player.Listener playerListener;
    private int firstRelatedCardId = View.NO_ID;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable hideOverlayRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying() && !isUserSeeking) {
                controlsOverlay.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable hideHudRunnable = new Runnable() {
        @Override
        public void run() {
            seekHud.setVisibility(View.GONE);
        }
    };

    private final Runnable updateProgressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            if (!isFinishing()) {
                handler.postDelayed(this, 500);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        isTvMode = detectTvDevice();
        setContentView(isTvMode ? R.layout.activity_player : R.layout.activity_player_mobile);
        setImmersiveUi();
        registerPredictiveBackCallback();

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        volumePercent = clampVolumePercent(prefs.getInt(KEY_VOLUME_PERCENT, 100));
        if (volumePercent > 0) {
            lastUnmutedPercent = volumePercent;
        }

        bindViews();
        initPlayer();
        configureControls();
        applyVolumeToPlayer(false);
        updateFullscreenButtonUi();
        applyMobileOrientationSpacing();

        String videoUrl = getIntent().getStringExtra(EXTRA_VIDEO_URL);
        String initialTitle = getIntent().getStringExtra(EXTRA_VIDEO_TITLE);
        boolean resumeMini = !isTvMode
                && getIntent().getBooleanExtra(EXTRA_RESUME_MINI, false)
                && PlayerHolder.hasActiveSession();

        if (resumeMini) {
            PlayerHolder.clearMinimized();
            volumePercent = clampVolumePercent(PlayerHolder.getVolumePercent());
            if (volumePercent > 0) {
                lastUnmutedPercent = volumePercent;
            }
            applyVolumeToPlayer(false);
            String title = PlayerHolder.getCurrentTitle();
            if (title != null) {
                txtTitle.setText(title);
                if (watchTitle != null) {
                    watchTitle.setText(title);
                }
            }
            YouTubeRepository.PlayableVideo existing = PlayerHolder.getCurrentVideo();
            if (existing != null && existing.qualities != null && !existing.qualities.isEmpty()) {
                currentVideo = existing;
                currentQualityIndex = Math.min(PlayerHolder.getCurrentQualityIndex(), existing.qualities.size() - 1);
                activeMediaUrl = existing.qualities.get(currentQualityIndex).videoUrl;
                txtTitle.setText(existing.title != null ? existing.title : "");
                txtSubtitle.setText(existing.uploader != null ? existing.uploader : "");
                if (watchTitle != null) {
                    watchTitle.setText(existing.title != null ? existing.title : "");
                }
                if (watchChannel != null) {
                    watchChannel.setText(existing.uploader != null ? existing.uploader : "");
                }
                btnQuality.setText(getString(R.string.quality_label, existing.qualities.get(currentQualityIndex).label));
                populateRelatedStrip(existing.relatedVideos);
                bufferingBar.setVisibility(player.getPlaybackState() == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                updatePlayPauseLabel();
                updateProgressUi();
                handler.post(updateProgressRunnable);
                showOverlay(true);
            } else {
                String fallbackUrl = PlayerHolder.getCurrentUrl();
                if (fallbackUrl != null && !fallbackUrl.isEmpty()) {
                    loadVideoStreams(fallbackUrl);
                }
            }
            return;
        }

        if (initialTitle != null) {
            txtTitle.setText(initialTitle);
            if (watchTitle != null) {
                watchTitle.setText(initialTitle);
            }
        }

        if (videoUrl == null || videoUrl.isEmpty()) {
            Toast.makeText(this, R.string.invalid_video, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (!isTvMode) {
            PlayerHolder.setSessionMeta(videoUrl, initialTitle);
            PlayerHolder.setVolumePercent(volumePercent);
            player.stop();
        }
        loadVideoStreams(videoUrl);
    }

    private void bindViews() {
        playerView = findViewById(R.id.player_view);
        bufferingBar = findViewById(R.id.player_buffering);
        seekHud = findViewById(R.id.player_seek_hud);
        controlsOverlay = findViewById(R.id.player_controls_overlay);
        txtTitle = findViewById(R.id.player_title);
        txtSubtitle = findViewById(R.id.player_subtitle);
        txtTime = findViewById(R.id.player_time);
        seekBar = findViewById(R.id.player_seekbar);
        mobileTopBar = findViewById(R.id.mobile_top_bar);
        mobileBottomBar = findViewById(R.id.mobile_bottom_bar);
        btnMobileBack = findViewById(R.id.btn_mobile_back);
        iconMobileBack = findViewById(R.id.icon_mobile_back);
        if (iconMobileBack != null) {
            iconMobileBack.setIconType(NavIconView.ICON_BACK);
        }
        iconMobilePrev = findViewById(R.id.icon_mobile_prev);
        if (iconMobilePrev != null) {
            iconMobilePrev.setIconType(NavIconView.ICON_PREV_TRACK);
        }
        iconMobileNext = findViewById(R.id.icon_mobile_next);
        if (iconMobileNext != null) {
            iconMobileNext.setIconType(NavIconView.ICON_NEXT_TRACK);
        }
        iconVolMute = findViewById(R.id.icon_vol_mute);
        if (iconVolMute != null) {
            iconVolMute.setIconType(NavIconView.ICON_VOL_ON);
        }
        btnFullscreen = findViewById(R.id.btn_fullscreen);
        btnPlayPause = findViewById(R.id.btn_play_pause);
        btnRewind = findViewById(R.id.btn_rewind);
        btnForward = findViewById(R.id.btn_forward);
        btnVolDown = findViewById(R.id.btn_vol_down);
        btnVolMute = findViewById(R.id.btn_vol_mute);
        btnVolUp = findViewById(R.id.btn_vol_up);
        btnQuality = findViewById(R.id.btn_quality);
        btnNext = findViewById(R.id.btn_next);
        btnRelated = findViewById(R.id.btn_related);
        relatedStripLabel = findViewById(R.id.related_strip_label);
        relatedScroll = findViewById(R.id.related_scroll);
        relatedContainer = findViewById(R.id.related_container);
        mobilePlayerContainer = findViewById(R.id.mobile_player_container);
        mobileWatchFeed = findViewById(R.id.mobile_watch_feed);
        mobileRelatedList = findViewById(R.id.mobile_related_list);
        if (!isTvMode && mobileRelatedList != null) {
            View header = LayoutInflater.from(this).inflate(R.layout.header_watch_info, mobileRelatedList, false);
            watchTitle = header.findViewById(R.id.watch_video_title);
            watchChannel = header.findViewById(R.id.watch_video_channel);
            mobileRelatedList.addHeaderView(header, null, false);
            mobileRelatedAdapter = new VideoAdapter(this, R.layout.item_watch_video);
            mobileRelatedList.setAdapter(mobileRelatedAdapter);
            mobileRelatedList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override
                public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                    int idx = position - mobileRelatedList.getHeaderViewsCount();
                    if (idx >= 0 && idx < mobileRelatedAdapter.getCount()) {
                        openVideo(mobileRelatedAdapter.getItem(idx));
                    }
                }
            });
        }
        seekBar.setKeyProgressIncrement(25);
    }

    private void initPlayer() {
        if (isTvMode) {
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

            DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this)
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF);

            // Cap adaptive HLS/auto tracks to 720p@30fps on older TVs so hardware decoders don't freeze.
            trackSelector = new DefaultTrackSelector(this);
            trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                            .setPreferredVideoMimeType("video/avc")
                            .setMaxVideoSize(1280, 720)
                            .setMaxVideoFrameRate(30)
            );

            // Memory-capped yet generous buffers prevent both Wi-Fi stuttering and OOM on 1GB TVs.
            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(20_000, 40_000, 2_500, 4_500)
                    .setTargetBufferBytes(16 * 1024 * 1024)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build();

            player = new ExoPlayer.Builder(this, renderersFactory)
                    .setTrackSelector(trackSelector)
                    .setLoadControl(loadControl)
                    .build();
        } else {
            player = PlayerHolder.getOrCreatePlayer(this, false);
            trackSelector = PlayerHolder.getTrackSelector();
            mediaSourceFactory = PlayerHolder.getMediaSourceFactory();
            hlsMediaSourceFactory = PlayerHolder.getHlsMediaSourceFactory();
        }
        playerView.setKeepContentOnPlayerReset(true);
        playerView.setPlayer(player);

        playerListener = new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                boolean buffering = playbackState == Player.STATE_BUFFERING;
                bufferingBar.setVisibility(buffering ? View.VISIBLE : View.GONE);
                if (playbackState == Player.STATE_READY) {
                    transientRetryCount = 0;
                }
                updatePlayPauseLabel();
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseLabel();
                if (isPlaying) {
                    scheduleAutoHide();
                } else {
                    handler.removeCallbacks(hideOverlayRunnable);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                handlePlaybackError(error);
            }
        };
        player.addListener(playerListener);
    }

    private void configureControls() {
        if (isTvMode) {
            playerView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggleOverlay();
                }
            });
        } else {
            setupMobilePlayerGestures();
        }

        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
                scheduleAutoHide();
            }
        });

        btnRewind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isTvMode) {
                    seekRelative(-SEEK_STEP_MS);
                    scheduleAutoHide();
                } else {
                    playPreviousVideo();
                }
            }
        });

        btnForward.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isTvMode) {
                    seekRelative(SEEK_STEP_MS);
                    scheduleAutoHide();
                } else {
                    playNextRelatedVideo();
                }
            }
        });

        if (btnVolDown != null) {
            btnVolDown.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stepVolume(-VOLUME_STEP_PERCENT);
                    scheduleAutoHide();
                }
            });
        }

        btnVolMute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
                scheduleAutoHide();
            }
        });

        if (btnVolUp != null) {
            btnVolUp.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stepVolume(VOLUME_STEP_PERCENT);
                    scheduleAutoHide();
                }
            });
        }

        btnQuality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQualityDialog();
            }
        });

        if (btnNext != null) {
            btnNext.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    playNextRelatedVideo();
                }
            });
        }

        if (btnRelated != null) {
            btnRelated.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                    if (!isTvMode && !isLandscape) {
                        if (mobileRelatedList != null && mobileRelatedAdapter != null && mobileRelatedAdapter.getCount() > 0) {
                            mobileRelatedList.smoothScrollToPosition(mobileRelatedList.getHeaderViewsCount());
                            controlsOverlay.setVisibility(View.GONE);
                            handler.removeCallbacks(hideOverlayRunnable);
                        } else {
                            showRelatedDialog();
                        }
                    } else {
                        showRelatedDialog();
                    }
                }
            });
        }

        if (btnMobileBack != null) {
            btnMobileBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                    if (isLandscape) {
                        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                    } else if (!isDragAnimating) {
                        animateMinimizeToCorner();
                    }
                }
            });
        }

        btnFullscreen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleFullscreenMode();
                scheduleAutoHide();
            }
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && player != null) {
                    long duration = Math.max(0L, player.getDuration());
                    long target = (duration * progress) / 1000L;
                    txtTime.setText(formatTime(target) + " / " + formatTime(duration));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                isUserSeeking = true;
                handler.removeCallbacks(hideOverlayRunnable);
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                isUserSeeking = false;
                if (player != null) {
                    long duration = Math.max(0L, player.getDuration());
                    long target = (duration * bar.getProgress()) / 1000L;
                    player.seekTo(target);
                }
                scheduleAutoHide();
            }
        });
    }

    private void loadVideoStreams(final String videoUrl) {
        bufferingBar.setVisibility(View.VISIBLE);
        showOverlay(false);

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final YouTubeRepository.PlayableVideo video = YouTubeRepository.fetchPlayableVideo(videoUrl);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) {
                                return;
                            }
                            onStreamsLoaded(video);
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) {
                                return;
                            }
                            bufferingBar.setVisibility(View.GONE);
                            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            Toast.makeText(PlayerActivity.this,
                                    getString(R.string.stream_load_error, msg),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        });
    }

    private void onStreamsLoaded(YouTubeRepository.PlayableVideo video) {
        currentVideo = video;
        txtTitle.setText(video.title != null ? video.title : "");
        txtSubtitle.setText(video.uploader != null ? video.uploader : "");
        if (watchTitle != null) {
            watchTitle.setText(video.title != null ? video.title : "");
        }
        if (watchChannel != null) {
            watchChannel.setText(video.uploader != null ? video.uploader : "");
        }
        populateRelatedStrip(video.relatedVideos);

        if (video.qualities == null || video.qualities.isEmpty()) {
            bufferingBar.setVisibility(View.GONE);
            showOverlay(false);
            Toast.makeText(this, R.string.no_playable_streams, Toast.LENGTH_LONG).show();
            return;
        }

        int preferredHeight = isTvMode
                ? prefs.getInt(KEY_TV_PREFERRED_HEIGHT, DEFAULT_TV_PREFERRED_HEIGHT)
                : prefs.getInt(KEY_PREFERRED_HEIGHT, DEFAULT_PREFERRED_HEIGHT);
        currentQualityIndex = pickBestQualityIndex(video.qualities, preferredHeight);
        transientRetryCount = 0;
        if (!isTvMode) {
            PlayerHolder.setLoadedVideo(video, currentQualityIndex);
        }
        playQualityAt(currentQualityIndex, 0L, true);
        handler.post(updateProgressRunnable);
    }

    private void populateRelatedStrip(List<YouTubeRepository.VideoItem> related) {
        if (mobileRelatedAdapter != null) {
            mobileRelatedAdapter.setItems(related);
            if (mobileRelatedList != null) {
                mobileRelatedList.setSelection(0);
            }
        }
        relatedContainer.removeAllViews();
        firstRelatedCardId = View.NO_ID;
        if (related == null || related.isEmpty()) {
            relatedStripLabel.setVisibility(View.GONE);
            relatedScroll.setVisibility(View.GONE);
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(this);
        int count = Math.min(12, related.size());
        for (int i = 0; i < count; i++) {
            final YouTubeRepository.VideoItem item = related.get(i);
            View card = inflater.inflate(R.layout.item_related_card, relatedContainer, false);
            int cardId = View.generateViewId();
            card.setId(cardId);
            if (i == 0) {
                firstRelatedCardId = cardId;
            }
            card.setNextFocusUpId(R.id.btn_play_pause);

            ImageView thumb = card.findViewById(R.id.related_thumb);
            TextView dur = card.findViewById(R.id.related_duration);
            TextView title = card.findViewById(R.id.related_title);
            TextView channel = card.findViewById(R.id.related_channel);

            title.setText(item.title != null ? item.title : "");
            channel.setText(item.uploader != null ? item.uploader : "");
            dur.setText(formatTime(item.durationSeconds * 1000L));
            ThumbnailLoader.load(item.thumbnailUrl, thumb);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openVideo(item);
                }
            });
            relatedContainer.addView(card);
        }

        if (firstRelatedCardId != View.NO_ID) {
            btnPlayPause.setNextFocusDownId(firstRelatedCardId);
            btnRewind.setNextFocusDownId(firstRelatedCardId);
            btnForward.setNextFocusDownId(firstRelatedCardId);
            if (btnVolDown != null) {
                btnVolDown.setNextFocusDownId(firstRelatedCardId);
            }
            btnVolMute.setNextFocusDownId(firstRelatedCardId);
            if (btnVolUp != null) {
                btnVolUp.setNextFocusDownId(firstRelatedCardId);
            }
            btnQuality.setNextFocusDownId(firstRelatedCardId);
            if (btnNext != null) {
                btnNext.setNextFocusDownId(firstRelatedCardId);
            }
            if (btnRelated != null) {
                btnRelated.setNextFocusDownId(firstRelatedCardId);
            }
        }
        int stripVis = isTvMode ? View.VISIBLE : View.GONE;
        relatedStripLabel.setVisibility(stripVis);
        relatedScroll.setVisibility(stripVis);
    }

    private void toggleMobileRelatedStrip() {
        if (relatedContainer.getChildCount() == 0) {
            Toast.makeText(this, R.string.no_related, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean show = relatedScroll.getVisibility() != View.VISIBLE;
        int vis = show ? View.VISIBLE : View.GONE;
        relatedStripLabel.setVisibility(vis);
        relatedScroll.setVisibility(vis);
        if (show) {
            handler.removeCallbacks(hideOverlayRunnable);
        } else {
            scheduleAutoHide();
        }
    }

    private int pickBestQualityIndex(List<YouTubeRepository.QualityOption> qualities, int preferredHeight) {
        // On TV / Android 4.4 KitKat, always prefer universal H.264 (avc1) or HLS <= preferredHeight
        // so older hardware decoders don't freeze on VP9/AV1.
        if (isTvMode || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            for (int i = 0; i < qualities.size(); i++) {
                YouTubeRepository.QualityOption q = qualities.get(i);
                if (q.height <= preferredHeight && (q.isHls || q.codecRank >= 30)) {
                    return i;
                }
            }
            for (int i = 0; i < qualities.size(); i++) {
                YouTubeRepository.QualityOption q = qualities.get(i);
                if (q.isHls || q.codecRank >= 30) {
                    return i;
                }
            }
        }
        for (int i = 0; i < qualities.size(); i++) {
            if (qualities.get(i).height <= preferredHeight) {
                return i;
            }
        }
        return qualities.size() - 1;
    }

    private void playQualityAt(int index, long resumePositionMs, boolean playWhenReady) {
        if (currentVideo == null || index < 0 || index >= currentVideo.qualities.size()) {
            return;
        }
        currentQualityIndex = index;
        if (!isTvMode) {
            PlayerHolder.setQualityIndex(index);
            if (PlayerHolder.isBackgroundPlayEnabled(this)) {
                PlaybackService.sync(this);
            }
        }
        YouTubeRepository.QualityOption option = currentVideo.qualities.get(index);
        btnQuality.setText(getString(R.string.quality_label, option.label));

        if (option.isHls && trackSelector != null) {
            int maxW = maxWidthForHeight(option.height);
            int maxH = Math.max(360, option.height);
            trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                            .setPreferredVideoMimeType("video/avc")
                            .setMaxVideoSize(maxW, maxH)
                            .setMaxVideoFrameRate(isTvMode ? 30 : 60)
            );
            // Switching quality tier on the same HLS master URL happens seamlessly without reloading.
            if (option.videoUrl.equals(activeMediaUrl) && player.getPlaybackState() != Player.STATE_IDLE) {
                player.setPlayWhenReady(playWhenReady);
                scheduleAutoHide();
                return;
            }
        }

        activeMediaUrl = option.videoUrl;
        MediaSource source;
        if (option.isHls) {
            source = hlsMediaSourceFactory.createMediaSource(MediaItem.fromUri(option.videoUrl));
        } else {
            MediaSource videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(option.videoUrl));
            if (option.isVideoOnly && option.audioUrl != null) {
                MediaSource audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(option.audioUrl));
                source = new MergingMediaSource(videoSource, audioSource);
            } else {
                source = videoSource;
            }
        }

        player.setMediaSource(source);
        if (resumePositionMs > 0) {
            player.seekTo(resumePositionMs);
        }
        if (!isTvMode) {
            PlayerHolder.setVolumePercent(volumePercent);
        } else {
            player.setVolume(volumePercent / 100f);
        }
        player.setPlayWhenReady(playWhenReady);
        player.prepare();
        scheduleAutoHide();
    }

    private int maxWidthForHeight(int height) {
        if (height >= 1080) return 1920;
        if (height >= 720) return 1280;
        if (height >= 480) return 854;
        return 640;
    }

    private void handlePlaybackError(PlaybackException error) {
        // Recover seamlessly when a Live HLS window falls behind.
        Throwable cause = error.getCause();
        if (cause instanceof BehindLiveWindowException && player != null) {
            player.seekToDefaultPosition();
            player.prepare();
            return;
        }

        // Retry transient network/read errors at current position before dropping quality.
        boolean isHttp403 = cause instanceof HttpDataSource.InvalidResponseCodeException
                && ((HttpDataSource.InvalidResponseCodeException) cause).responseCode == 403;
        boolean isCodecError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES;
        if (!isHttp403 && !isCodecError && transientRetryCount < MAX_TRANSIENT_RETRIES && player != null) {
            transientRetryCount++;
            long pos = Math.max(0L, player.getCurrentPosition());
            playQualityAt(currentQualityIndex, pos, true);
            return;
        }

        String reason = describePlaybackError(error);
        if (currentVideo != null) {
            YouTubeRepository.QualityOption current = currentVideo.qualities.get(currentQualityIndex);
            int fallbackIndex = currentQualityIndex + 1;
            // If an HLS master URL fails with HTTP 403, jump directly past duplicate HLS height entries
            // to the first progressive fallback stream.
            if (isHttp403 && current.isHls) {
                while (fallbackIndex < currentVideo.qualities.size()
                        && current.videoUrl.equals(currentVideo.qualities.get(fallbackIndex).videoUrl)) {
                    fallbackIndex++;
                }
            }
            if (fallbackIndex < currentVideo.qualities.size()) {
                YouTubeRepository.QualityOption next = currentVideo.qualities.get(fallbackIndex);
                long pos = Math.max(0L, player.getCurrentPosition());
                transientRetryCount = 0;
                activeMediaUrl = null;
                Toast.makeText(
                        this,
                        getString(R.string.quality_fallback_detail, current.label, reason, next.label),
                        Toast.LENGTH_LONG
                ).show();
                playQualityAt(fallbackIndex, pos, true);
                return;
            }
        }
        bufferingBar.setVisibility(View.GONE);
        showOverlay(false);
        Toast.makeText(
                this,
                getString(R.string.playback_error, reason),
                Toast.LENGTH_LONG
        ).show();
    }

    private String describePlaybackError(PlaybackException error) {
        Throwable cause = error.getCause();
        if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
            int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            return "HTTP " + code;
        }
        if (cause != null && cause.getMessage() != null && !cause.getMessage().isEmpty()) {
            return error.getErrorCodeName() + ": " + cause.getMessage();
        }
        return error.getErrorCodeName();
    }

    private void showQualityDialog() {
        if (currentVideo == null || currentVideo.qualities.isEmpty()) {
            return;
        }
        handler.removeCallbacks(hideOverlayRunnable);

        final List<YouTubeRepository.QualityOption> list = currentVideo.qualities;
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            YouTubeRepository.QualityOption q = list.get(i);
            labels[i] = q.label + (i == currentQualityIndex ? "  ✓" : "");
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.choose_quality)
                .setSingleChoiceItems(labels, currentQualityIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which != currentQualityIndex) {
                            YouTubeRepository.QualityOption chosen = list.get(which);
                            prefs.edit().putInt(
                                    isTvMode ? KEY_TV_PREFERRED_HEIGHT : KEY_PREFERRED_HEIGHT,
                                    chosen.height
                            ).apply();
                            transientRetryCount = 0;
                            long pos = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
                            boolean playing = player == null || player.getPlayWhenReady();
                            playQualityAt(which, pos, playing);
                        } else {
                            scheduleAutoHide();
                        }
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void showRelatedDialog() {
        if (currentVideo == null || currentVideo.relatedVideos == null || currentVideo.relatedVideos.isEmpty()) {
            Toast.makeText(this, R.string.no_related, Toast.LENGTH_SHORT).show();
            return;
        }
        handler.removeCallbacks(hideOverlayRunnable);

        final List<YouTubeRepository.VideoItem> related = currentVideo.relatedVideos;
        int count = Math.min(12, related.size());
        String[] titles = new String[count];
        for (int i = 0; i < count; i++) {
            YouTubeRepository.VideoItem item = related.get(i);
            titles[i] = item.title + (item.uploader != null ? " — " + item.uploader : "");
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.related_videos)
                .setItems(titles, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openVideo(related.get(which));
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void playPreviousVideo() {
        String currentUrl = PlayerHolder.getCurrentUrl();
        YouTubeRepository.VideoItem prev = PlayerHolder.popPreviousVideo(currentUrl);
        if (prev == null) {
            List<YouTubeRepository.VideoItem> history = HistoryRepository.getHistory(this);
            for (YouTubeRepository.VideoItem item : history) {
                if (item.url != null && !item.url.equals(currentUrl)) {
                    prev = item;
                    break;
                }
            }
        }
        if (prev != null) {
            openVideoInternal(prev, false);
            return;
        }
        if (player != null) {
            player.seekTo(0L);
            updateProgressUi();
            showHud("Restarted");
        } else {
            Toast.makeText(this, "No previous video", Toast.LENGTH_SHORT).show();
        }
    }

    private void playNextRelatedVideo() {
        if (currentVideo == null || currentVideo.relatedVideos == null || currentVideo.relatedVideos.isEmpty()) {
            Toast.makeText(this, R.string.no_next_video, Toast.LENGTH_SHORT).show();
            return;
        }
        openVideo(currentVideo.relatedVideos.get(0));
    }

    private void openVideo(YouTubeRepository.VideoItem next) {
        openVideoInternal(next, true);
    }

    private void openVideoInternal(YouTubeRepository.VideoItem next, boolean pushCurrentToBackStack) {
        HistoryRepository.recordWatch(this, next);
        isOpeningRelated = true;
        if (!isTvMode) {
            if (pushCurrentToBackStack) {
                PlayerHolder.pushPreviousVideo(PlayerHolder.getCurrentUrl(), PlayerHolder.getCurrentTitle());
            }
            if (player != null) {
                if (playerListener != null) {
                    player.removeListener(playerListener);
                }
                playerView.setPlayer(null);
            }
        }
        Intent intent = new Intent(PlayerActivity.this, PlayerActivity.class);
        intent.putExtra(EXTRA_VIDEO_URL, next.url);
        intent.putExtra(EXTRA_VIDEO_TITLE, next.title);
        startActivity(intent);
        finish();
    }

    private void setupMobilePlayerGestures() {
        pinchDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                if (!isLandscape) {
                    return false;
                }
                float factor = detector.getScaleFactor();
                if (factor > 1.08f && !mobileLandscapeFill) {
                    mobileLandscapeFill = true;
                    playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                    showHud("Zoomed to fill");
                    return true;
                }
                if (factor < 0.92f && mobileLandscapeFill) {
                    mobileLandscapeFill = false;
                    playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
                    showHud("Original");
                    return true;
                }
                return false;
            }
        });

        tapDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleOverlay();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int w = Math.max(1, playerView.getWidth());
                if (e.getX() < w * 0.5f) {
                    seekRelative(-SEEK_STEP_MS);
                } else {
                    seekRelative(SEEK_STEP_MS);
                }
                return true;
            }
        });

        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float density = getResources().getDisplayMetrics().density;
        final float flingDownVelocity = 750f * density;
        final VelocityTracker[] dragTracker = new VelocityTracker[1];
        final float[] touchCoords = new float[5]; // [downRawX, downRawY, downViewX, downViewY, lastDy]

        playerView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (isDragAnimating) {
                    return true;
                }
                if (event.getPointerCount() >= 2 && pinchDetector != null) {
                    if (activeGesture == GESTURE_MINIMIZE) {
                        snapPlayerBackFromDrag();
                    }
                    activeGesture = GESTURE_NONE;
                    pinchDetector.onTouchEvent(event);
                    return true;
                }
                if (pinchDetector != null) {
                    pinchDetector.onTouchEvent(event);
                }
                if (activeGesture == GESTURE_NONE && tapDetector != null) {
                    tapDetector.onTouchEvent(event);
                }

                boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                int vw = Math.max(1, v.getWidth());
                int vh = Math.max(1, v.getHeight());

                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        touchCoords[0] = event.getRawX();
                        touchCoords[1] = event.getRawY();
                        touchCoords[2] = event.getX();
                        touchCoords[3] = event.getY();
                        touchCoords[4] = 0f;
                        activeGesture = GESTURE_NONE;
                        gestureSeekTargetMs = -1L;
                        if (dragTracker[0] != null) {
                            dragTracker[0].recycle();
                        }
                        dragTracker[0] = VelocityTracker.obtain();
                        dragTracker[0].addMovement(event);
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        if (dragTracker[0] != null) {
                            dragTracker[0].addMovement(event);
                        }
                        float dx = event.getRawX() - touchCoords[0];
                        float dy = event.getRawY() - touchCoords[1];

                        if (activeGesture == GESTURE_NONE) {
                            float absDx = Math.abs(dx);
                            float absDy = Math.abs(dy);
                            if (isLandscape) {
                                if (absDx > touchSlop && absDx > absDy * 1.15f && touchCoords[3] >= vh * 0.50f) {
                                    activeGesture = GESTURE_SEEK;
                                    gestureSeekStartMs = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
                                    gestureSeekTargetMs = gestureSeekStartMs;
                                    handler.removeCallbacks(hideOverlayRunnable);
                                } else if (absDy > touchSlop && absDy > absDx * 1.15f) {
                                    if (touchCoords[2] < vw * 0.5f) {
                                        activeGesture = GESTURE_BRIGHTNESS;
                                        gestureStartBrightness = readCurrentBrightness();
                                    } else {
                                        activeGesture = GESTURE_VOLUME;
                                        gestureStartVolumeNorm = readCurrentVolumeNorm();
                                        gestureLastVolumeStep = -1;
                                    }
                                    handler.removeCallbacks(hideOverlayRunnable);
                                }
                            } else {
                                if (dy > touchSlop && absDy > absDx * 1.1f) {
                                    activeGesture = GESTURE_MINIMIZE;
                                    handler.removeCallbacks(hideOverlayRunnable);
                                }
                            }
                        }

                        if (activeGesture == GESTURE_MINIMIZE) {
                            float clampedDy = Math.max(0f, dy);
                            touchCoords[4] = clampedDy;
                            applyDragMinimizeTransform(clampedDy);
                        } else if (activeGesture == GESTURE_BRIGHTNESS) {
                            applyBrightnessGesture(dy, vh);
                        } else if (activeGesture == GESTURE_VOLUME) {
                            applyVolumeGesture(dy, vh);
                        } else if (activeGesture == GESTURE_SEEK) {
                            applyHorizontalSeekPreview(dx, vw);
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (activeGesture == GESTURE_MINIMIZE) {
                            float yVel = 0f;
                            if (dragTracker[0] != null) {
                                dragTracker[0].addMovement(event);
                                dragTracker[0].computeCurrentVelocity(1000);
                                yVel = dragTracker[0].getYVelocity();
                            }
                            int screenH = getResources().getDisplayMetrics().heightPixels;
                            if (touchCoords[4] > screenH * 0.16f || yVel > flingDownVelocity) {
                                animateMinimizeToCorner();
                            } else {
                                snapPlayerBackFromDrag();
                            }
                        } else if (activeGesture == GESTURE_SEEK) {
                            if (player != null && gestureSeekTargetMs >= 0L) {
                                player.seekTo(gestureSeekTargetMs);
                                updateProgressUi();
                            }
                            scheduleAutoHide();
                        } else if (activeGesture == GESTURE_BRIGHTNESS || activeGesture == GESTURE_VOLUME) {
                            scheduleAutoHide();
                        }
                        activeGesture = GESTURE_NONE;
                        gestureSeekTargetMs = -1L;
                        if (dragTracker[0] != null) {
                            dragTracker[0].recycle();
                            dragTracker[0] = null;
                        }
                        return true;

                    case MotionEvent.ACTION_CANCEL:
                        if (activeGesture == GESTURE_MINIMIZE) {
                            snapPlayerBackFromDrag();
                        } else if (activeGesture == GESTURE_SEEK) {
                            updateProgressUi();
                        }
                        activeGesture = GESTURE_NONE;
                        gestureSeekTargetMs = -1L;
                        if (dragTracker[0] != null) {
                            dragTracker[0].recycle();
                            dragTracker[0] = null;
                        }
                        return true;

                    default:
                        return true;
                }
            }
        });
    }

    private float readCurrentBrightness() {
        float winBri = getWindow().getAttributes().screenBrightness;
        if (winBri >= 0f) {
            return Math.max(0.01f, Math.min(1f, winBri));
        }
        try {
            int sysBri = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            return Math.max(0.01f, Math.min(1f, sysBri / 255f));
        } catch (Exception ignored) {
            return 0.5f;
        }
    }

    private void applyBrightnessGesture(float dy, int viewHeight) {
        float delta = -dy / Math.max(1f, viewHeight * 0.72f);
        float next = Math.max(0.01f, Math.min(1.0f, gestureStartBrightness + delta));
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = next;
        getWindow().setAttributes(lp);
        showHud("☀ Brightness: " + Math.round(next * 100f) + "%");
    }

    private float readCurrentVolumeNorm() {
        if (audioManager != null) {
            if (volumePercent == 0) {
                return 0f;
            }
            int max = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            return Math.max(0f, Math.min(1f, cur / (float) max));
        }
        return volumePercent / 100f;
    }

    private void applyVolumeGesture(float dy, int viewHeight) {
        float delta = -dy / Math.max(1f, viewHeight * 0.72f);
        float targetNorm = Math.max(0f, Math.min(1f, gestureStartVolumeNorm + delta));

        if (audioManager != null) {
            int max = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int targetStep = Math.round(targetNorm * max);
            if (targetStep != gestureLastVolumeStep) {
                gestureLastVolumeStep = targetStep;
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0);
            }
            if (targetStep > 0 && volumePercent == 0) {
                volumePercent = 100;
                lastUnmutedPercent = 100;
                PlayerHolder.setVolumePercent(100);
                prefs.edit().putInt(KEY_VOLUME_PERCENT, 100).apply();
                if (iconVolMute != null) {
                    iconVolMute.setIconType(NavIconView.ICON_VOL_ON);
                }
            }
        } else {
            volumePercent = clampVolumePercent(Math.round(targetNorm * 100f));
            PlayerHolder.setVolumePercent(volumePercent);
            prefs.edit().putInt(KEY_VOLUME_PERCENT, volumePercent).apply();
            if (iconVolMute != null) {
                iconVolMute.setIconType(volumePercent == 0 ? NavIconView.ICON_VOL_OFF : NavIconView.ICON_VOL_ON);
            }
        }

        int pct = Math.round(targetNorm * 100f);
        showHud(pct == 0 ? getString(R.string.hud_vol_muted) : getString(R.string.hud_vol_pct, pct));
    }

    private void applyHorizontalSeekPreview(float dx, int viewWidth) {
        if (player == null) {
            return;
        }
        long duration = Math.max(0L, player.getDuration());
        long deltaMs = Math.round((dx / Math.max(1f, viewWidth)) * 90_000L);
        long target = Math.max(0L, gestureSeekStartMs + deltaMs);
        if (duration > 0) {
            target = Math.min(duration, target);
        }
        gestureSeekTargetMs = target;
        long actualDeltaSec = (target - gestureSeekStartMs) / 1000L;
        String sign = actualDeltaSec >= 0 ? "+" : "-";
        long absSec = Math.abs(actualDeltaSec);
        String dir = actualDeltaSec >= 0
                ? sign + absSec + "s »"
                : "« " + sign + absSec + "s";
        String hud = duration > 0
                ? dir + "  (" + formatTime(target) + " / " + formatTime(duration) + ")"
                : dir + "  (" + formatTime(target) + ")";
        showHud(hud);

        if (duration > 0 && !isUserSeeking) {
            txtTime.setText(formatTime(target) + " / " + formatTime(duration));
            seekBar.setProgress((int) ((target * 1000L) / duration));
        }
    }

    private void applyDragMinimizeTransform(float dy) {
        if (mobilePlayerContainer == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int cw = mobilePlayerContainer.getWidth();
        int ch = mobilePlayerContainer.getHeight();
        if (cw <= 0 || ch <= 0) {
            return;
        }

        float maxDrag = Math.max(1f, screenH * 0.48f);
        float progress = Math.max(0f, Math.min(1f, dy / maxDrag));
        float targetScale = Math.max(0.36f, Math.min(0.62f, (176f * density) / cw));
        float scale = 1f - progress * (1f - targetScale);
        float targetTx = -14f * density;
        float targetTy = Math.max(0f, screenH - (ch * targetScale) - (92f * density));

        mobilePlayerContainer.setPivotX(cw);
        mobilePlayerContainer.setPivotY(0f);
        mobilePlayerContainer.setScaleX(scale);
        mobilePlayerContainer.setScaleY(scale);
        mobilePlayerContainer.setTranslationX(progress * targetTx);
        mobilePlayerContainer.setTranslationY(progress * targetTy);

        if (mobileWatchFeed != null) {
            mobileWatchFeed.setAlpha(Math.max(0f, 1f - progress * 1.4f));
        }
        if (controlsOverlay != null) {
            controlsOverlay.setAlpha(Math.max(0f, 1f - progress * 2.8f));
        }
    }

    private void snapPlayerBackFromDrag() {
        if (mobilePlayerContainer == null) {
            return;
        }
        isDragAnimating = true;
        DecelerateInterpolator interp = new DecelerateInterpolator(1.6f);
        mobilePlayerContainer.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .translationY(0f)
                .setDuration(190)
                .setInterpolator(interp)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        isDragAnimating = false;
                        if (controlsOverlay != null) {
                            controlsOverlay.setAlpha(1f);
                        }
                        if (mobileWatchFeed != null) {
                            mobileWatchFeed.setAlpha(1f);
                        }
                        scheduleAutoHide();
                    }
                })
                .start();
        if (mobileWatchFeed != null) {
            mobileWatchFeed.animate().alpha(1f).setDuration(190).setInterpolator(interp).start();
        }
        if (controlsOverlay != null) {
            controlsOverlay.animate().alpha(1f).setDuration(190).setInterpolator(interp).start();
        }
    }

    private void animateMinimizeToCorner() {
        if (isTvMode || !PlayerHolder.hasActiveSession() || mobilePlayerContainer == null) {
            minimizeAndFinish();
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int cw = mobilePlayerContainer.getWidth();
        int ch = mobilePlayerContainer.getHeight();
        if (cw <= 0 || ch <= 0) {
            minimizeAndFinish();
            return;
        }

        isDragAnimating = true;
        float targetScale = Math.max(0.36f, Math.min(0.62f, (176f * density) / cw));
        float targetTx = -14f * density;
        float targetTy = Math.max(0f, screenH - (ch * targetScale) - (92f * density));

        mobilePlayerContainer.setPivotX(cw);
        mobilePlayerContainer.setPivotY(0f);
        DecelerateInterpolator interp = new DecelerateInterpolator(1.6f);
        if (mobileWatchFeed != null) {
            mobileWatchFeed.animate().alpha(0f).setDuration(160).start();
        }
        if (controlsOverlay != null) {
            controlsOverlay.animate().alpha(0f).setDuration(100).start();
        }
        mobilePlayerContainer.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .translationX(targetTx)
                .translationY(targetTy)
                .setDuration(180)
                .setInterpolator(interp)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        isDragAnimating = false;
                        minimizeAndFinish();
                    }
                })
                .start();
    }

    private void minimizeAndFinish() {
        if (!isTvMode && PlayerHolder.hasActiveSession()) {
            isMinimizing = true;
            PlayerHolder.markMinimized();
            if (player != null && playerListener != null) {
                player.removeListener(playerListener);
            }
            playerView.setPlayer(null);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        finish();
    }

    private void togglePlayPause() {
        if (player == null) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
            showHud("❚❚ Paused");
        } else {
            player.play();
            showHud("▶ Playing");
        }
        if (!isTvMode && PlayerHolder.isBackgroundPlayEnabled(this)) {
            PlaybackService.sync(this);
        }
        updatePlayPauseLabel();
    }

    private void seekRelative(long deltaMs) {
        if (player == null) {
            return;
        }
        long duration = Math.max(0L, player.getDuration());
        long target = Math.max(0L, player.getCurrentPosition() + deltaMs);
        if (duration > 0) {
            target = Math.min(duration, target);
        }
        player.seekTo(target);
        updateProgressUi();
        showHud(deltaMs < 0 ? "« -10s" : "+10s »");
    }

    private void updateFullscreenButtonUi() {
        if (isTvDevice()) {
            btnFullscreen.setText(isZoomed ? R.string.btn_exit_fullscreen : R.string.btn_fullscreen);
        } else {
            boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            btnFullscreen.setText(isLandscape ? R.string.btn_exit_fullscreen : R.string.btn_fullscreen);
        }
    }

    private void toggleFullscreenMode() {
        if (isTvDevice()) {
            isZoomed = !isZoomed;
            playerView.setResizeMode(isZoomed
                    ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    : AspectRatioFrameLayout.RESIZE_MODE_FIT);
            updateFullscreenButtonUi();
            showHud(isZoomed ? "Zoom Fill" : "Fit Screen");
            return;
        }
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (isLandscape) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
        updateFullscreenButtonUi();
    }

    private boolean isTvDevice() {
        return isTvMode;
    }

    private boolean detectTvDevice() {
        UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        boolean tvUiMode = uiModeManager != null
                && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        boolean hasTouch = getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        return tvUiMode || !hasTouch;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        setImmersiveUi();
        updateFullscreenButtonUi();
        applyMobileOrientationSpacing();
    }

    private void applyMobileOrientationSpacing() {
        if (isTvMode) {
            return;
        }
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        float density = getResources().getDisplayMetrics().density;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;

        if (mobilePlayerContainer != null) {
            ViewGroup.LayoutParams lp = mobilePlayerContainer.getLayoutParams();
            if (lp != null) {
                int targetH = isLandscape
                        ? ViewGroup.LayoutParams.MATCH_PARENT
                        : Math.round(screenWidth * 9f / 16f);
                if (lp.height != targetH) {
                    lp.height = targetH;
                    mobilePlayerContainer.setLayoutParams(lp);
                }
            }
        }
        if (mobileWatchFeed != null) {
            mobileWatchFeed.setVisibility(isLandscape ? View.GONE : View.VISIBLE);
        }
        // Fill edge-to-edge in landscape (including notch/cutout sides) just like YouTube Mobile.
        if (playerView != null) {
            playerView.setResizeMode(isLandscape && mobileLandscapeFill
                    ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        // In portrait, title & channel live right below the video so keep top overlay clean.
        txtTitle.setVisibility(isLandscape ? View.VISIBLE : View.INVISIBLE);
        txtSubtitle.setVisibility(isLandscape ? View.VISIBLE : View.GONE);

        relatedStripLabel.setVisibility(View.GONE);
        relatedScroll.setVisibility(View.GONE);

        int playSize = Math.round((isLandscape ? 64 : 50) * density);
        int skipSize = Math.round((isLandscape ? 48 : 40) * density);
        setSquareSize(btnPlayPause, playSize);
        setSquareSize(btnRewind, skipSize);
        setSquareSize(btnForward, skipSize);

        if (mobileTopBar != null) {
            int padH = Math.round((isLandscape ? 24 : 12) * density);
            int padTop = Math.round((isLandscape ? 8 : 6) * density);
            int padBottom = Math.round((isLandscape ? 8 : 8) * density);
            mobileTopBar.setPadding(padH, padTop, padH, padBottom);
        }
        if (mobileBottomBar != null) {
            int padH = Math.round((isLandscape ? 24 : 14) * density);
            int padTop = Math.round((isLandscape ? 8 : 6) * density);
            int padBottom = Math.round((isLandscape ? 6 : 4) * density);
            mobileBottomBar.setPadding(padH, padTop, padH, padBottom);
        }
    }

    private void setSquareSize(View view, int sizePx) {
        if (view == null) {
            return;
        }
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
            lp.width = sizePx;
            lp.height = sizePx;
            view.setLayoutParams(lp);
        }
    }

    private void showHud(String text) {
        seekHud.setText(text);
        seekHud.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHudRunnable);
        handler.postDelayed(hideHudRunnable, 1100);
    }

    private int clampVolumePercent(int pct) {
        int clamped = Math.max(0, Math.min(100, pct));
        return Math.round(clamped / (float) VOLUME_STEP_PERCENT) * VOLUME_STEP_PERCENT;
    }

    private void stepVolume(int deltaPercent) {
        volumePercent = clampVolumePercent(volumePercent + deltaPercent);
        if (volumePercent > 0) {
            lastUnmutedPercent = volumePercent;
            ensureSystemAudioAudible();
        }
        prefs.edit().putInt(KEY_VOLUME_PERCENT, volumePercent).apply();
        applyVolumeToPlayer(true);
    }

    private void toggleMute() {
        if (volumePercent > 0) {
            lastUnmutedPercent = volumePercent;
            volumePercent = 0;
        } else {
            volumePercent = lastUnmutedPercent > 0 ? lastUnmutedPercent : 50;
            ensureSystemAudioAudible();
        }
        prefs.edit().putInt(KEY_VOLUME_PERCENT, volumePercent).apply();
        applyVolumeToPlayer(true);
    }

    private void ensureSystemAudioAudible() {
        if (audioManager != null && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            int max = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, (int) Math.round(max * 0.7)), 0);
        }
    }

    private void applyVolumeToPlayer(boolean showHudIndicator) {
        if (!isTvMode) {
            PlayerHolder.setVolumePercent(volumePercent);
        } else if (player != null) {
            player.setVolume(volumePercent / 100f);
        }
        if (isTvMode && btnVolMute instanceof Button) {
            ((Button) btnVolMute).setText(volumePercent == 0 ? R.string.btn_unmute : R.string.btn_mute);
        } else if (iconVolMute != null) {
            iconVolMute.setIconType(volumePercent == 0 ? NavIconView.ICON_VOL_OFF : NavIconView.ICON_VOL_ON);
        }
        if (showHudIndicator) {
            String hud = volumePercent == 0
                    ? getString(R.string.hud_vol_muted)
                    : getString(R.string.hud_vol_pct, volumePercent);
            showHud(hud);
        }
    }

    private void updatePlayPauseLabel() {
        boolean playing = player != null && player.isPlaying();
        if (isTvMode) {
            btnPlayPause.setText(playing ? R.string.btn_pause : R.string.btn_play);
        } else {
            btnPlayPause.setText(playing ? "❚❚" : "▶");
        }
    }

    private void updateProgressUi() {
        if (player == null || isUserSeeking) {
            return;
        }
        long pos = Math.max(0L, player.getCurrentPosition());
        long dur = Math.max(0L, player.getDuration());
        txtTime.setText(formatTime(pos) + " / " + formatTime(dur));
        if (dur > 0) {
            seekBar.setProgress((int) ((pos * 1000L) / dur));
        } else {
            seekBar.setProgress(0);
        }
    }

    private void toggleOverlay() {
        if (controlsOverlay.getVisibility() == View.VISIBLE) {
            controlsOverlay.setVisibility(View.GONE);
            handler.removeCallbacks(hideOverlayRunnable);
        } else {
            showOverlay(true);
        }
    }

    private void showOverlay(boolean autoHide) {
        controlsOverlay.setVisibility(View.VISIBLE);
        btnPlayPause.requestFocus();
        handler.removeCallbacks(hideOverlayRunnable);
        if (autoHide) {
            scheduleAutoHide();
        }
    }

    private void scheduleAutoHide() {
        handler.removeCallbacks(hideOverlayRunnable);
        if (player != null && player.isPlaying()) {
            handler.postDelayed(hideOverlayRunnable, OVERLAY_AUTO_HIDE_MS);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int keyCode = event.getKeyCode();
            boolean overlayVisible = controlsOverlay.getVisibility() == View.VISIBLE;

            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO) {
                toggleOverlay();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                showOverlay(true);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekRelative(-SEEK_STEP_MS);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekRelative(SEEK_STEP_MS);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
                playNextRelatedVideo();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                showRelatedDialog();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
                toggleMute();
                return true;
            }

            if (overlayVisible && seekBar.hasFocus()) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekRelative(-SEEK_STEP_MS);
                    scheduleAutoHide();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekRelative(SEEK_STEP_MS);
                    scheduleAutoHide();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    scheduleAutoHide();
                    return true;
                }
            }

            if (!overlayVisible) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    showOverlay(true);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekRelative(-SEEK_STEP_MS);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekRelative(SEEK_STEP_MS);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    showOverlay(true);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    showOverlay(true);
                    if (firstRelatedCardId != View.NO_ID) {
                        View firstCard = relatedContainer.findViewById(firstRelatedCardId);
                        if (firstCard != null) {
                            firstCard.requestFocus();
                        }
                    }
                    return true;
                }
            } else {
                scheduleAutoHide();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** Predictive back on Android 13+; legacy onBackPressed below that. */
    private void registerPredictiveBackCallback() {
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            handleBackPressed();
                        }
                    });
        }
    }

    @Override
    public void onBackPressed() {
        handleBackPressed();
    }

    private void handleBackPressed() {
        if (!isTvMode && getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            return;
        }
        if (!isTvMode) {
            if (!isDragAnimating) {
                animateMinimizeToCorner();
            }
            return;
        }
        if (controlsOverlay.getVisibility() == View.VISIBLE) {
            controlsOverlay.setVisibility(View.GONE);
            handler.removeCallbacks(hideOverlayRunnable);
            return;
        }
        finish();
    }

    private static String formatTime(long ms) {
        long totalSecs = Math.max(0L, ms / 1000L);
        long hrs = totalSecs / 3600;
        long mins = (totalSecs % 3600) / 60;
        long secs = totalSecs % 60;
        if (hrs > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        }
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    @SuppressWarnings("deprecation")
    private void setImmersiveUi() {
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = (isTvMode || isLandscape)
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            // Modern immersive (Android 11+ incl. 15 edge-to-edge enforcement);
            // portrait phone keeps system bars visible like before.
            getWindow().setDecorFitsSystemWindows(isLandscape || isTvMode ? false : true);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (!isTvMode && !isLandscape) {
                    controller.show(WindowInsets.Type.systemBars());
                } else {
                    controller.hide(WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            }
            return;
        }
        if (!isTvMode && !isLandscape) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            return;
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!isMinimizing && !isOpeningRelated && player != null) {
            if (!isTvMode && PlayerHolder.isBackgroundPlayEnabled(this) && PlayerHolder.hasActiveSession()) {
                PlaybackService.sync(this);
            } else {
                player.pause();
            }
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        if (player != null && playerListener != null) {
            player.removeListener(playerListener);
        }
        playerView.setPlayer(null);
        if (isTvMode) {
            if (player != null) {
                player.release();
                player = null;
            }
        } else if (!isMinimizing && !isOpeningRelated && !PlayerHolder.isMinimized()
                && !PlayerHolder.isBackgroundPlayEnabled(this)) {
            PlaybackService.stop(this);
            PlayerHolder.clearAndRelease();
        }
        super.onDestroy();
    }
}
