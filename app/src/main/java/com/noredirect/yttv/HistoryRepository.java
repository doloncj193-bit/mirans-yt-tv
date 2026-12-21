package com.noredirect.yttv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores recently watched videos locally in SharedPreferences so users have
 * an instant Watch History tab on Android 4.4 TVs without Google Sign-In.
 */
public final class HistoryRepository {

    private static final String PREFS_NAME = "noredirect_yt_history";
    private static final String KEY_ITEMS = "history_items_v1";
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

    public static synchronized void clearHistory(Context context) {
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY_ITEMS).apply();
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
