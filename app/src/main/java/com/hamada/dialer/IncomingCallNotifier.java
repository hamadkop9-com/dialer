package com.hamada.dialer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/**
 * The heads-up for an incoming call while the phone is in use.
 *
 * With the screen on and unlocked, a full-screen call UI would yank the user out
 * of whatever they are doing, so the app posts a high-importance notification
 * with «رد» and «رفض» instead. It carries a full-screen intent that is not high
 * priority: the system uses it only when the screen is locked, and shows a
 * heads-up otherwise.
 *
 * The notification is cancelled the moment the call stops ringing.
 */
final class IncomingCallNotifier {

    private static final String TAG = "IncomingCall";
    private static final String CHANNEL = "incoming_calls";
    private static final int ID = 4301;

    private IncomingCallNotifier() {
    }

    static void ensureChannel(Context context) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || nm.getNotificationChannel(CHANNEL) != null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL, "مكالمات جاية",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("إشعار المكالمة الجاية وقت ما الشاشة مفتوحة");
            // The app rings for itself: the notification must stay silent.
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(channel);
        } catch (Exception e) {
            Log.d(TAG, "channel failed: " + e);
        }
    }

    static void show(Context context, String name, String number) {
        try {
            ensureChannel(context);
            Intent open = new Intent(context, InCallActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (android.os.Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent openPi = PendingIntent.getActivity(context, 11, open, flags);

            PendingIntent answer = PendingIntent.getService(context, 12,
                    new Intent(context, CallActionService.class)
                            .setAction(CallActionService.ACTION_ANSWER), flags);
            PendingIntent reject = PendingIntent.getService(context, 13,
                    new Intent(context, CallActionService.class)
                            .setAction(CallActionService.ACTION_REJECT), flags);

            String title = TextUtils.isEmpty(name) ? number : name;
            if (TextUtils.isEmpty(title)) {
                title = "مكالمة جاية";
            }
            String text = TextUtils.isEmpty(name) || TextUtils.isEmpty(number)
                    ? "مكالمة جاية" : number;

            NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_missed)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setSound(null)
                    .setContentIntent(openPi)
                    // Not high priority: heads-up now, full screen only when locked.
                    .setFullScreenIntent(openPi, false)
                    .addAction(0, "رد", answer)
                    .addAction(0, "رفض", reject);

            NotificationManagerCompat.from(context).notify(ID, b.build());
            Log.d(TAG, "heads-up posted for " + title);
        } catch (Exception e) {
            Log.d(TAG, "heads-up failed: " + e);
        }
    }

    static void cancel(Context context) {
        try {
            NotificationManagerCompat.from(context).cancel(ID);
        } catch (Exception ignored) {
        }
    }
}
