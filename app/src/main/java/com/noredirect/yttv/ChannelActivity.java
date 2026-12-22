package com.noredirect.yttv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * YouTube-style Channel Profile Screen: banner, circular avatar, handle, stats,
 * Subscribe toggle, and Home / Videos / Shorts / Playlists tabs.
 */
public class ChannelActivity extends Activity {

    public static final String EXTRA_CHANNEL_URL = "extra_channel_url";
    public static final String EXTRA_CHANNEL_NAME = "extra_channel_name";
    public static final String EXTRA_CHANNEL_AVATAR = "extra_channel_avatar";
    public static final String EXTRA_CHANNEL_SUBS = "extra_channel_subs";

    private static final String[] TAB_NAMES = new String[]{"Home", "Videos", "Shorts", "Playlists"};

    private String channelUrl;
    private String channelName;
    private String channelAvatar;
    private String subscriberText;

    private TextView txtTopTitle;
    private ImageView imgBanner;
    private ImageView imgAvatar;
    private TextView txtName;
    private TextView txtHandle;
    private TextView txtStats;
    private Button btnSubscribe;
    private LinearLayout tabsRow;
    private ProgressBar loadingBar;
    private LinearLayout contentContainer;

    private int activeTab = 0;
    private YouTubeRepository.ChannelProfile profile;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_channel);
        SafeAreaInsetsHelper.applyTopOnly(findViewById(R.id.channel_top_bar));
        SafeAreaInsetsHelper.applyPadding(findViewById(R.id.channel_scroll), false, true);

        channelUrl = getIntent().getStringExtra(EXTRA_CHANNEL_URL);
        channelName = getIntent().getStringExtra(EXTRA_CHANNEL_NAME);
        channelAvatar = getIntent().getStringExtra(EXTRA_CHANNEL_AVATAR);
        subscriberText = getIntent().getStringExtra(EXTRA_CHANNEL_SUBS);
        if (channelName == null || channelName.trim().isEmpty()) {
            channelName = "YouTube Channel";
        }

        txtTopTitle = findViewById(R.id.channel_topbar_title);
        imgBanner = findViewById(R.id.channel_banner);
        imgAvatar = findViewById(R.id.channel_avatar);
        txtName = findViewById(R.id.channel_name);
        txtHandle = findViewById(R.id.channel_handle);
        txtStats = findViewById(R.id.channel_stats);
        btnSubscribe = findViewById(R.id.channel_btn_subscribe);
        tabsRow = findViewById(R.id.channel_tabs_row);
        loadingBar = findViewById(R.id.channel_loading);
        contentContainer = findViewById(R.id.channel_content_container);

        NavIconView iconBack = findViewById(R.id.channel_icon_back);
        iconBack.setIconType(NavIconView.ICON_BACK);
        findViewById(R.id.channel_btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        applyCircularClip(imgAvatar);
        bindHeaderPreview();
        buildTabs();
        loadProfile();
    }

    private void applyCircularClip(final ImageView view) {
        if (view != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            view.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            view.setClipToOutline(true);
        }
    }

    private void bindHeaderPreview() {
        txtTopTitle.setText(channelName);
        txtName.setText(channelName);
        txtHandle.setText("@" + channelName.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", ""));
        txtStats.setText(subscriberText != null && !subscriberText.isEmpty() ? subscriberText : "Loading channel...");
        if (channelAvatar != null && !channelAvatar.isEmpty()) {
            ThumbnailLoader.load(channelAvatar, imgAvatar);
        }
        updateSubscribeButton();
        btnSubscribe.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean subbed = SubscriptionRepository.toggleSubscribe(
                        ChannelActivity.this, channelUrl, channelName, channelAvatar, subscriberText);
                updateSubscribeButton();
                Toast.makeText(ChannelActivity.this,
                        subbed ? "Subscribed to " + channelName : "Unsubscribed",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void updateSubscribeButton() {
        boolean subbed = SubscriptionRepository.isSubscribed(this, channelUrl, channelName);
        btnSubscribe.setText(subbed ? "✓ Subscribed" : "Subscribe");
        btnSubscribe.setBackgroundColor(subbed ? 0xFF282828 : 0xFFFF2636);
    }

    private void buildTabs() {
        tabsRow.removeAllViews();
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER_HORIZONTAL);
            tab.setPadding((int) (16 * d), (int) (10 * d), (int) (16 * d), 0);

            TextView label = new TextView(this);
            label.setText(TAB_NAMES[i]);
            label.setTextSize(14f);
            label.setTypeface(null, i == activeTab ? Typeface.BOLD : Typeface.NORMAL);
            label.setTextColor(i == activeTab ? Color.WHITE : 0xFFAAAAAA);
            tab.addView(label);

            View indicator = new View(this);
            LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, (int) (2.5f * d));
            indLp.topMargin = (int) (8 * d);
            indicator.setBackgroundColor(i == activeTab ? 0xFFFFFFFF : Color.TRANSPARENT);
            tab.addView(indicator, indLp);

            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = index;
                    buildTabs();
                    renderActiveTab();
                }
            });
            tabsRow.addView(tab);
        }
    }

    private void loadProfile() {
        loadingBar.setVisibility(View.VISIBLE);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final YouTubeRepository.ChannelProfile fetched =
                        YouTubeRepository.fetchChannelProfile(channelUrl, channelName, channelAvatar);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        loadingBar.setVisibility(View.GONE);
                        profile = fetched;
                        channelName = fetched.name;
                        if (fetched.avatarUrl != null && !fetched.avatarUrl.isEmpty()) {
                            channelAvatar = fetched.avatarUrl;
                            ThumbnailLoader.load(channelAvatar, imgAvatar);
                        }
                        if (fetched.bannerUrl != null && !fetched.bannerUrl.isEmpty()) {
                            imgBanner.setVisibility(View.VISIBLE);
                            ThumbnailLoader.load(fetched.bannerUrl, imgBanner);
                        } else {
                            imgBanner.setVisibility(View.GONE);
                        }
                        txtTopTitle.setText(fetched.name);
                        txtName.setText(fetched.name);
                        txtHandle.setText(fetched.handle);
                        String subs = fetched.subscriberCount > 0
                                ? formatCompact(fetched.subscriberCount) + " subscribers"
                                : (subscriberText != null && !subscriberText.isEmpty() ? subscriberText : "YouTube Creator");
                        subscriberText = subs;
                        int total = fetched.videos.size() + fetched.shorts.size();
                        txtStats.setText(total > 0 ? subs + " • " + total + "+ videos" : subs);
                        updateSubscribeButton();
                        renderActiveTab();
                    }
                });
            }
        });
    }

    private void renderActiveTab() {
        contentContainer.removeAllViews();
        if (profile == null) {
            return;
        }
        if (activeTab == 0) {
            renderHomeTab();
        } else if (activeTab == 1) {
            renderVideosList(profile.videos, "No videos available.");
        } else if (activeTab == 2) {
            renderShortsGrid(profile.shorts);
        } else {
            renderPlaylists(profile.playlists);
        }
    }

    private void renderHomeTab() {
        if (!profile.videos.isEmpty()) {
            addSectionHeading("Featured Video");
            addVideoCard(profile.videos.get(0));
            if (profile.videos.size() > 1) {
                addSectionHeading("Popular Videos");
                int max = Math.min(profile.videos.size(), 8);
                for (int i = 1; i < max; i++) {
                    addVideoCard(profile.videos.get(i));
                }
            }
        }
        if (!profile.shorts.isEmpty()) {
            addSectionHeading("Shorts");
            renderShortsGrid(profile.shorts.subList(0, Math.min(6, profile.shorts.size())));
        }
        if (profile.videos.isEmpty() && profile.shorts.isEmpty()) {
            addEmptyText("No videos found for this channel.");
        }
    }

    private void renderVideosList(List<YouTubeRepository.VideoItem> list, String emptyMsg) {
        if (list == null || list.isEmpty()) {
            addEmptyText(emptyMsg);
            return;
        }
        for (YouTubeRepository.VideoItem item : list) {
            addVideoCard(item);
        }
    }

    private void addVideoCard(final YouTubeRepository.VideoItem item) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, 0, 0, (int) (14 * d));

        AspectRatioFrameLayout thumbBox = new AspectRatioFrameLayout(this);
        thumbBox.setAspectRatio(16f / 9f);
        thumbBox.setBackgroundColor(0xFF1E1E1E);

        final ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbBox.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ThumbnailLoader.load(item.thumbnailUrl, thumb);

        if (item.durationSeconds > 0) {
            TextView dur = new TextView(this);
            dur.setText(formatDuration(item.durationSeconds));
            dur.setTextColor(Color.WHITE);
            dur.setTextSize(11f);
            dur.setTypeface(null, Typeface.BOLD);
            dur.setBackgroundColor(0xCC000000);
            dur.setPadding((int) (6 * d), (int) (2 * d), (int) (6 * d), (int) (2 * d));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            dlp.setMargins((int) (8 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
            thumbBox.addView(dur, dlp);
        }
        card.addView(thumbBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(item.title != null ? item.title : "");
        title.setTextColor(0xFFF1F1F1);
        title.setTextSize(15f);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, (int) (8 * d), 0, 0);
        card.addView(title);

        TextView meta = new TextView(this);
        String views = item.viewCount > 0 ? formatCompact(item.viewCount) + " views" : "YouTube";
        meta.setText(views);
        meta.setTextColor(0xFFAAAAAA);
        meta.setTextSize(12f);
        meta.setPadding(0, (int) (3 * d), 0, 0);
        card.addView(meta);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openVideo(item, thumb);
            }
        });
        contentContainer.addView(card);
    }

    private void renderShortsGrid(List<YouTubeRepository.VideoItem> list) {
        if (list == null || list.isEmpty()) {
            addEmptyText("No Shorts found for this channel.");
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        int cols = 2;
        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, 0, 0, (int) (10 * d));
                contentContainer.addView(row);
            }
            final YouTubeRepository.VideoItem item = list.get(i);
            AspectRatioFrameLayout cell = new AspectRatioFrameLayout(this);
            cell.setAspectRatio(9f / 16f);
            cell.setBackgroundColor(0xFF1E1E1E);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % cols == 0) {
                clp.rightMargin = (int) (5 * d);
            } else {
                clp.leftMargin = (int) (5 * d);
            }

            final ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ThumbnailLoader.load(item.thumbnailUrl, thumb);

            TextView caption = new TextView(this);
            String views = item.viewCount > 0 ? formatCompact(item.viewCount) + " views" : (item.title != null ? item.title : "Short");
            caption.setText(views);
            caption.setTextColor(Color.WHITE);
            caption.setTextSize(12f);
            caption.setTypeface(null, Typeface.BOLD);
            caption.setMaxLines(2);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setBackgroundColor(0x88000000);
            caption.setPadding((int) (8 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
            cell.addView(caption, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openVideo(item, thumb);
                }
            });
            row.addView(cell, clp);
        }
        if (list.size() % cols != 0 && row != null) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
    }

    private void renderPlaylists(List<YouTubeRepository.ChannelPlaylistItem> list) {
        if (list == null || list.isEmpty()) {
            addEmptyText("No playlists found for this channel.");
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        for (final YouTubeRepository.ChannelPlaylistItem pl : list) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(0, 0, 0, (int) (14 * d));

            AspectRatioFrameLayout thumbBox = new AspectRatioFrameLayout(this);
            thumbBox.setAspectRatio(16f / 9f);
            thumbBox.setBackgroundColor(0xFF1E1E1E);

            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbBox.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ThumbnailLoader.load(pl.thumbnailUrl, thumb);

            TextView badge = new TextView(this);
            badge.setText(pl.streamCount > 0 ? pl.streamCount + " videos" : "Playlist");
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(11f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setBackgroundColor(0xCC000000);
            badge.setPadding((int) (8 * d), (int) (4 * d), (int) (8 * d), (int) (4 * d));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            blp.setMargins((int) (8 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
            thumbBox.addView(badge, blp);
            card.addView(thumbBox);

            TextView title = new TextView(this);
            title.setText(pl.title != null ? pl.title : "Playlist");
            title.setTextColor(Color.WHITE);
            title.setTextSize(15f);
            title.setTypeface(null, Typeface.BOLD);
            title.setPadding(0, (int) (8 * d), 0, 0);
            card.addView(title);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (pl.url != null && !pl.url.isEmpty()) {
                        Intent intent = new Intent(ChannelActivity.this, PlayerActivity.class);
                        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URL, pl.url);
                        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, pl.title);
                        intent.putExtra(PlayerActivity.EXTRA_CHANNEL_NAME, channelName);
                        startActivity(intent);
                    }
                }
            });
            contentContainer.addView(card);
        }
    }

    private void openVideo(YouTubeRepository.VideoItem item, View thumbView) {
        if (item == null || item.url == null) {
            return;
        }
        HistoryRepository.recordWatch(this, item);
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URL, item.url);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, item.title);
        intent.putExtra(PlayerActivity.EXTRA_CHANNEL_NAME, channelName);
        if (item.thumbnailUrl != null) {
            intent.putExtra(PlayerActivity.EXTRA_THUMB_URL, item.thumbnailUrl);
        }
        if (thumbView != null && thumbView.getWidth() > 0 && thumbView.getHeight() > 0) {
            int[] loc = new int[2];
            thumbView.getLocationOnScreen(loc);
            intent.putExtra(PlayerActivity.EXTRA_HERO_X, loc[0]);
            intent.putExtra(PlayerActivity.EXTRA_HERO_Y, loc[1]);
            intent.putExtra(PlayerActivity.EXTRA_HERO_W, thumbView.getWidth());
            intent.putExtra(PlayerActivity.EXTRA_HERO_H, thumbView.getHeight());
        }
        startActivity(intent);
        overridePendingTransition(0, 0);
    }

    private void addSectionHeading(String text) {
        float d = getResources().getDisplayMetrics().density;
        TextView heading = new TextView(this);
        heading.setText(text);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(16f);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(0, (int) (8 * d), 0, (int) (10 * d));
        contentContainer.addView(heading);
    }

    private void addEmptyText(String msg) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextColor(0xFFAAAAAA);
        tv.setTextSize(14f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, (int) (28 * d), 0, (int) (28 * d));
        contentContainer.addView(tv);
    }

    private static String formatCompact(long n) {
        if (n >= 1_000_000L) {
            return String.format(Locale.US, "%.1fM", n / 1_000_000.0);
        }
        if (n >= 1_000L) {
            return String.format(Locale.US, "%.1fK", n / 1_000.0);
        }
        return String.valueOf(n);
    }

    private static String formatDuration(long secs) {
        long h = secs / 3600;
        long m = (secs % 3600) / 60;
        long s = secs % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }
}
