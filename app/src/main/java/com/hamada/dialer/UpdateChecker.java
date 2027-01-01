package com.hamada.dialer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Forced update check.
 *
 * On launch the app asks GitHub for the repository's latest release. When its
 * tag names a newer version than the installed one, a dialog that cannot be
 * dismissed offers the new APK or closing the app.
 *
 * Everything runs on a worker thread with short timeouts, and every failure
 * (offline, slow network, bad JSON, no APK asset) is swallowed so the app always
 * keeps working. Uses only HttpURLConnection and org.json, both in the platform.
 */
final class UpdateChecker {

    private static final String LATEST_RELEASE =
            "https://api.github.com/repos/hamadkop9-com/dialer/releases/latest";
    private static final int TIMEOUT_MS = 8000;

    /** The check runs once per app process, not once per activity recreation. */
    private static volatile boolean alreadyChecked = false;

    private UpdateChecker() {
    }

    static void check(final Activity activity) {
        if (alreadyChecked) {
            return;
        }
        alreadyChecked = true;

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                Release release;
                try {
                    release = fetchLatest();
                } catch (Throwable t) {
                    return; // no network or the API refused: carry on as usual
                }
                if (release == null || TextUtils.isEmpty(release.version)) {
                    return;
                }
                String installed = installedVersion(activity);
                if (compareVersions(release.version, installed) <= 0) {
                    return;
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        show(activity, release, installed);
                    }
                });
            }
        }, "update-check");
        worker.setDaemon(true);
        worker.start();
    }

    // ---- network ------------------------------------------------------------

    private static Release fetchLatest() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_RELEASE).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod("GET");
            // GitHub rejects requests without a User-Agent.
            conn.setRequestProperty("User-Agent", "Dialer-Android");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            StringBuilder body = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    body.append(line);
                }
            }

            JSONObject json = new JSONObject(body.toString());
            String version = normalize(json.optString("tag_name", ""));
            if (version.isEmpty()) {
                return null;
            }

            String apkUrl = null;
            JSONArray assets = json.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) {
                        continue;
                    }
                    String name = asset.optString("name", "");
                    String url = asset.optString("browser_download_url", "");
                    if (url.isEmpty()
                            || !name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        continue;
                    }
                    if (apkUrl == null || "app-release.apk".equalsIgnoreCase(name)) {
                        apkUrl = url;
                    }
                }
            }
            if (apkUrl == null || apkUrl.isEmpty()) {
                // No APK attached: send the user to the release page instead.
                apkUrl = json.optString("html_url", "");
            }
            if (apkUrl.isEmpty()) {
                return null;
            }
            return new Release(version, apkUrl);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ---- dialog -------------------------------------------------------------

    private static void show(final Activity activity, final Release release,
                             final String installed) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle("في نسخة جديدة " + release.version);
        b.setMessage("التطبيق محتاج تحديث عشان يكمّل.\n\n"
                + "النسخة المثبتة: " + (TextUtils.isEmpty(installed) ? "؟" : installed) + "\n"
                + "النسخة الجديدة: " + release.version);
        b.setCancelable(false);
        b.setPositiveButton("نزّل النسخة الجديدة", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                openBrowser(activity, release.downloadUrl);
            }
        });
        b.setNegativeButton("إغلاق التطبيق", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                activity.finishAffinity();
            }
        });
        AlertDialog dialog = b.create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private static void openBrowser(Activity activity, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {
            // No browser on the device; the user can still close the app.
        }
    }

    // ---- versions -----------------------------------------------------------

    private static String installedVersion(Activity activity) {
        try {
            String v = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    private static String normalize(String tag) {
        if (tag == null) {
            return "";
        }
        String v = tag.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1);
        }
        return v.trim();
    }

    private static int compareVersions(String a, String b) {
        int[] x = parts(a);
        int[] y = parts(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int xi = i < x.length ? x[i] : 0;
            int yi = i < y.length ? y[i] : 0;
            if (xi != yi) {
                return xi < yi ? -1 : 1;
            }
        }
        return 0;
    }

    private static int[] parts(String version) {
        String v = normalize(version).replaceAll("[^0-9.]", "");
        if (v.isEmpty()) {
            return new int[0];
        }
        String[] bits = v.split("\\.");
        int[] out = new int[bits.length];
        for (int i = 0; i < bits.length; i++) {
            try {
                out[i] = Integer.parseInt(bits[i]);
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static final class Release {
        final String version;
        final String downloadUrl;

        Release(String version, String downloadUrl) {
            this.version = version;
            this.downloadUrl = downloadUrl;
        }
    }
}
