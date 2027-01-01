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
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 10;
    private static final int REQ_ROLE = 20;

    private static final String[] PERMS = {
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE
    };

    private FrameLayout content;
    private CallLogScreen logScreen;
    private KeypadScreen keypad;
    private ContactsScreen contacts;
    private TextView[] tabs;
    private int current = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Ui.SURFACE);
        int p = Ui.dp(this, 6);
        bar.setPadding(p, p, p, p);

        tabs = new TextView[3];
        tabs[0] = tabButton("السجل", 0);
        tabs[1] = tabButton("الأرقام", 1);
        tabs[2] = tabButton("جهات", 2);
        bar.addView(tabs[0]);
        bar.addView(tabs[1]);
        bar.addView(tabs[2]);

        TextView star = new TextView(this);
        star.setText("★");
        star.setTextSize(16);
        star.setTextColor(Ui.DIM);
        int sp = Ui.dp(this, 10);
        star.setPadding(sp, sp, sp, sp);
        star.setOnClickListener(v -> requestDefault());
        bar.addView(star);

        root.addView(bar);
        setContentView(root);

        logScreen = new CallLogScreen(this);
        keypad = new KeypadScreen(this);
        contacts = new ContactsScreen(this);

        show(0);
        askPerms();
        handleIntent(getIntent());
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

    private TextView tabButton(String label, final int index) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, 12);
        t.setPadding(pad, pad, pad, pad);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        t.setOnClickListener(v -> {
            Fx.tick();
            show(index);
        });
        return t;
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
        } else {
            v = contacts.getView();
            contacts.load();
        }
        content.addView(v);
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setTextColor(i == index ? Ui.NEON : Ui.DIM);
        }
    }

    private void askPerms() {
        for (String perm : PERMS) {
            if (ContextCompat.checkSelfPermission(this, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, PERMS, REQ_PERMS);
                return;
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            show(current);
        }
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
