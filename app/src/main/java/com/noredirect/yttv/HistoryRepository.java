package com.noredirect.yttv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stores watch history and channel/topic watch frequencies locally
 * so the Home feed automatically adapts to what the user watches most.
 */
public final class HistoryRepository {

    private static final String PREFS_NAME = "noredirect_yt_history";
    private static final String KEY_ITEMS = "history_items_v1";
    private static final String KEY_CHANNEL_COUNTS = "channel_counts_v1";
    private static final int MAX_HISTORY = 40;

    private HistoryRepository() {}

    public static synchronized void recordWatch(Context context, YouTubeRepository.VideoItem item) {
        if (context == null || item == null || item.url == null || item.url.isEmpty()) {
            return;
        }
        List<YouTubeRepository.VideoItem> current = getHistory(context);
        List<YouTubeRepository.VideoItem> updated = new ArrayList<>();
        updated.add(item);

        for (YouTubeRepository.VideoItem existing : current) {
            if (!item.url.equals(existing.url)) {
                updated.add(existing);
            }
            if (updated.size() >= MAX_HISTORY) {
                break;
            }
        }
        save(context, updated);
        incrementChannelCount(context, item.uploader);
    }

    public static synchronized List<YouTubeRepository.VideoItem> getHistory(Context context) {
        List<YouTubeRepository.VideoItem> list = new ArrayList<>();
        if (context == null) {
            return list;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_ITEMS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String url = o.optString("url", "");
                if (url.isEmpty()) {
                    continue;
                }
                list.add(new YouTubeRepository.VideoItem(
                        o.optString("title", ""),
                        o.optString("uploader", ""),
                        url,
                        o.optString("thumb", ""),
                        o.optLong("duration", 0L),
                        o.optLong("views", -1L)
                ));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static synchronized Set<String> getWatchedUrlSet(Context context) {
        Set<String> set = new HashSet<>();
        for (YouTubeRepository.VideoItem item : getHistory(context)) {
            if (item.url != null) {
                set.add(item.url);
            }
        }
        return set;
    }

    /**
     * Builds personalized search seeds from the user's most-watched channels and
     * recently watched video topics, lightly shuffled so Home feels fresh on each launch.
     */
    public static synchronized List<String> buildPersonalizedHomeSeeds(Context context) {
        List<String> seeds = new ArrayList<>();
        if (context == null) {
            return seeds;
        }

        // 1) Top channels by watch count
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String rawCounts = prefs.getString(KEY_CHANNEL_COUNTS, "{}");
        List<Map.Entry<String, Integer>> topChannels = new ArrayList<>();
        try {
            JSONObject obj = new JSONObject(rawCounts);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                int count = obj.optInt(k, 0);
                if (count > 0 && !k.trim().isEmpty()) {
                    topChannels.add(new HashMap.SimpleEntry<>(k.trim(), count));
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(topChannels, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return Integer.compare(b.getValue(), a.getValue());
            }
        });
        for (int i = 0; i < Math.min(3, topChannels.size()); i++) {
            seeds.add(topChannels.get(i).getKey());
        }

        // 2) Topic keywords from recently watched titles
        List<YouTubeRepository.VideoItem> history = getHistory(context);
        for (int i = 0; i < Math.min(4, history.size()); i++) {
            String topic = extractSearchTopic(history.get(i).title);
            if (topic != null && !seeds.contains(topic)) {
                seeds.add(topic);
            }
            if (seeds.size() >= 5) {
                break;
            }
        }

        if (seeds.size() > 1) {
            Collections.shuffle(seeds);
        }
        return seeds.size() > 3 ? new ArrayList<>(seeds.subList(0, 3)) : seeds;
    }

    private static String extractSearchTopic(String title) {
        if (title == null) {
            return null;
        }
        // Keep clean alphanumeric/Bengali words up to first separator or 4 words.
        String cleaned = title.split("[|\\(\\)\\[\\]\\-:]")[0].trim();
        String[] parts = cleaned.split("\\s+");
        if (parts.length == 0 || cleaned.length() < 3) {
            return null;
        }
        int take = Math.min(4, parts.length);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < take; i++) {
            if (i > 0) sb.append(' ');
            sb.append(parts[i]);
        }
        String res = sb.toString().trim();
        return res.length() >= 3 ? res : null;
    }

    private static void incrementChannelCount(Context context, String uploader) {
        if (uploader == null || uploader.trim().isEmpty()) {
            return;
        }
        String key = uploader.trim();
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            JSONObject obj = new JSONObject(prefs.getString(KEY_CHANNEL_COUNTS, "{}"));
            obj.put(key, obj.optInt(key, 0) + 1);
            prefs.edit().putString(KEY_CHANNEL_COUNTS, obj.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized void clearHistory(Context context) {
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY_ITEMS).remove(KEY_CHANNEL_COUNTS).apply();
    }

    private static void save(Context context, List<YouTubeRepository.VideoItem> items) {
        JSONArray arr = new JSONArray();
        for (YouTubeRepository.VideoItem item : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("title", item.title != null ? item.title : "");
                o.put("uploader", item.uploader != null ? item.uploader : "");
                o.put("url", item.url);
                o.put("thumb", item.thumbnailUrl != null ? item.thumbnailUrl : "");
                o.put("duration", item.durationSeconds);
                o.put("views", item.viewCount);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply();
    }
}
