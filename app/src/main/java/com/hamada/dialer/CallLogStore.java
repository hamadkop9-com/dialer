package com.hamada.dialer;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.TextUtils;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One in-memory copy of the call log for the whole app.
 *
 * Every screen reads this cache instead of querying the provider, so switching
 * tabs shows data instantly. The provider is read on a worker thread and the
 * screens are told when a fresh copy is ready.
 */
final class CallLogStore {

    static final class Row {
        final String name;
        final String number;
        final String digits;
        final String date;
        final String time;
        final long millis;
        final long duration;
        final int type;
        final String sim;

        Row(String name, String number, String date, String time, long millis,
            long duration, int type, String sim) {
            this.name = name == null ? "" : name.trim();
            this.number = number == null ? "" : number.trim();
            this.digits = KeypadScreen.digitsOf(this.number);
            this.date = date;
            this.time = time;
            this.millis = millis;
            this.duration = duration;
            this.type = type;
            this.sim = sim == null ? "" : sim;
        }

        String id() {
            return millis + "|" + type + "|" + digits;
        }

        boolean sameAs(Row other) {
            return other != null
                    && millis == other.millis
                    && type == other.type
                    && digits.equals(other.digits)
                    && name.equals(other.name)
                    && sim.equals(other.sim);
        }
    }

    interface Listener {
        void onCallLogChanged(List<Row> rows);
    }

    private static final CallLogStore INSTANCE = new CallLogStore();

    static CallLogStore get() {
        return INSTANCE;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Row> rows = new ArrayList<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final Map<String, String> simLabels = new HashMap<>();
    private boolean loading = false;
    private boolean loaded = false;
    private int version = 0;

    private CallLogStore() {
    }

    /** The cached rows. Read on the main thread only. */
    List<Row> snapshot() {
        return rows;
    }

    boolean isLoaded() {
        return loaded;
    }

    int version() {
        return version;
    }

    void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** Reads the log on a worker thread; every listener is told when it lands. */
    void refresh(Context context) {
        if (loading || context == null) {
            return;
        }
        loading = true;
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            final List<Row> fresh = read(app);
            handler.post(() -> {
                loading = false;
                loaded = true;
                rows.clear();
                rows.addAll(fresh);
                version++;
                for (Listener listener : new ArrayList<>(listeners)) {
                    listener.onCallLogChanged(rows);
                }
            });
        }, "call-log-read").start();
    }

    /** Every cached row for one number, newest first. */
    List<Row> forNumber(String number) {
        List<Row> out = new ArrayList<>();
        String digits = KeypadScreen.digitsOf(number);
        if (digits.isEmpty()) {
            return out;
        }
        for (Row row : rows) {
            if (row.digits.equals(digits)) {
                out.add(row);
            }
        }
        return out;
    }

    // ---- reading ------------------------------------------------------------

    private List<Row> read(Context ctx) {
        List<Row> out = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            return out;
        }
        String[] projection = {
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.PHONE_ACCOUNT_ID,
                CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
        };
        SimpleDateFormat dayFmt = new SimpleDateFormat("dd/MM/yyyy", new Locale("ar"));
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", new Locale("ar"));
        try (Cursor c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                projection, null, null, CallLog.Calls.DATE + " DESC")) {
            if (c == null) {
                return out;
            }
            int nNumber = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
            int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
            int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
            int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
            int nDuration = c.getColumnIndexOrThrow(CallLog.Calls.DURATION);
            int nAccount = c.getColumnIndexOrThrow(CallLog.Calls.PHONE_ACCOUNT_ID);
            int nComponent = c.getColumnIndexOrThrow(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME);
            while (c.moveToNext() && out.size() < 800) {
                long millis = c.getLong(nDate);
                Date date = new Date(millis);
                String account = c.isNull(nAccount) ? null : c.getString(nAccount);
                String component = c.isNull(nComponent) ? null : c.getString(nComponent);
                out.add(new Row(
                        c.getString(nName),
                        c.getString(nNumber),
                        dayFmt.format(date),
                        timeFmt.format(date),
                        millis,
                        c.getLong(nDuration),
                        c.getInt(nType),
                        simLabel(ctx, account, component)));
            }
        } catch (Exception ignored) {
            // Permission pulled away or a broken provider: keep what we have.
        }
        return out;
    }

    /** The line a call went through, e.g. «Etisalat» or «شريحة 2». */
    private String simLabel(Context ctx, String accountId, String component) {
        if (TextUtils.isEmpty(accountId)) {
            return "";
        }
        String key = accountId + "@" + component;
        String cached = simLabels.get(key);
        if (cached != null) {
            return cached;
        }
        String label = "";
        try {
            TelecomManager tm =
                    (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            ComponentName name = component == null ? null : ComponentName.unflattenFromString(component);
            if (tm != null && name != null) {
                PhoneAccountHandle handle = new PhoneAccountHandle(name, accountId);
                PhoneAccount account = tm.getPhoneAccount(handle);
                if (account != null && account.getLabel() != null) {
                    label = account.getLabel().toString().trim();
                }
            }
        } catch (Exception ignored) {
        }
        simLabels.put(key, label);
        return label;
    }
}
