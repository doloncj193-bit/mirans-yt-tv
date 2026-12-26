package com.noredirect.yttv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * YouTube TV-style main screen with collapsible left sidebar rail,
 * tab-style sub-categories, live search suggestions, infinite grid scrolling,
 * and local Watch History.
 */
public class MainActivity extends Activity {

    private static final long SUGGESTION_DEBOUNCE_MS = 300L;
    private static final int MAX_SUGGESTIONS = 8;
    private static final int SIDEBAR_COLLAPSED_DP = 62;
    private static final int SIDEBAR_EXPANDED_DP = 186;
    private static final int MOBILE_TAB_HOME = 0;
    private static final int MOBILE_TAB_SHORTS = 1;
    private static final int MOBILE_TAB_LIBRARY = 2;
    private static final int MOBILE_TAB_PROFILE = 3;

    private boolean isTvMode = true;

    // TV sidebar views
    private ScrollView sidebarScroll;
    private View sidebarBrandMark;
    private View sidebarBrandText;
    private Button navSearch;
    private Button navHome;
    private Button navMovies;
    private Button navDrama;
    private Button navSongs;
    private Button navCartoons;
    private Button navSports;
    private Button navNews;
    private Button navHistory;
    private Button navUpdate;
    private Button navExit;
    private Button activeNavButton;

    // Mobile floating liquid-glass bottom nav views
    private View mobileBottomNav;
    private LiquidGlassNavBackground glassNavBg;
    private NavIconView[] mobileNavIcons;
    private TextView[] mobileNavLabels;
    private HorizontalScrollView mobileCategoriesScroll;
    private LinearLayout mobileCategoriesContainer;
    private Button activeMobileCategoryChip;
    private View miniPlayerCard;
    private PlayerView miniPlayerView;
    private Button miniBtnPlayPause;
    private Button miniBtnClose;
    private ProgressBar miniProgress;
    private boolean isOpeningPlayer = false;
    private final Runnable miniProgressTicker = new Runnable() {
        @Override
        public void run() {
            if (isTvMode || isFinishing() || miniPlayerCard == null || miniPlayerCard.getVisibility() != View.VISIBLE) {
                return;
            }
            ExoPlayer p = PlayerHolder.getPlayer();
            if (p != null) {
                long dur = p.getDuration();
                long pos = p.getCurrentPosition();
                if (dur > 0 && pos >= 0 && miniProgress != null) {
                    miniProgress.setProgress((int) Math.min(1000L, (pos * 1000L) / dur));
                }
                if (miniBtnPlayPause != null) {
                    miniBtnPlayPause.setText(p.isPlaying() ? "❚❚" : "▶");
                }
            }
            mainHandler.postDelayed(this, 250);
        }
    };
    private int activeMobileTab = MOBILE_TAB_HOME;
    private boolean glassRefreshScheduled = false;
    private final Runnable refreshGlassRunnable = new Runnable() {
        @Override
        public void run() {
            glassRefreshScheduled = false;
            if (glassNavBg != null && !isFinishing()) {
                glassNavBg.refreshGlass();
            }
        }
    };

    private EditText searchInput;
    private Button btnClear;
    private Button btnSearch;
    private HorizontalScrollView suggestionsScroll;
    private LinearLayout suggestionsContainer;
    private TextView sectionTitle;
    private HorizontalScrollView subtabsScroll;
    private LinearLayout subtabsContainer;
    private Button activeSubTabButton;
    private GridView videoGrid;
    private ProgressBar loadingBar;
    private TextView statusText;
    private SwipeRefreshLayout swipeRefresh;
    private Button btnRetryFeed;

    private VideoAdapter adapter;
    private YouTubeRepository.FeedSession activeSession;
    private boolean isLoadingMore = false;
    private boolean isSidebarExpanded = false;
    private int activeRequestId = 0;
    private int activeSuggestionId = 0;
    private boolean suppressSuggestionWatcher = false;
    private boolean backExitPending = false;

    // Single feed thread (sessions are not thread-safe), but queued jobs can be
    // cancelled so a refresh/new category never waits behind stale feed work.
    private final ThreadPoolExecutor feedExecutor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>());
    private Future<?> activeFeedFuture;
    private boolean isFeedLoading = false;
    private String lastSearchQuery;
    private String lastTitleText;
    private boolean lastIsShortsFeed = false;
    private boolean hasLastLoad = false;
    private Runnable feedTimeoutRunnable;
    private static final long FEED_LOAD_TIMEOUT_MS = 45000L;
    private final ExecutorService suggestionExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSuggestionRunnable;
    private final Runnable resetBackExit = new Runnable() {
        @Override
        public void run() {
            backExitPending = false;
        }
    };

    private static class NavEntry {
        final Button button;
        final String icon;
        final String fullLabel;

        NavEntry(Button button, String icon, String fullLabel) {
            this.button = button;
            this.icon = icon;
            this.fullLabel = fullLabel;
        }
    }

    private static class SubTab {
        final String label;
        final String query;
        final boolean isClearHistory;

        SubTab(String label, String query) {
            this(label, query, false);
        }

        SubTab(String label, String query, boolean isClearHistory) {
            this.label = label;
            this.query = query;
            this.isClearHistory = isClearHistory;
        }
    }

    private NavEntry[] navEntries;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isTvMode = detectTvDevice();
        setContentView(isTvMode ? R.layout.activity_main : R.layout.activity_main_mobile);
        applySystemBarInsets(findViewById(R.id.main_root));
        registerPredictiveBackCallback();

        bindViews();
        adapter = new VideoAdapter(this);
        videoGrid.setAdapter(adapter);

        if (isTvMode) {
            setupSidebar();
        } else {
            setupMobileBottomNav();
        }
        setupSearchAndSuggestions();
        setupGridScrollAndClicks();

        if (isTvMode) {
            selectCategory(navHome, getString(R.string.section_home), homeSubTabs(), true);
        } else {
            maybeRequestNotificationPermission();
            selectMobileHome();
        }
    }

    private void maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 401);
            }
        }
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
        if (!isTvMode) {
            adjustMobilePillWidth();
            scheduleGlassRefresh();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isOpeningPlayer = false;
        String lastCrash = YtApp.consumeLastCrash(this);
        if (lastCrash != null) {
            new AlertDialog.Builder(this)
                    .setTitle("Crash Log")
                    .setMessage(lastCrash)
                    .setPositiveButton("OK", null)
                    .show();
        }
        UpdateManager.checkSilentlyOnStartup(this);
        if (!isTvMode) {
            syncMiniPlayer();
        }
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(miniProgressTicker);
        if (!isTvMode && !isOpeningPlayer && PlayerHolder.isMinimized()) {
            if (PlayerHolder.isBackgroundPlayEnabled(this)) {
                PlaybackService.sync(this);
            } else {
                PlayerHolder.pauseIfPlaying();
            }
        }
        super.onPause();
    }

    private void bindViews() {
        if (isTvMode) {
            sidebarScroll = findViewById(R.id.sidebar_scroll);
            sidebarBrandMark = findViewById(R.id.sidebar_brand_mark);
            sidebarBrandText = findViewById(R.id.sidebar_brand_text);
            navSearch = findViewById(R.id.nav_search);
            navHome = findViewById(R.id.nav_home);
            navMovies = findViewById(R.id.nav_movies);
            navDrama = findViewById(R.id.nav_drama);
            navSongs = findViewById(R.id.nav_songs);
            navCartoons = findViewById(R.id.nav_cartoons);
            navSports = findViewById(R.id.nav_sports);
            navNews = findViewById(R.id.nav_news);
            navHistory = findViewById(R.id.nav_history);
            navUpdate = findViewById(R.id.nav_update);
            navExit = findViewById(R.id.nav_exit);
        } else {
            mobileBottomNav = findViewById(R.id.mobile_bottom_nav);
            glassNavBg = findViewById(R.id.glass_nav_bg);
            mobileCategoriesScroll = findViewById(R.id.mobile_categories_scroll);
            mobileCategoriesContainer = findViewById(R.id.mobile_categories_container);
            miniPlayerCard = findViewById(R.id.mini_player_card);
            miniPlayerView = findViewById(R.id.mini_player_view);
            miniBtnPlayPause = findViewById(R.id.mini_btn_play_pause);
            miniBtnClose = findViewById(R.id.mini_btn_close);
            miniProgress = findViewById(R.id.mini_progress);
        }

        searchInput = findViewById(R.id.search_input);
        btnClear = findViewById(R.id.btn_clear);
        btnSearch = findViewById(R.id.btn_search);
        suggestionsScroll = findViewById(R.id.suggestions_scroll);
        suggestionsContainer = findViewById(R.id.suggestions_container);
        sectionTitle = findViewById(R.id.section_title);
        subtabsScroll = findViewById(R.id.subtabs_scroll);
        subtabsContainer = findViewById(R.id.subtabs_container);
        videoGrid = findViewById(R.id.video_grid);
        loadingBar = findViewById(R.id.loading_bar);
        statusText = findViewById(R.id.status_text);
        swipeRefresh = findViewById(R.id.swipe_refresh);
        btnRetryFeed = findViewById(R.id.btn_retry_feed);
        setupPullToRefreshAndRetry();
    }

    /**
     * Android 15+ (targetSdk 35) draws edge-to-edge: pad the root by the system
     * bar insets so the header/bottom nav never sit under the status/navigation
     * bars. No-op on Android 4.4 (insets are zero / API unavailable there).
     */
    private void applySystemBarInsets(final View root) {
        SafeAreaInsetsHelper.applyTopBottom(root);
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

    private void setupPullToRefreshAndRetry() {
        if (swipeRefresh != null) {
            // Match the app's dark/red design; indicator only over the grid, so
            // category chips and the bottom nav keep their own gestures.
            swipeRefresh.setColorSchemeColors(0xFFFF2636, 0xFFFFFFFF);
            swipeRefresh.setProgressBackgroundColorSchemeColor(0xFF1C1C1C);
            swipeRefresh.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
                @Override
                public void onRefresh() {
                    // Pull-down reload: same feed, but a new rotation seed and
                    // recently-shown exclusion bring NEW videos every pull.
                    if (hasLastLoad) {
                        loadVideos(lastSearchQuery, lastTitleText, lastIsShortsFeed, true);
                    } else {
                        swipeRefresh.setRefreshing(false);
                    }
                }
            });
        }
        if (btnRetryFeed != null) {
            btnRetryFeed.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (hasLastLoad) {
                        loadVideos(lastSearchQuery, lastTitleText, lastIsShortsFeed, false);
                    }
                }
            });
        }
    }

    private void stopFeedIndicators() {
        isFeedLoading = false;
        if (feedTimeoutRunnable != null) {
            mainHandler.removeCallbacks(feedTimeoutRunnable);
            feedTimeoutRunnable = null;
        }
        loadingBar.setVisibility(View.GONE);
        if (swipeRefresh != null) {
            swipeRefresh.setRefreshing(false);
        }
    }

    private void showFeedError(String message) {
        stopFeedIndicators();
        statusText.setVisibility(View.VISIBLE);
        statusText.setText(message);
        if (btnRetryFeed != null) {
            btnRetryFeed.setVisibility(View.VISIBLE);
            if (isTvMode) {
                btnRetryFeed.requestFocus();
            }
        }
    }

    private void setupMobileBottomNav() {
        NavIconView iconHome = findViewById(R.id.icon_home);
        NavIconView iconShorts = findViewById(R.id.icon_shorts);
        NavIconView iconLibrary = findViewById(R.id.icon_library);
        NavIconView iconProfile = findViewById(R.id.icon_profile);

        iconHome.setIconType(NavIconView.ICON_HOME);
        iconShorts.setIconType(NavIconView.ICON_SHORTS);
        iconLibrary.setIconType(NavIconView.ICON_LIBRARY);
        iconProfile.setIconType(NavIconView.ICON_PROFILE);

        mobileNavIcons = new NavIconView[]{iconHome, iconShorts, iconLibrary, iconProfile};
        mobileNavLabels = new TextView[]{
                findViewById(R.id.label_home),
                findViewById(R.id.label_shorts),
                findViewById(R.id.label_library),
                findViewById(R.id.label_profile)
        };

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mobileBottomNav != null) {
            float density = getResources().getDisplayMetrics().density;
            mobileBottomNav.setElevation(10f * density);
        }
        adjustMobilePillWidth();

        if (glassNavBg != null) {
            glassNavBg.setBlurTarget(videoGrid);
        }
        ThumbnailLoader.setOnLoadedListener(new Runnable() {
            @Override
            public void run() {
                scheduleGlassRefresh();
            }
        });

        findViewById(R.id.mobile_tab_home).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMobileHome();
            }
        });
        findViewById(R.id.mobile_tab_shorts).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, ShortsActivity.class));
            }
        });
        findViewById(R.id.mobile_tab_library).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setActiveMobileTab(MOBILE_TAB_LIBRARY);
                setActiveMobileCategoryChip(null);
                setMobileCategoriesVisible(false);
                showSubTabs(View.NO_ID, historySubTabs(), false);
                showWatchHistory();
            }
        });
        findViewById(R.id.mobile_tab_profile).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMobileProfileDialog();
            }
        });

        setupMobileCategoryChips();
        setupMiniPlayer();
        setActiveMobileTab(MOBILE_TAB_HOME);
    }

    private void setupMiniPlayer() {
        if (miniPlayerCard == null || miniPlayerView == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            float density = getResources().getDisplayMetrics().density;
            miniPlayerCard.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            miniPlayerCard.setClipToOutline(true);
            miniPlayerCard.setElevation(14f * density);
        }
        miniPlayerCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                expandMiniPlayer();
            }
        });
        if (miniBtnPlayPause != null) {
            miniBtnPlayPause.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ExoPlayer p = PlayerHolder.getPlayer();
                    if (p != null) {
                        boolean willPlay = !p.isPlaying();
                        p.setPlayWhenReady(willPlay);
                        miniBtnPlayPause.setText(willPlay ? "❚❚" : "▶");
                        if (PlayerHolder.isBackgroundPlayEnabled(MainActivity.this)) {
                            PlaybackService.sync(MainActivity.this);
                        }
                    }
                }
            });
        }
        if (miniBtnClose != null) {
            miniBtnClose.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismissMiniPlayer();
                }
            });
        }
    }

    private void syncMiniPlayer() {
        if (miniPlayerCard == null || miniPlayerView == null) {
            return;
        }
        if (PlayerHolder.isMinimized()) {
            ExoPlayer p = PlayerHolder.getPlayer();
            miniPlayerView.setPlayer(p);
            miniPlayerCard.setVisibility(View.VISIBLE);
            if (miniBtnPlayPause != null && p != null) {
                miniBtnPlayPause.setText(p.isPlaying() ? "❚❚" : "▶");
            }
            mainHandler.removeCallbacks(miniProgressTicker);
            mainHandler.post(miniProgressTicker);
        } else {
            mainHandler.removeCallbacks(miniProgressTicker);
            miniPlayerView.setPlayer(null);
            miniPlayerCard.setVisibility(View.GONE);
        }
    }

    private void expandMiniPlayer() {
        if (!PlayerHolder.hasActiveSession()) {
            dismissMiniPlayer();
            return;
        }
        isOpeningPlayer = true;
        mainHandler.removeCallbacks(miniProgressTicker);
        if (miniPlayerView != null) {
            miniPlayerView.setPlayer(null);
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_RESUME_MINI, true);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URL, PlayerHolder.getCurrentUrl());
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, PlayerHolder.getCurrentTitle());
        startActivity(intent);
    }

    private void dismissMiniPlayer() {
        mainHandler.removeCallbacks(miniProgressTicker);
        if (miniPlayerView != null) {
            miniPlayerView.setPlayer(null);
        }
        if (miniPlayerCard != null) {
            miniPlayerCard.setVisibility(View.GONE);
        }
        PlaybackService.stop(this);
        PlayerHolder.clearAndRelease();
    }

    private void setupMobileCategoryChips() {
        if (mobileCategoriesContainer == null) {
            return;
        }
        mobileCategoriesContainer.removeAllViews();
        final String[] labels = new String[]{
                "Movies", "Drama", "Songs", "Sports", "News", "Islamic", "Cartoon", "Gaming"
        };
        final SubTab[][] tabSets = new SubTab[][]{
                moviesSubTabs(),
                dramaSubTabs(),
                songsSubTabs(),
                sportsSubTabs(),
                newsSubTabs(),
                islamicSubTabs(),
                cartoonsSubTabs(),
                gamingSubTabs()
        };

        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(14 * density);
        int heightPx = Math.round(34 * density);
        int marginEnd = Math.round(8 * density);

        for (int i = 0; i < labels.length; i++) {
            final String label = labels[i];
            final SubTab[] tabs = tabSets[i];
            final Button chip = new Button(this);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx
            );
            lp.setMargins(0, 0, marginEnd, 0);
            chip.setLayoutParams(lp);
            chip.setBackgroundResource(R.drawable.btn_tv_bg);
            chip.setTextColor(getResources().getColorStateList(R.color.btn_tv_text));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setAllCaps(false);
            chip.setPadding(padH, 0, padH, 0);
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setMinimumHeight(0);
            chip.setMinHeight(0);
            chip.setFocusable(true);
            chip.setText(label);

            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (activeMobileCategoryChip == chip) {
                        selectMobileHome();
                        return;
                    }
                    setActiveMobileTab(MOBILE_TAB_HOME);
                    setActiveMobileCategoryChip(chip);
                    setMobileCategoriesVisible(true);
                    hideSuggestions();
                    hideKeyboard();
                    sectionTitle.setVisibility(View.GONE);
                    showSubTabs(View.NO_ID, tabs, true, false);
                    loadVideos(tabs[0].query, label, false);
                }
            });

            mobileCategoriesContainer.addView(chip);
        }
    }

    private void setActiveMobileCategoryChip(Button chip) {
        if (activeMobileCategoryChip != null) {
            activeMobileCategoryChip.setSelected(false);
        }
        activeMobileCategoryChip = chip;
        if (activeMobileCategoryChip != null) {
            activeMobileCategoryChip.setSelected(true);
        }
    }

    private void setMobileCategoriesVisible(boolean visible) {
        if (mobileCategoriesScroll != null) {
            mobileCategoriesScroll.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void adjustMobilePillWidth() {
        if (mobileBottomNav == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int horizontalMargin = Math.round(14f * density);
        int maxPillWidth = Math.round(420f * density);
        int desired = Math.min(screenWidth - (horizontalMargin * 2), maxPillWidth);
        ViewGroup.LayoutParams lp = mobileBottomNav.getLayoutParams();
        if (lp != null && lp.width != desired) {
            lp.width = desired;
            mobileBottomNav.setLayoutParams(lp);
        }
    }

    private void scheduleGlassRefresh() {
        if (isTvMode || glassNavBg == null || glassRefreshScheduled) {
            return;
        }
        glassRefreshScheduled = true;
        mainHandler.postDelayed(refreshGlassRunnable, 60);
    }

    private void setActiveMobileTab(int tabIndex) {
        activeMobileTab = tabIndex;
        if (mobileNavIcons == null || mobileNavLabels == null) {
            return;
        }
        int activeColor = Color.parseColor("#FF2636");
        int inactiveColor = Color.parseColor("#F0F0F0");
        for (int i = 0; i < mobileNavIcons.length; i++) {
            boolean active = (i == tabIndex);
            mobileNavIcons[i].setActive(active);
            mobileNavLabels[i].setTextColor(active ? activeColor : inactiveColor);
            mobileNavLabels[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void selectMobileHome() {
        setActiveMobileTab(MOBILE_TAB_HOME);
        setActiveMobileCategoryChip(null);
        setMobileCategoriesVisible(true);
        hideSuggestions();
        hideKeyboard();
        sectionTitle.setVisibility(View.GONE);
        hideSubTabs();
        loadVideos(null, getString(R.string.section_home));
    }

    private void showMobileProfileDialog() {
        int watchedCount = HistoryRepository.getHistory(this).size();
        final boolean bgEnabled = PlayerHolder.isBackgroundPlayEnabled(this);
        String[] options = new String[]{
                "🔄   Check for Updates (v" + BuildConfig.VERSION_NAME + ")",
                "🎧   Background Play: " + (bgEnabled ? "ON" : "OFF"),
                "🕒   Watch History (" + watchedCount + ")",
                "🗑   Clear Watch History",
                "ℹ   " + getString(R.string.splash_credit)
        };
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.profile_title)
                .setItems(options, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            UpdateManager.showUpdateMenuDialog(MainActivity.this);
                        } else if (which == 1) {
                            boolean next = !bgEnabled;
                            PlayerHolder.setBackgroundPlayEnabled(MainActivity.this, next);
                            if (!next) {
                                PlaybackService.stop(MainActivity.this);
                            } else if (PlayerHolder.hasActiveSession()) {
                                PlaybackService.sync(MainActivity.this);
                            }
                            Toast.makeText(
                                    MainActivity.this,
                                    "Background Play: " + (next ? "ON (screen-off playback active)" : "OFF"),
                                    Toast.LENGTH_SHORT
                            ).show();
                        } else if (which == 2) {
                            setActiveMobileTab(MOBILE_TAB_LIBRARY);
                            setActiveMobileCategoryChip(null);
                            setMobileCategoriesVisible(false);
                            showSubTabs(View.NO_ID, historySubTabs(), false);
                            showWatchHistory();
                        } else if (which == 3) {
                            HistoryRepository.clearHistory(MainActivity.this);
                            Toast.makeText(MainActivity.this, "Watch history cleared", Toast.LENGTH_SHORT).show();
                            if (activeMobileTab == MOBILE_TAB_LIBRARY) {
                                showWatchHistory();
                            }
                        } else {
                            Toast.makeText(
                                    MainActivity.this,
                                    getString(R.string.app_name) + " v" + BuildConfig.VERSION_NAME + " • " + getString(R.string.splash_credit),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                })
                .create();
        dialog.show();
        styleGlassDialogWindow(dialog);
    }

    private void styleGlassDialogWindow(AlertDialog dialog) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.glass_dialog_bg);
        }
    }

    private SubTab[] shortsSubTabs() {
        return new SubTab[]{
                new SubTab("All", "bangla shorts"),
                new SubTab("Trending", "shorts"),
                new SubTab("Comedy", "funny shorts bangla"),
                new SubTab("Music", "song status shorts"),
                new SubTab("Cricket", "cricket shorts"),
                new SubTab("Viral", "viral shorts")
        };
    }

    private void setupSidebar() {
        navEntries = new NavEntry[]{
                new NavEntry(navSearch, "🔍", "🔍   Search"),
                new NavEntry(navHome, "🏠", "🏠   Home"),
                new NavEntry(navMovies, "🎬", "🎬   Movies"),
                new NavEntry(navDrama, "🎭", "🎭   Drama"),
                new NavEntry(navSongs, "🎵", "🎵   Songs"),
                new NavEntry(navCartoons, "📺", "📺   Cartoons"),
                new NavEntry(navSports, "⚽", "⚽   Sports"),
                new NavEntry(navNews, "📰", "📰   News"),
                new NavEntry(navHistory, "🕒", "🕒   History"),
                new NavEntry(navUpdate, "🔄", "🔄   Update"),
                new NavEntry(navExit, "✖", "✖   Exit")
        };

        View.OnFocusChangeListener sidebarFocusListener = new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        setSidebarExpanded(anySidebarHasFocus());
                    }
                });
            }
        };
        for (NavEntry entry : navEntries) {
            entry.button.setOnFocusChangeListener(sidebarFocusListener);
        }

        navSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setActiveNav(navSearch);
                searchInput.requestFocus();
                showKeyboard();
            }
        });

        navHome.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectCategory(navHome, getString(R.string.section_home), homeSubTabs(), true);
            }
        });

        bindCategoryNav(navMovies, "Movies", moviesSubTabs());
        bindCategoryNav(navDrama, "Drama", dramaSubTabs());
        bindCategoryNav(navSongs, "Songs", songsSubTabs());
        bindCategoryNav(navCartoons, "Cartoons", cartoonsSubTabs());
        bindCategoryNav(navSports, "Sports", sportsSubTabs());
        bindCategoryNav(navNews, "News", newsSubTabs());

        navHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setActiveNav(navHistory);
                showSubTabs(navHistory.getId(), historySubTabs(), false);
                showWatchHistory();
            }
        });

        navUpdate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UpdateManager.showUpdateMenuDialog(MainActivity.this);
            }
        });

        navExit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showExitConfirmDialog();
            }
        });

        setSidebarExpanded(false);
    }

    private void showExitConfirmDialog() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Exit " + getString(R.string.app_name) + "?")
                .setMessage("Are you sure you want to exit the app?")
                .setPositiveButton("Exit", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        PlaybackService.stop(MainActivity.this);
                        PlayerHolder.clearAndRelease();
                        finishAffinity();
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
    }

    private void bindCategoryNav(final Button btn, final String title, final SubTab[] tabs) {
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectCategory(btn, title, tabs, true);
            }
        });
    }

    private void selectCategory(Button navBtn, String title, SubTab[] tabs, boolean loadFirstTab) {
        setActiveNav(navBtn);
        hideSuggestions();
        hideKeyboard();
        showSubTabs(navBtn.getId(), tabs, true);
        if (loadFirstTab && tabs.length > 0) {
            loadVideos(tabs[0].query, title);
        }
    }

    private SubTab[] homeSubTabs() {
        return new SubTab[]{
                new SubTab("All", null),
                new SubTab("Bangladeshi", "bangladesh trending videos"),
                new SubTab("Kolkata Bangla", "kolkata bangla trending videos"),
                new SubTab("Viral", "viral trending videos"),
                new SubTab("Comedy", "bangla funny comedy"),
                new SubTab("Tech", "tech review bangla"),
                new SubTab("Podcast", "bangla podcast")
        };
    }

    private SubTab[] moviesSubTabs() {
        return new SubTab[]{
                new SubTab("All", "full movie hd"),
                new SubTab("Bangladeshi", "bangladeshi full movie hd"),
                new SubTab("Kolkata Bangla", "kolkata bangla full movie hd"),
                new SubTab("Hindi", "hindi dubbed full movie hd"),
                new SubTab("South Indian", "south indian hindi dubbed full movie"),
                new SubTab("Action", "action full movie hindi"),
                new SubTab("Hollywood", "hollywood full movie english")
        };
    }

    private SubTab[] dramaSubTabs() {
        return new SubTab[]{
                new SubTab("All", "bangla natok drama"),
                new SubTab("Bangladeshi", "bangladeshi natok 2025 2026"),
                new SubTab("Kolkata Bangla", "kolkata bengali serial drama"),
                new SubTab("Pakistani", "pakistani drama episode"),
                new SubTab("Romantic", "romantic bangla natok"),
                new SubTab("Comedy", "comedy bangla natok"),
                new SubTab("Telefilm", "bangla telefilm")
        };
    }

    private SubTab[] songsSubTabs() {
        return new SubTab[]{
                new SubTab("All", "songs music video"),
                new SubTab("Bangladeshi", "bangladeshi new bangla song"),
                new SubTab("Kolkata Bangla", "kolkata bengali new song"),
                new SubTab("Hindi", "hindi new songs"),
                new SubTab("Lofi / Chill", "lofi chill songs"),
                new SubTab("Islamic", "islamic gojol nasheed"),
                new SubTab("Coke Studio", "coke studio bangla")
        };
    }

    private SubTab[] cartoonsSubTabs() {
        return new SubTab[]{
                new SubTab("All", "kids cartoon"),
                new SubTab("Bangladeshi", "bangladeshi bangla cartoon"),
                new SubTab("Kolkata Bangla", "kolkata bengali cartoon golpo"),
                new SubTab("Meena", "meena cartoon bangla"),
                new SubTab("Tom & Jerry", "tom and jerry cartoon"),
                new SubTab("Motu Patlu", "motu patlu hindi"),
                new SubTab("Rhymes", "kids learning rhymes")
        };
    }

    private SubTab[] sportsSubTabs() {
        return new SubTab[]{
                new SubTab("All", "cricket football highlights"),
                new SubTab("Cricket", "cricket match highlights"),
                new SubTab("Bangladesh", "bangladesh cricket highlights"),
                new SubTab("Football", "football match highlights"),
                new SubTab("IPL / BPL", "bpl ipl cricket highlights"),
                new SubTab("Live", "live cricket match today")
        };
    }

    private SubTab[] newsSubTabs() {
        return new SubTab[]{
                new SubTab("All", "bangla live news"),
                new SubTab("Live TV", "bangla news channel live"),
                new SubTab("Somoy TV", "somoy tv news"),
                new SubTab("Jamuna TV", "jamuna tv news"),
                new SubTab("Channel 24", "channel 24 bangla news"),
                new SubTab("World", "bbc al jazeera live news")
        };
    }

    private SubTab[] islamicSubTabs() {
        return new SubTab[]{
                new SubTab("All", "islamic gojol waz bangla"),
                new SubTab("Gojol", "bangla islamic gojol"),
                new SubTab("Waz", "bangla waz mahfil"),
                new SubTab("Quran", "quran tilawat beautiful"),
                new SubTab("Nasheed", "islamic nasheed"),
                new SubTab("Lecture", "islamic lecture bangla")
        };
    }

    private SubTab[] gamingSubTabs() {
        return new SubTab[]{
                new SubTab("All", "gaming gameplay bangla"),
                new SubTab("Free Fire", "free fire gameplay bangla"),
                new SubTab("PUBG", "pubg mobile gameplay"),
                new SubTab("Minecraft", "minecraft bangla gameplay"),
                new SubTab("GTA V", "gta 5 gameplay"),
                new SubTab("Esports", "gaming esports tournament")
        };
    }

    private SubTab[] historySubTabs() {
        return new SubTab[]{
                new SubTab("Watched", null),
                new SubTab("Clear History", null, true)
        };
    }

    private void showSubTabs(int leftFocusNavId, SubTab[] tabs, final boolean isCategoryFeed) {
        showSubTabs(leftFocusNavId, tabs, isCategoryFeed, false);
    }

    private void showSubTabs(int leftFocusNavId, SubTab[] tabs, final boolean isCategoryFeed, final boolean isShortsFeed) {
        subtabsContainer.removeAllViews();
        activeSubTabButton = null;
        if (tabs == null || tabs.length == 0) {
            hideSubTabs();
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(14 * density);
        int heightPx = Math.round(34 * density);
        int marginEnd = Math.round(8 * density);

        int firstTabId = View.NO_ID;
        for (int i = 0; i < tabs.length; i++) {
            final SubTab tab = tabs[i];
            final Button tabBtn = new Button(this);
            int tabId = View.generateViewId();
            tabBtn.setId(tabId);
            if (i == 0) {
                firstTabId = tabId;
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx
            );
            lp.setMargins(0, 0, marginEnd, 0);
            tabBtn.setLayoutParams(lp);
            tabBtn.setBackgroundResource(R.drawable.btn_tv_bg);
            tabBtn.setTextColor(getResources().getColorStateList(R.color.btn_tv_text));
            tabBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tabBtn.setAllCaps(false);
            tabBtn.setPadding(padH, 0, padH, 0);
            tabBtn.setMinimumWidth(0);
            tabBtn.setMinWidth(0);
            tabBtn.setMinimumHeight(0);
            tabBtn.setMinHeight(0);
            tabBtn.setFocusable(true);
            tabBtn.setNextFocusUpId(R.id.search_input);
            tabBtn.setNextFocusDownId(R.id.video_grid);
            if (i == 0 && leftFocusNavId != View.NO_ID) {
                tabBtn.setNextFocusLeftId(leftFocusNavId);
            }
            tabBtn.setText(tab.label);

            if (i == 0) {
                setActiveSubTab(tabBtn);
            }

            tabBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (tab.isClearHistory) {
                        HistoryRepository.clearHistory(MainActivity.this);
                        showWatchHistory();
                        Toast.makeText(MainActivity.this, "Watch history cleared", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    setActiveSubTab(tabBtn);
                    if (isCategoryFeed) {
                        String baseTitle = sectionTitle.getText().toString();
                        int dotIdx = baseTitle.indexOf(" • ");
                        if (dotIdx > 0 && !baseTitle.startsWith("Home")) {
                            baseTitle = baseTitle.substring(0, dotIdx);
                        } else if (baseTitle.startsWith("Home")) {
                            baseTitle = "Home";
                        }
                        String fullTitle = "All".equals(tab.label) && !"Home".equals(baseTitle)
                                ? baseTitle
                                : baseTitle + " • " + tab.label;
                        loadVideos(tab.query, fullTitle, isShortsFeed);
                    } else {
                        showWatchHistory();
                    }
                }
            });

            subtabsContainer.addView(tabBtn);
        }

        if (firstTabId != View.NO_ID) {
            updateDownFocusTargets(firstTabId);
        }
        subtabsScroll.scrollTo(0, 0);
        subtabsScroll.setVisibility(View.VISIBLE);
    }

    private void hideSubTabs() {
        subtabsScroll.setVisibility(View.GONE);
        subtabsContainer.removeAllViews();
        activeSubTabButton = null;
        updateDownFocusTargets(R.id.video_grid);
        videoGrid.setNextFocusUpId(R.id.search_input);
    }

    private void setActiveSubTab(Button btn) {
        if (activeSubTabButton != null) {
            activeSubTabButton.setSelected(false);
        }
        activeSubTabButton = btn;
        if (activeSubTabButton != null) {
            activeSubTabButton.setSelected(true);
            videoGrid.setNextFocusUpId(activeSubTabButton.getId());
            updateDownFocusTargets(activeSubTabButton.getId());
        }
    }

    private void updateDownFocusTargets(int targetId) {
        if (suggestionsScroll.getVisibility() != View.VISIBLE) {
            searchInput.setNextFocusDownId(targetId);
            btnClear.setNextFocusDownId(targetId);
            btnSearch.setNextFocusDownId(targetId);
        }
    }

    private boolean anySidebarHasFocus() {
        if (!isTvMode || navEntries == null) {
            return false;
        }
        for (NavEntry entry : navEntries) {
            if (entry.button.hasFocus()) {
                return true;
            }
        }
        return false;
    }

    private void setSidebarExpanded(boolean expanded) {
        if (!isTvMode || sidebarScroll == null || sidebarBrandText == null || navEntries == null) {
            return;
        }
        if (isSidebarExpanded == expanded && sidebarBrandText.getVisibility() == (expanded ? View.VISIBLE : View.GONE)) {
            return;
        }
        isSidebarExpanded = expanded;
        float density = getResources().getDisplayMetrics().density;
        int widthPx = Math.round((expanded ? SIDEBAR_EXPANDED_DP : SIDEBAR_COLLAPSED_DP) * density);

        ViewGroup.LayoutParams lp = sidebarScroll.getLayoutParams();
        if (lp.width != widthPx) {
            lp.width = widthPx;
            sidebarScroll.setLayoutParams(lp);
        }
        if (sidebarBrandMark != null) {
            sidebarBrandMark.setVisibility(expanded ? View.GONE : View.VISIBLE);
        }
        sidebarBrandText.setVisibility(expanded ? View.VISIBLE : View.GONE);

        for (NavEntry entry : navEntries) {
            entry.button.setText(expanded ? entry.fullLabel : entry.icon);
        }
    }

    private void setActiveNav(Button btn) {
        if (!isTvMode) {
            return;
        }
        if (activeNavButton != null) {
            activeNavButton.setSelected(false);
        }
        activeNavButton = btn;
        if (activeNavButton != null) {
            activeNavButton.setSelected(true);
            videoGrid.setNextFocusLeftId(activeNavButton.getId());
        }
    }

    private void showWatchHistory() {
        activeRequestId++;
        activeSession = null;
        isLoadingMore = false;
        hasLastLoad = false;
        if (activeFeedFuture != null) {
            activeFeedFuture.cancel(false);
        }
        stopFeedIndicators();
        if (swipeRefresh != null) {
            swipeRefresh.setEnabled(false);
        }
        if (btnRetryFeed != null) {
            btnRetryFeed.setVisibility(View.GONE);
        }
        hideSuggestions();
        hideKeyboard();
        sectionTitle.setVisibility(View.VISIBLE);
        sectionTitle.setText(R.string.section_history);

        List<YouTubeRepository.VideoItem> history = HistoryRepository.getHistory(this);
        adapter.setItems(history);
        if (history.isEmpty()) {
            statusText.setVisibility(View.VISIBLE);
            statusText.setText(R.string.history_empty);
        } else {
            statusText.setVisibility(View.GONE);
            videoGrid.setSelection(0);
            videoGrid.requestFocus();
        }
    }

    private void setupSearchAndSuggestions() {
        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearSearchBox();
            }
        });

        btnSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSearch();
            }
        });

        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_UP)) {
                    runSearch();
                    return true;
                }
                return false;
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String current = s != null ? s.toString().trim() : "";
                if (!isTvMode && btnClear != null) {
                    btnClear.setTextColor(current.isEmpty() ? 0xFF888888 : 0xFFFFFFFF);
                }
                if (suppressSuggestionWatcher) {
                    return;
                }
                scheduleSuggestions(current);
            }
        });
    }

    private void setupGridScrollAndClicks() {
        videoGrid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                YouTubeRepository.VideoItem item = adapter.getItem(position);
                if (item != null && item.url != null) {
                    HistoryRepository.recordWatch(MainActivity.this, item);
                    openInAppPlayer(item, view);
                }
            }
        });

        videoGrid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (!isTvMode && glassNavBg != null) {
                    glassNavBg.refreshGlass();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                if (!isTvMode && glassNavBg != null) {
                    glassNavBg.refreshGlass();
                }
                if (totalItemCount > 0 && (firstVisibleItem + visibleItemCount) >= totalItemCount - 4) {
                    loadMoreVideos();
                }
            }
        });
    }

    private void scheduleSuggestions(final String query) {
        if (pendingSuggestionRunnable != null) {
            mainHandler.removeCallbacks(pendingSuggestionRunnable);
        }
        if (query.length() < 2) {
            hideSuggestions();
            return;
        }

        final int suggestionReqId = ++activeSuggestionId;
        pendingSuggestionRunnable = new Runnable() {
            @Override
            public void run() {
                suggestionExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final List<String> suggestions = YouTubeRepository.fetchSuggestions(query);
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (suggestionReqId != activeSuggestionId || isFinishing()) {
                                        return;
                                    }
                                    showSuggestions(suggestions);
                                }
                            });
                        } catch (Exception ignored) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (suggestionReqId == activeSuggestionId) {
                                        hideSuggestions();
                                    }
                                }
                            });
                        }
                    }
                });
            }
        };
        mainHandler.postDelayed(pendingSuggestionRunnable, SUGGESTION_DEBOUNCE_MS);
    }

    private void showSuggestions(List<String> suggestions) {
        suggestionsContainer.removeAllViews();
        if (suggestions == null || suggestions.isEmpty()) {
            hideSuggestions();
            return;
        }

        int count = Math.min(MAX_SUGGESTIONS, suggestions.size());
        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(14 * density);
        int heightPx = Math.round(34 * density);
        int marginEnd = Math.round(8 * density);

        int downTarget = activeSubTabButton != null ? activeSubTabButton.getId() : R.id.video_grid;
        int firstId = View.NO_ID;
        for (int i = 0; i < count; i++) {
            final String text = suggestions.get(i);
            Button chip = new Button(this);
            int chipId = View.generateViewId();
            chip.setId(chipId);
            if (i == 0) {
                firstId = chipId;
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx
            );
            lp.setMargins(0, 0, marginEnd, 0);
            chip.setLayoutParams(lp);
            chip.setBackgroundResource(R.drawable.suggestion_chip_bg);
            chip.setTextColor(0xFFFFFFFF);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setAllCaps(false);
            chip.setPadding(padH, 0, padH, 0);
            chip.setMinimumWidth(0);
            chip.setMinWidth(0);
            chip.setMinimumHeight(0);
            chip.setMinHeight(0);
            chip.setFocusable(true);
            chip.setNextFocusUpId(R.id.search_input);
            chip.setNextFocusDownId(downTarget);
            chip.setText(text);

            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applySuggestionAndSearch(text);
                }
            });

            suggestionsContainer.addView(chip);
        }

        if (firstId != View.NO_ID) {
            searchInput.setNextFocusDownId(firstId);
            btnClear.setNextFocusDownId(firstId);
            btnSearch.setNextFocusDownId(firstId);
        }
        suggestionsScroll.scrollTo(0, 0);
        suggestionsScroll.setVisibility(View.VISIBLE);
    }

    private void hideSuggestions() {
        suggestionsScroll.setVisibility(View.GONE);
        suggestionsContainer.removeAllViews();
        int downTarget = activeSubTabButton != null ? activeSubTabButton.getId() : R.id.video_grid;
        searchInput.setNextFocusDownId(downTarget);
        btnClear.setNextFocusDownId(downTarget);
        btnSearch.setNextFocusDownId(downTarget);
    }

    private void clearSearchBox() {
        if (pendingSuggestionRunnable != null) {
            mainHandler.removeCallbacks(pendingSuggestionRunnable);
        }
        activeSuggestionId++;
        suppressSuggestionWatcher = true;
        searchInput.setText("");
        suppressSuggestionWatcher = false;
        if (!isTvMode && btnClear != null) {
            btnClear.setTextColor(0xFF888888);
        }
        hideSuggestions();
        searchInput.requestFocus();
    }

    private void applySuggestionAndSearch(String suggestion) {
        setActiveNav(navSearch);
        setActiveMobileCategoryChip(null);
        setMobileCategoriesVisible(false);
        sectionTitle.setVisibility(View.VISIBLE);
        hideSubTabs();
        suppressSuggestionWatcher = true;
        searchInput.setText(suggestion);
        searchInput.setSelection(suggestion.length());
        suppressSuggestionWatcher = false;
        if (!isTvMode && btnClear != null) {
            btnClear.setTextColor(0xFFFFFFFF);
        }

        hideSuggestions();
        hideKeyboard();
        loadVideos(suggestion, getString(R.string.section_search, suggestion));
    }

    private void runSearch() {
        hideSuggestions();
        String query = searchInput.getText().toString().trim();
        if (query.isEmpty()) {
            if (isTvMode) {
                selectCategory(navHome, getString(R.string.section_home), homeSubTabs(), true);
            } else {
                selectMobileHome();
            }
            return;
        }
        setActiveNav(navSearch);
        setActiveMobileCategoryChip(null);
        setMobileCategoriesVisible(false);
        sectionTitle.setVisibility(View.VISIBLE);
        hideSubTabs();
        hideKeyboard();
        loadVideos(query, getString(R.string.section_search, query));
    }

    private void loadVideos(final String searchQuery, final String titleText) {
        loadVideos(searchQuery, titleText, false, false);
    }

    private void loadVideos(final String searchQuery, final String titleText, final boolean isShortsFeed) {
        loadVideos(searchQuery, titleText, isShortsFeed, false);
    }

    private void loadVideos(final String searchQuery, final String titleText,
                            final boolean isShortsFeed, final boolean fromPullRefresh) {
        final int requestId = ++activeRequestId;
        activeSession = null;
        isLoadingMore = false;
        isFeedLoading = true;
        lastSearchQuery = searchQuery;
        lastTitleText = titleText;
        lastIsShortsFeed = isShortsFeed;
        hasLastLoad = true;
        if (activeFeedFuture != null) {
            // Drop queued (not yet running) stale feed work; a running job's
            // result is discarded via requestId when it eventually returns.
            activeFeedFuture.cancel(false);
        }
        if (feedTimeoutRunnable != null) {
            mainHandler.removeCallbacks(feedTimeoutRunnable);
        }

        final boolean isHome = !isShortsFeed && searchQuery == null;
        final List<String> homeSeeds = isHome
                ? HistoryRepository.buildPersonalizedHomeSeeds(this)
                : null;
        final Set<String> skipWatched = isHome
                ? HistoryRepository.getWatchedUrlSet(this)
                : null;
        // Fresh feed every entry/refresh: new rotation seed + soft-exclude what
        // recent Home loads already showed, so new videos come first.
        final Set<String> recentlyShown = isHome
                ? HistoryRepository.getRecentlyShownUrls(this, HistoryRepository.FEED_HOME)
                : null;
        final long rotationSeed = isHome
                ? HistoryRepository.nextFeedRotationSeed(this, HistoryRepository.FEED_HOME)
                : System.currentTimeMillis();
        final String resolvedTitle = (isHome && homeSeeds != null && !homeSeeds.isEmpty())
                ? getString(R.string.section_home_for_you)
                : titleText;

        sectionTitle.setText(resolvedTitle);
        if (btnRetryFeed != null) {
            btnRetryFeed.setVisibility(View.GONE);
        }
        if (swipeRefresh != null) {
            swipeRefresh.setEnabled(true);
            if (!fromPullRefresh) {
                swipeRefresh.setRefreshing(false);
            }
        }
        if (fromPullRefresh) {
            // Keep current videos on screen under the refresh indicator.
            loadingBar.setVisibility(View.GONE);
            statusText.setVisibility(View.GONE);
        } else {
            loadingBar.setVisibility(View.VISIBLE);
            statusText.setVisibility(View.VISIBLE);
            statusText.setText(isHome ? R.string.loading_trending : R.string.loading_search);
        }

        // Never sit on "Loading videos..." forever: surface a retry state.
        feedTimeoutRunnable = new Runnable() {
            @Override
            public void run() {
                if (requestId == activeRequestId && isFeedLoading && !isFinishing()) {
                    activeRequestId++; // discard the late result when it arrives
                    showFeedError(getString(R.string.load_timeout));
                }
            }
        };
        mainHandler.postDelayed(feedTimeoutRunnable, FEED_LOAD_TIMEOUT_MS);

        activeFeedFuture = feedExecutor.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final YouTubeRepository.FeedSession session = new YouTubeRepository.FeedSession(
                            searchQuery, homeSeeds, skipWatched, isShortsFeed,
                            recentlyShown, rotationSeed
                    );
                    final List<YouTubeRepository.VideoItem> items = session.loadInitialBatch();
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (requestId != activeRequestId || isFinishing()) {
                                return;
                            }
                            activeSession = session;
                            stopFeedIndicators();
                            adapter.setItems(items);
                            if (isHome && !items.isEmpty()) {
                                HistoryRepository.recordShown(
                                        MainActivity.this, HistoryRepository.FEED_HOME, items);
                            }
                            if (items.isEmpty()) {
                                statusText.setVisibility(View.VISIBLE);
                                statusText.setText(R.string.no_results);
                                if (btnRetryFeed != null) {
                                    btnRetryFeed.setVisibility(View.VISIBLE);
                                }
                            } else {
                                statusText.setVisibility(View.GONE);
                                videoGrid.setSelection(0);
                                if (isTvMode) {
                                    videoGrid.requestFocus();
                                }
                            }
                            scheduleGlassRefresh();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (requestId != activeRequestId || isFinishing()) {
                                return;
                            }
                            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            showFeedError(getString(R.string.load_error, msg));
                        }
                    });
                }
            }
        });
    }

    private void loadMoreVideos() {
        final YouTubeRepository.FeedSession session = activeSession;
        if (session == null || isLoadingMore || isFeedLoading || !session.hasMore()) {
            return;
        }
        final int requestId = activeRequestId;
        isLoadingMore = true;
        loadingBar.setVisibility(View.VISIBLE);

        activeFeedFuture = feedExecutor.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<YouTubeRepository.VideoItem> more = session.loadNextPage();
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (requestId != activeRequestId || isFinishing()) {
                                return;
                            }
                            isLoadingMore = false;
                            loadingBar.setVisibility(View.GONE);
                            adapter.addItems(more);
                            scheduleGlassRefresh();
                        }
                    });
                } catch (Exception ignored) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (requestId == activeRequestId) {
                                isLoadingMore = false;
                                loadingBar.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            }
        });
    }

    private void openInAppPlayer(YouTubeRepository.VideoItem item) {
        openInAppPlayer(item, null);
    }

    private void openInAppPlayer(YouTubeRepository.VideoItem item, View tappedItemView) {
        isOpeningPlayer = true;
        if (!isTvMode) {
            if (PlayerHolder.hasActiveSession() && item.url != null
                    && !item.url.equals(PlayerHolder.getCurrentUrl())) {
                PlayerHolder.pushPreviousVideo(PlayerHolder.getCurrentUrl(), PlayerHolder.getCurrentTitle());
            }
            if (miniPlayerView != null) {
                miniPlayerView.setPlayer(null);
            }
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URL, item.url);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, item.title);
        if (item.uploader != null) {
            intent.putExtra(PlayerActivity.EXTRA_CHANNEL_NAME, item.uploader);
        }
        if (item.thumbnailUrl != null) {
            intent.putExtra(PlayerActivity.EXTRA_THUMB_URL, item.thumbnailUrl);
        }
        if (!isTvMode && tappedItemView != null) {
            View thumbView = tappedItemView.findViewById(R.id.item_thumb);
            if (thumbView == null) {
                thumbView = tappedItemView;
            }
            if (thumbView.getWidth() > 0 && thumbView.getHeight() > 0) {
                int[] loc = new int[2];
                thumbView.getLocationOnScreen(loc);
                intent.putExtra(PlayerActivity.EXTRA_HERO_X, loc[0]);
                intent.putExtra(PlayerActivity.EXTRA_HERO_Y, loc[1]);
                intent.putExtra(PlayerActivity.EXTRA_HERO_W, thumbView.getWidth());
                intent.putExtra(PlayerActivity.EXTRA_HERO_H, thumbView.getHeight());
            }
        }
        startActivity(intent);
        if (!isTvMode && tappedItemView != null) {
            overridePendingTransition(0, 0);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isTvMode && event.getAction() == KeyEvent.ACTION_DOWN) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_SEARCH) {
                setActiveNav(navSearch);
                searchInput.requestFocus();
                showKeyboard();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO) {
                View target = activeNavButton != null ? activeNavButton : navHome;
                if (target != null) {
                    target.requestFocus();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        handleBackPressed();
    }

    private void handleBackPressed() {
        if (suggestionsScroll.getVisibility() == View.VISIBLE) {
            hideSuggestions();
            return;
        }
        if (isTvMode) {
            if (!anySidebarHasFocus()) {
                View target = activeNavButton != null ? activeNavButton : navHome;
                if (target != null) {
                    target.requestFocus();
                }
                return;
            }
        } else if (activeMobileTab != MOBILE_TAB_HOME || activeMobileCategoryChip != null) {
            selectMobileHome();
            return;
        }
        if (backExitPending) {
            finish();
            return;
        }
        backExitPending = true;
        Toast.makeText(this, R.string.back_again_exit, Toast.LENGTH_SHORT).show();
        mainHandler.removeCallbacks(resetBackExit);
        mainHandler.postDelayed(resetBackExit, 2500);
    }

    private void showKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchInput != null) {
            imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchInput != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }

    @Override
    protected void onDestroy() {
        ThumbnailLoader.setOnLoadedListener(null);
        mainHandler.removeCallbacksAndMessages(null);
        if (!isTvMode) {
            if (miniPlayerView != null) {
                miniPlayerView.setPlayer(null);
            }
            if (isFinishing()) {
                PlaybackService.stop(this);
                PlayerHolder.clearAndRelease();
            }
        }
        feedExecutor.shutdownNow();
        suggestionExecutor.shutdownNow();
        super.onDestroy();
    }
}
