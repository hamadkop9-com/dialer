package com.hamada.dialer;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 10;
    private static final int REQ_ROLE = 20;
    private static final int REQ_CONTACTS = 30;
    private static final int REQ_SMS = 40;

    private static final String[] PERMS = {
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            // Needed to list the SIMs for the line picker on a dual-SIM phone.
            Manifest.permission.READ_PHONE_STATE
    };

    private FrameLayout content;
    private CallLogScreen logScreen;
    private KeypadScreen keypad;
    private ContactsScreen contacts;
    private FavoritesScreen favourites;
    private MessagesScreen messages;
    private TextView[] tabs;
    private View[] tabBars;
    private ImageView starTab;
    private int current = 0;
    private boolean firstResume = true;
    private boolean contactsAsked = false;
    private boolean smsAsked = false;
    private boolean permRequestPending = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        // The whole UI is Arabic, so the layout direction is fixed to RTL and
        // does not flip on an English-locale device.
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);

        View hairline = new View(this);
        hairline.setBackgroundColor(Ui.alpha(Ui.NEON, 0x26));
        bottom.addView(hairline, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.SURFACE);
        int p = Ui.dp(this, 6);
        bar.setPadding(p, p, p, p);

        tabs = new TextView[4];
        tabBars = new View[5];
        tabs[0] = tabButton(bar, "السجل", 0);
        tabs[1] = tabButton(bar, "الأرقام", 1);
        tabs[2] = tabButton(bar, "جهات", 2);
        tabs[3] = tabButton(bar, "رسائل", 3);
        starTab = tabIcon(bar, Glyphs.STAR, 4);

        bottom.addView(bar);
        root.addView(bottom);
        setContentView(root);

        logScreen = new CallLogScreen(this, this::requestDefault);
        keypad = new KeypadScreen(this);
        contacts = new ContactsScreen(this);
        favourites = new FavoritesScreen(this);
        messages = new MessagesScreen(this);

        show(0);
        askPerms();
        handleIntent(getIntent());
        // Asks GitHub for a newer release on a background thread; any failure
        // (offline, timeout, bad response) is silent and the app just carries on.
        UpdateChecker.check(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The call log refreshes itself: coming back to the app, or back from a
        // call, re-reads it. There is no refresh button any more.
        if (!firstResume && logScreen != null) {
            if (current == 0) {
                logScreen.load();
            } else if (current == 3) {
                messages.load();
            } else if (current == 4) {
                favourites.load();
            }
        }
        firstResume = false;
        // Cheap update probe on every resume; it is throttled to once every ten
        // minutes and never touches the main thread.
        UpdateChecker.check(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        Uri data = intent.getData();
        if (data != null && "tel".equals(data.getScheme())) {
            String number = data.getSchemeSpecificPart();
            if (number != null && !number.isEmpty()) {
                keypad.setNumber(Uri.decode(number));
                show(1);
            }
        }
    }

    /** A bottom tab: label with a glowing underline while it is the active one. */
    private TextView tabButton(LinearLayout bar, String label, final int index) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);

        View underline = new View(this);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                Ui.dp(this, 46), Ui.dp(this, 3));
        ulp.topMargin = Ui.dp(this, 6);
        underline.setLayoutParams(ulp);
        underline.setBackground(Ui.underline(this, Ui.NEON));
        underline.setVisibility(View.INVISIBLE);

        item.addView(t);
        item.addView(underline);
        item.setOnClickListener(v -> {
            Fx.tick();
            show(index);
        });

        tabBars[index] = underline;
        bar.addView(item);
        return t;
    }

    /** A tab whose label is a glyph instead of text (the favourites star). */
    private ImageView tabIcon(LinearLayout bar, String glyph, final int index) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(Glyphs.make(glyph, Ui.DIM));
        icon.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22)));

        View underline = new View(this);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                Ui.dp(this, 46), Ui.dp(this, 3));
        ulp.topMargin = Ui.dp(this, 6);
        ulp.gravity = Gravity.CENTER_HORIZONTAL;
        underline.setLayoutParams(ulp);
        underline.setBackground(Ui.underline(this, Ui.NEON));
        underline.setVisibility(View.INVISIBLE);

        item.addView(icon);
        item.addView(underline);
        item.setOnClickListener(v -> {
            Fx.tick();
            show(index);
        });
        tabBars[index] = underline;
        bar.addView(item);
        return icon;
    }

    private void show(int index) {
        current = index;
        content.removeAllViews();
        View v;
        if (index == 0) {
            v = logScreen.getView();
            logScreen.load();
        } else if (index == 1) {
            v = keypad.getView();
            // Fresh contacts and call log for the search, plus the permission the
            // search needs the first time this screen opens.
            keypad.refresh();
            askContacts();
        } else if (index == 2) {
            v = contacts.getView();
            contacts.load();
        } else if (index == 3) {
            v = messages.getView();
            messages.load();
            askSms();
        } else {
            v = favourites.getView();
            favourites.load();
        }
        content.addView(v);
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setTextColor(i == index ? Ui.NEON : Ui.DIM);
        }
        for (int i = 0; i < tabBars.length; i++) {
            tabBars[i].setVisibility(i == index ? View.VISIBLE : View.INVISIBLE);
        }
        starTab.setImageDrawable(Glyphs.make(Glyphs.STAR, index == 4 ? Ui.NEON : Ui.DIM));
    }

    private void askPerms() {
        for (String perm : PERMS) {
            if (ContextCompat.checkSelfPermission(this, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                permRequestPending = true;
                ActivityCompat.requestPermissions(this, PERMS, REQ_PERMS);
                return;
            }
        }
    }

    /** READ_SMS + SEND_SMS the first time the messages tab opens. */
    private void askSms() {
        if (smsAsked || permRequestPending) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        smsAsked = true;
        permRequestPending = true;
        ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS},
                REQ_SMS);
    }

    /** READ_CONTACTS on its own, the first time the search screen opens. */
    private void askContacts() {
        if (contactsAsked || permRequestPending) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        contactsAsked = true;
        permRequestPending = true;
        ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        permRequestPending = false;
        if (requestCode == REQ_PERMS) {
            show(current);
        } else if (requestCode == REQ_SMS) {
            if (messages != null) {
                messages.load();
            }
        } else if (requestCode == REQ_CONTACTS) {
            // Granted: pull the contacts in. Denied: the search keeps working on
            // the call log alone.
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                keypad.refresh();
            }
        }
    }

    @Override
    public void onBackPressed() {
        // Inside a conversation, back returns to the conversation list first.
        if (current == 3 && messages != null && messages.goBack()) {
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        Fx.release();
        super.onDestroy();
    }

    private void requestDefault() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)
                        && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                    startActivityForResult(
                            rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE);
                }
            } else {
                Intent i = new Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER);
                i.putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                        getPackageName());
                startActivity(i);
            }
        } catch (Exception ignored) {
        }
    }
}
