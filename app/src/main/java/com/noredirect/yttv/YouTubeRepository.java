package com.noredirect.yttv;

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
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fetches YouTube trending/search feeds with multi-page pagination,
 * live autocomplete suggestions, and 1080p stream extraction.
 */
public final class YouTubeRepository {

    private static final int INITIAL_TARGET_VIDEOS = 36;
    private static final int MAX_INITIAL_PAGES = 3;

    private YouTubeRepository() {}

    public static class VideoItem {
        public final String title;
        public final String uploader;
        public final String url;
        public final String thumbnailUrl;
        public final long durationSeconds;
        public final long viewCount;

        public VideoItem(String title, String uploader, String url, String thumbnailUrl,
                         long durationSeconds, long viewCount) {
            this.title = title;
            this.uploader = uploader;
            this.url = url;
            this.thumbnailUrl = thumbnailUrl;
            this.durationSeconds = durationSeconds;
            this.viewCount = viewCount;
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

        public QualityOption(String label, int height, String videoUrl, String audioUrl,
                             boolean isVideoOnly, int codecRank, String codecName) {
            this.label = label;
            this.height = height;
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isVideoOnly = isVideoOnly;
            this.codecRank = codecRank;
            this.codecName = codecName;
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
        private final List<String> homeSeeds;
        private int seedIndex = 0;
        private ListExtractor<?> extractor;
        private Page nextPage;
        private boolean fallbackToTrendingSearch = false;
        private final Set<String> seenUrls = new HashSet<>();

        public FeedSession(String searchQuery) throws Exception {
            this(searchQuery, null, null);
        }

        public FeedSession(String searchQuery, List<String> homeSeeds, Set<String> skipWatchedUrls) throws Exception {
            if (skipWatchedUrls != null) {
                this.seenUrls.addAll(skipWatchedUrls);
            }
            if (searchQuery == null || searchQuery.trim().isEmpty()) {
                this.isHomeFeed = true;
                this.homeSeeds = homeSeeds != null ? new ArrayList<>(homeSeeds) : new ArrayList<String>();
                if (!this.homeSeeds.isEmpty()) {
                    this.extractor = ServiceList.YouTube.getSearchExtractor(this.homeSeeds.get(0));
                    this.seedIndex = 1;
                } else {
                    this.extractor = ServiceList.YouTube.getKioskList().getDefaultKioskExtractor();
                }
            } else {
                this.isHomeFeed = false;
                this.homeSeeds = Collections.emptyList();
                this.extractor = ServiceList.YouTube.getSearchExtractor(searchQuery.trim());
            }
        }

        public List<VideoItem> loadInitialBatch() throws Exception {
            extractor.fetchPage();
            ListExtractor.InfoItemsPage<?> page = extractor.getInitialPage();
            List<VideoItem> collected = collectUnique(page.getItems());
            nextPage = page.hasNextPage() ? page.getNextPage() : null;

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
            return nextPage != null || (isHomeFeed && !fallbackToTrendingSearch);
        }

        public List<VideoItem> loadNextPage() throws Exception {
            return fetchNextInternal();
        }

        private List<VideoItem> fetchNextInternal() throws Exception {
            if (nextPage == null) {
                if (isHomeFeed && !fallbackToTrendingSearch) {
                    fallbackToTrendingSearch = true;
                    extractor = ServiceList.YouTube.getSearchExtractor("bangla trending videos today");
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
        AudioStream bestM4a = null;
        AudioStream fallback = null;
        for (AudioStream as : audioStreams) {
            if (as.getContent() == null || as.getContent().isEmpty()) {
                continue;
            }
            if (as.getFormat() == MediaFormat.M4A) {
                if (bestM4a == null || as.getAverageBitrate() > bestM4a.getAverageBitrate()) {
                    bestM4a = as;
                }
            } else if (fallback == null || as.getAverageBitrate() > fallback.getAverageBitrate()) {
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
