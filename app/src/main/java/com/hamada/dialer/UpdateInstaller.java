package com.hamada.dialer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Downloads an update inside the app and hands it to the installer.
 *
 * Flow: the «تثبيت» button in the update dialog calls {@link #start}. If the app
 * is not allowed to install packages yet, the system setting is opened once and
 * {@link #onSettingsReturn} continues where it stopped. The APK is downloaded
 * into the cache with a real percentage, its size is checked against the server,
 * and it is opened through a FileProvider uri.
 *
 * Any failure (settings, download, size, provider, installer) falls back to the
 * download page in the browser with a clear message, so the user is never stuck.
 */
final class UpdateInstaller {

    /** Request code for Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES. */
    static final int REQ_UNKNOWN_SOURCES = 60;

    private static final String TAG = "UpdateInstaller";
    private static final String DIR = "update";
    private static final String AUTHORITY_SUFFIX = ".updates";

    private static String pendingVersion = "";
    private static String pendingUrl = "";
    private static volatile boolean downloading = false;
    private static volatile boolean cancelled = false;

    private static AlertDialog progressDialog;
    private static ProgressBar progressBar;
    private static TextView progressText;

    private UpdateInstaller() {
    }

    /** Entry point from the update dialog. */
    static void start(Activity activity, String version, String url) {
        if (activity == null || TextUtils.isEmpty(url)) {
            return;
        }
        if (!canInstall(activity)) {
            pendingVersion = version == null ? "" : version;
            pendingUrl = url;
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivityForResult(i, REQ_UNKNOWN_SOURCES);
                toast(activity, "اسمح للتطبيق إنه يثبّت التحديث، وبعدها هنكمّل لوحدنا");
            } catch (Exception e) {
                pendingVersion = "";
                pendingUrl = "";
                fallback(activity, url, "مش قادر أفتح إعدادات التثبيت");
            }
            return;
        }
        download(activity, version, url);
    }

    /** Called from MainActivity.onActivityResult after the settings screen. */
    static void onSettingsReturn(Activity activity) {
        String version = pendingVersion;
        String url = pendingUrl;
        pendingVersion = "";
        pendingUrl = "";
        if (activity == null || TextUtils.isEmpty(url)) {
            return;
        }
        if (!canInstall(activity)) {
            fallback(activity, url, "التثبيت من مصادر غير معروفة لسه مقفول");
            return;
        }
        download(activity, version, url);
    }

    private static boolean canInstall(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return activity.getPackageManager().canRequestPackageInstalls();
            }
        } catch (Exception ignored) {
        }
        return true;
    }

    // ---- download -----------------------------------------------------------

    private static void download(final Activity activity, final String version,
                                 final String url) {
        if (downloading) {
            return;
        }
        downloading = true;
        cancelled = false;

        final File dir = new File(activity.getCacheDir(), DIR);
        final String name = "dialer-" + safe(version) + ".apk";
        final File target = new File(dir, name);
        showProgress(activity, version == null || version.isEmpty() ? "" : version);

        Thread worker = new Thread(() -> {
            String error = null;
            long total = -1;
            long written = 0;
            HttpURLConnection conn = null;
            try {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("مش قادر أعمل مجلد التنزيل");
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("مش قادر أمسح التنزيل القديم");
                }
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "Dialer-Android");
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("HTTP " + code);
                }
                total = conn.getContentLengthLong();
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    long lastPublish = 0;
                    while ((read = in.read(buffer)) > 0) {
                        if (cancelled) {
                            throw new IOException("اتلغى");
                        }
                        out.write(buffer, 0, read);
                        written += read;
                        long now = System.currentTimeMillis();
                        if (now - lastPublish > 120) {
                            lastPublish = now;
                            publish(activity, total, written);
                        }
                    }
                }
                if (written <= 0) {
                    throw new IOException("الملف فاضي");
                }
                // The server's length is the only check we can do without a
                // signature: a short file is a broken download, not an update.
                if (total > 0 && written != total) {
                    throw new IOException("الحجم مش مطابق (" + written + "/" + total + ")");
                }
                Log.d(TAG, "downloaded " + name + " " + written + " bytes");
            } catch (Throwable t) {
                error = t.getClass().getSimpleName() + ": " + t.getMessage();
                Log.d(TAG, "download failed: " + error);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }

            final String failure = error;
            final long size = written;
            final boolean wasCancelled = cancelled;
            activity.runOnUiThread(() -> {
                downloading = false;
                dismissProgress();
                if (wasCancelled) {
                    if (target.exists()) {
                        target.delete();
                    }
                    return;
                }
                if (failure != null) {
                    if (target.exists()) {
                        target.delete();
                    }
                    fallback(activity, url, "التنزيل فشل (" + failure + ")");
                    return;
                }
                install(activity, version, target, url, size);
            });
        }, "update-download");
        worker.setDaemon(true);
        worker.start();
    }

    private static void install(Activity activity, String version, File file,
                                String url, long size) {
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + AUTHORITY_SUFFIX, file);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            Log.d(TAG, "installer opened for " + version + " (" + size + " bytes)");
        } catch (Throwable t) {
            Log.d(TAG, "installer failed: " + t);
            fallback(activity, url, "مش قادر أفتح المثبت (" + t.getClass().getSimpleName() + ")");
        }
    }

    /** Last resort: the browser, exactly like before, with the reason said out loud. */
    private static void fallback(Activity activity, String url, String reason) {
        toast(activity, reason + " — فتحتلك صفحة التنزيل في المتصفح");
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    // ---- progress -----------------------------------------------------------

    private static void showProgress(Activity activity, String version) {
        dismissProgress();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(activity, 20);
        box.setPadding(p, p, p, p);

        progressBar = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setIndeterminate(true);
        box.addView(progressBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        progressText = Ui.label(activity, "بجهّز التنزيل...", 13, Ui.TEXT);
        progressText.setGravity(Gravity.CENTER);
        progressText.setPadding(0, Ui.dp(activity, 10), 0, 0);
        box.addView(progressText);

        progressDialog = new AlertDialog.Builder(activity)
                .setTitle(TextUtils.isEmpty(version) ? "بنزّل التحديث" : "بنزّل النسخة " + version)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("إلغاء", (dialog, which) -> {
                    cancelled = true;
                    dismissProgress();
                })
                .create();
        try {
            progressDialog.show();
        } catch (Exception ignored) {
            progressDialog = null;
        }
    }

    private static void publish(final Activity activity, final long total, final long written) {
        activity.runOnUiThread(() -> {
            if (progressBar == null || progressText == null) {
                return;
            }
            if (total > 0) {
                int percent = (int) Math.min(100, (written * 100) / total);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(percent);
                progressText.setText(percent + "%");
            } else {
                progressBar.setIndeterminate(true);
                progressText.setText(mb(written) + " MB");
            }
        });
    }

    private static void dismissProgress() {
        AlertDialog dialog = progressDialog;
        progressDialog = null;
        progressBar = null;
        progressText = null;
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private static String mb(long bytes) {
        return String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0));
    }

    private static String safe(String version) {
        if (TextUtils.isEmpty(version)) {
            return "latest";
        }
        return version.replaceAll("[^0-9A-Za-z._-]", "_");
    }

    private static void toast(Activity activity, String text) {
        try {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {
        }
    }
}
