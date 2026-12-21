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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Checks remote version.json for newer releases, shows a clean update popup,
 * downloads the APK with progress, and launches Android's installer.
 */
public final class UpdateManager {

    public static final String VERSION_JSON_URL =
            "https://github.com/doloncj193-bit/mirans-yt-tv/releases/latest/download/version.json";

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
                    Request req = new Request.Builder()
                            .url(VERSION_JSON_URL)
                            .header("Cache-Control", "no-cache")
                            .build();
                    try (Response res = YtApp.getSharedHttpClient().newCall(req).execute()) {
                        ResponseBody body = res.body();
                        if (!res.isSuccessful() || body == null) {
                            throw new IllegalStateException("HTTP " + res.code());
                        }
                        JSONObject json = new JSONObject(body.string());
                        final int remoteCode = json.optInt("versionCode", 0);
                        final String remoteName = json.optString("versionName", String.valueOf(remoteCode));
                        final String apkUrl = json.optString("apkUrl", "");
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
                    }
                } catch (final Exception e) {
                    if (!silent) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                if (checkingDialog != null && checkingDialog.isShowing()) {
                                    checkingDialog.dismiss();
                                }
                                if (!activity.isFinishing()) {
                                    new AlertDialog.Builder(activity)
                                            .setTitle(R.string.update_menu_title)
                                            .setMessage(R.string.update_check_network_error)
                                            .setPositiveButton(android.R.string.ok, null)
                                            .show();
                                }
                            }
                        });
                    } else {
                        // Allow retry on next resume if startup check failed due to transient network delay.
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
        progress.setCancelable(false);
        progress.show();

        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final File targetFile = prepareApkDestination(activity);
                    Request req = new Request.Builder().url(apkUrl).build();
                    try (Response res = YtApp.getSharedHttpClient().newCall(req).execute()) {
                        ResponseBody body = res.body();
                        if (!res.isSuccessful() || body == null) {
                            throw new IllegalStateException("HTTP " + res.code());
                        }
                        long totalBytes = body.contentLength();
                        byte[] buf = new byte[8192];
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
                                                progress.setProgress(pct);
                                            }
                                        });
                                    }
                                }
                            }
                            out.flush();
                        }

                        if (!targetFile.exists() || targetFile.length() == 0) {
                            throw new IllegalStateException("Downloaded APK is empty");
                        }

                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                if (progress.isShowing()) {
                                    progress.dismiss();
                                }
                                if (!activity.isFinishing()) {
                                    launchInstaller(activity, targetFile);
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
                                Toast.makeText(activity, activity.getString(R.string.update_download_failed, err), Toast.LENGTH_LONG).show();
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
                File old = new File(extCache, "mirans-yt-update.apk");
                if (old.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    old.delete();
                }
                return old;
            }
        }
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        File file = new File(dir, "mirans-yt-update.apk");
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return file;
    }

    private static void launchInstaller(final Activity activity, final File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.install_permission_title)
                    .setMessage(R.string.install_permission_msg)
                    .setPositiveButton(R.string.btn_open_settings, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            Intent settingsIntent = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName())
                            );
                            activity.startActivity(settingsIntent);
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }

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
    }
}
