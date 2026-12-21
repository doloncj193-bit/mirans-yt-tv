package com.noredirect.yttv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Low-memory asynchronous thumbnail loader with LruCache for Android 4.4 TVs.
 */
public final class ThumbnailLoader {

    private static final int CACHE_BYTES = 4 * 1024 * 1024;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Runnable onLoadedListener;

    private ThumbnailLoader() {}

    public static void setOnLoadedListener(Runnable listener) {
        onLoadedListener = listener;
    }

    public static void load(final String url, final ImageView imageView) {
        imageView.setTag(url);
        if (url == null || url.isEmpty()) {
            imageView.setImageDrawable(null);
            return;
        }

        Bitmap cached = CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            imageView.setImageBitmap(cached);
            return;
        }

        imageView.setImageDrawable(null);
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = downloadBitmap(url);
                if (bmp == null) {
                    return;
                }
                CACHE.put(url, bmp);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        Object tag = imageView.getTag();
                        if (url.equals(tag)) {
                            imageView.setImageBitmap(bmp);
                            Runnable listener = onLoadedListener;
                            if (listener != null) {
                                listener.run();
                            }
                        }
                    }
                });
            }
        });
    }

    private static Bitmap downloadBitmap(String url) {
        Request request = new Request.Builder().url(url).build();
        try (Response response = YtApp.getSharedHttpClient().newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                return null;
            }
            byte[] bytes = body.bytes();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);

            opts.inSampleSize = calculateInSampleSize(opts, 320, 180);
            opts.inJustDecodeBounds = false;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int calculateInSampleSize(BitmapFactory.Options opts, int reqW, int reqH) {
        int h = opts.outHeight;
        int w = opts.outWidth;
        int inSampleSize = 1;
        if (h > reqH || w > reqW) {
            int halfH = h / 2;
            int halfW = w / 2;
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2;
            }
        }
        return inSampleSize;
    }
}
