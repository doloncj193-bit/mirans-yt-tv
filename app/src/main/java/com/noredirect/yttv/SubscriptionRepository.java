package com.noredirect.yttv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local persistence for subscribed YouTube channels.
 */
public final class SubscriptionRepository {

    private static final String PREFS_NAME = "noredirect_subscriptions_v1";
    private static final String KEY_SUBSCRIPTIONS = "subscriptions_json";

    public static class ChannelSub {
        public final String key;
        public final String channelUrl;
        public final String name;
        public final String avatarUrl;
        public final String subscriberText;

        public ChannelSub(String key, String channelUrl, String name, String avatarUrl, String subscriberText) {
            this.key = key;
            this.channelUrl = channelUrl;
            this.name = name;
            this.avatarUrl = avatarUrl;
            this.subscriberText = subscriberText;
        }
    }

    private SubscriptionRepository() {}

    public static String normalizeKey(String channelUrl, String channelName) {
        if (channelUrl != null && !channelUrl.trim().isEmpty()) {
            return channelUrl.trim();
        }
        if (channelName != null && !channelName.trim().isEmpty()) {
            return "name:" + channelName.trim().toLowerCase();
        }
        return "";
    }

    public static synchronized boolean isSubscribed(Context context, String channelUrl, String channelName) {
        if (context == null) {
            return false;
        }
        String key = normalizeKey(channelUrl, channelName);
        if (key.isEmpty()) {
            return false;
        }
        for (ChannelSub sub : loadList(context)) {
            if (key.equals(sub.key)) {
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean toggleSubscribe(Context context, String channelUrl, String channelName,
                                                       String avatarUrl, String subscriberText) {
        if (context == null) {
            return false;
        }
        String key = normalizeKey(channelUrl, channelName);
        if (key.isEmpty()) {
            return false;
        }
        List<ChannelSub> list = loadList(context);
        for (int i = 0; i < list.size(); i++) {
            if (key.equals(list.get(i).key)) {
                list.remove(i);
                saveList(context, list);
                return false;
            }
        }
        list.add(0, new ChannelSub(
                key,
                channelUrl != null ? channelUrl : "",
                channelName != null ? channelName : "Channel",
                avatarUrl != null ? avatarUrl : "",
                subscriberText != null ? subscriberText : ""
        ));
        saveList(context, list);
        return true;
    }

    private static List<ChannelSub> loadList(Context context) {
        List<ChannelSub> list = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_SUBSCRIPTIONS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null) {
                    String key = obj.optString("key", "");
                    if (!key.isEmpty()) {
                        list.add(new ChannelSub(
                                key,
                                obj.optString("url", ""),
                                obj.optString("name", ""),
                                obj.optString("avatar", ""),
                                obj.optString("subs", "")
                        ));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void saveList(Context context, List<ChannelSub> list) {
        JSONArray arr = new JSONArray();
        for (ChannelSub sub : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("key", sub.key);
                obj.put("url", sub.channelUrl);
                obj.put("name", sub.name);
                obj.put("avatar", sub.avatarUrl);
                obj.put("subs", sub.subscriberText);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SUBSCRIPTIONS, arr.toString())
                .apply();
    }
}
