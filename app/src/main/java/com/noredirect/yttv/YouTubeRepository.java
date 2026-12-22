package com.noredirect.yttv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Deque;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Fetches YouTube trending/search feeds with multi-page pagination,
 * real Shorts via Innertube search (shortsLockupViewModel),
 * live autocomplete suggestions, and 1080p stream extraction.
 */
public final class YouTubeRepository {

    // Rotating Home discovery/fallback queries: a different starting point and
    // order every entry/refresh, so Home keeps bringing new videos like YouTube.
    private static final String[] HOME_FALLBACK_QUERIES = new String[]{
            "bangla trending videos today",
            "trending videos bangladesh today",
            "bangla viral videos today",
            "bangladesh trending entertainment today",
            "bangla music trending today",
            "cricket trending videos bangladesh",
            "bangla drama trending today",
            "viral videos today"
    };
    private static final String INNERTUBE_SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String WEB_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static volatile boolean trendingKioskUnavailable = false;

    private YouTubeRepository() {}

    public static class VideoItem {
        public final String title;
        public final String uploader;
        public final String url;
        public final String thumbnailUrl;
        public final long durationSeconds;
        public final long viewCount;
        public final boolean isShort;
        public final String metaOverride;

        public VideoItem(String title, String uploader, String url, String thumbnailUrl,
                         long durationSeconds, long viewCount) {
            this(title, uploader, url, thumbnailUrl, durationSeconds, viewCount, false, null);
        }

        public VideoItem(String title, String uploader, String url, String thumbnailUrl,
                         long durationSeconds, long viewCount, boolean isShort, String metaOverride) {
            this.title = title;
            this.uploader = uploader;
            this.url = url;
            this.thumbnailUrl = thumbnailUrl;
            this.durationSeconds = durationSeconds;
            this.viewCount = viewCount;
            this.isShort = isShort;
            this.metaOverride = metaOverride;
        }
    }

    public static class QualityOption {
        public final String label;
        public final int height;
        public final String videoUrl;
        public final String audioUrl;
        public final boolean isVideoOnly;
        public final int codecRank;
        public final String codecName;
        public final boolean isHls;

        public QualityOption(String label, int height, String videoUrl, String audioUrl,
                             boolean isVideoOnly, int codecRank, String codecName) {
            this(label, height, videoUrl, audioUrl, isVideoOnly, codecRank, codecName, false);
        }

        public QualityOption(String label, int height, String videoUrl, String audioUrl,
                             boolean isVideoOnly, int codecRank, String codecName, boolean isHls) {
            this.label = label;
            this.height = height;
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isVideoOnly = isVideoOnly;
            this.codecRank = codecRank;
            this.codecName = codecName;
            this.isHls = isHls;
        }
    }

    public static class PlayableVideo {
        public final String title;
        public final String uploader;
        public final String channelUrl;
        public final String channelAvatarUrl;
        public final long subscriberCount;
        public final long viewCount;
        public final String uploadDateText;
        public final long likeCount;
        public final List<QualityOption> qualities;
        public final List<VideoItem> relatedVideos;

        public PlayableVideo(String title, String uploader,
                             List<QualityOption> qualities, List<VideoItem> relatedVideos) {
            this(title, uploader, null, null, -1L, -1L, null, -1L, qualities, relatedVideos);
        }

        public PlayableVideo(String title, String uploader, String channelUrl, String channelAvatarUrl,
                             long subscriberCount, long viewCount, String uploadDateText, long likeCount,
                             List<QualityOption> qualities, List<VideoItem> relatedVideos) {
            this.title = title;
            this.uploader = uploader;
            this.channelUrl = channelUrl;
            this.channelAvatarUrl = channelAvatarUrl;
            this.subscriberCount = subscriberCount;
            this.viewCount = viewCount;
            this.uploadDateText = uploadDateText;
            this.likeCount = likeCount;
            this.qualities = qualities;
            this.relatedVideos = relatedVideos;
        }
    }

    public static class ChannelPlaylistItem {
        public final String title;
        public final String url;
        public final String thumbnailUrl;
        public final long streamCount;

        public ChannelPlaylistItem(String title, String url, String thumbnailUrl, long streamCount) {
            this.title = title;
            this.url = url;
            this.thumbnailUrl = thumbnailUrl;
            this.streamCount = streamCount;
        }
    }

    public static class ChannelProfile {
        public final String channelUrl;
        public final String name;
        public final String handle;
        public final String avatarUrl;
        public final String bannerUrl;
        public final long subscriberCount;
        public final List<VideoItem> videos;
        public final List<VideoItem> shorts;
        public final List<ChannelPlaylistItem> playlists;

        public ChannelProfile(String channelUrl, String name, String handle, String avatarUrl, String bannerUrl,
                              long subscriberCount, List<VideoItem> videos, List<VideoItem> shorts,
                              List<ChannelPlaylistItem> playlists) {
            this.channelUrl = channelUrl;
            this.name = name;
            this.handle = handle;
            this.avatarUrl = avatarUrl;
            this.bannerUrl = bannerUrl;
            this.subscriberCount = subscriberCount;
            this.videos = videos;
            this.shorts = shorts;
            this.playlists = playlists;
        }
    }

    /**
     * Stateful paginated session for Home (personalized or localized Trending),
     * Search, or Shorts feeds.
     *
     * Freshness model (YouTube-like): every app entry / pull-to-refresh creates a
     * new session with a new rotation seed and the set of URLs shown in recent
     * loads. Query sources and ordering rotate per session, recently shown items
     * are soft-excluded (served last, only as filler), and each source is isolated
     * so one slow/failing/empty source falls through to the next instead of
     * hanging or discarding the whole feed. The first page returns as soon as
     * enough videos are collected; the rest loads via pagination.
     */
    public static class FeedSession {
        private static final int FIRST_PAGE_TARGET = 18;
        private static final int MAX_INITIAL_SOURCES = 3;
        private static final int SHORTS_FIRST_PAGE_TARGET = 8;

        private static class Source {
            final boolean kiosk;
            final String query;

            Source(boolean kiosk, String query) {
                this.kiosk = kiosk;
                this.query = query;
            }
        }

        private final boolean isHomeFeed;
        private final boolean isShortsFeed;
        private final Random random;
        private final Deque<Source> sourceQueue = new ArrayDeque<>();
        private final Deque<String> shortsVariants = new ArrayDeque<>();
        private String shortsQuery;
        private String shortsContinuation;
        private ListExtractor<?> extractor;
        private Page nextPage;
        private Exception lastError;
        /** Hard-excluded (watched) + everything already returned by this session. */
        private final Set<String> seenUrls = new HashSet<>();
        /** Shown in recent loads: excluded unless needed as filler. */
        private final Set<String> softSeenUrls = new HashSet<>();
        private final List<VideoItem> pendingSoftItems = new ArrayList<>();

        public FeedSession(String searchQuery) throws Exception {
            this(searchQuery, null, null, false);
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls) throws Exception {
            this(searchQuery, homeSeeds, skipWatchedUrls, false);
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls,
                           boolean isShortsFeed) throws Exception {
            this(searchQuery, homeSeeds, skipWatchedUrls, isShortsFeed, null,
                    System.currentTimeMillis());
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls,
                           boolean isShortsFeed, Set<String> recentlyShownUrls, long rotationSeed) {
            this.isShortsFeed = isShortsFeed;
            this.random = new Random(rotationSeed);
            if (skipWatchedUrls != null) {
                this.seenUrls.addAll(skipWatchedUrls);
            }
            if (recentlyShownUrls != null) {
                this.softSeenUrls.addAll(recentlyShownUrls);
            }
            if (isShortsFeed) {
                this.isHomeFeed = false;
                String base = (searchQuery == null || searchQuery.trim().isEmpty())
                        ? "bangla shorts"
                        : searchQuery.trim();
                this.shortsQuery = base;
                this.shortsVariants.addAll(rotatedShortsVariants(base));
            } else if (searchQuery == null || searchQuery.trim().isEmpty()) {
                this.isHomeFeed = true;
                List<String> seeds = homeSeeds != null
                        ? new ArrayList<>(homeSeeds) : new ArrayList<String>();
                if (!seeds.isEmpty()) {
                    // Personalized Home: rotate seed order every entry and mix in
                    // rotating discovery queries so it is never the same list twice.
                    Collections.shuffle(seeds, random);
                    for (String discovery : rotatedHomeQueries()) {
                        if (seeds.size() >= 5) {
                            break;
                        }
                        if (!seeds.contains(discovery)) {
                            seeds.add(discovery);
                        }
                    }
                    for (String seed : seeds) {
                        sourceQueue.add(new Source(false, seed));
                    }
                } else {
                    if (!trendingKioskUnavailable) {
                        sourceQueue.add(new Source(true, null));
                    }
                    for (String query : rotatedHomeQueries()) {
                        sourceQueue.add(new Source(false, query));
                    }
                }
            } else {
                this.isHomeFeed = false;
                sourceQueue.add(new Source(false, searchQuery.trim()));
            }
        }

        private List<String> rotatedHomeQueries() {
            List<String> queries = new ArrayList<>();
            Collections.addAll(queries, HOME_FALLBACK_QUERIES);
            Collections.rotate(queries, random.nextInt(queries.size()));
            Collections.shuffle(queries, random);
            return queries;
        }

        private List<String> rotatedShortsVariants(String base) {
            List<String> variants = new ArrayList<>();
            variants.add(base);
            variants.add(base + " viral");
            variants.add(base + " trending");
            variants.add(base + " today");
            if (!"viral shorts".equalsIgnoreCase(base)) {
                variants.add("viral shorts");
            }
            if (!"shorts".equalsIgnoreCase(base)) {
                variants.add("shorts");
            }
            // Rotate the starting variant per entry/refresh, keep the rest as fallback.
            Collections.rotate(variants, random.nextInt(variants.size()));
            return variants;
        }

        public List<VideoItem> loadInitialBatch() throws Exception {
            if (isShortsFeed) {
                return loadInitialShorts();
            }
            List<List<VideoItem>> buckets = new ArrayList<>();
            int freshCount = 0;
            int attempts = 0;
            boolean anySourceSucceeded = false;
            while (!sourceQueue.isEmpty()
                    && attempts < MAX_INITIAL_SOURCES
                    && freshCount < FIRST_PAGE_TARGET) {
                Source source = sourceQueue.poll();
                attempts++;
                try {
                    List<VideoItem> bucket = fetchSourceInitial(source);
                    anySourceSucceeded = true;
                    if (!bucket.isEmpty()) {
                        buckets.add(bucket);
                        freshCount += bucket.size();
                    }
                    // Empty source (e.g. trending kiosk with no videos): fall
                    // through to the next rotating source instead of failing.
                } catch (Exception e) {
                    // Per-source isolation: one failing seed/kiosk/query never
                    // discards videos already collected from other sources.
                    lastError = e;
                    if (source.kiosk) {
                        trendingKioskUnavailable = true;
                    }
                }
            }

            List<VideoItem> collected = interleaveBuckets(buckets);
            if (isHomeFeed && collected.size() > 1) {
                Collections.shuffle(collected, random);
            }
            if (collected.size() < 12) {
                collected.addAll(drainSoftItems(FIRST_PAGE_TARGET - collected.size()));
            }
            if (!collected.isEmpty()) {
                return collected;
            }
            if (anySourceSucceeded && !isHomeFeed) {
                return collected; // genuine empty search result
            }
            if (lastError != null) {
                throw lastError;
            }
            throw new IllegalStateException("No videos returned");
        }

        private List<VideoItem> loadInitialShorts() throws Exception {
            List<VideoItem> fresh = new ArrayList<>();
            int attempts = 0;
            while (!shortsVariants.isEmpty()
                    && attempts < MAX_INITIAL_SOURCES
                    && fresh.size() < SHORTS_FIRST_PAGE_TARGET) {
                String variant = shortsVariants.poll();
                attempts++;
                try {
                    ShortsPage page = fetchShortsPage(variant, null, seenUrls);
                    List<VideoItem> bucket = partitionFresh(page.items);
                    if (!bucket.isEmpty()) {
                        shortsQuery = variant;
                        shortsContinuation = page.continuation;
                        fresh.addAll(bucket);
                    }
                } catch (Exception e) {
                    lastError = e;
                }
            }
            Collections.shuffle(fresh, random);
            if (fresh.size() < SHORTS_FIRST_PAGE_TARGET) {
                fresh.addAll(drainSoftItems(SHORTS_FIRST_PAGE_TARGET - fresh.size()));
            }
            if (!fresh.isEmpty()) {
                return fresh;
            }
            if (lastError != null) {
                throw lastError;
            }
            throw new IllegalStateException("No Shorts returned");
        }

        private List<VideoItem> fetchSourceInitial(Source source) throws Exception {
            ListExtractor<?> ex = source.kiosk
                    ? ServiceList.YouTube.getKioskList().getExtractorById("Trending", null)
                    : ServiceList.YouTube.getSearchExtractor(source.query);
            ex.fetchPage();
            ListExtractor.InfoItemsPage<?> page = ex.getInitialPage();
            List<VideoItem> items = collectUnique(page.getItems());
            // Only adopt the extractor for pagination once it proved it works.
            extractor = ex;
            nextPage = page.hasNextPage() ? page.getNextPage() : null;
            return items;
        }

        private List<VideoItem> interleaveBuckets(List<List<VideoItem>> buckets) {
            List<VideoItem> result = new ArrayList<>();
            int maxLen = 0;
            for (List<VideoItem> b : buckets) {
                if (b.size() > maxLen) {
                    maxLen = b.size();
                }
            }
            for (int i = 0; i < maxLen; i++) {
                for (List<VideoItem> b : buckets) {
                    if (i < b.size()) {
                        result.add(b.get(i));
                    }
                }
            }
            return result;
        }

        public boolean hasMore() {
            if (isShortsFeed) {
                return (shortsContinuation != null && !shortsContinuation.isEmpty())
                        || !shortsVariants.isEmpty()
                        || !pendingSoftItems.isEmpty();
            }
            return nextPage != null || !sourceQueue.isEmpty() || !pendingSoftItems.isEmpty();
        }

        public List<VideoItem> loadNextPage() throws Exception {
            if (isShortsFeed) {
                return loadNextShortsPage();
            }
            while (true) {
                if (nextPage != null && extractor != null) {
                    try {
                        ListExtractor.InfoItemsPage<?> page = extractor.getPage(nextPage);
                        nextPage = page.hasNextPage() ? page.getNextPage() : null;
                        List<VideoItem> items = collectUnique(page.getItems());
                        if (!items.isEmpty()) {
                            return items;
                        }
                        continue; // page was all duplicates/recently shown: keep going
                    } catch (Exception e) {
                        // Pagination failure moves on to the next source instead
                        // of ending the feed or discarding what is on screen.
                        lastError = e;
                        nextPage = null;
                        continue;
                    }
                }
                if (!sourceQueue.isEmpty()) {
                    Source source = sourceQueue.poll();
                    try {
                        List<VideoItem> items = fetchSourceInitial(source);
                        if (!items.isEmpty()) {
                            if (isHomeFeed) {
                                Collections.shuffle(items, random);
                            }
                            return items;
                        }
                    } catch (Exception e) {
                        lastError = e;
                        if (source.kiosk) {
                            trendingKioskUnavailable = true;
                        }
                    }
                    continue;
                }
                return drainSoftItems(FIRST_PAGE_TARGET);
            }
        }

        private List<VideoItem> loadNextShortsPage() {
            while (true) {
                if (shortsContinuation != null && !shortsContinuation.isEmpty()) {
                    try {
                        ShortsPage page = fetchShortsPage(shortsQuery, shortsContinuation, seenUrls);
                        shortsContinuation = page.continuation;
                        List<VideoItem> fresh = partitionFresh(page.items);
                        if (!fresh.isEmpty()) {
                            Collections.shuffle(fresh, random);
                            return fresh;
                        }
                        continue;
                    } catch (Exception e) {
                        lastError = e;
                        shortsContinuation = null;
                        continue;
                    }
                }
                if (!shortsVariants.isEmpty()) {
                    String variant = shortsVariants.poll();
                    try {
                        ShortsPage page = fetchShortsPage(variant, null, seenUrls);
                        List<VideoItem> fresh = partitionFresh(page.items);
                        if (!fresh.isEmpty()) {
                            shortsQuery = variant;
                            shortsContinuation = page.continuation;
                            Collections.shuffle(fresh, random);
                            return fresh;
                        }
                    } catch (Exception e) {
                        lastError = e;
                    }
                    continue;
                }
                return drainSoftItems(SHORTS_FIRST_PAGE_TARGET);
            }
        }

        /** Splits fetched items into fresh (returned) and recently shown (held as filler). */
        private List<VideoItem> partitionFresh(List<VideoItem> items) {
            List<VideoItem> fresh = new ArrayList<>();
            if (items == null) {
                return fresh;
            }
            for (VideoItem item : items) {
                if (item.url != null && softSeenUrls.contains(item.url)) {
                    pendingSoftItems.add(item);
                } else {
                    fresh.add(item);
                }
            }
            return fresh;
        }

        private List<VideoItem> drainSoftItems(int max) {
            List<VideoItem> result = new ArrayList<>();
            if (max <= 0 || pendingSoftItems.isEmpty()) {
                return result;
            }
            Collections.shuffle(pendingSoftItems, random);
            while (!pendingSoftItems.isEmpty() && result.size() < max) {
                result.add(pendingSoftItems.remove(0));
            }
            return result;
        }

        private List<VideoItem> collectUnique(List<?> rawItems) {
            List<VideoItem> result = new ArrayList<>();
            if (rawItems == null) {
                return result;
            }
            for (Object item : rawItems) {
                if (item instanceof StreamInfoItem) {
                    StreamInfoItem s = (StreamInfoItem) item;
                    String url = s.getUrl();
                    if (url != null && seenUrls.add(url)) {
                        VideoItem video = new VideoItem(
                                s.getName(),
                                s.getUploaderName(),
                                url,
                                pickThumbnailUrl(s.getThumbnails()),
                                s.getDuration(),
                                s.getViewCount()
                        );
                        if (softSeenUrls.contains(url)) {
                            pendingSoftItems.add(video);
                        } else {
                            result.add(video);
                        }
                    }
                }
            }
            return result;
        }
    }

    private static class ShortsPage {
        final List<VideoItem> items;
        final String continuation;

        ShortsPage(List<VideoItem> items, String continuation) {
            this.items = items;
            this.continuation = continuation;
        }
    }

    private static ShortsPage fetchShortsPage(String query, String continuation, Set<String> seenUrls) throws Exception {
        OkHttpClient client = YtApp.getFeedHttpClient();
        if (client == null) {
            throw new IllegalStateException("HTTP client not initialized");
        }

        JSONObject clientObj = new JSONObject();
        clientObj.put("clientName", "WEB");
        clientObj.put("clientVersion", "2.20250101.00.00");
        clientObj.put("hl", "en");
        clientObj.put("gl", "BD");

        JSONObject contextObj = new JSONObject();
        contextObj.put("client", clientObj);

        JSONObject payload = new JSONObject();
        payload.put("context", contextObj);
        if (continuation != null && !continuation.isEmpty()) {
            payload.put("continuation", continuation);
        } else {
            payload.put("query", query);
        }

        Request req = new Request.Builder()
                .url(INNERTUBE_SEARCH_URL)
                .header("User-Agent", WEB_USER_AGENT)
                .header("Content-Type", "application/json")
                .header("Accept-Language", "en-US,en;q=0.9")
                .post(RequestBody.create(JSON_MEDIA_TYPE, payload.toString()))
                .build();

        String body;
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("Shorts request failed (HTTP " + resp.code() + ")");
            }
            body = resp.body() != null ? resp.body().string() : "";
        }

        List<VideoItem> items = new ArrayList<>();
        String[] nextToken = new String[1];
        collectShortsLockups(new JSONObject(body), items, seenUrls, nextToken);
        return new ShortsPage(items, nextToken[0]);
    }

    private static void collectShortsLockups(Object node, List<VideoItem> out,
                                             Set<String> seenUrls, String[] outContinuation) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject lockup = obj.optJSONObject("shortsLockupViewModel");
            if (lockup != null) {
                VideoItem item = parseShortsLockup(lockup, seenUrls);
                if (item != null) {
                    out.add(item);
                }
                return;
            }
            JSONObject contItem = obj.optJSONObject("continuationItemRenderer");
            if (contItem != null) {
                JSONObject endpoint = contItem.optJSONObject("continuationEndpoint");
                JSONObject cmd = endpoint != null ? endpoint.optJSONObject("continuationCommand") : null;
                if (cmd != null && "CONTINUATION_REQUEST_TYPE_SEARCH".equals(cmd.optString("request"))) {
                    String token = cmd.optString("token", "");
                    if (!token.isEmpty()) {
                        outContinuation[0] = token;
                    }
                }
                return;
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object child = obj.opt(k);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectShortsLockups(child, out, seenUrls, outContinuation);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                Object child = arr.opt(i);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectShortsLockups(child, out, seenUrls, outContinuation);
                }
            }
        }
    }

    private static VideoItem parseShortsLockup(JSONObject lockup, Set<String> seenUrls) {
        String videoId = "";
        String thumbUrl = null;

        JSONObject onTap = lockup.optJSONObject("onTap");
        JSONObject innertube = onTap != null ? onTap.optJSONObject("innertubeCommand") : null;
        if (innertube != null) {
            JSONObject reel = innertube.optJSONObject("reelWatchEndpoint");
            if (reel != null) {
                videoId = reel.optString("videoId", "");
                JSONObject reelThumb = reel.optJSONObject("thumbnail");
                JSONArray thumbs = reelThumb != null ? reelThumb.optJSONArray("thumbnails") : null;
                if (thumbs != null && thumbs.length() > 0) {
                    thumbUrl = thumbs.optJSONObject(0) != null ? thumbs.optJSONObject(0).optString("url", null) : null;
                }
            }
            if (videoId.isEmpty()) {
                JSONObject meta = innertube.optJSONObject("commandMetadata");
                JSONObject web = meta != null ? meta.optJSONObject("webCommandMetadata") : null;
                String shortPath = web != null ? web.optString("url", "") : "";
                if (shortPath.startsWith("/shorts/")) {
                    videoId = shortPath.substring("/shorts/".length());
                    int qIdx = videoId.indexOf('?');
                    if (qIdx > 0) {
                        videoId = videoId.substring(0, qIdx);
                    }
                }
            }
        }
        if (videoId.isEmpty()) {
            String entityId = lockup.optString("entityId", "");
            if (entityId.startsWith("shorts-shelf-item-")) {
                videoId = entityId.substring("shorts-shelf-item-".length());
            }
        }
        if (videoId.isEmpty()) {
            return null;
        }

        String url = "https://www.youtube.com/watch?v=" + videoId;
        if (!seenUrls.add(url)) {
            return null;
        }

        String title = "";
        String metaText = "YouTube Shorts";
        JSONObject overlay = lockup.optJSONObject("overlayMetadata");
        if (overlay != null) {
            JSONObject primary = overlay.optJSONObject("primaryText");
            if (primary != null) {
                title = primary.optString("content", "").trim();
            }
            JSONObject secondRow = overlay.optJSONObject("secondRow");
            JSONArray parts = secondRow != null ? secondRow.optJSONArray("metadataParts") : null;
            if (parts != null && parts.length() > 0) {
                JSONObject p0 = parts.optJSONObject(0);
                JSONObject t0 = p0 != null ? p0.optJSONObject("text") : null;
                String parsedMeta = t0 != null ? t0.optString("content", "").trim() : "";
                if (!parsedMeta.isEmpty()) {
                    metaText = parsedMeta;
                }
            }
        }
        if (title.isEmpty()) {
            String a11y = lockup.optString("accessibilityText", "").trim();
            if (a11y.endsWith(" - play Short")) {
                a11y = a11y.substring(0, a11y.length() - " - play Short".length()).trim();
            }
            title = a11y.isEmpty() ? "YouTube Short" : a11y;
        }

        JSONObject tvmOuter = lockup.optJSONObject("thumbnailViewModel");
        JSONObject tvmInner = tvmOuter != null ? tvmOuter.optJSONObject("thumbnailViewModel") : null;
        JSONObject img = tvmInner != null ? tvmInner.optJSONObject("image") : null;
        JSONArray sources = img != null ? img.optJSONArray("sources") : null;
        if (sources != null && sources.length() > 0) {
            JSONObject s0 = sources.optJSONObject(0);
            String candidate = s0 != null ? s0.optString("url", null) : null;
            if (candidate != null && !candidate.isEmpty()) {
                thumbUrl = candidate;
            }
        }
        if (thumbUrl == null || thumbUrl.isEmpty()) {
            thumbUrl = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
        }

        return new VideoItem(title, "YouTube Shorts", url, thumbUrl, 0, -1, true, metaText);
    }

    public static List<String> fetchSuggestions(String query) throws Exception {
        if (query == null || query.trim().length() < 2) {
            return Collections.emptyList();
        }
        SuggestionExtractor extractor = ServiceList.YouTube.getSuggestionExtractor();
        List<String> list = extractor.suggestionList(query.trim());
        return list != null ? list : Collections.<String>emptyList();
    }

    public static PlayableVideo fetchPlayableVideo(String videoUrl) throws Exception {
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl);

        String bestAudioUrl = pickBestAudioUrl(info.getAudioStreams());
        Map<Integer, QualityOption> byHeight = new LinkedHashMap<>();

        List<VideoStream> muxed = info.getVideoStreams();
        if (muxed != null) {
            for (VideoStream vs : muxed) {
                if (vs.getContent() == null || vs.getContent().isEmpty()) {
                    continue;
                }
                if (vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) {
                    continue;
                }
                int h = parseResolutionHeight(vs.getResolution());
                if (h <= 0) {
                    continue;
                }
                int rank = getCodecRank(vs);
                QualityOption existing = byHeight.get(h);
                if (existing == null || rank > existing.codecRank) {
                    byHeight.put(h, new QualityOption(
                            h + "p", h, vs.getContent(), null, false, rank, safeCodec(vs)
                    ));
                }
            }
        }

        List<VideoStream> videoOnly = info.getVideoOnlyStreams();
        if (videoOnly != null && bestAudioUrl != null) {
            for (VideoStream vs : videoOnly) {
                if (vs.getContent() == null || vs.getContent().isEmpty()) {
                    continue;
                }
                if (vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) {
                    continue;
                }
                int h = parseResolutionHeight(vs.getResolution());
                if (h <= 0 || h > 1080) {
                    continue;
                }
                int rank = getCodecRank(vs);
                QualityOption existing = byHeight.get(h);
                // Keep muxed streams if already present; otherwise pick highest-compatibility codec (avc1 > vp9 > av01).
                if (existing == null || (existing.isVideoOnly && rank > existing.codecRank)) {
                    byHeight.put(h, new QualityOption(
                            h + "p", h, vs.getContent(), bestAudioUrl, true, rank, safeCodec(vs)
                    ));
                }
            }
        }

        List<QualityOption> options = new ArrayList<>(byHeight.values());
        Collections.sort(options, new Comparator<QualityOption>() {
            @Override
            public int compare(QualityOption a, QualityOption b) {
                return Integer.compare(b.height, a.height);
            }
        });

        String hlsUrl = info.getHlsUrl();
        boolean isLive = info.getStreamType() == StreamType.LIVE_STREAM
                || info.getStreamType() == StreamType.AUDIO_LIVE_STREAM;
        if (hlsUrl != null && !hlsUrl.isEmpty()) {
            if (isLive) {
                options.add(0, new QualityOption("LIVE", 720, hlsUrl, null, false, 100, "hls", true));
            } else {
                // Native YouTube HLS master playlist serves synced H.264/AAC segments with HTTP 200
                // and avoids VisionOS progressive Range 403 limits on long movies & series.
                List<QualityOption> hlsOptions = new ArrayList<>();
                hlsOptions.add(new QualityOption("1080p", 1080, hlsUrl, null, false, 100, "hls", true));
                hlsOptions.add(new QualityOption("720p", 720, hlsUrl, null, false, 100, "hls", true));
                hlsOptions.add(new QualityOption("480p", 480, hlsUrl, null, false, 100, "hls", true));
                hlsOptions.add(new QualityOption("360p", 360, hlsUrl, null, false, 100, "hls", true));
                hlsOptions.addAll(options);
                options = hlsOptions;
            }
        }

        List<VideoItem> related = toVideoItems(info.getRelatedItems());
        String channelUrl = info.getUploaderUrl();
        String channelAvatar = pickThumbnailUrl(info.getUploaderAvatars());
        long subCount = info.getUploaderSubscriberCount();
        long views = info.getViewCount();
        String uploadDate = info.getTextualUploadDate();
        long likes = info.getLikeCount();
        return new PlayableVideo(
                info.getName(),
                info.getUploaderName(),
                channelUrl,
                channelAvatar,
                subCount,
                views,
                uploadDate,
                likes,
                options,
                related
        );
    }

    private static int getCodecRank(VideoStream vs) {
        int fpsBonus = (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.LOLLIPOP
                && vs.getFps() > 0 && vs.getFps() <= 30) ? 5 : 0;
        String codec = vs.getCodec();
        if (codec != null) {
            String lower = codec.toLowerCase();
            if (lower.startsWith("avc") || lower.contains("h264")) {
                return 30 + fpsBonus; // H.264: universal hardware decoder support on Android 4.4+ TVs & phones
            }
            if (lower.startsWith("vp9") || lower.startsWith("vp09") || lower.startsWith("vp8")) {
                return 20 + fpsBonus; // VP9/VP8: supported on most phones & newer TVs
            }
            if (lower.startsWith("av01")) {
                return 5; // AV1: rarely supported in hardware on older TVs/phones
            }
        }
        if (vs.getFormat() == MediaFormat.WEBM) {
            return 15 + fpsBonus;
        }
        return (vs.getFormat() == MediaFormat.MPEG_4 ? 10 : 1) + fpsBonus;
    }

    private static String safeCodec(VideoStream vs) {
        return vs.getCodec() != null ? vs.getCodec() : "unknown";
    }

    private static String pickBestAudioUrl(List<AudioStream> audioStreams) {
        if (audioStreams == null || audioStreams.isEmpty()) {
            return null;
        }
        boolean preferModerateBitrate = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.LOLLIPOP;
        AudioStream bestM4a = null;
        AudioStream fallback = null;
        for (AudioStream as : audioStreams) {
            if (as.getContent() == null || as.getContent().isEmpty()) {
                continue;
            }
            if (as.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) {
                continue;
            }
            int br = as.getAverageBitrate();
            if (as.getFormat() == MediaFormat.M4A) {
                if (bestM4a == null) {
                    bestM4a = as;
                } else if (preferModerateBitrate) {
                    // On Android 4.4 low-RAM TVs, pick stable ~128kbps AAC over huge bitrates.
                    int curDiff = Math.abs(bestM4a.getAverageBitrate() - 128);
                    int newDiff = Math.abs(br - 128);
                    if (newDiff < curDiff) {
                        bestM4a = as;
                    }
                } else if (br > bestM4a.getAverageBitrate()) {
                    bestM4a = as;
                }
            } else if (fallback == null || br > fallback.getAverageBitrate()) {
                fallback = as;
            }
        }
        if (bestM4a != null) {
            return bestM4a.getContent();
        }
        return fallback != null ? fallback.getContent() : null;
    }

    private static int parseResolutionHeight(String resolution) {
        if (resolution == null) {
            return 0;
        }
        String digits = resolution.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<VideoItem> toVideoItems(List<?> items) {
        List<VideoItem> result = new ArrayList<>();
        if (items == null) {
            return result;
        }
        for (Object item : items) {
            if (item instanceof StreamInfoItem) {
                StreamInfoItem s = (StreamInfoItem) item;
                result.add(new VideoItem(
                        s.getName(),
                        s.getUploaderName(),
                        s.getUrl(),
                        pickThumbnailUrl(s.getThumbnails()),
                        s.getDuration(),
                        s.getViewCount()
                ));
            }
        }
        return result;
    }

    private static String pickThumbnailUrl(List<Image> thumbnails) {
        if (thumbnails == null || thumbnails.isEmpty()) {
            return null;
        }
        Image best = thumbnails.get(0);
        for (Image img : thumbnails) {
            if (img.getWidth() >= 320 && img.getWidth() <= 640) {
                best = img;
                break;
            }
        }
        return best.getUrl();
    }

    public static ChannelProfile fetchChannelProfile(String channelUrl, String fallbackName, String fallbackAvatar) {
        String name = (fallbackName != null && !fallbackName.trim().isEmpty()) ? fallbackName.trim() : "YouTube Channel";
        String handle = "@" + name.toLowerCase().replaceAll("[^a-z0-9]", "");
        String avatar = fallbackAvatar;
        String banner = null;
        long subs = -1L;
        List<VideoItem> videos = new ArrayList<>();
        List<VideoItem> shorts = new ArrayList<>();
        List<ChannelPlaylistItem> playlists = new ArrayList<>();

        if (channelUrl != null && !channelUrl.trim().isEmpty()) {
            try {
                ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl.trim());
                if (info.getName() != null && !info.getName().isEmpty()) {
                    name = info.getName();
                }
                String av = pickThumbnailUrl(info.getAvatars());
                if (av != null && !av.isEmpty()) {
                    avatar = av;
                }
                banner = pickBannerUrl(info.getBanners());
                subs = info.getSubscriberCount();
                String url = info.getUrl();
                if (url != null && url.contains("/@")) {
                    handle = url.substring(url.indexOf("/@") + 1);
                    int slash = handle.indexOf('/');
                    if (slash > 0) {
                        handle = handle.substring(0, slash);
                    }
                }
                List<ListLinkHandler> tabs = info.getTabs();
                if (tabs != null) {
                    for (ListLinkHandler tab : tabs) {
                        try {
                            List<String> filters = tab.getContentFilters();
                            if (filters != null && filters.contains(ChannelTabs.VIDEOS)) {
                                ChannelTabInfo tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, tab);
                                videos.addAll(toVideoItems(tabInfo.getRelatedItems()));
                            } else if (filters != null && filters.contains(ChannelTabs.SHORTS)) {
                                ChannelTabInfo tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, tab);
                                for (Object item : tabInfo.getRelatedItems()) {
                                    if (item instanceof StreamInfoItem) {
                                        StreamInfoItem s = (StreamInfoItem) item;
                                        shorts.add(new VideoItem(
                                                s.getName(),
                                                s.getUploaderName() != null ? s.getUploaderName() : name,
                                                s.getUrl(),
                                                pickThumbnailUrl(s.getThumbnails()),
                                                s.getDuration(),
                                                s.getViewCount(),
                                                true,
                                                null
                                        ));
                                    }
                                }
                            } else if (filters != null && filters.contains(ChannelTabs.PLAYLISTS)) {
                                ChannelTabInfo tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, tab);
                                for (Object item : tabInfo.getRelatedItems()) {
                                    if (item instanceof PlaylistInfoItem) {
                                        PlaylistInfoItem p = (PlaylistInfoItem) item;
                                        playlists.add(new ChannelPlaylistItem(
                                                p.getName(),
                                                p.getUrl(),
                                                pickThumbnailUrl(p.getThumbnails()),
                                                p.getStreamCount()
                                        ));
                                    }
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Clean fallback via search if channel URL was missing or tabs yielded no videos
        if (videos.isEmpty() && !name.isEmpty()) {
            try {
                FeedSession fallback = new FeedSession(name);
                videos.addAll(fallback.loadInitialBatch());
            } catch (Exception ignored) {
            }
        }
        return new ChannelProfile(
                channelUrl != null ? channelUrl : "",
                name,
                handle,
                avatar,
                banner,
                subs,
                videos,
                shorts,
                playlists
        );
    }

    private static String pickBannerUrl(List<Image> banners) {
        if (banners == null || banners.isEmpty()) {
            return null;
        }
        Image best = banners.get(0);
        for (Image img : banners) {
            if (img.getWidth() > best.getWidth()) {
                best = img;
            }
        }
        return best.getUrl();
    }
}
