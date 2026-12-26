package com.noredirect.yttv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Checks remote version.json (with raw GitHub fallback to bypass stale CDN cache),
 * downloads the APK reliably on slow TV Wi-Fi, handles Android 4.4 (API 19) file permissions,
 * and launches Android's installer cleanly with clear error feedback.
 */
public final class UpdateManager {

    public static final String VERSION_JSON_URL =
            "https://github.com/doloncj193-bit/mirans-yt-tv/releases/latest/download/version.json";
    private static final String RAW_VERSION_JSON_URL =
            "https://raw.githubusercontent.com/doloncj193-bit/mirans-yt-tv/main/version.json";
    private static final String RELEASE_APK_TEMPLATE =
            "https://github.com/doloncj193-bit/mirans-yt-tv/releases/download/v%s/app-release.apk";

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long AUTO_CHECK_COOLDOWN_MS = 10 * 60 * 1000L;

    private static long lastAutoCheckAtMs = 0L;
    private static boolean isPopupShowing = false;
    private static boolean dismissedInSession = false;

    private UpdateManager() {}

    public static boolean isConfigured() {
        return VERSION_JSON_URL.startsWith("http") && !VERSION_JSON_URL.contains("YOUR_GITHUB_USERNAME");
    }

    public static void checkSilentlyOnStartup(Activity activity) {
        if (!isConfigured() || dismissedInSession || isPopupShowing) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoCheckAtMs < AUTO_CHECK_COOLDOWN_MS) {
            return;
        }
        lastAutoCheckAtMs = now;
        checkForUpdate(activity, true);
    }

    public static void showUpdateMenuDialog(final Activity activity) {
        checkForUpdate(activity, false);
    }

    private static JSONObject fetchVersionJsonWithFallback(OkHttpClient client, String baseUrl) throws Exception {
        try {
            return fetchVersionJson(client, baseUrl);
        } catch (SSLException sslEx) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                return fetchVersionJson(buildLegacyGitHubClient(client), baseUrl);
            }
            throw sslEx;
        }
    }

    private static OkHttpClient buildLegacyGitHubClient(OkHttpClient base) throws Exception {
        X509TrustManager legacyTrust = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(null, new TrustManager[]{legacyTrust}, new SecureRandom());
        SSLSocketFactory sslFactory = sslContext.getSocketFactory();
        return base.newBuilder()
                .sslSocketFactory(sslFactory, legacyTrust)
                .hostnameVerifier(new HostnameVerifier() {
                    @Override
                    public boolean verify(String hostname, SSLSession session) {
                        if (hostname == null) {
                            return false;
                        }
                        String h = hostname.toLowerCase();
                        return h.equals("github.com")
                                || h.endsWith(".github.com")
                                || h.equals("githubusercontent.com")
                                || h.endsWith(".githubusercontent.com");
                    }
                })
                .build();
    }

    private static JSONObject fetchVersionJson(OkHttpClient client, String baseUrl) throws Exception {
        String url = baseUrl + (baseUrl.contains("?") ? "&" : "?") + "ts=" + System.currentTimeMillis();
        Request req = new Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache, no-store")
                .header("Pragma", "no-cache")
                .build();
        try (Response res = client.newCall(req).execute()) {
            ResponseBody body = res.body();
            if (!res.isSuccessful() || body == null) {
                throw new IllegalStateException("HTTP " + res.code());
            }
            return new JSONObject(body.string());
        }
    }

    @SuppressWarnings("deprecation")
    public static void checkForUpdate(final Activity activity, final boolean silent) {
        if (!isConfigured()) {
            if (!silent && !activity.isFinishing()) {
                showUpToDatePopup(activity);
            }
            return;
        }

        final ProgressDialog checkingDialog;
        if (!silent) {
            checkingDialog = new ProgressDialog(activity);
            checkingDialog.setTitle(R.string.update_menu_title);
            checkingDialog.setMessage(activity.getString(R.string.checking_updates));
            checkingDialog.setCancelable(true);
            checkingDialog.show();
        } else {
            checkingDialog = null;
        }

        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    OkHttpClient client = YtApp.getSharedHttpClient();
                    JSONObject json = null;
                    Exception lastError = null;
                    try {
                        json = fetchVersionJsonWithFallback(client, VERSION_JSON_URL);
                    } catch (Exception e) {
                        lastError = e;
                    }

                    // Fall back to raw main branch JSON if release latest alias failed or served a stale CDN copy.
                    if (json == null || json.optInt("versionCode", 0) <= BuildConfig.VERSION_CODE) {
                        try {
                            JSONObject rawJson = fetchVersionJsonWithFallback(client, RAW_VERSION_JSON_URL);
                            if (json == null || rawJson.optInt("versionCode", 0) > json.optInt("versionCode", 0)) {
                                json = rawJson;
                            }
                        } catch (Exception e) {
                            if (json == null) {
                                lastError = e;
                            }
                        }
                    }

                    if (json == null) {
                        throw lastError != null ? lastError : new IllegalStateException("No response");
                    }

                    final int remoteCode = json.optInt("versionCode", 0);
                    final String remoteName = json.optString("versionName", String.valueOf(remoteCode));
                    String candidateUrl = json.optString("apkUrl", "");
                    if (remoteName != null && !remoteName.isEmpty()
                            && candidateUrl.contains("/releases/latest/download/app-release.apk")) {
                        // Use exact tag URL so CDN never serves an older APK right after publishing.
                        candidateUrl = String.format(RELEASE_APK_TEMPLATE, remoteName);
                    }
                    final String apkUrl = candidateUrl;
                    final String notes = json.optString("notes", "");

                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (checkingDialog != null && checkingDialog.isShowing()) {
                                checkingDialog.dismiss();
                            }
                            if (activity.isFinishing()) {
                                return;
                            }
                            if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.startsWith("http")) {
                                promptInstallUpdate(activity, remoteName, notes, apkUrl);
                            } else if (!silent) {
                                showUpToDatePopup(activity);
                            }
                        }
                    });
                } catch (final Exception e) {
                    if (!silent) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                if (checkingDialog != null && checkingDialog.isShowing()) {
                                    checkingDialog.dismiss();
                                }
                                if (!activity.isFinishing()) {
                                    String detail = e.getMessage() != null ? "\n\n(" + e.getMessage() + ")" : "";
                                    new AlertDialog.Builder(activity)
                                            .setTitle(R.string.update_menu_title)
                                            .setMessage(activity.getString(R.string.update_check_network_error) + detail)
                                            .setPositiveButton(android.R.string.ok, null)
                                            .show();
                                }
                            }
                        });
                    } else {
                        lastAutoCheckAtMs = 0L;
                    }
                }
            }
        });
    }

    private static void showUpToDatePopup(Activity activity) {
        String msg = activity.getString(
                R.string.up_to_date_popup,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE
        );
        new AlertDialog.Builder(activity)
                .setTitle(R.string.update_menu_title)
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private static void promptInstallUpdate(final Activity activity,
                                            String versionName,
                                            String notes,
                                            final String apkUrl) {
        if (isPopupShowing) {
            return;
        }
        isPopupShowing = true;
        String message = notes != null && !notes.isEmpty()
                ? activity.getString(R.string.update_available_notes, BuildConfig.VERSION_NAME, versionName, notes)
                : activity.getString(R.string.update_available_msg, BuildConfig.VERSION_NAME, versionName);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.update_available_title)
                .setMessage(message)
                .setPositiveButton(R.string.btn_update_now, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        isPopupShowing = false;
                        downloadAndInstall(activity, apkUrl);
                    }
                })
                .setNegativeButton(R.string.btn_later, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        isPopupShowing = false;
                        dismissedInSession = true;
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        isPopupShowing = false;
                        dismissedInSession = true;
                    }
                })
                .show();
    }

    @SuppressWarnings("deprecation")
    private static void downloadAndInstall(final Activity activity, final String apkUrl) {
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle(R.string.downloading_update);
        progress.setMessage(activity.getString(R.string.please_wait));
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();

        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final File targetFile = prepareApkDestination(activity);
                    OkHttpClient dlClient = YtApp.getSharedHttpClient().newBuilder()
                            .readTimeout(60, TimeUnit.SECONDS)
                            .connectTimeout(30, TimeUnit.SECONDS)
                            .build();

                    Request req = new Request.Builder()
                            .url(apkUrl)
                            .header("Cache-Control", "no-cache")
                            .build();

                    Response res;
                    try {
                        res = dlClient.newCall(req).execute();
                    } catch (SSLException sslEx) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                            res = buildLegacyGitHubClient(dlClient).newCall(req).execute();
                        } else {
                            throw sslEx;
                        }
                    }
                    try (Response response = res) {
                        ResponseBody body = response.body();
                        if (!response.isSuccessful() || body == null) {
                            throw new IllegalStateException("HTTP " + response.code());
                        }
                        long totalBytes = body.contentLength();
                        if (totalBytes > 0) {
                            MAIN.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (progress.isShowing()) {
                                        progress.setIndeterminate(false);
                                    }
                                }
                            });
                        }

                        byte[] buf = new byte[16384];
                        long downloaded = 0;
                        int lastPct = -1;

                        try (InputStream in = body.byteStream();
                             FileOutputStream out = new FileOutputStream(targetFile)) {
                            int read;
                            while ((read = in.read(buf)) != -1) {
                                out.write(buf, 0, read);
                                downloaded += read;
                                if (totalBytes > 0) {
                                    final int pct = (int) ((downloaded * 100L) / totalBytes);
                                    if (pct != lastPct) {
                                        lastPct = pct;
                                        MAIN.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (progress.isShowing()) {
                                                    progress.setProgress(pct);
                                                }
                                            }
                                        });
                                    }
                                }
                            }
                            out.flush();
                        }

                        if (!targetFile.exists() || targetFile.length() < 100_000L) {
                            throw new IllegalStateException("Downloaded APK is incomplete");
                        }

                        // Ensure Android 4.4 - 6.0 PackageInstaller UID can read the file cleanly.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                            File parent = targetFile.getParentFile();
                            if (parent != null) {
                                //noinspection ResultOfMethodCallIgnored
                                parent.setExecutable(true, false);
                                //noinspection ResultOfMethodCallIgnored
                                parent.setReadable(true, false);
                            }
                            //noinspection ResultOfMethodCallIgnored
                            targetFile.setReadable(true, false);
                        }

                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                if (progress.isShowing()) {
                                    progress.dismiss();
                                }
                                if (!activity.isFinishing()) {
                                    launchInstaller(activity, targetFile, apkUrl);
                                }
                            }
                        });
                    }
                } catch (final Exception e) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (progress.isShowing()) {
                                progress.dismiss();
                            }
                            if (!activity.isFinishing()) {
                                String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                                showInstallFallbackDialog(activity, "Download failed: " + err, apkUrl);
                            }
                        }
                    });
                }
            }
        });
    }

    private static File prepareApkDestination(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            File extCache = context.getExternalCacheDir();
            if (extCache != null) {
                if (!extCache.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    extCache.mkdirs();
                }
                if (extCache.exists() && extCache.canWrite()) {
                    File old = new File(extCache, "mirans-yt-update.apk");
                    if (old.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        old.delete();
                    }
                    return old;
                }
            }
        }
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            //noinspection ResultOfMethodCallIgnored
            dir.setExecutable(true, false);
            //noinspection ResultOfMethodCallIgnored
            dir.setReadable(true, false);
        }
        File file = new File(dir, "mirans-yt-update.apk");
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return file;
    }

    private static void launchInstaller(final Activity activity, final File apkFile, final String apkUrl) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.install_permission_title)
                    .setMessage(R.string.install_permission_msg)
                    .setPositiveButton(R.string.btn_open_settings, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                Intent settingsIntent = new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + activity.getPackageName())
                                );
                                activity.startActivity(settingsIntent);
                            } catch (Exception ignored) {
                                Toast.makeText(activity, R.string.install_permission_msg, Toast.LENGTH_LONG).show();
                            }
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }

        try {
            Uri apkUri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                apkUri = FileProvider.getUriForFile(
                        activity,
                        activity.getPackageName() + ".fileprovider",
                        apkFile
                );
            } else {
                apkUri = Uri.fromFile(apkFile);
            }

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            showInstallFallbackDialog(
                    activity,
                    "Could not open TV installer (" + err + ").\n\nPlease make sure 'Unknown sources' is enabled in TV Settings > Security.",
                    apkUrl
            );
        }
    }

    private static void showInstallFallbackDialog(final Activity activity, String message, final String apkUrl) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.update_menu_title)
                .setMessage(message)
                .setPositiveButton("Open in Browser", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl));
                            browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            activity.startActivity(browser);
                        } catch (Exception ignored) {
                            Toast.makeText(activity, "Download URL: " + apkUrl, Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton(android.R.string.ok, null)
                .show();
    }
}
