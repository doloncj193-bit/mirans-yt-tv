package com.noredirect.yttv;

import android.os.Build;
import androidx.multidex.MultiDexApplication;

import org.conscrypt.Conscrypt;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.localization.Localization;

import java.security.Security;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/**
 * Application entrypoint: installs Conscrypt TLS 1.2/1.3 provider for Android 4.4 (KitKat)
 * and initializes the shared OkHttpClient + NewPipeExtractor downloader.
 */
public class YtApp extends MultiDexApplication {

    private static OkHttpClient sharedHttpClient;

    @Override
    public void onCreate() {
        super.onCreate();
        installConscrypt();

        sharedHttpClient = buildHttpClient();
        DownloaderImpl downloader = DownloaderImpl.init(sharedHttpClient);
        NewPipe.init(downloader, new Localization("en", "US"));
    }

    private void installConscrypt() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            try {
                Security.insertProviderAt(Conscrypt.newProvider(), 1);
            } catch (Throwable ignored) {
                // Fall back to system security provider if Conscrypt cannot register.
            }
        }
    }

    private OkHttpClient buildHttpClient() {
        return new OkHttpClient.Builder()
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
