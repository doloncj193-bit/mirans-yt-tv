package com.noredirect.yttv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private static final int INITIAL_TARGET_VIDEOS = 36;
    private static final int MAX_INITIAL_PAGES = 3;
    private static final String DEFAULT_HOME_FALLBACK_QUERY = "bangla trending videos today";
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
        public final List<QualityOption> qualities;
        public final List<VideoItem> relatedVideos;

        public PlayableVideo(String title, String uploader,
                             List<QualityOption> qualities, List<VideoItem> relatedVideos) {
            this.title = title;
            this.uploader = uploader;
            this.qualities = qualities;
            this.relatedVideos = relatedVideos;
        }
    }

    /**
     * Stateful paginated session for Home (personalized or localized Trending) or Search feeds.
     * Supports fetching multiple pages initially and loading more on scroll.
     */
    public static class FeedSession {
        private final boolean isHomeFeed;
        private final boolean isShortsFeed;
        private final String shortsQuery;
        private String shortsContinuation;
        private final List<String> homeSeeds;
        private int seedIndex = 0;
        private ListExtractor<?> extractor;
        private Page nextPage;
        private boolean fallbackToTrendingSearch = false;
        private boolean usingTrendingKiosk = false;
        private final Set<String> seenUrls = new HashSet<>();

        public FeedSession(String searchQuery) throws Exception {
            this(searchQuery, null, null, false);
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls) throws Exception {
            this(searchQuery, homeSeeds, skipWatchedUrls, false);
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls, boolean isShortsFeed) throws Exception {
            this.isShortsFeed = isShortsFeed;
            if (skipWatchedUrls != null) {
                this.seenUrls.addAll(skipWatchedUrls);
            }
            if (isShortsFeed) {
                this.isHomeFeed = false;
                this.homeSeeds = Collections.emptyList();
                this.shortsQuery = (searchQuery == null || searchQuery.trim().isEmpty())
                        ? "bangla shorts"
                        : searchQuery.trim();
                this.extractor = null;
            } else if (searchQuery == null || searchQuery.trim().isEmpty()) {
                this.isHomeFeed = true;
                this.shortsQuery = null;
                this.homeSeeds = homeSeeds != null ? new ArrayList<>(homeSeeds) : new ArrayList<String>();
                if (!this.homeSeeds.isEmpty()) {
                    this.extractor = ServiceList.YouTube.getSearchExtractor(this.homeSeeds.get(0));
                    this.seedIndex = 1;
                } else if (!trendingKioskUnavailable) {
                    try {
                        this.extractor = ServiceList.YouTube.getKioskList().getExtractorById("Trending", null);
                        this.usingTrendingKiosk = true;
                    } catch (Exception ignored) {
                        trendingKioskUnavailable = true;
                        this.fallbackToTrendingSearch = true;
                        this.extractor = ServiceList.YouTube.getSearchExtractor(DEFAULT_HOME_FALLBACK_QUERY);
                    }
                } else {
                    this.fallbackToTrendingSearch = true;
                    this.extractor = ServiceList.YouTube.getSearchExtractor(DEFAULT_HOME_FALLBACK_QUERY);
                }
            } else {
                this.isHomeFeed = false;
                this.shortsQuery = null;
                this.homeSeeds = Collections.emptyList();
                this.extractor = ServiceList.YouTube.getSearchExtractor(searchQuery.trim());
            }
        }

        public List<VideoItem> loadInitialBatch() throws Exception {
            if (isShortsFeed) {
                ShortsPage first = fetchShortsPage(shortsQuery, null, seenUrls);
                shortsContinuation = first.continuation;
                List<VideoItem> items = new ArrayList<>(first.items);
                if (items.isEmpty() && !"shorts".equalsIgnoreCase(shortsQuery)) {
                    ShortsPage fallback = fetchShortsPage("shorts", null, seenUrls);
                    shortsContinuation = fallback.continuation;
                    items.addAll(fallback.items);
                }
                return items;
            }
            List<VideoItem> collected;
            try {
                extractor.fetchPage();
                ListExtractor.InfoItemsPage<?> page = extractor.getInitialPage();
                collected = collectUnique(page.getItems());
                nextPage = page.hasNextPage() ? page.getNextPage() : null;
                if (usingTrendingKiosk && collected.isEmpty()) {
                    throw new IllegalStateException("Trending kiosk returned no videos");
                }
            } catch (Exception e) {
                if (isHomeFeed && !fallbackToTrendingSearch) {
                    if (usingTrendingKiosk) {
                        trendingKioskUnavailable = true;
                        usingTrendingKiosk = false;
                    }
                    fallbackToTrendingSearch = true;
                    extractor = ServiceList.YouTube.getSearchExtractor(DEFAULT_HOME_FALLBACK_QUERY);
                    extractor.fetchPage();
                    ListExtractor.InfoItemsPage<?> fallbackPage = extractor.getInitialPage();
                    collected = collectUnique(fallbackPage.getItems());
                    nextPage = fallbackPage.hasNextPage() ? fallbackPage.getNextPage() : null;
                } else {
                    throw e;
                }
            }

            // If personalized Home has multiple watched seeds, mix results from all seeds
            // so Home shows a fresh, varied mix of the user's favorite types of videos.
            if (isHomeFeed && homeSeeds.size() > 1) {
                List<List<VideoItem>> buckets = new ArrayList<>();
                buckets.add(collected);
                while (seedIndex < homeSeeds.size()) {
                    try {
                        SearchExtractor seedEx = ServiceList.YouTube.getSearchExtractor(homeSeeds.get(seedIndex));
                        seedIndex++;
                        seedEx.fetchPage();
                        ListExtractor.InfoItemsPage<?> seedPage = seedEx.getInitialPage();
                        buckets.add(collectUnique(seedPage.getItems()));
                        if (seedPage.hasNextPage()) {
                            extractor = seedEx;
                            nextPage = seedPage.getNextPage();
                        }
                    } catch (Exception ignored) {
                        seedIndex++;
                    }
                }
                List<VideoItem> mixed = interleaveBuckets(buckets);
                if (mixed.size() >= INITIAL_TARGET_VIDEOS || !hasMore()) {
                    return mixed;
                }
                collected = mixed;
            }

            int pagesFetched = 1;
            while (collected.size() < INITIAL_TARGET_VIDEOS && pagesFetched < MAX_INITIAL_PAGES) {
                List<VideoItem> more = fetchNextInternal();
                if (more.isEmpty()) {
                    break;
                }
                collected.addAll(more);
                pagesFetched++;
            }
            if (isHomeFeed && homeSeeds.isEmpty() && collected.size() > 1) {
                // Lightly rotate default Home order so reopening Home doesn't always look identical.
                Collections.shuffle(collected.subList(0, Math.min(12, collected.size())));
            }
            return collected;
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
                return shortsContinuation != null && !shortsContinuation.isEmpty();
            }
            return nextPage != null || (isHomeFeed && !fallbackToTrendingSearch);
        }

        public List<VideoItem> loadNextPage() throws Exception {
            if (isShortsFeed) {
                if (shortsContinuation == null || shortsContinuation.isEmpty()) {
                    return Collections.emptyList();
                }
                ShortsPage next = fetchShortsPage(shortsQuery, shortsContinuation, seenUrls);
                shortsContinuation = next.continuation;
                return next.items;
            }
            return fetchNextInternal();
        }

        private List<VideoItem> fetchNextInternal() throws Exception {
            if (nextPage == null) {
                if (isHomeFeed && !fallbackToTrendingSearch) {
                    fallbackToTrendingSearch = true;
                    extractor = ServiceList.YouTube.getSearchExtractor(DEFAULT_HOME_FALLBACK_QUERY);
                    extractor.fetchPage();
                    ListExtractor.InfoItemsPage<?> fallbackPage = extractor.getInitialPage();
                    nextPage = fallbackPage.hasNextPage() ? fallbackPage.getNextPage() : null;
                    return collectUnique(fallbackPage.getItems());
                }
                return Collections.emptyList();
            }

            ListExtractor.InfoItemsPage<?> page = extractor.getPage(nextPage);
            nextPage = page.hasNextPage() ? page.getNextPage() : null;
            return collectUnique(page.getItems());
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
                        result.add(new VideoItem(
                                s.getName(),
                                s.getUploaderName(),
                                url,
                                pickThumbnailUrl(s.getThumbnails()),
                                s.getDuration(),
                                s.getViewCount()
                        ));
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
        OkHttpClient client = YtApp.getSharedHttpClient();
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
        return new PlayableVideo(info.getName(), info.getUploaderName(), options, related);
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
}
