package com.hamada.dialer;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The two small local lists: favourites and blocked numbers.
 *
 * Each entry is stored as "digits|number", keyed by the digits of the number,
 * so 0115..., +20115... and 0020115... are the same entry.
 */
final class Store {

    private static final String PREFS = "dialer_lists";
    private static final String FAVOURITES = "favourites";
    private static final String BLOCKED = "blocked";
    private static final String SEP = "|";

    private Store() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Each entry is {digits, number}. */
    static List<String[]> favourites(Context c) {
        return read(prefs(c).getStringSet(FAVOURITES, null));
    }

    static List<String[]> blocked(Context c) {
        return read(prefs(c).getStringSet(BLOCKED, null));
    }

    static boolean isFavourite(Context c, String number) {
        return contains(favourites(c), digits(number));
    }

    static boolean isBlocked(Context c, String number) {
        return contains(blocked(c), digits(number));
    }

    /** Adds or removes the number; returns true when it ended up in the list. */
    static boolean toggleFavourite(Context c, String number) {
        return toggle(c, FAVOURITES, number);
    }

    static boolean toggleBlocked(Context c, String number) {
        return toggle(c, BLOCKED, number);
    }

    static void unblock(Context c, String number) {
        write(c, BLOCKED, without(blocked(c), digits(number)));
    }

    // ---- internals ----------------------------------------------------------

    private static String digits(String number) {
        return KeypadScreen.digitsOf(number);
    }

    private static boolean toggle(Context c, String key, String number) {
        String digits = digits(number);
        if (digits.isEmpty()) {
            return false;
        }
        List<String[]> current = FAVOURITES.equals(key) ? favourites(c) : blocked(c);
        boolean had = contains(current, digits);
        List<String[]> next = new ArrayList<>();
        if (had) {
            next.addAll(without(current, digits));
        } else {
            next.addAll(current);
            next.add(new String[]{digits, number});
        }
        write(c, key, next);
        return !had;
    }

    private static List<String[]> without(List<String[]> list, String digits) {
        List<String[]> out = new ArrayList<>();
        for (String[] e : list) {
            if (!e[0].equals(digits)) {
                out.add(e);
            }
        }
        return out;
    }

    private static boolean contains(List<String[]> list, String digits) {
        if (digits.isEmpty()) {
            return false;
        }
        for (String[] e : list) {
            if (e[0].equals(digits)) {
                return true;
            }
        }
        return false;
    }

    private static List<String[]> read(Set<String> raw) {
        List<String[]> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String s : raw) {
            if (s == null) {
                continue;
            }
            int i = s.indexOf(SEP);
            if (i <= 0) {
                continue;
            }
            out.add(new String[]{s.substring(0, i), s.substring(i + 1)});
        }
        return out;
    }

    private static void write(Context c, String key, List<String[]> list) {
        Set<String> set = new LinkedHashSet<>();
        for (String[] e : list) {
            set.add(e[0] + SEP + e[1]);
        }
        prefs(c).edit().putStringSet(key, set).apply();
    }
}
