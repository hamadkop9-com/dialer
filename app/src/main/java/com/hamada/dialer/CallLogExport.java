package com.hamada.dialer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.CallLog;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Writes the call log to a CSV file in Downloads.
 *
 * On Android 10 and newer it goes through MediaStore, so the app needs no
 * storage permission at all. On older releases the file lands in the app's own
 * external folder, which also needs no permission.
 */
final class CallLogExport {

    private CallLogExport() {
    }

    /** Runs off the main thread; returns the message to show the user. */
    static String write(Context ctx) {
        StringBuilder csv = new StringBuilder();
        // A BOM keeps Arabic readable when the file is opened in Excel.
        csv.append('\uFEFF');
        csv.append("التاريخ,الوقت,الاسم,الرقم,النوع,المدة (ثانية)\n");

        String[] projection = {
                CallLog.Calls.DATE,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION
        };
        int count = 0;
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);

        try (Cursor c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                projection, null, null, CallLog.Calls.DATE + " DESC")) {
            if (c != null) {
                int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
                int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
                int nNumber = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
                int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
                int nDuration = c.getColumnIndexOrThrow(CallLog.Calls.DURATION);
                while (c.moveToNext()) {
                    Date d = new Date(c.getLong(nDate));
                    csv.append(day.format(d)).append(',')
                            .append(time.format(d)).append(',')
                            .append(field(c.getString(nName))).append(',')
                            .append(field(c.getString(nNumber))).append(',')
                            .append(field(typeName(c.getInt(nType)))).append(',')
                            .append(c.getLong(nDuration)).append('\n');
                    count++;
                }
            }
        } catch (Exception e) {
            return "مش قادر أقرأ سجل المكالمات: " + e.getMessage();
        }

        String name = "dialer-call-log-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date())
                + ".csv";
        byte[] bytes = csv.toString().getBytes(StandardCharsets.UTF_8);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = ctx.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return "مش قادر أعمل الملف في التنزيلات";
                }
                try (OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        return "مش قادر أكتب الملف";
                    }
                    out.write(bytes);
                }
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                ctx.getContentResolver().update(uri, values, null, null);
                return "اتحفظ " + count + " مكالمة في Downloads/" + name;
            }

            File dir = ctx.getExternalFilesDir(null);
            File file = new File(dir == null ? ctx.getFilesDir() : dir, name);
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            return "اتحفظ " + count + " مكالمة في " + file.getAbsolutePath();
        } catch (Exception e) {
            return "التصدير فشل: " + e.getMessage();
        }
    }

    private static String field(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String typeName(int type) {
        switch (type) {
            case CallLog.Calls.OUTGOING_TYPE:
                return "صادرة";
            case CallLog.Calls.INCOMING_TYPE:
                return "واردة";
            case CallLog.Calls.MISSED_TYPE:
                return "فائتة";
            case CallLog.Calls.REJECTED_TYPE:
                return "مرفوضة";
            case CallLog.Calls.BLOCKED_TYPE:
                return "محظورة";
            case CallLog.Calls.VOICEMAIL_TYPE:
                return "بريد صوتي";
            default:
                return "غير معروف";
        }
    }
}
