package com.hamada.dialer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Forced update check.
 *
 * Three independent sources, tried in order: the /releases/latest redirect on
 * github.com, the public JSON API, and the releases feed on github.com (which
 * still answers when api.github.com is blocked). Everything runs on a worker
 * thread with short timeouts and a ten minute cache.
 *
 * Every attempt is recorded in a {@link Report} that is stored in
 * SharedPreferences, so the «تشخيص التحديث» screen can show exactly what
 * happened without adb.
 */
final class UpdateChecker {

    static final String LATEST_PAGE =
            "https://github.com/hamadkop9-com/dialer/releases/latest";
    static final String API =
            "https://api.github.com/repos/hamadkop9-com/dialer/releases/latest";
    static final String FEED =
            "https://github.com/hamadkop9-com/dialer/releases.atom";
    static final String DOWNLOAD_BASE =
            "https://github.com/hamadkop9-com/dialer/releases/download/";
    static final String APK_NAME = "app-release.apk";

    static final int CONNECT_TIMEOUT_MS = 3000;
    static final int READ_TIMEOUT_MS = 4000;
    private static final long MIN_GAP_MS = 10 * 60 * 1000L;

    private static final String PREFS = "dialer_update";
    private static final String KEY_TIME = "last_check";
    private static final String KEY_VERSION = "pending_version";
    private static final String KEY_URL = "pending_url";
    private static final String KEY_REPORT = "diag_report";

    private static final String TAG = "UpdateChecker";

    private static volatile boolean running = false;
    /** The version the dialog was already shown for in this process. */
    private static volatile String shownVersion = "";
    /** Sent with every request; GitHub rejects requests without one. */
    private static volatile String userAgent = "Dialer-Android";

    private UpdateChecker() {
    }

    // ---- one attempt --------------------------------------------------------

    /** One network attempt, with everything the diagnostic screen shows. */
    static final class Probe {
        final String source;
        final String url;
        int code = -1;
        long millis = 0;
        String tag = "";
        String detail = "";
        String error = "";
        String apkUrl = "";

        Probe(String source, String url) {
            this.source = source;
            this.url = url;
        }

        boolean ok() {
            return error.isEmpty() && tag != null && !tag.isEmpty();
        }

        /** The download link this source pointed at, when it carries one. */
        String downloadUrl() {
            return apkUrl == null ? "" : apkUrl;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("source", source);
                o.put("url", url);
                o.put("code", code);
                o.put("millis", millis);
                o.put("tag", tag == null ? "" : tag);
                o.put("detail", detail == null ? "" : detail);
                o.put("error", error == null ? "" : error);
                o.put("apkUrl", apkUrl == null ? "" : apkUrl);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Probe fromJson(JSONObject o) {
            Probe p = new Probe(o.optString("source", ""), o.optString("url", ""));
            p.code = o.optInt("code", -1);
            p.millis = o.optLong("millis", 0);
            p.tag = o.optString("tag", "");
            p.detail = o.optString("detail", "");
            p.error = o.optString("error", "");
            p.apkUrl = o.optString("apkUrl", "");
            return p;
        }
    }

    /** The whole answer of one check: every attempt plus the decision. */
    static final class Report {
        String installedName = "";
        /** installedName after {@link #clean}, e.g. "2.3". */
        String installedClean = "";
        int installedCode = 0;
        long at = 0;
        /** The newest version after {@link #clean}, e.g. "2.3". */
        String latest = "";
        /** The tag exactly as GitHub returned it, e.g. "v2.3". */
        String latestRaw = "";
        String downloadUrl = "";
        /** "update", "none" or "failed". */
        String decision = "failed";
        String error = "";
        final List<Probe> probes = new ArrayList<>();

        String toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("installedName", installedName);
                o.put("installedClean", installedClean);
                o.put("installedCode", installedCode);
                o.put("at", at);
                o.put("latest", latest);
                o.put("latestRaw", latestRaw);
                o.put("downloadUrl", downloadUrl);
                o.put("decision", decision);
                o.put("error", error);
                JSONArray arr = new JSONArray();
                for (Probe p : probes) {
                    arr.put(p.toJson());
                }
                o.put("probes", arr);
            } catch (Exception ignored) {
            }
            return o.toString();
        }

        static Report fromJson(String json) {
            if (TextUtils.isEmpty(json)) {
                return null;
            }
            try {
                JSONObject o = new JSONObject(json);
                Report r = new Report();
                r.installedName = o.optString("installedName", "");
                r.installedClean = o.optString("installedClean", "");
                r.installedCode = o.optInt("installedCode", 0);
                r.at = o.optLong("at", 0);
                r.latest = o.optString("latest", "");
                r.latestRaw = o.optString("latestRaw", "");
                r.downloadUrl = o.optString("downloadUrl", "");
                r.decision = o.optString("decision", "failed");
                r.error = o.optString("error", "");
                JSONArray arr = o.optJSONArray("probes");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject p = arr.optJSONObject(i);
                        if (p != null) {
                            r.probes.add(Probe.fromJson(p));
                        }
                    }
                }
                return r;
            } catch (Exception e) {
                return null;
            }
        }
    }

    // ---- the check ----------------------------------------------------------

    static void check(final Activity activity) {
        if (activity == null) {
            return;
        }
        SharedPreferences prefs =
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = prefs.getLong(KEY_TIME, 0L);
        String pendingVersion = prefs.getString(KEY_VERSION, "");
        String pendingUrl = prefs.getString(KEY_URL, "");
        final String installed = installedVersion(activity);

        // A check from the last ten minutes still stands: reuse its answer
        // instead of asking GitHub again. A pending version that the app has
        // already reached is dropped here, so a stale cache can never raise a
        // dialog for the version that is installed.
        if (System.currentTimeMillis() - last < MIN_GAP_MS) {
            if (!TextUtils.isEmpty(pendingVersion)) {
                if (compareVersions(pendingVersion, installed) > 0) {
                    show(activity, pendingVersion, pendingUrl);
                } else {
                    Log.d(TAG, "dropping stale pending " + pendingVersion
                            + ", installed=" + clean(installed));
                    prefs.edit().remove(KEY_VERSION).remove(KEY_URL).apply();
                }
            }
            return;
        }
        if (running) {
            Log.d(TAG, "check skipped: one is already running");
            return;
        }
        running = true;

        final Context app = activity.getApplicationContext();
        final int installedCode = installedCode(activity);
        userAgent = "Dialer-Android/" + (TextUtils.isEmpty(installed) ? "?" : installed);
        Log.d(TAG, "check start, installed=" + installed + " (" + installedCode + ")");

        Thread worker = new Thread(() -> {
            // The fast path stops at the first source that answers; the
            // diagnostic screen asks for all three.
            Report report = diagnoseBlocking(app, installed, installedCode, false);
            saveReport(app, report);

            boolean answered = !"failed".equals(report.decision);
            boolean newer = "update".equals(report.decision);
            Log.d(TAG, "found=" + report.latest + " installed=" + installed
                    + " decision=" + report.decision + " answered=" + answered);

            SharedPreferences.Editor editor = prefs.edit();
            if (answered) {
                editor.putLong(KEY_TIME, System.currentTimeMillis());
                editor.putString(KEY_VERSION, newer ? report.latest : "");
                editor.putString(KEY_URL, newer ? report.downloadUrl : "");
            }
            editor.apply();
            running = false;

            if (newer) {
                final String version = report.latest;
                final String url = report.downloadUrl;
                activity.runOnUiThread(() -> show(activity, version, url));
            }
        }, "update-check");
        worker.setDaemon(true);
        worker.start();
    }

    /** Runs every probe off the main thread and hands the report back there. */
    static void diagnoseAsync(final Context context, final Runnable onDone) {
        final Context app = context.getApplicationContext();
        final String installed = installedVersion(app);
        final int installedCode = installedCode(app);
        userAgent = "Dialer-Android/" + (TextUtils.isEmpty(installed) ? "?" : installed);
        Thread worker = new Thread(() -> {
            Report report = diagnoseBlocking(app, installed, installedCode, true);
            saveReport(app, report);
            if (onDone != null) {
                new android.os.Handler(Looper.getMainLooper()).post(onDone);
            }
        }, "update-diagnose");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Every source, in order. With {@code all} false it stops at the first
     * answer (the normal check); with {@code all} true it always asks all three,
     * which is what the diagnostic screen shows. Never call on the main thread.
     */
    static Report diagnoseBlocking(Context context, String installedName,
                                   int installedCode, boolean all) {
        Report r = new Report();
        r.installedName = installedName == null ? "" : installedName;
        r.installedCode = installedCode;
        r.at = System.currentTimeMillis();

        r.installedClean = clean(r.installedName);

        String tag = null;
        String url = null;

        Probe redirect = probeRedirect();
        r.probes.add(redirect);
        if (redirect.ok()) {
            tag = redirect.tag;
            url = DOWNLOAD_BASE + tag + "/" + APK_NAME;
        }

        if (tag == null || all) {
            Probe api = probeApi();
            r.probes.add(api);
            if (tag == null && api.ok()) {
                tag = api.tag;
                url = api.downloadUrl();
            }
        }

        if (tag == null || all) {
            Probe feed = probeFeed();
            r.probes.add(feed);
            if (tag == null && feed.ok()) {
                tag = feed.tag;
                url = DOWNLOAD_BASE + tag + "/" + APK_NAME;
            }
        }

        r.latestRaw = tag == null ? "" : tag;
        // Everything that decides or displays uses the cleaned version only.
        r.latest = clean(tag);
        r.downloadUrl = url == null ? "" : url;
        if (tag == null) {
            r.decision = "failed";
            for (Probe p : r.probes) {
                if (!p.error.isEmpty()) {
                    r.error = p.source + ": " + p.error;
                }
            }
        } else if (compareVersions(r.latest, r.installedName) > 0) {
            r.decision = "update";
        } else {
            r.decision = "none";
        }
        Log.d(TAG, "diagnose: " + r.probes.size() + " probes, installed=" + r.installedClean
                + " latest=" + r.latest + " decision=" + r.decision);
        return r;
    }

    // ---- probes -------------------------------------------------------------

    private static final class Http {
        int code = -1;
        String body = "";
        String location = null;
        String error = "";
        long millis = 0;
    }

    private static Http get(String url, boolean follow, String accept) {
        Http h = new Http();
        long started = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(follow);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", userAgent);
            if (accept != null) {
                conn.setRequestProperty("Accept", accept);
            }
            h.code = conn.getResponseCode();
            h.location = conn.getHeaderField("Location");
            if (h.code == HttpURLConnection.HTTP_OK) {
                StringBuilder body = new StringBuilder();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(
                        conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        body.append(line).append('\n');
                    }
                }
                h.body = body.toString();
            }
        } catch (Throwable t) {
            // Kept as text, not swallowed: this is what the diagnostic shows.
            h.error = t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
            h.millis = System.currentTimeMillis() - started;
        }
        return h;
    }

    /** github.com /releases/latest, read from the Location header. */
    static Probe probeRedirect() {
        Probe p = new Probe("redirect", LATEST_PAGE);
        Http h = get(LATEST_PAGE, false, null);
        p.code = h.code;
        p.millis = h.millis;
        p.error = h.error;
        p.detail = h.location == null ? "" : h.location;
        p.tag = tagFromLocation(h.location);
        return p;
    }

    /** The public JSON API. */
    static Probe probeApi() {
        Probe p = new Probe("api", API);
        Http h = get(API, true, "application/vnd.github+json");
        p.code = h.code;
        p.millis = h.millis;
        p.error = h.error;
        if (h.code != HttpURLConnection.HTTP_OK) {
            p.detail = h.code > 0 ? "HTTP " + h.code : "";
            return p;
        }
        try {
            JSONObject json = new JSONObject(h.body);
            String tag = normalize(json.optString("tag_name", ""));
            p.tag = tag;
            p.detail = "tag_name=" + tag;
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
            p.apkUrl = apkUrl == null ? "" : apkUrl;
        } catch (Exception e) {
            p.error = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        return p;
    }

    /** The releases feed on github.com: plain XML, no API, no token. */
    static Probe probeFeed() {
        Probe p = new Probe("feed", FEED);
        Http h = get(FEED, true, null);
        p.code = h.code;
        p.millis = h.millis;
        p.error = h.error;
        if (h.code != HttpURLConnection.HTTP_OK) {
            p.detail = h.code > 0 ? "HTTP " + h.code : "";
            return p;
        }
        String tag = tagFromAtom(h.body);
        p.tag = tag == null ? "" : tag;
        p.detail = p.tag.isEmpty() ? "مفيش tag في الـ feed" : "tag=" + p.tag;
        return p;
    }

    // ---- parsing ------------------------------------------------------------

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

    /**
     * The newest release is the first entry of the feed; its id ends with the
     * tag (tag:github.com,2008:Repository/1518652255/v2.0).
     */
    static String tagFromAtom(String body) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        int entry = body.indexOf("<entry>");
        if (entry < 0) {
            return null;
        }
        String first = body.substring(entry);
        int idStart = first.indexOf("<id>");
        if (idStart >= 0) {
            int idEnd = first.indexOf("</id>", idStart);
            if (idEnd > idStart) {
                String id = first.substring(idStart + 4, idEnd).trim();
                int slash = id.lastIndexOf('/');
                if (slash >= 0 && slash + 1 < id.length()) {
                    // The raw tag ("v2.3"): the download url is built from it.
                    String tag = id.substring(slash + 1).trim();
                    if (!tag.isEmpty()) {
                        return tag;
                    }
                }
            }
        }
        return null;
    }

    // ---- stored report ------------------------------------------------------

    static void saveReport(Context context, Report report) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_REPORT, report.toJson()).apply();
        } catch (Exception ignored) {
        }
    }

    static Report lastReport(Context context) {
        try {
            return Report.fromJson(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_REPORT, ""));
        } catch (Exception e) {
            return null;
        }
    }

    // ---- dialog -------------------------------------------------------------

    private static void show(final Activity activity, final String version,
                             final String downloadUrl) {
        if (activity == null) {
            return;
        }
        // The dialog is built on the main thread, whoever asked for it.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread(() -> show(activity, version, downloadUrl));
            return;
        }
        final String latest = clean(version);
        final String installed = installedVersion(activity);
        final String installedClean = clean(installed);
        // The last word on whether this dialog is allowed: a tag like "v2.3"
        // against an installed "2.3" is the same version, not an update.
        if (TextUtils.isEmpty(latest) || compareVersions(latest, installedClean) <= 0) {
            Log.d(TAG, "no dialog: installed=" + installedClean + " latest=" + latest);
            return;
        }
        if (TextUtils.equals(latest, shownVersion)
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        shownVersion = latest;
        Log.d(TAG, "showing update dialog for " + latest + " -> " + downloadUrl);
        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle("في نسخة جديدة " + latest);
        b.setMessage("التطبيق محتاج تحديث عشان يكمّل.\n\n"
                + "النسخة المثبتة: " + (TextUtils.isEmpty(installedClean) ? "؟" : installedClean) + "\n"
                + "النسخة الجديدة: " + latest);
        b.setCancelable(false);
        b.setPositiveButton("نزّل وثبّت", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                Log.d(TAG, "update accepted, installing " + latest + " from " + downloadUrl);
                UpdateInstaller.start(activity, latest, downloadUrl);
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

    private static String installedVersion(Context context) {
        try {
            String v = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    private static int installedCode(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * The one cleaning step for every version string in the app: a leading v/V
     * is dropped, a suffix such as -beta or +build is cut away, and only the
     * dotted numbers are kept ("v2.3", "2.3-beta", "Dialer v2.3" → "2.3").
     * Comparison, storage, the dialog and the diagnostic all use this.
     */
    static String clean(String version) {
        if (version == null) {
            return "";
        }
        String v = version.trim();
        if (v.isEmpty()) {
            return "";
        }
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1).trim();
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[0-9]+(?:\\.[0-9]+)*").matcher(v);
        if (!m.find()) {
            return "";
        }
        return m.group();
    }

    private static String normalize(String tag) {
        return clean(tag);
    }

    static int compareVersions(String a, String b) {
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
        String v = clean(version);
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
