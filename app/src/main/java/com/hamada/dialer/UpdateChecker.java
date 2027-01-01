package com.hamada.dialer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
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
 * The fast path asks GitHub for the /releases/latest page without following the
 * redirect and reads the tag out of the Location header. That is a couple of
 * hundred bytes with no JSON to parse, so the answer arrives in well under a
 * second. If the header is missing, the JSON API is used as a fallback.
 *
 * Everything runs on a worker thread with short timeouts, the result is cached
 * for ten minutes, and every failure is swallowed so the app never waits on it.
 */
final class UpdateChecker {

    private static final String LATEST_PAGE =
            "https://github.com/hamadkop9-com/dialer/releases/latest";
    private static final String API =
            "https://api.github.com/repos/hamadkop9-com/dialer/releases/latest";
    private static final String DOWNLOAD_BASE =
            "https://github.com/hamadkop9-com/dialer/releases/download/";
    private static final String APK_NAME = "app-release.apk";

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 4000;
    private static final long MIN_GAP_MS = 10 * 60 * 1000L;

    private static final String PREFS = "dialer_update";
    private static final String KEY_TIME = "last_check";
    private static final String KEY_VERSION = "pending_version";
    private static final String KEY_URL = "pending_url";

    private static volatile boolean running = false;
    private static volatile boolean dialogShown = false;

    private UpdateChecker() {
    }

    static void check(final Activity activity) {
        if (dialogShown) {
            return;
        }
        SharedPreferences prefs =
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = prefs.getLong(KEY_TIME, 0L);
        String pendingVersion = prefs.getString(KEY_VERSION, "");
        String pendingUrl = prefs.getString(KEY_URL, "");

        // A check from the last ten minutes still stands: reuse its answer
        // instead of asking GitHub again.
        if (System.currentTimeMillis() - last < MIN_GAP_MS) {
            if (!TextUtils.isEmpty(pendingVersion)) {
                show(activity, pendingVersion, pendingUrl);
            }
            return;
        }
        if (running) {
            return;
        }
        running = true;

        final String installed = installedVersion(activity);
        Thread worker = new Thread(() -> {
            String version = null;
            String downloadUrl = null;
            boolean answered = false;
            try {
                version = tagFromRedirect();
                if (version != null) {
                    answered = true;
                    downloadUrl = DOWNLOAD_BASE + version + "/" + APK_NAME;
                }
            } catch (Throwable ignored) {
                // no network: fall through to the API attempt
            }
            if (version == null) {
                try {
                    String[] api = fetchFromApi();
                    if (api != null) {
                        version = api[0];
                        downloadUrl = api[1];
                        answered = true;
                    }
                } catch (Throwable ignored) {
                    // still nothing: stay quiet and try again on the next resume
                }
            }

            final String foundVersion = version;
            final String foundUrl = downloadUrl;
            final boolean newer = version != null
                    && compareVersions(version, installed) > 0;

            SharedPreferences.Editor editor = prefs.edit();
            if (answered) {
                editor.putLong(KEY_TIME, System.currentTimeMillis());
                editor.putString(KEY_VERSION, newer ? version : "");
                editor.putString(KEY_URL, newer ? downloadUrl : "");
            }
            editor.apply();
            running = false;

            if (newer) {
                activity.runOnUiThread(() ->
                        show(activity, foundVersion, foundUrl));
            }
        }, "update-check");
        worker.setDaemon(true);
        worker.start();
    }

    // ---- network ------------------------------------------------------------

    /**
     * Asks for /releases/latest without following the redirect and pulls the tag
     * out of Location, e.g. .../releases/tag/v1.8 → "v1.8".
     */
    private static String tagFromRedirect() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_PAGE).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Dialer-Android");
            int code = conn.getResponseCode();
            if (code < 300 || code >= 400) {
                return null;
            }
            return tagFromLocation(conn.getHeaderField("Location"));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String tagFromLocation(String location) {
        if (location == null) {
            return null;
        }
        int i = location.indexOf("/releases/tag/");
        if (i < 0) {
            return null;
        }
        String tag = location.substring(i + "/releases/tag/".length());
        int cut = tag.indexOf('?');
        if (cut >= 0) {
            tag = tag.substring(0, cut);
        }
        cut = tag.indexOf('#');
        if (cut >= 0) {
            tag = tag.substring(0, cut);
        }
        cut = tag.indexOf('/');
        if (cut >= 0) {
            tag = tag.substring(0, cut);
        }
        tag = tag.trim();
        return tag.isEmpty() ? null : tag;
    }

    /** {version, apkUrl} from the JSON API, or null. */
    private static String[] fetchFromApi() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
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
                    if (url.isEmpty() || !name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        continue;
                    }
                    if (apkUrl == null || APK_NAME.equalsIgnoreCase(name)) {
                        apkUrl = url;
                    }
                }
            }
            if (apkUrl == null || apkUrl.isEmpty()) {
                apkUrl = json.optString("html_url", "");
            }
            if (apkUrl.isEmpty()) {
                return null;
            }
            return new String[]{version, apkUrl};
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ---- dialog -------------------------------------------------------------

    private static void show(final Activity activity, final String version,
                             final String downloadUrl) {
        if (dialogShown || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        dialogShown = true;
        final String installed = installedVersion(activity);
        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle("في نسخة جديدة " + version);
        b.setMessage("التطبيق محتاج تحديث عشان يكمّل.\n\n"
                + "النسخة المثبتة: " + (TextUtils.isEmpty(installed) ? "؟" : installed) + "\n"
                + "النسخة الجديدة: " + version);
        b.setCancelable(false);
        b.setPositiveButton("نزّل النسخة الجديدة", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                openBrowser(activity, downloadUrl);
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
}
