package com.noredirect.yttv;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.upstream.HttpDataSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * YouTube Shorts-style full-screen vertical swipe feed player.
 * Uses a single recycled ExoPlayer across 3 TextureView page slots for smooth
 * 1-to-1 vertical dragging, pre-extracted next Shorts, auto-looping, and
 * full Android 4.4 (API 19) through Android 15+ compatibility.
 */
public class ShortsActivity extends Activity {

    private static final String PREFS_NAME = "noredirect_yt_prefs";
    private static final String KEY_PREFERRED_HEIGHT = "pref_quality_height";
    private static final int DEFAULT_PREFERRED_HEIGHT = 720;
    private static final int MAX_CACHE_ENTRIES = 16;
    private static final int PREFETCH_AHEAD = 2;
    private static final int LOAD_MORE_THRESHOLD = 8;
    private static final long SNAP_DURATION_MS = 220L;
    private static final String STREAM_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static final String[] CATEGORY_LABELS = new String[]{
            "Bangla", "Trending", "Comedy", "Music", "Cricket", "Viral"
    };
    private static final String[] CATEGORY_QUERIES = new String[]{
            "bangla shorts", "shorts", "funny shorts bangla", "song status shorts", "cricket shorts", "viral shorts"
    };

    private static class PageSlot {
        final View root;
        final PlayerView playerView;
        final ImageView thumb;
        final TextView title;
        final TextView meta;
        final Button btnPrev;
        final Button btnNext;
        final ProgressBar buffering;
        final TextView playHud;
        final ProgressBar progress;
        int boundIndex = -1;

        PageSlot(View root) {
            this.root = root;
            this.playerView = root.findViewById(R.id.short_player_view);
            this.thumb = root.findViewById(R.id.short_thumb);
            this.title = root.findViewById(R.id.short_title);
            this.meta = root.findViewById(R.id.short_meta);
            this.btnPrev = root.findViewById(R.id.short_btn_prev);
            this.btnNext = root.findViewById(R.id.short_btn_next);
            this.buffering = root.findViewById(R.id.short_buffering);
            this.playHud = root.findViewById(R.id.short_play_hud);
            this.progress = root.findViewById(R.id.short_progress);
        }

        void showThumb() {
            thumb.animate().cancel();
            thumb.setAlpha(1f);
            thumb.setVisibility(View.VISIBLE);
        }

        void hideThumbSmooth() {
            if (thumb.getVisibility() != View.VISIBLE) {
                return;
            }
            thumb.animate()
                    .alpha(0f)
                    .setDuration(140)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            thumb.setVisibility(View.GONE);
                        }
                    })
                    .start();
        }
    }

    private FrameLayout pagerHost;
    private VerticalSnapContainer snapContainer;
    private View loadingOverlay;
    private ProgressBar initialSpinner;
    private TextView loadingText;
    private Button btnRetry;
    private Button btnCategory;
    private Button btnQuality;
    private View btnMute;
    private NavIconView iconBack;
    private NavIconView iconMute;

    private PageSlot prevSlot;
    private PageSlot currSlot;
    private PageSlot nextSlot;
    private int pageHeight = 0;

    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private ProgressiveMediaSource.Factory mediaSourceFactory;
    private HlsMediaSource.Factory hlsMediaSourceFactory;
    private String activeMediaUrl;
    private SharedPreferences prefs;

    private final List<YouTubeRepository.VideoItem> items = new ArrayList<>();
    private YouTubeRepository.FeedSession activeSession;
    private YouTubeRepository.PlayableVideo currentPlayable;
    private int currentQualityIndex = 0;
    private int currentIndex = 0;
    private int activeCategoryIndex = 0;
    private int activeFeedRequestId = 0;
    private int activeStreamRequestId = 0;
    private int consecutiveErrors = 0;
    private boolean isLoadingMore = false;
    private boolean isMuted = false;
    private boolean userPaused = false;
    private boolean isAnimating = false;

    private final Map<String, YouTubeRepository.PlayableVideo> streamCache =
            Collections.synchronizedMap(new LinkedHashMap<String, YouTubeRepository.PlayableVideo>(MAX_CACHE_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, YouTubeRepository.PlayableVideo> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });
    private final Set<String> prefetchInFlight = Collections.synchronizedSet(new HashSet<String>());

    private final ThreadPoolExecutor feedExecutor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>());
    private Future<?> activeFeedFuture;
    private Runnable feedTimeoutRunnable;
    private static final long FEED_LOAD_TIMEOUT_MS = 45000L;
    private final ExecutorService extractExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DecelerateInterpolator snapInterpolator = new DecelerateInterpolator(1.6f);

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) {
                return;
            }
            if (player != null && currSlot != null) {
                long dur = player.getDuration();
                long pos = player.getCurrentPosition();
                if (dur > 0 && pos >= 0) {
                    int p = (int) Math.min(1000L, (pos * 1000L) / dur);
                    currSlot.progress.setProgress(p);
                }
            }
            handler.postDelayed(this, 200);
        }
    };

    private final Runnable hidePlayHudRunnable = new Runnable() {
        @Override
        public void run() {
            if (currSlot != null) {
                currSlot.playHud.setVisibility(View.GONE);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PlayerHolder.pauseIfPlaying();
        PlaybackService.stop(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_shorts);
        setImmersiveUi();
        SafeAreaInsetsHelper.applyTopOnly(findViewById(R.id.shorts_top_bar));

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        pagerHost = findViewById(R.id.shorts_pager);
        loadingOverlay = findViewById(R.id.shorts_loading_overlay);
        initialSpinner = findViewById(R.id.shorts_initial_spinner);
        loadingText = findViewById(R.id.shorts_loading_text);
        btnRetry = findViewById(R.id.shorts_btn_retry);
        btnCategory = findViewById(R.id.shorts_btn_category);
        btnQuality = findViewById(R.id.shorts_btn_quality);
        btnMute = findViewById(R.id.shorts_btn_mute);
        iconBack = findViewById(R.id.shorts_icon_back);
        iconMute = findViewById(R.id.shorts_icon_mute);
        iconBack.setIconType(NavIconView.ICON_BACK);
        iconMute.setIconType(NavIconView.ICON_VOL_ON);

        initPlayer();
        setupTopControls();
        setupPagerSlots();
        loadShortsFeed(CATEGORY_QUERIES[activeCategoryIndex]);
        handler.post(progressTicker);
    }

    private void setImmersiveUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            // Modern immersive (Android 11+ incl. 15 edge-to-edge enforcement).
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LOW_PROFILE
            );
        }
    }

    private void initPlayer() {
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
                .setEnableDecoderFallback(true);
        trackSelector = new DefaultTrackSelector(this);
        trackSelector.setParameters(
                trackSelector.buildUponParameters()
                        .setPreferredVideoMimeType("video/avc")
                        .setMaxVideoSize(1920, 1920)
        );

        boolean lowRam = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP;
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        lowRam ? 10_000 : 12_000,
                        lowRam ? 18_000 : 25_000,
                        1_000,
                        1_500
                )
                .build();

        player = new ExoPlayer.Builder(this, renderersFactory)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (currSlot == null) {
                    return;
                }
                boolean buffering = playbackState == Player.STATE_BUFFERING;
                currSlot.buffering.setVisibility(buffering ? View.VISIBLE : View.GONE);
                if (playbackState == Player.STATE_READY) {
                    consecutiveErrors = 0;
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                if (currSlot != null) {
                    currSlot.hideThumbSmooth();
                    currSlot.buffering.setVisibility(View.GONE);
                }
                consecutiveErrors = 0;
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                handlePlaybackError(error);
            }
        });
    }

    private void setupTopControls() {
        findViewById(R.id.shorts_btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        btnCategory.setText(CATEGORY_LABELS[activeCategoryIndex] + " ▾");
        btnCategory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCategoryPicker();
            }
        });

        btnQuality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQualityPicker();
            }
        });

        btnMute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                isMuted = !isMuted;
                if (player != null) {
                    player.setVolume(isMuted ? 0f : 1f);
                }
                iconMute.setIconType(isMuted ? NavIconView.ICON_VOL_OFF : NavIconView.ICON_VOL_ON);
            }
        });

        btnRetry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadShortsFeed(CATEGORY_QUERIES[activeCategoryIndex]);
            }
        });
    }

    private void setupPagerSlots() {
        snapContainer = new VerticalSnapContainer(this);
        pagerHost.addView(snapContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LayoutInflater inflater = LayoutInflater.from(this);
        prevSlot = createSlot(inflater);
        currSlot = createSlot(inflater);
        nextSlot = createSlot(inflater);

        snapContainer.addView(prevSlot.root, matchParent());
        snapContainer.addView(currSlot.root, matchParent());
        snapContainer.addView(nextSlot.root, matchParent());

        pagerHost.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                int h = pagerHost.getHeight();
                if (h > 0 && h != pageHeight) {
                    pageHeight = h;
                    resetSlotPositions();
                }
            }
        });
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
    }

    private PageSlot createSlot(LayoutInflater inflater) {
        View view = inflater.inflate(R.layout.item_short_page, snapContainer, false);
        final PageSlot slot = new PageSlot(view);
        slot.btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                animateStep(-1);
            }
        });
        slot.btnNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                animateStep(1);
            }
        });
        return slot;
    }

    private void resetSlotPositions() {
        if (pageHeight <= 0) {
            return;
        }
        prevSlot.root.setTranslationY(-pageHeight);
        currSlot.root.setTranslationY(0f);
        nextSlot.root.setTranslationY(pageHeight);
    }

    private void showCategoryPicker() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Shorts Category")
                .setSingleChoiceItems(CATEGORY_LABELS, activeCategoryIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which != activeCategoryIndex) {
                            activeCategoryIndex = which;
                            btnCategory.setText(CATEGORY_LABELS[which] + " ▾");
                            loadShortsFeed(CATEGORY_QUERIES[which]);
                        }
                    }
                })
                .create();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.glass_dialog_bg);
        }
    }

    private void showQualityPicker() {
        if (currentPlayable == null || currentPlayable.qualities == null || currentPlayable.qualities.isEmpty()) {
            return;
        }
        final List<YouTubeRepository.QualityOption> list = currentPlayable.qualities;
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            labels[i] = list.get(i).label + (i == currentQualityIndex ? "  ✓" : "");
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.choose_quality)
                .setSingleChoiceItems(labels, currentQualityIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which != currentQualityIndex) {
                            prefs.edit().putInt(KEY_PREFERRED_HEIGHT, list.get(which).height).apply();
                            long pos = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
                            playQualityAt(which, pos, !userPaused);
                        }
                    }
                })
                .create();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.glass_dialog_bg);
        }
    }

    private void loadShortsFeed(final String query) {
        final int reqId = ++activeFeedRequestId;
        activeStreamRequestId++;
        isLoadingMore = false;
        activeSession = null;
        currentPlayable = null;
        consecutiveErrors = 0;
        userPaused = false;
        if (player != null) {
            player.stop();
        }
        detachAllPlayers();
        items.clear();
        currentIndex = 0;

        loadingOverlay.setVisibility(View.VISIBLE);
        initialSpinner.setVisibility(View.VISIBLE);
        btnRetry.setVisibility(View.GONE);
        loadingText.setText(R.string.shorts_loading);
        if (activeFeedFuture != null) {
            activeFeedFuture.cancel(false);
        }
        if (feedTimeoutRunnable != null) {
            handler.removeCallbacks(feedTimeoutRunnable);
        }
        feedTimeoutRunnable = new Runnable() {
            @Override
            public void run() {
                if (reqId == activeFeedRequestId && !isFinishing()
                        && loadingOverlay.getVisibility() == View.VISIBLE) {
                    activeFeedRequestId++; // discard late result
                    initialSpinner.setVisibility(View.GONE);
                    loadingText.setText(R.string.load_timeout);
                    btnRetry.setVisibility(View.VISIBLE);
                }
            }
        };
        handler.postDelayed(feedTimeoutRunnable, FEED_LOAD_TIMEOUT_MS);
        // Fresh Shorts every entry/category/retry: rotating query variants +
        // soft-exclude recently shown Shorts so the same list does not repeat.
        final Set<String> recentlyShown = HistoryRepository.getRecentlyShownUrls(
                this, HistoryRepository.FEED_SHORTS);
        final long rotationSeed = HistoryRepository.nextFeedRotationSeed(
                this, HistoryRepository.FEED_SHORTS);

        activeFeedFuture = feedExecutor.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final YouTubeRepository.FeedSession session = new YouTubeRepository.FeedSession(
                            query, null, null, true, recentlyShown, rotationSeed
                    );
                    final List<YouTubeRepository.VideoItem> initial = session.loadInitialBatch();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (reqId != activeFeedRequestId || isFinishing()) {
                                return;
                            }
                            if (initial.isEmpty()) {
                                if (feedTimeoutRunnable != null) {
                                    handler.removeCallbacks(feedTimeoutRunnable);
                                }
                                initialSpinner.setVisibility(View.GONE);
                                loadingText.setText(R.string.no_results);
                                btnRetry.setVisibility(View.VISIBLE);
                                return;
                            }
                            if (feedTimeoutRunnable != null) {
                                handler.removeCallbacks(feedTimeoutRunnable);
                            }
                            activeSession = session;
                            items.addAll(initial);
                            HistoryRepository.recordShown(
                                    ShortsActivity.this, HistoryRepository.FEED_SHORTS, initial);
                            loadingOverlay.setVisibility(View.GONE);
                            bindAllSlots();
                            resetSlotPositions();
                            playCurrentShort();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (reqId != activeFeedRequestId || isFinishing()) {
                                return;
                            }
                            if (feedTimeoutRunnable != null) {
                                handler.removeCallbacks(feedTimeoutRunnable);
                            }
                            initialSpinner.setVisibility(View.GONE);
                            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            loadingText.setText(getString(R.string.load_error, msg));
                            btnRetry.setVisibility(View.VISIBLE);
                        }
                    });
                }
            }
        });
    }

    private void loadMoreShorts() {
        final YouTubeRepository.FeedSession session = activeSession;
        if (session == null || isLoadingMore || !session.hasMore()) {
            return;
        }
        final int reqId = activeFeedRequestId;
        isLoadingMore = true;

        feedExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<YouTubeRepository.VideoItem> more = session.loadNextPage();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (reqId != activeFeedRequestId || isFinishing()) {
                                return;
                            }
                            isLoadingMore = false;
                            if (!more.isEmpty()) {
                                boolean wasAtEnd = (currentIndex == items.size() - 1);
                                items.addAll(more);
                                if (wasAtEnd) {
                                    bindSlot(nextSlot, currentIndex + 1);
                                }
                                prefetchAhead();
                            }
                        }
                    });
                } catch (Exception ignored) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (reqId == activeFeedRequestId) {
                                isLoadingMore = false;
                            }
                        }
                    });
                }
            }
        });
    }

    private void bindAllSlots() {
        bindSlot(prevSlot, currentIndex - 1);
        bindSlot(currSlot, currentIndex);
        bindSlot(nextSlot, currentIndex + 1);
    }

    private void bindSlot(PageSlot slot, int index) {
        slot.boundIndex = index;
        slot.buffering.setVisibility(View.GONE);
        slot.playHud.setVisibility(View.GONE);
        slot.progress.setProgress(0);
        slot.showThumb();

        if (index < 0 || index >= items.size()) {
            slot.root.setVisibility(View.INVISIBLE);
            slot.title.setText("");
            slot.meta.setText("");
            slot.thumb.setImageDrawable(null);
            return;
        }

        slot.root.setVisibility(View.VISIBLE);
        YouTubeRepository.VideoItem item = items.get(index);
        slot.title.setText(item.title != null ? item.title : "");
        slot.meta.setText(item.metaOverride != null ? item.metaOverride : "YouTube Shorts");
        slot.btnPrev.setVisibility(index > 0 ? View.VISIBLE : View.INVISIBLE);
        slot.btnNext.setVisibility(index + 1 < items.size() ? View.VISIBLE : View.INVISIBLE);
        ThumbnailLoader.load(item.thumbnailUrl, slot.thumb);
    }

    private void detachAllPlayers() {
        if (prevSlot != null) prevSlot.playerView.setPlayer(null);
        if (currSlot != null) currSlot.playerView.setPlayer(null);
        if (nextSlot != null) nextSlot.playerView.setPlayer(null);
    }

    private void playCurrentShort() {
        if (currentIndex < 0 || currentIndex >= items.size()) {
            return;
        }
        final int streamReqId = ++activeStreamRequestId;
        final YouTubeRepository.VideoItem item = items.get(currentIndex);
        userPaused = false;
        currentPlayable = null;

        detachAllPlayers();
        activeMediaUrl = null;
        currSlot.showThumb();
        currSlot.progress.setProgress(0);
        currSlot.buffering.setVisibility(View.VISIBLE);
        currSlot.playerView.setPlayer(player);
        player.stop();

        YouTubeRepository.PlayableVideo cached = streamCache.get(item.url);
        if (cached != null) {
            onShortStreamReady(cached);
            prefetchAhead();
            return;
        }

        extractExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final YouTubeRepository.PlayableVideo pv = YouTubeRepository.fetchPlayableVideo(item.url);
                    streamCache.put(item.url, pv);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (streamReqId != activeStreamRequestId || isFinishing()) {
                                return;
                            }
                            onShortStreamReady(pv);
                            prefetchAhead();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (streamReqId != activeStreamRequestId || isFinishing()) {
                                return;
                            }
                            currSlot.buffering.setVisibility(View.GONE);
                            handleUnavailableShort();
                        }
                    });
                }
            }
        });

        if (currentIndex >= items.size() - LOAD_MORE_THRESHOLD) {
            loadMoreShorts();
        }
    }

    private void onShortStreamReady(YouTubeRepository.PlayableVideo video) {
        if (video.qualities == null || video.qualities.isEmpty()) {
            currSlot.buffering.setVisibility(View.GONE);
            handleUnavailableShort();
            return;
        }
        currentPlayable = video;
        if (video.uploader != null && !video.uploader.isEmpty() && currentIndex < items.size()) {
            YouTubeRepository.VideoItem item = items.get(currentIndex);
            String views = (item.metaOverride != null && !item.metaOverride.isEmpty())
                    ? "  •  " + item.metaOverride
                    : "";
            currSlot.meta.setText(video.uploader + views);
        }

        int preferredHeight = prefs.getInt(KEY_PREFERRED_HEIGHT, DEFAULT_PREFERRED_HEIGHT);
        currentQualityIndex = pickBestQualityIndex(video.qualities, preferredHeight);
        playQualityAt(currentQualityIndex, 0L, true);
    }

    private int pickBestQualityIndex(List<YouTubeRepository.QualityOption> qualities, int preferredHeight) {
        for (int i = 0; i < qualities.size(); i++) {
            if (qualities.get(i).height <= preferredHeight) {
                return i;
            }
        }
        return qualities.size() - 1;
    }

    private void playQualityAt(int index, long resumeMs, boolean playWhenReady) {
        if (currentPlayable == null || index < 0 || index >= currentPlayable.qualities.size()) {
            return;
        }
        currentQualityIndex = index;
        YouTubeRepository.QualityOption opt = currentPlayable.qualities.get(index);
        btnQuality.setText(opt.label);

        if (opt.isHls && trackSelector != null) {
            int maxDim = opt.height >= 1080 ? 1920 : (opt.height >= 720 ? 1280 : (opt.height >= 480 ? 854 : 640));
            trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                            .setPreferredVideoMimeType("video/avc")
                            .setMaxVideoSize(maxDim, maxDim)
            );
            if (opt.videoUrl.equals(activeMediaUrl) && player.getPlaybackState() != Player.STATE_IDLE) {
                player.setPlayWhenReady(playWhenReady);
                return;
            }
        }

        activeMediaUrl = opt.videoUrl;
        MediaSource source;
        if (opt.isHls) {
            source = hlsMediaSourceFactory.createMediaSource(MediaItem.fromUri(opt.videoUrl));
        } else {
            MediaSource videoSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(opt.videoUrl));
            if (opt.isVideoOnly && opt.audioUrl != null) {
                MediaSource audioSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(opt.audioUrl));
                source = new MergingMediaSource(videoSrc, audioSrc);
            } else {
                source = videoSrc;
            }
        }

        player.setMediaSource(source);
        if (resumeMs > 0) {
            player.seekTo(resumeMs);
        }
        player.setVolume(isMuted ? 0f : 1f);
        player.setPlayWhenReady(playWhenReady);
        player.prepare();
    }

    private void handlePlaybackError(PlaybackException error) {
        if (currentPlayable != null) {
            YouTubeRepository.QualityOption cur = currentPlayable.qualities.get(currentQualityIndex);
            int nextIdx = currentQualityIndex + 1;
            if (cur.isHls) {
                while (nextIdx < currentPlayable.qualities.size()
                        && cur.videoUrl.equals(currentPlayable.qualities.get(nextIdx).videoUrl)) {
                    nextIdx++;
                }
            }
            if (nextIdx < currentPlayable.qualities.size()) {
                long pos = Math.max(0L, player.getCurrentPosition());
                activeMediaUrl = null;
                playQualityAt(nextIdx, pos, !userPaused);
                return;
            }
        }
        currSlot.buffering.setVisibility(View.GONE);
        handleUnavailableShort();
    }

    private void handleUnavailableShort() {
        consecutiveErrors++;
        Toast.makeText(this, "Short unavailable — skipping", Toast.LENGTH_SHORT).show();
        if (consecutiveErrors < 3 && currentIndex + 1 < items.size()) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isAnimating) {
                        animateStep(1);
                    }
                }
            }, 350);
        }
    }

    private void prefetchAhead() {
        for (int offset = 1; offset <= PREFETCH_AHEAD; offset++) {
            int idx = currentIndex + offset;
            if (idx < 0 || idx >= items.size()) {
                continue;
            }
            final String url = items.get(idx).url;
            if (url == null || streamCache.containsKey(url) || !prefetchInFlight.add(url)) {
                continue;
            }
            prefetchExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        YouTubeRepository.PlayableVideo pv = YouTubeRepository.fetchPlayableVideo(url);
                        streamCache.put(url, pv);
                    } catch (Exception ignored) {
                    } finally {
                        prefetchInFlight.remove(url);
                    }
                }
            });
        }
    }

    private void togglePlayPause() {
        if (player == null || currentPlayable == null) {
            return;
        }
        userPaused = !userPaused;
        player.setPlayWhenReady(!userPaused);
        if (currSlot != null) {
            currSlot.playHud.setText(userPaused ? "▶" : "⏸");
            currSlot.playHud.setVisibility(View.VISIBLE);
            handler.removeCallbacks(hidePlayHudRunnable);
            if (!userPaused) {
                handler.postDelayed(hidePlayHudRunnable, 650);
            }
        }
    }

    private void animateStep(final int direction) {
        if (isAnimating || pageHeight <= 0) {
            return;
        }
        if (direction == 1 && currentIndex + 1 >= items.size()) {
            loadMoreShorts();
            Toast.makeText(this, "Loading more Shorts...", Toast.LENGTH_SHORT).show();
            return;
        }
        if (direction == -1 && currentIndex <= 0) {
            return;
        }

        isAnimating = true;
        float targetOffset = direction == 1 ? -pageHeight : pageHeight;

        prevSlot.root.animate().translationY(targetOffset - pageHeight)
                .setDuration(SNAP_DURATION_MS).setInterpolator(snapInterpolator).start();
        nextSlot.root.animate().translationY(targetOffset + pageHeight)
                .setDuration(SNAP_DURATION_MS).setInterpolator(snapInterpolator).start();
        currSlot.root.animate().translationY(targetOffset)
                .setDuration(SNAP_DURATION_MS).setInterpolator(snapInterpolator)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        currSlot.root.animate().setListener(null);
                        onSnapCompleted(direction);
                    }
                }).start();
    }

    private void snapBack() {
        if (pageHeight <= 0) {
            return;
        }
        isAnimating = true;
        prevSlot.root.animate().translationY(-pageHeight)
                .setDuration(180).setInterpolator(snapInterpolator).start();
        nextSlot.root.animate().translationY(pageHeight)
                .setDuration(180).setInterpolator(snapInterpolator).start();
        currSlot.root.animate().translationY(0f)
                .setDuration(180).setInterpolator(snapInterpolator)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        currSlot.root.animate().setListener(null);
                        isAnimating = false;
                    }
                }).start();
    }

    private void onSnapCompleted(int direction) {
        if (direction == 1) {
            PageSlot oldPrev = prevSlot;
            prevSlot = currSlot;
            currSlot = nextSlot;
            nextSlot = oldPrev;
            currentIndex++;
            resetSlotPositions();
            bindSlot(nextSlot, currentIndex + 1);
        } else if (direction == -1) {
            PageSlot oldNext = nextSlot;
            nextSlot = currSlot;
            currSlot = prevSlot;
            prevSlot = oldNext;
            currentIndex--;
            resetSlotPositions();
            bindSlot(prevSlot, currentIndex - 1);
        }

        // Update prev/next buttons on neighbors
        if (currentIndex >= 0 && currentIndex < items.size()) {
            currSlot.btnPrev.setVisibility(currentIndex > 0 ? View.VISIBLE : View.INVISIBLE);
            currSlot.btnNext.setVisibility(currentIndex + 1 < items.size() ? View.VISIBLE : View.INVISIBLE);
        }
        isAnimating = false;
        playCurrentShort();
    }

    private class VerticalSnapContainer extends FrameLayout {
        private final int touchSlop;
        private final float flingThresholdPxPerSec;
        private VelocityTracker velocityTracker;
        private float downX;
        private float downY;
        private float dragOffsetY;
        private boolean isDragging;

        VerticalSnapContainer(Context context) {
            super(context);
            ViewConfiguration vc = ViewConfiguration.get(context);
            touchSlop = vc.getScaledTouchSlop();
            flingThresholdPxPerSec = 550f * context.getResources().getDisplayMetrics().density;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (isAnimating || items.isEmpty() || pageHeight <= 0) {
                return false;
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    dragOffsetY = 0f;
                    isDragging = false;
                    initTracker(ev);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    addTracker(ev);
                    float dx = Math.abs(ev.getX() - downX);
                    float dy = Math.abs(ev.getY() - downY);
                    if (dy > touchSlop && dy > dx) {
                        isDragging = true;
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    recycleTracker();
                    return false;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (isAnimating || items.isEmpty() || pageHeight <= 0) {
                return false;
            }
            initTrackerIfNull();
            velocityTracker.addMovement(ev);

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    dragOffsetY = 0f;
                    isDragging = false;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float rawDy = ev.getY() - downY;
                    if (!isDragging && Math.abs(rawDy) > touchSlop) {
                        isDragging = true;
                    }
                    if (isDragging) {
                        if ((currentIndex == 0 && rawDy > 0)
                                || (currentIndex == items.size() - 1 && rawDy < 0)) {
                            dragOffsetY = rawDy * 0.25f;
                        } else {
                            dragOffsetY = rawDy;
                        }
                        prevSlot.root.setTranslationY(dragOffsetY - pageHeight);
                        currSlot.root.setTranslationY(dragOffsetY);
                        nextSlot.root.setTranslationY(dragOffsetY + pageHeight);
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    if (!isDragging) {
                        togglePlayPause();
                        recycleTracker();
                        return true;
                    }
                    velocityTracker.computeCurrentVelocity(1000);
                    float yVel = velocityTracker.getYVelocity();
                    recycleTracker();

                    boolean goNext = (dragOffsetY < -pageHeight * 0.18f || yVel < -flingThresholdPxPerSec)
                            && currentIndex + 1 < items.size();
                    boolean goPrev = (dragOffsetY > pageHeight * 0.18f || yVel > flingThresholdPxPerSec)
                            && currentIndex > 0;

                    if (goNext) {
                        animateStep(1);
                    } else if (goPrev) {
                        animateStep(-1);
                    } else {
                        if (dragOffsetY < -pageHeight * 0.18f && currentIndex + 1 >= items.size()) {
                            loadMoreShorts();
                        }
                        snapBack();
                    }
                    isDragging = false;
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    recycleTracker();
                    if (isDragging) {
                        snapBack();
                    }
                    isDragging = false;
                    return true;

                default:
                    return super.onTouchEvent(ev);
            }
        }

        private void initTracker(MotionEvent ev) {
            recycleTracker();
            velocityTracker = VelocityTracker.obtain();
            velocityTracker.addMovement(ev);
        }

        private void initTrackerIfNull() {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
        }

        private void addTracker(MotionEvent ev) {
            initTrackerIfNull();
            velocityTracker.addMovement(ev);
        }

        private void recycleTracker() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int key = event.getKeyCode();
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                animateStep(1);
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP) {
                animateStep(-1);
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
                togglePlayPause();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) {
            player.setPlayWhenReady(false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        setImmersiveUi();
        if (player != null && currentPlayable != null && !userPaused) {
            player.setPlayWhenReady(true);
        }
    }

    @Override
    protected void onDestroy() {
        activeFeedRequestId++;
        activeStreamRequestId++;
        handler.removeCallbacksAndMessages(null);
        detachAllPlayers();
        if (player != null) {
            player.release();
            player = null;
        }
        feedExecutor.shutdownNow();
        extractExecutor.shutdownNow();
        prefetchExecutor.shutdownNow();
        super.onDestroy();
    }
}
