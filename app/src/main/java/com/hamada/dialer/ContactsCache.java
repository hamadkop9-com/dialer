package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Contacts read once and kept in memory: the keypad search and anything else
 * that needs names reuses this instead of hitting the provider again.
 */
final class ContactsCache {

    static final class Contact {
        final String name;
        final String number;
        final String digits;
        final String nameLower;

        Contact(String name, String number) {
            this.name = name == null ? "" : name.trim();
            this.number = number == null ? "" : number.trim();
            this.digits = KeypadScreen.digitsOf(this.number);
            this.nameLower = this.name.toLowerCase(Locale.ROOT);
        }
    }

    private static final ContactsCache INSTANCE = new ContactsCache();

    static ContactsCache get() {
        return INSTANCE;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Contact> contacts = new ArrayList<>();
    private boolean loading = false;
    private boolean loaded = false;
    private int version = 0;

    private ContactsCache() {
    }

    List<Contact> snapshot() {
        return contacts;
    }

    boolean isLoaded() {
        return loaded;
    }

    /** Forces the next load to read the provider again (e.g. after a grant). */
    void invalidate() {
        loaded = false;
        version++;
    }

    int version() {
        return version;
    }

    /** Reads contacts in the background; runs {@code after} on the main thread. */
    void load(Context context, Runnable after) {
        if (loading) {
            return;
        }
        if (loaded) {
            if (after != null) {
                after.run();
            }
            return;
        }
        loading = true;
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            final List<Contact> fresh = read(app);
            handler.post(() -> {
                loading = false;
                loaded = true;
                contacts.clear();
                contacts.addAll(fresh);
                version++;
                if (after != null) {
                    after.run();
                }
            });
        }, "contacts-read").start();
    }

    private List<Contact> read(Context ctx) {
        List<Contact> out = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return out;
        }
        String[] projection = {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
        };
        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection,
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (c == null) {
                return out;
            }
            int nName = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
            int nNumber = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER);
            while (c.moveToNext() && out.size() < 2000) {
                Contact contact = new Contact(c.getString(nName), c.getString(nNumber));
                if (!contact.digits.isEmpty()) {
                    out.add(contact);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
