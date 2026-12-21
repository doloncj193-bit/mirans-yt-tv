package com.noredirect.yttv;

import android.os.Build;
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

    @Override
    public void onCreate() {
        super.onCreate();
        installConscrypt();

        sharedHttpClient = buildHttpClient();
        DownloaderImpl downloader = DownloaderImpl.init(sharedHttpClient);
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
                .connectTimeout(25, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    public static OkHttpClient getSharedHttpClient() {
        return sharedHttpClient;
    }
}
