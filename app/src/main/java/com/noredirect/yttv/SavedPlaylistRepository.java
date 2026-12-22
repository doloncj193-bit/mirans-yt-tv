package com.noredirect.yttv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local persistence for "Watch Later" and user-created playlists + saved video IDs/URLs.
 */
public final class SavedPlaylistRepository {

    private static final String PREFS_NAME = "noredirect_playlists_v1";
    private static final String KEY_PLAYLISTS = "playlists_json";
    public static final String WATCH_LATER_ID = "watch_later";

    public static class UserPlaylist {
        public final String id;
        public final String name;
        public final List<String> videoUrls;

        public UserPlaylist(String id, String name, List<String> videoUrls) {
            this.id = id;
            this.name = name;
            this.videoUrls = videoUrls;
        }
    }

    private SavedPlaylistRepository() {}

    public static synchronized List<UserPlaylist> getPlaylists(Context context) {
        List<UserPlaylist> playlists = loadPlaylists(context);
        boolean hasWatchLater = false;
        for (UserPlaylist p : playlists) {
            if (WATCH_LATER_ID.equals(p.id)) {
                hasWatchLater = true;
                break;
            }
        }
        if (!hasWatchLater) {
            playlists.add(0, new UserPlaylist(WATCH_LATER_ID, "Watch Later", new ArrayList<String>()));
            savePlaylists(context, playlists);
        }
        return playlists;
    }

    public static synchronized boolean isVideoSavedAnywhere(Context context, String videoUrl) {
        if (context == null || videoUrl == null || videoUrl.trim().isEmpty()) {
            return false;
        }
        String key = normalizeVideoKey(videoUrl);
        for (UserPlaylist p : getPlaylists(context)) {
            if (p.videoUrls.contains(key)) {
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean isInPlaylist(Context context, String playlistId, String videoUrl) {
        if (context == null || playlistId == null || videoUrl == null) {
            return false;
        }
        String key = normalizeVideoKey(videoUrl);
        for (UserPlaylist p : getPlaylists(context)) {
            if (playlistId.equals(p.id)) {
                return p.videoUrls.contains(key);
            }
        }
        return false;
    }

    public static synchronized boolean toggleVideoInPlaylist(Context context, String playlistId, String videoUrl) {
        if (context == null || playlistId == null || videoUrl == null || videoUrl.trim().isEmpty()) {
            return false;
        }
        String key = normalizeVideoKey(videoUrl);
        List<UserPlaylist> playlists = getPlaylists(context);
        boolean added = false;
        for (UserPlaylist p : playlists) {
            if (playlistId.equals(p.id)) {
                if (p.videoUrls.contains(key)) {
                    p.videoUrls.remove(key);
                    added = false;
                } else {
                    p.videoUrls.add(0, key);
                    added = true;
                }
                break;
            }
        }
        savePlaylists(context, playlists);
        return added;
    }

    public static synchronized UserPlaylist createPlaylist(Context context, String name, String initialVideoUrl) {
        if (context == null || name == null || name.trim().isEmpty()) {
            return null;
        }
        List<UserPlaylist> playlists = getPlaylists(context);
        String cleanName = name.trim();
        String id = "pl_" + System.currentTimeMillis();
        List<String> urls = new ArrayList<>();
        if (initialVideoUrl != null && !initialVideoUrl.trim().isEmpty()) {
            urls.add(normalizeVideoKey(initialVideoUrl));
        }
        UserPlaylist created = new UserPlaylist(id, cleanName, urls);
        playlists.add(created);
        savePlaylists(context, playlists);
        return created;
    }

    private static String normalizeVideoKey(String videoUrl) {
        String s = videoUrl.trim();
        int vIdx = s.indexOf("v=");
        if (vIdx >= 0) {
            String sub = s.substring(vIdx + 2);
            int amp = sub.indexOf('&');
            if (amp > 0) {
                sub = sub.substring(0, amp);
            }
            if (!sub.isEmpty()) {
                return sub;
            }
        }
        return s;
    }

    private static List<UserPlaylist> loadPlaylists(Context context) {
        List<UserPlaylist> list = new ArrayList<>();
        if (context == null) {
            return list;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_PLAYLISTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null) {
                    String id = obj.optString("id", "");
                    String name = obj.optString("name", "");
                    JSONArray videos = obj.optJSONArray("videos");
                    List<String> urls = new ArrayList<>();
                    if (videos != null) {
                        for (int j = 0; j < videos.length(); j++) {
                            String u = videos.optString(j, "");
                            if (!u.isEmpty()) {
                                urls.add(u);
                            }
                        }
                    }
                    if (!id.isEmpty() && !name.isEmpty()) {
                        list.add(new UserPlaylist(id, name, urls));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void savePlaylists(Context context, List<UserPlaylist> playlists) {
        if (context == null) {
            return;
        }
        JSONArray arr = new JSONArray();
        for (UserPlaylist p : playlists) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("id", p.id);
                obj.put("name", p.name);
                JSONArray videos = new JSONArray();
                for (String u : p.videoUrls) {
                    videos.put(u);
                }
                obj.put("videos", videos);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PLAYLISTS, arr.toString())
                .apply();
    }
}
