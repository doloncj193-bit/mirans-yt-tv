package com.noredirect.yttv;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import androidx.multidex.MultiDexApplication;

import org.conscrypt.Conscrypt;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.OkHttpClient;

/**
 * Application entrypoint: installs Conscrypt TLS 1.2/1.3 provider for Android 4.4 (KitKat)
 * and initializes a shared OkHttpClient (with IPv4-consistent DNS to avoid YouTube CDN 403s).
 */
public class YtApp extends MultiDexApplication {

    private static OkHttpClient sharedHttpClient;
    private static OkHttpClient feedHttpClient;

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashRecorder();
        installConscrypt();

        sharedHttpClient = buildHttpClient();
        // Feed/extraction calls get short timeouts so one slow source fails fast
        // and the feed can fall through to the next source instead of sitting on
        // "Loading videos...". Media streaming keeps the longer shared timeouts.
        feedHttpClient = sharedHttpClient.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .writeTimeout(12, TimeUnit.SECONDS)
                .callTimeout(18, TimeUnit.SECONDS)
                .build();
        DownloaderImpl downloader = DownloaderImpl.init(feedHttpClient);
        NewPipe.init(downloader, new Localization("en", "BD"), new ContentCountry("BD"));
    }

    private void installConscrypt() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            try {
                Security.insertProviderAt(Conscrypt.newProvider(), 1);
            } catch (Throwable ignored) {
            }
        }
    }

    private OkHttpClient buildHttpClient() {
        Dns ipv4PreferredDns = new Dns() {
            @Override
            public List<InetAddress> lookup(String hostname) throws UnknownHostException {
                List<InetAddress> all = Dns.SYSTEM.lookup(hostname);
                List<InetAddress> v4Only = new ArrayList<>();
                for (InetAddress addr : all) {
                    if (addr instanceof Inet4Address) {
                        v4Only.add(addr);
                    }
                }
                return v4Only.isEmpty() ? all : v4Only;
            }
        };

        return new OkHttpClient.Builder()
                .dns(ipv4PreferredDns)
                .retryOnConnectionFailure(true)
                .readTimeout(30, TimeUnit.SECONDS)
                .connectTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    public static OkHttpClient getSharedHttpClient() {
        return sharedHttpClient;
    }

    public static OkHttpClient getFeedHttpClient() {
        return feedHttpClient != null ? feedHttpClient : sharedHttpClient;
    }

    private void installCrashRecorder() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable ex) {
                try {
                    String trace = Log.getStackTraceString(ex);
                    if (trace.length() > 700) {
                        trace = trace.substring(0, 700);
                    }
                    getSharedPreferences("noredirect_crash", MODE_PRIVATE)
                            .edit()
                            .putString("last_crash", trace)
                            .commit();
                } catch (Throwable ignored) {
                }
                if (prev != null) {
                    prev.uncaughtException(thread, ex);
                }
            }
        });
    }

    public static String consumeLastCrash(Context context) {
        if (context == null) {
            return null;
        }
        android.content.SharedPreferences sp = context.getSharedPreferences("noredirect_crash", MODE_PRIVATE);
        String msg = sp.getString("last_crash", null);
        if (msg != null && !msg.isEmpty()) {
            sp.edit().remove("last_crash").apply();
            return msg;
        }
        return null;
    }
}
