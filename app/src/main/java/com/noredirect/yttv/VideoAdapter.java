package com.noredirect.yttv;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight ListView adapter for displaying YouTube video rows on low-RAM TVs.
 */
public class VideoAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final int itemLayoutRes;
    private final List<YouTubeRepository.VideoItem> items = new ArrayList<>();

    public VideoAdapter(Context context) {
        this(context, R.layout.item_video);
    }

    public VideoAdapter(Context context, int itemLayoutRes) {
        this.inflater = LayoutInflater.from(context);
        this.itemLayoutRes = itemLayoutRes;
    }

    public void setItems(List<YouTubeRepository.VideoItem> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    public void addItems(List<YouTubeRepository.VideoItem> moreItems) {
        if (moreItems != null && !moreItems.isEmpty()) {
            items.addAll(moreItems);
            notifyDataSetChanged();
        }
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public YouTubeRepository.VideoItem getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(itemLayoutRes, parent, false);
            holder = new ViewHolder(convertView);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        YouTubeRepository.VideoItem item = getItem(position);
        holder.title.setText(item.title != null ? item.title : "");
        holder.duration.setText(item.isShort ? "SHORT" : formatDuration(item.durationSeconds));

        String meta = (item.metaOverride != null && !item.metaOverride.isEmpty())
                ? item.metaOverride
                : buildMeta(item.uploader, item.viewCount);
        holder.meta.setText(meta);

        ThumbnailLoader.load(item.thumbnailUrl, holder.thumb);
        return convertView;
    }

    private static String buildMeta(String uploader, long views) {
        StringBuilder sb = new StringBuilder();
        if (uploader != null && !uploader.isEmpty()) {
            sb.append(uploader);
        }
        if (views >= 0) {
            if (sb.length() > 0) {
                sb.append("  •  ");
            }
            sb.append(formatViews(views));
        }
        return sb.toString();
    }

    private static String formatDuration(long seconds) {
        if (seconds <= 0) {
            return "LIVE";
        }
        long hrs = seconds / 3600;
        long mins = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hrs > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        }
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private static String formatViews(long views) {
        if (views >= 1_000_000) {
            return String.format(Locale.US, "%.1fM views", views / 1_000_000.0);
        }
        if (views >= 1_000) {
            return String.format(Locale.US, "%.1fK views", views / 1_000.0);
        }
        return views + " views";
    }

    private static class ViewHolder {
        final ImageView thumb;
        final TextView duration;
        final TextView title;
        final TextView meta;

        ViewHolder(View view) {
            thumb = view.findViewById(R.id.item_thumb);
            duration = view.findViewById(R.id.item_duration);
            title = view.findViewById(R.id.item_title);
            meta = view.findViewById(R.id.item_meta);
        }
    }
}
