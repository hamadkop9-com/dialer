package com.hamada.dialer;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * The in-call screen: the one place a call is driven from.
 *
 * It shows the caller (photo or initial, name or number), a plain Arabic status
 * line, a running duration and the round neon controls. Incoming calls get the
 * green answer / red reject pair, and the proximity sensor blanks the screen
 * while the phone is against the ear.
 *
 * All Telecom work goes through the {@link DialerInCallService}; nothing here
 * polls in a loop, and every failure path ends with the screen closing instead
 * of hanging.
 */
public class InCallActivity extends AppCompatActivity implements DialerInCallService.Listener {

    private LinearLayout identity;
    private FrameLayout avatarBox;
    private ImageView avatarPhoto;
    private TextView avatarLetter;
    private TextView nameView;
    private TextView numberView;
    private TextView addContactView;
    private TextView stateView;
    private TextView timerView;

    private LinearLayout inCallBar;
    private LinearLayout incomingBar;
    private LinearLayout keypadPanel;
    private TextView dtmfView;

    private RoundButton muteButton;
    private RoundButton speakerButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder dtmf = new StringBuilder();

    private Call call;
    private Call.Callback callback;
    private long activeSince = 0;
    private boolean muted = false;
    private boolean speaker = false;
    private boolean finishing = false;
    private int pickRetries = 0;
    private String shownNumber = "";
    private PowerManager.WakeLock proximity;

    private final Runnable finishTask = new Runnable() {
        @Override
        public void run() {
            finish();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateTimer();
            syncAudio();
            if (activeSince > 0) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // An incoming call must be able to wake the phone and show over the keyguard.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Ui.dp(this, 24);
        column.setPadding(p, p, p, Ui.dp(this, 26));
        root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        column.addView(spacer(1f));

        identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.VERTICAL);
        identity.setGravity(Gravity.CENTER_HORIZONTAL);

        avatarBox = new FrameLayout(this);
        avatarBox.setBackground(Ui.ring(this, Ui.NEON, 1.6f));
        avatarBox.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, 96), Ui.dp(this, 96)));

        avatarPhoto = new ImageView(this);
        avatarPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarPhoto.setVisibility(View.GONE);
        avatarPhoto.setClipToOutline(true);
        avatarPhoto.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        FrameLayout.LayoutParams photoLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        int inset = Ui.dp(this, 4);
        photoLp.setMargins(inset, inset, inset, inset);
        avatarBox.addView(avatarPhoto, photoLp);

        avatarLetter = Ui.label(this, "", 38, Ui.NEON);
        avatarLetter.setGravity(Gravity.CENTER);
        avatarLetter.setTypeface(Typeface.DEFAULT_BOLD);
        avatarBox.addView(avatarLetter, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        identity.addView(avatarBox);

        nameView = Ui.label(this, "", 28, Ui.TEXT);
        nameView.setGravity(Gravity.CENTER);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = Ui.dp(this, 18);
        identity.addView(nameView, nameLp);

        numberView = Ui.label(this, "", 15, Ui.DIM);
        numberView.setGravity(Gravity.CENTER);
        numberView.setSingleLine(true);
        numberView.setEllipsize(TextUtils.TruncateAt.END);
        numberView.setPadding(0, Ui.dp(this, 4), 0, 0);
        numberView.setVisibility(View.GONE);
        identity.addView(numberView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        addContactView = Ui.label(this, "إضافة جهة اتصال", 12, Ui.NEON);
        addContactView.setGravity(Gravity.CENTER);
        addContactView.setBackground(Ui.glow(this, Ui.CARD_INNER,
                Ui.alpha(Ui.NEON, 0xAA), 14, 1f));
        addContactView.setPadding(Ui.dp(this, 14), Ui.dp(this, 7),
                Ui.dp(this, 14), Ui.dp(this, 7));
        addContactView.setVisibility(View.GONE);
        addContactView.setOnClickListener(v -> addToContacts());
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = Ui.dp(this, 12);
        addLp.gravity = Gravity.CENTER_HORIZONTAL;
        identity.addView(addContactView, addLp);

        stateView = Ui.label(this, "", 15, Ui.NEON);
        stateView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stateLp.topMargin = Ui.dp(this, 18);
        identity.addView(stateView, stateLp);

        timerView = Ui.label(this, "", 13, Ui.DIM);
        timerView.setGravity(Gravity.CENTER);
        timerView.setPadding(0, Ui.dp(this, 4), 0, 0);
        timerView.setVisibility(View.GONE);
        identity.addView(timerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        column.addView(identity, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        keypadPanel = buildKeypad();
        keypadPanel.setVisibility(View.GONE);
        column.addView(keypadPanel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        column.addView(spacer(1f));

        // ---- in-call controls: mute, speaker, keypad, and the red end button ----
        inCallBar = new LinearLayout(this);
        inCallBar.setOrientation(LinearLayout.VERTICAL);
        inCallBar.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout toggles = new LinearLayout(this);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setGravity(Gravity.CENTER);
        muteButton = roundButton(Glyphs.MIC_OFF, "كتم", 62, this::toggleMute);
        speakerButton = roundButton(Glyphs.SPEAKER, "مكبر", 62, this::toggleSpeaker);
        RoundButton pad = roundButton(Glyphs.KEYPAD, "لوحة", 62, this::toggleKeypad);
        toggles.addView(muteButton.box);
        toggles.addView(speakerButton.box);
        toggles.addView(pad.box);
        inCallBar.addView(toggles, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        RoundButton end = roundButton(Glyphs.HANGUP, "إنهاء", 74, this::hangup);
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        endLp.gravity = Gravity.CENTER_HORIZONTAL;
        endLp.topMargin = Ui.dp(this, 20);
        end.box.setLayoutParams(endLp);
        end.icon.setImageDrawable(Glyphs.make(Glyphs.HANGUP, Ui.RED));
        end.circle.setBackground(Ui.ring(this, Ui.RED, 1.8f));
        end.label.setTextColor(Ui.RED);
        inCallBar.addView(end.box);

        column.addView(inCallBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- incoming controls: reject and answer ----
        incomingBar = new LinearLayout(this);
        incomingBar.setOrientation(LinearLayout.HORIZONTAL);
        incomingBar.setGravity(Gravity.CENTER);
        incomingBar.setVisibility(View.GONE);
        RoundButton reject = roundButton(Glyphs.HANGUP, "رفض", 74, this::reject);
        reject.icon.setImageDrawable(Glyphs.make(Glyphs.HANGUP, Ui.RED));
        reject.circle.setBackground(Ui.ring(this, Ui.RED, 1.8f));
        reject.label.setTextColor(Ui.RED);
        RoundButton answer = roundButton(Glyphs.CALL, "رد", 74, this::answer);
        answer.icon.setImageDrawable(Glyphs.make(Glyphs.CALL, Ui.GREEN));
        answer.circle.setBackground(Ui.ring(this, Ui.GREEN, 1.8f));
        answer.label.setTextColor(Ui.GREEN);
        incomingBar.addView(reject.box);
        incomingBar.addView(answer.box);
        column.addView(incomingBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        DialerInCallService.setListener(this);
        pickCall();
    }

    // ---- building blocks ----------------------------------------------------

    private View spacer(float weight) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 0, weight));
        return v;
    }

    private static final class RoundButton {
        LinearLayout box;
        FrameLayout circle;
        ImageView icon;
        TextView label;
        String glyph;
    }

    private RoundButton roundButton(String glyph, String label, int sizeDp, Runnable action) {
        RoundButton b = new RoundButton();
        b.glyph = glyph;

        b.box = new LinearLayout(this);
        b.box.setOrientation(LinearLayout.VERTICAL);
        b.box.setGravity(Gravity.CENTER);
        b.box.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        b.circle = new FrameLayout(this);
        b.circle.setBackground(Ui.ring(this, Ui.NEON, 1.5f));
        b.circle.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));

        int iconSize = Math.round(sizeDp * 0.42f);
        b.icon = new ImageView(this);
        b.icon.setImageDrawable(Glyphs.make(glyph, Ui.NEON));
        b.icon.setLayoutParams(new FrameLayout.LayoutParams(
                Ui.dp(this, iconSize), Ui.dp(this, iconSize), Gravity.CENTER));
        b.circle.addView(b.icon);

        b.label = Ui.label(this, label, 11, Ui.DIM);
        b.label.setGravity(Gravity.CENTER);
        b.label.setPadding(0, Ui.dp(this, 7), 0, 0);

        b.box.addView(b.circle);
        b.box.addView(b.label);
        b.box.setOnClickListener(v -> {
            Fx.tick();
            action.run();
        });
        return b;
    }

    private LinearLayout buildKeypad() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(Ui.round(this, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x66), 20));
        int p = Ui.dp(this, 12);
        panel.setPadding(p, p, p, p);

        dtmfView = Ui.label(this, "", 22, Ui.TEXT);
        dtmfView.setGravity(Gravity.CENTER);
        dtmfView.setSingleLine(true);
        dtmfView.setEllipsize(TextUtils.TruncateAt.START);
        dtmfView.setPadding(0, 0, 0, Ui.dp(this, 8));
        panel.addView(dtmfView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            for (int c = 0; c < 3; c++) {
                final char ch = keys[r * 3 + c].charAt(0);
                TextView key = Ui.label(this, keys[r * 3 + c], 22, Ui.TEXT);
                key.setGravity(Gravity.CENTER);
                key.setBackground(Ui.touchable(this, Ui.CARD, Ui.NEON, 14));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0,
                        Ui.dp(this, 52), 1f);
                int m = Ui.dp(this, 4);
                klp.setMargins(m, m, m, m);
                key.setLayoutParams(klp);
                key.setOnClickListener(v -> {
                    Fx.digit(ch);
                    sendDtmf(ch);
                });
                row.addView(key);
            }
            panel.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        TextView done = Ui.label(this, "تم", 14, Ui.NEON);
        done.setGravity(Gravity.CENTER);
        done.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        done.setOnClickListener(v -> toggleKeypad());
        panel.addView(done, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return panel;
    }

    // ---- call plumbing ------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        DialerInCallService.setListener(this);
        pickCall();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        pickCall();
    }

    @Override
    public void onCallsChanged() {
        pickCall();
    }

    @Override
    public void onServiceGone() {
        // The service is going away. If Telecom still has a call for us the
        // retry in pickCall picks it up again; otherwise the screen closes.
        handler.postDelayed(this::pickCall, 200);
    }

    private void pickCall() {
        List<Call> calls = DialerInCallService.calls();
        if (calls == null) {
            // The service may still be starting; retry a few times, then give up.
            if (pickRetries++ < 8) {
                handler.postDelayed(this::pickCall, 250);
            } else {
                finish();
            }
            return;
        }
        pickRetries = 0;

        Call best = choose(calls);
        if (best == null) {
            if (call != null) {
                call = null;
                stateView.setText("انتهت");
                timerView.setVisibility(View.GONE);
                inCallBar.setVisibility(View.GONE);
                incomingBar.setVisibility(View.GONE);
                keypadPanel.setVisibility(View.GONE);
                identity.setVisibility(View.VISIBLE);
            }
            scheduleFinish();
            return;
        }

        handler.removeCallbacks(finishTask);
        finishing = false;
        if (best != call) {
            attach(best);
        }
        update();
    }

    /** A ringing call wins, otherwise the first call that is still alive. */
    private static Call choose(List<Call> calls) {
        if (calls == null || calls.isEmpty()) {
            return null;
        }
        for (Call c : calls) {
            int s = c.getState();
            if (s == Call.STATE_RINGING || s == Call.STATE_SIMULATED_RINGING) {
                return c;
            }
        }
        for (Call c : calls) {
            int s = c.getState();
            if (s != Call.STATE_DISCONNECTED && s != Call.STATE_DISCONNECTING) {
                return c;
            }
        }
        return null;
    }

    private void attach(Call c) {
        if (call != null && callback != null) {
            try {
                call.unregisterCallback(callback);
            } catch (Exception ignored) {
            }
        }
        call = c;
        activeSince = 0;
        muted = false;
        speaker = false;
        callback = new Call.Callback() {
            @Override
            public void onStateChanged(Call changed, int state) {
                runOnUiThread(InCallActivity.this::update);
            }
        };
        try {
            call.registerCallback(callback);
        } catch (Exception ignored) {
        }
    }

    private void update() {
        if (call == null) {
            return;
        }
        Call.Details details = call.getDetails();
        String number = "";
        if (details != null && details.getHandle() != null) {
            String s = details.getHandle().getSchemeSpecificPart();
            if (!TextUtils.isEmpty(s)) {
                number = s;
            }
        }
        if (!number.equals(shownNumber)) {
            shownNumber = number;
            resetIdentity(number);
            lookupContact(number);
        }

        int state = call.getState();
        boolean ringing = state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING;
        boolean ended = state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING;

        stateView.setText(stateLabel(state));
        if (ringing && keypadPanel.getVisibility() == View.VISIBLE) {
            toggleKeypad();
        }
        incomingBar.setVisibility(ringing ? View.VISIBLE : View.GONE);
        inCallBar.setVisibility(ringing || ended ? View.GONE : View.VISIBLE);

        if (state == Call.STATE_ACTIVE || state == Call.STATE_AUDIO_PROCESSING) {
            if (activeSince == 0) {
                activeSince = SystemClock.elapsedRealtime();
            }
            acquireProximity();
            startTicker();
        } else if (state == Call.STATE_HOLDING) {
            releaseProximity();
        }

        if (ended) {
            releaseProximity();
            handler.removeCallbacks(tick);
            timerView.setVisibility(View.GONE);
            if (state == Call.STATE_DISCONNECTED) {
                scheduleFinish();
            }
        }

        updateTimer();
        syncAudio();
    }

    /** Every Call.State gets a plain Arabic line; none of them falls back to "...". */
    private static String stateLabel(int state) {
        switch (state) {
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING:
            case Call.STATE_SELECT_PHONE_ACCOUNT:
                return "بيتصل...";
            case Call.STATE_RINGING:
            case Call.STATE_SIMULATED_RINGING:
                return "بيرن...";
            case Call.STATE_ACTIVE:
            case Call.STATE_AUDIO_PROCESSING:
                return "جاري الكلام";
            case Call.STATE_HOLDING:
                return "معلّق";
            case Call.STATE_DISCONNECTING:
            case Call.STATE_DISCONNECTED:
                return "انتهت";
            case Call.STATE_PULLING_CALL:
                return "بيتم التحويل";
            default:
                return "مكالمة";
        }
    }

    private void scheduleFinish() {
        if (finishing) {
            return;
        }
        finishing = true;
        releaseProximity();
        handler.removeCallbacks(tick);
        handler.removeCallbacks(finishTask);
        handler.postDelayed(finishTask, 1200);
    }

    // ---- timer --------------------------------------------------------------

    private void startTicker() {
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    private void updateTimer() {
        if (activeSince == 0) {
            timerView.setVisibility(View.GONE);
            return;
        }
        long seconds = Math.max(0, (SystemClock.elapsedRealtime() - activeSince) / 1000);
        timerView.setText(duration(seconds));
        timerView.setVisibility(View.VISIBLE);
    }

    private static String duration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    // ---- caller identity ----------------------------------------------------

    private void resetIdentity(String number) {
        nameView.setText(TextUtils.isEmpty(number) ? "مكالمة" : number);
        numberView.setText("");
        numberView.setVisibility(View.GONE);
        addContactView.setVisibility(View.GONE);
        avatarPhoto.setVisibility(View.GONE);
        avatarLetter.setVisibility(View.VISIBLE);
        avatarLetter.setText(firstLetter(number));
    }

    private static String firstLetter(String text) {
        if (TextUtils.isEmpty(text)) {
            return "؟";
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return "؟";
        }
        char c = t.charAt(0);
        if (Character.isLetter(c)) {
            return String.valueOf(Character.toUpperCase(c));
        }
        if (Character.isDigit(c)) {
            return String.valueOf(c);
        }
        return "#";
    }

    /** Looks the number up in contacts on a worker thread: name, saved flag, photo. */
    private void lookupContact(final String number) {
        if (TextUtils.isEmpty(number)) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        new Thread(() -> {
            String name = null;
            Bitmap photo = null;
            boolean saved = false;
            try {
                Uri uri = Uri.withAppendedPath(
                        ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
                String[] projection = {
                        ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
                };
                try (Cursor c = getContentResolver().query(uri, projection, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        saved = true;
                        name = c.getString(0);
                        if (!c.isNull(1)) {
                            photo = loadPhoto(c.getString(1));
                        }
                    }
                }
            } catch (Exception ignored) {
                // No contacts access or a bad row: the number alone is fine.
            }
            final String foundName = name;
            final Bitmap foundPhoto = photo;
            final boolean foundSaved = saved;
            runOnUiThread(() -> applyContact(number, foundSaved, foundName, foundPhoto));
        }, "caller-lookup").start();
    }

    private Bitmap loadPhoto(String uri) {
        try (InputStream in = getContentResolver().openInputStream(Uri.parse(uri))) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            return BitmapFactory.decodeStream(in, null, options);
        } catch (Exception e) {
            return null;
        }
    }

    private void applyContact(String number, boolean saved, String name, Bitmap photo) {
        if (!number.equals(shownNumber)) {
            return; // the call changed while the lookup was running
        }
        String display = TextUtils.isEmpty(name) ? number : name;
        nameView.setText(display);
        if (saved && !TextUtils.isEmpty(number)) {
            numberView.setText(number);
            numberView.setVisibility(View.VISIBLE);
        } else {
            numberView.setVisibility(View.GONE);
        }
        addContactView.setVisibility(saved ? View.GONE : View.VISIBLE);
        if (photo != null) {
            avatarPhoto.setImageBitmap(photo);
            avatarPhoto.setVisibility(View.VISIBLE);
            avatarLetter.setVisibility(View.GONE);
        } else {
            avatarPhoto.setVisibility(View.GONE);
            avatarLetter.setVisibility(View.VISIBLE);
            avatarLetter.setText(firstLetter(display));
        }
    }

    // ---- actions ------------------------------------------------------------

    private void answer() {
        try {
            if (call != null) {
                call.answer(VideoProfile.STATE_AUDIO_ONLY);
                return;
            }
        } catch (Exception ignored) {
            // fall through to Telecom
        }
        try {
            TelecomManager tm = (TelecomManager) getSystemService(TELECOM_SERVICE);
            if (tm != null) {
                tm.acceptRingingCall();
            }
        } catch (Exception ignored) {
        }
    }

    private void reject() {
        try {
            if (call != null) {
                call.reject(false, null);
            }
        } catch (Exception ignored) {
        }
        scheduleFinish();
    }

    private void hangup() {
        try {
            if (call != null) {
                call.disconnect();
            }
        } catch (Exception ignored) {
        }
        scheduleFinish();
    }

    private void toggleMute() {
        DialerInCallService svc = DialerInCallService.instance;
        if (svc == null) {
            return;
        }
        muted = !muted;
        try {
            svc.setMuted(muted);
        } catch (Exception ignored) {
        }
        paintToggle(muteButton, muted, Ui.RED);
    }

    private void toggleSpeaker() {
        DialerInCallService svc = DialerInCallService.instance;
        if (svc == null) {
            return;
        }
        CallAudioState state = null;
        try {
            state = svc.getCallAudioState();
        } catch (Exception ignored) {
        }
        boolean on = state != null && state.getRoute() == CallAudioState.ROUTE_SPEAKER;
        try {
            svc.setAudioRoute(on ? CallAudioState.ROUTE_EARPIECE
                    : CallAudioState.ROUTE_SPEAKER);
        } catch (Exception ignored) {
        }
        speaker = !on;
        paintToggle(speakerButton, speaker, Ui.GREEN);
    }

    private void syncAudio() {
        DialerInCallService svc = DialerInCallService.instance;
        if (svc == null) {
            return;
        }
        CallAudioState state = null;
        try {
            state = svc.getCallAudioState();
        } catch (Exception ignored) {
        }
        if (state != null) {
            muted = state.isMuted();
            speaker = state.getRoute() == CallAudioState.ROUTE_SPEAKER;
        }
        paintToggle(muteButton, muted, Ui.RED);
        paintToggle(speakerButton, speaker, Ui.GREEN);
    }

    private void paintToggle(RoundButton button, boolean on, int onColor) {
        if (button == null) {
            return;
        }
        int color = on ? onColor : Ui.NEON;
        button.icon.setImageDrawable(Glyphs.make(button.glyph, color));
        button.circle.setBackground(Ui.ring(this, color, on ? 2.2f : 1.5f));
        button.label.setTextColor(on ? onColor : Ui.DIM);
    }

    private void toggleKeypad() {
        boolean show = keypadPanel.getVisibility() != View.VISIBLE;
        keypadPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        identity.setVisibility(show ? View.GONE : View.VISIBLE);
        if (!show) {
            dtmf.setLength(0);
            dtmfView.setText("");
        }
    }

    private void sendDtmf(char ch) {
        if (call == null) {
            return;
        }
        dtmf.append(ch);
        dtmfView.setText(dtmf.toString());
        try {
            call.playDtmfTone(ch);
            handler.postDelayed(() -> {
                try {
                    if (call != null) {
                        call.stopDtmfTone();
                    }
                } catch (Exception ignored) {
                }
            }, 180);
        } catch (Exception ignored) {
        }
    }

    private void addToContacts() {
        if (TextUtils.isEmpty(shownNumber)) {
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_INSERT);
            i.setType(ContactsContract.Contacts.CONTENT_TYPE);
            i.putExtra(ContactsContract.Intents.Insert.PHONE, shownNumber);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    // ---- proximity ----------------------------------------------------------

    private void acquireProximity() {
        if (proximity == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                proximity = pm.newWakeLock(
                        PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "Dialer:proximity");
                proximity.setReferenceCounted(false);
            }
        }
        if (proximity != null && !proximity.isHeld()) {
            try {
                proximity.acquire();
            } catch (Exception ignored) {
            }
        }
    }

    private void releaseProximity() {
        if (proximity != null && proximity.isHeld()) {
            try {
                proximity.release();
            } catch (Exception ignored) {
            }
        }
    }

    // ---- lifecycle ----------------------------------------------------------

    @Override
    public void onBackPressed() {
        if (keypadPanel.getVisibility() == View.VISIBLE) {
            toggleKeypad();
            return;
        }
        // There is no other way back to a live call, so the screen stays put.
        if (call == null || call.getState() == Call.STATE_DISCONNECTED) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releaseProximity();
        DialerInCallService.clearListener(this);
        if (call != null && callback != null) {
            try {
                call.unregisterCallback(callback);
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }
}
