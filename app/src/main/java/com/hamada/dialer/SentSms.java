package com.hamada.dialer;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Messages this app sent itself.
 *
 * A phone only writes outgoing SMS into the system store when the app is the
 * default SMS app, which this one deliberately is not. So a copy of every sent
 * message is kept here and merged back into the conversation, otherwise it would
 * vanish as soon as the conversation is reopened.
 */
final class SentSms {

    private static final String PREFS = "dialer_sent_sms";
    private static final String SEP = "\u0001";
    private static final int MAX_PER_ADDRESS = 200;

    private SentSms() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(String address) {
        String digits = KeypadScreen.digitsOf(address);
        return "to_" + (digits.isEmpty() ? address : digits);
    }

    /** Each entry is {dateMillis, body}, oldest first. */
    static List<String[]> forAddress(Context c, String address) {
        List<String[]> out = new ArrayList<>();
        if (address == null || address.isEmpty()) {
            return out;
        }
        for (String raw : read(c, address)) {
            int i = raw.indexOf(SEP);
            if (i <= 0) {
                continue;
            }
            out.add(new String[]{raw.substring(0, i), raw.substring(i + 1)});
        }
        Collections.sort(out, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return Long.compare(parse(a[0]), parse(b[0]));
            }
        });
        return out;
    }

    static void add(Context c, String address, String body, long date) {
        if (address == null || address.isEmpty() || body == null) {
            return;
        }
        List<String[]> all = forAddress(c, address);
        all.add(new String[]{String.valueOf(date), body});
        int from = Math.max(0, all.size() - MAX_PER_ADDRESS);
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (int i = from; i < all.size(); i++) {
            set.add(all.get(i)[0] + SEP + all.get(i)[1]);
        }
        prefs(c).edit().putStringSet(key(address), set).apply();
    }

    private static java.util.Set<String> read(Context c, String address) {
        return prefs(c).getStringSet(key(address), null) == null
                ? new LinkedHashSet<String>()
                : new LinkedHashSet<>(prefs(c).getStringSet(key(address), null));
    }

    private static long parse(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        }
    }
}
