package com.hamada.dialer;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Missed-call notifications.
 *
 * The app is the default dialer now, so telling the user about a missed call is
 * its job, not the system's. Missed calls are collected into one notification
 * that carries the number of calls and the latest callers, with a call-back and
 * a message action, and the unread count feeds the badge on the call log tab.
 */
final class MissedCalls {

    static final String EXTRA_MISSED = "missed_calls";
    static final String EXTRA_CALL_BACK = "call_back_number";

    private static final String CHANNEL = "missed_calls";
    private static final int NOTIFICATION_ID = 1001;
    private static final String PREFS = "dialer_missed";
    private static final String KEY_COUNT = "count";
    private static final String KEY_ITEMS = "items";
    private static final String SEP = "|";
    private static final int KEEP = 5;

    private MissedCalls() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int count(Context c) {
        return prefs(c).getInt(KEY_COUNT, 0);
    }

    /** Called from the call service, so it never blocks the call thread. */
    static void recordAsync(final Context context, final String number) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        new Thread(() -> record(app, number), "missed-call").start();
    }

    private static void record(Context ctx, String number) {
        List<String[]> items = items(ctx);
        items.add(new String[]{String.valueOf(System.currentTimeMillis()),
                number == null ? "" : number});
        while (items.size() > KEEP) {
            items.remove(0);
        }
        Set<String> set = new LinkedHashSet<>();
        for (String[] item : items) {
            set.add(item[0] + SEP + item[1]);
        }
        prefs(ctx).edit()
                .putInt(KEY_COUNT, count(ctx) + 1)
                .putStringSet(KEY_ITEMS, set)
                .apply();
        post(ctx);
    }

    /** The user has seen the log: drop the badge and the notification. */
    static void clear(Context ctx) {
        prefs(ctx).edit().putInt(KEY_COUNT, 0).remove(KEY_ITEMS).apply();
        try {
            NotificationManagerCompat.from(ctx).cancel(NOTIFICATION_ID);
        } catch (Exception ignored) {
        }
    }

    private static void post(Context ctx) {
        int count = count(ctx);
        if (count <= 0) {
            return;
        }
        List<String[]> items = items(ctx);
        Collections.reverse(items); // newest first
        String latestNumber = items.isEmpty() ? "" : items.get(0)[1];
        String latestName = items.isEmpty() ? "" : nameOf(ctx, latestNumber);
        String latestLabel = TextUtils.isEmpty(latestName) ? latestNumber : latestName;

        ensureChannel(ctx);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_missed)
                .setContentTitle(count == 1 ? "مكالمة فائتة" : count + " مكالمات فائتة")
                .setContentText(count == 1
                        ? latestLabel + " — " + stamp(items.get(0)[0])
                        : latestLabel + " وآخرين — " + stamp(items.get(0)[0]))
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                .setContentIntent(openLog(ctx));

        if (!TextUtils.isEmpty(latestNumber)) {
            builder.addAction(0, "اتصل تاني", callBack(ctx, latestNumber));
            builder.addAction(0, "رسالة", message(ctx, latestNumber));
        }
        if (count > 1) {
            NotificationCompat.InboxStyle style = new NotificationCompat.InboxStyle();
            for (int i = 0; i < items.size(); i++) {
                String number = items.get(i)[1];
                String name = nameOf(ctx, number);
                style.addLine((TextUtils.isEmpty(name) ? number : name)
                        + " — " + stamp(items.get(i)[0]));
            }
            style.setSummaryText(count + " مكالمة فائتة");
            builder.setStyle(style);
        }

        try {
            NotificationManagerCompat manager = NotificationManagerCompat.from(ctx);
            if (manager.areNotificationsEnabled()) {
                manager.notify(NOTIFICATION_ID, builder.build());
            }
        } catch (Exception ignored) {
            // No notification permission on Android 13+: the badge still counts.
        }
    }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL, "مكالمات فائتة",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("إشعار بالمكالمات اللي ماجاش عليها رد");
        nm.createNotificationChannel(channel);
    }

    private static PendingIntent openLog(Context ctx) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(EXTRA_MISSED, true);
        return PendingIntent.getActivity(ctx, 1, i, flags());
    }

    private static PendingIntent callBack(Context ctx, String number) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(EXTRA_MISSED, true);
        i.putExtra(EXTRA_CALL_BACK, number);
        return PendingIntent.getActivity(ctx, 2, i, flags());
    }

    private static PendingIntent message(Context ctx, String number) {
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)));
        return PendingIntent.getActivity(ctx, 3, i, flags());
    }

    private static int flags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    }

    private static List<String[]> items(Context ctx) {
        List<String[]> out = new ArrayList<>();
        Set<String> raw = prefs(ctx).getStringSet(KEY_ITEMS, null);
        if (raw == null) {
            return out;
        }
        for (String s : raw) {
            int i = s.indexOf(SEP);
            if (i <= 0) {
                continue;
            }
            out.add(new String[]{s.substring(0, i), s.substring(i + 1)});
        }
        Collections.sort(out, (a, b) -> Long.compare(parse(a[0]), parse(b[0])));
        return out;
    }

    private static long parse(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String stamp(String millis) {
        try {
            return new SimpleDateFormat("HH:mm", Locale.US)
                    .format(new Date(Long.parseLong(millis)));
        } catch (Exception e) {
            return "";
        }
    }

    private static String nameOf(Context ctx, String number) {
        if (TextUtils.isEmpty(number)) {
            return "";
        }
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            try (Cursor c = ctx.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    return name == null ? "" : name;
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
