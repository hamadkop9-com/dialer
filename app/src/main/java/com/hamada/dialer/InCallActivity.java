package com.hamada.dialer;

import android.Manifest;
import android.app.AlertDialog;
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
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.telephony.SmsManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * The in-call screen.
 *
 * Two rules keep it from ever feeling stuck:
 *
 * 1. The main thread never waits on Telecom. Every Call/InCallService call
 *    (answer, reject, hang up, mute, route, DTMF, conference, new call) is
 *    posted to a dedicated worker thread, so a slow or busy Telecom can not
 *    freeze the UI.
 * 2. The one-second timer only rewrites the timer text when the text actually
 *    changes. Audio state arrives as a push from the InCallService instead of
 *    being polled, and the button drawables are built once and swapped.
 */
public class InCallActivity extends AppCompatActivity implements DialerInCallService.Listener {

    private static final int MODE_DTMF = 0;
    private static final int MODE_DIAL = 1;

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
    private LinearLayout dtmfFooter;
    private LinearLayout dialFooter;

    private RoundButton muteButton;
    private RoundButton speakerButton;
    private RoundButton mergeButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private Handler telecom;

    private final StringBuilder dtmf = new StringBuilder();
    private final StringBuilder dialed = new StringBuilder();
    private int panelMode = MODE_DTMF;

    private volatile Call call;
    private Call.Callback callback;
    private long activeSince = 0;
    private boolean finishing = false;
    private boolean audioPrimed = false;
    /** True once the user pressed mute or speaker: their choice is final. */
    private boolean userTouchedAudio = false;
    private int pickRetries = 0;
    private String shownNumber = "";
    private String lastTimerText = "";
    private String lastStateLabel = "";
    private int timerVisibility = View.GONE;
    private PowerManager.WakeLock proximity;

    private final Runnable finishTask = new Runnable() {
        @Override
        public void run() {
            finish();
        }
    };

    /** Coalesces bursts of Telecom callbacks into one UI pass. */
    private final Runnable updateTask = new Runnable() {
        @Override
        public void run() {
            update();
        }
    };

    private void requestUpdate() {
        handler.removeCallbacks(updateTask);
        handler.post(updateTask);
    }

    /** The two bounded audio re-checks after a call starts. */
    private final Runnable verifyTask = this::verifyAudio;

    /** One second of work: the timer text only. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateTimer();
            if (activeSince > 0) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        worker = new HandlerThread("in-call-telecom");
        worker.start();
        telecom = new Handler(worker.getLooper());

        // Nothing of ours may play audio while a call is up.
        Fx.release();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Ui.dp(this, 24);
        column.setPadding(p, p, p, Ui.dp(this, 22));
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
                Ui.dp(this, 92), Ui.dp(this, 92)));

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

        avatarLetter = Ui.label(this, "", 36, Ui.NEON);
        avatarLetter.setGravity(Gravity.CENTER);
        avatarLetter.setTypeface(Typeface.DEFAULT_BOLD);
        avatarBox.addView(avatarLetter, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        identity.addView(avatarBox);

        nameView = Ui.label(this, "", 27, Ui.TEXT);
        nameView.setGravity(Gravity.CENTER);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = Ui.dp(this, 16);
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
        stateLp.topMargin = Ui.dp(this, 16);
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

        // ---- in-call controls ----
        inCallBar = new LinearLayout(this);
        inCallBar.setOrientation(LinearLayout.VERTICAL);
        inCallBar.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout toggles = new LinearLayout(this);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setGravity(Gravity.CENTER);
        muteButton = roundButton(Glyphs.MIC_OFF, "كتم", 56, Ui.RED, this::toggleMute);
        speakerButton = roundButton(Glyphs.SPEAKER, "مكبر", 56, Ui.GREEN, this::toggleSpeaker);
        RoundButton pad = roundButton(Glyphs.KEYPAD, "لوحة", 56, Ui.NEON, this::toggleKeypad);
        RoundButton addCall = roundButton(Glyphs.PERSON_ADD, "إضافة", 56, Ui.NEON, this::openAddCall);
        toggles.addView(muteButton.box);
        toggles.addView(speakerButton.box);
        toggles.addView(pad.box);
        toggles.addView(addCall.box);
        inCallBar.addView(toggles, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout endRow = new LinearLayout(this);
        endRow.setOrientation(LinearLayout.HORIZONTAL);
        endRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams endRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        endRowLp.topMargin = Ui.dp(this, 14);

        mergeButton = roundButton(Glyphs.CALL_MERGE, "دمج", 60, Ui.GREEN, this::mergeCalls);
        mergeButton.box.setVisibility(View.GONE);
        endRow.addView(mergeButton.box);

        RoundButton end = roundButton(Glyphs.HANGUP, "إنهاء", 72, Ui.RED, this::hangup);
        end.circle.setBackground(Ui.ring(this, Ui.RED, 1.8f));
        end.icon.setImageDrawable(Glyphs.make(Glyphs.HANGUP, Ui.RED));
        end.label.setTextColor(Ui.RED);
        endRow.addView(end.box);
        inCallBar.addView(endRow, endRowLp);

        column.addView(inCallBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- incoming controls ----
        incomingBar = new LinearLayout(this);
        incomingBar.setOrientation(LinearLayout.HORIZONTAL);
        incomingBar.setGravity(Gravity.CENTER);
        incomingBar.setVisibility(View.GONE);
        RoundButton reject = roundButton(Glyphs.HANGUP, "رفض", 74, Ui.RED, this::reject);
        reject.circle.setBackground(Ui.ring(this, Ui.RED, 1.8f));
        reject.icon.setImageDrawable(Glyphs.make(Glyphs.HANGUP, Ui.RED));
        reject.label.setTextColor(Ui.RED);
        RoundButton reply = roundButton(Glyphs.MESSAGE, "رد برسالة", 66, Ui.NEON,
                this::showQuickReplies);
        reply.circle.setBackground(Ui.ring(this, Ui.NEON, 1.7f));
        reply.icon.setImageDrawable(Glyphs.make(Glyphs.MESSAGE, Ui.NEON));
        reply.label.setTextColor(Ui.NEON);
        RoundButton answer = roundButton(Glyphs.CALL, "رد", 74, Ui.GREEN, this::answer);
        answer.circle.setBackground(Ui.ring(this, Ui.GREEN, 1.8f));
        answer.icon.setImageDrawable(Glyphs.make(Glyphs.CALL, Ui.GREEN));
        answer.label.setTextColor(Ui.GREEN);
        incomingBar.addView(reject.box);
        incomingBar.addView(reply.box);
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
        int onColor;
        android.graphics.drawable.Drawable iconOff;
        android.graphics.drawable.Drawable iconOn;
        android.graphics.drawable.Drawable ringOff;
        android.graphics.drawable.Drawable ringOn;
        boolean on;
    }

    /**
     * A round neon button. Its four drawables are built once here, so toggling
     * a state only swaps a reference instead of parsing paths and building
     * gradients again.
     */
    private RoundButton roundButton(String glyph, String label, int sizeDp,
                                    int onColor, Runnable action) {
        RoundButton b = new RoundButton();
        b.glyph = glyph;
        b.onColor = onColor;

        b.box = new LinearLayout(this);
        b.box.setOrientation(LinearLayout.VERTICAL);
        b.box.setGravity(Gravity.CENTER);
        b.box.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        b.circle = new FrameLayout(this);
        b.ringOff = Ui.ring(this, Ui.NEON, 1.5f);
        b.ringOn = Ui.ring(this, onColor, 2.2f);
        b.circle.setBackground(b.ringOff);
        b.circle.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));

        int iconSize = Math.round(sizeDp * 0.42f);
        b.iconOff = Glyphs.make(glyph, Ui.NEON);
        b.iconOn = Glyphs.make(glyph, onColor);
        b.icon = new ImageView(this);
        b.icon.setImageDrawable(b.iconOff);
        b.icon.setLayoutParams(new FrameLayout.LayoutParams(
                Ui.dp(this, iconSize), Ui.dp(this, iconSize), Gravity.CENTER));
        b.circle.addView(b.icon);

        b.label = Ui.label(this, label, 11, Ui.DIM);
        b.label.setGravity(Gravity.CENTER);
        b.label.setPadding(0, Ui.dp(this, 7), 0, 0);

        b.box.addView(b.circle);
        b.box.addView(b.label);
        b.box.setOnClickListener(v -> action.run());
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
                        Ui.dp(this, 50), 1f);
                int m = Ui.dp(this, 4);
                klp.setMargins(m, m, m, m);
                key.setLayoutParams(klp);
                key.setOnClickListener(v -> onKey(ch));
                row.addView(key);
            }
            panel.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // Footer for the DTMF pad (during a call) ...
        dtmfFooter = new LinearLayout(this);
        dtmfFooter.setOrientation(LinearLayout.HORIZONTAL);
        dtmfFooter.setGravity(Gravity.CENTER);
        TextView done = Ui.label(this, "تم", 14, Ui.NEON);
        done.setGravity(Gravity.CENTER);
        done.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        done.setOnClickListener(v -> closePanel());
        dtmfFooter.addView(done, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(dtmfFooter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ... and for the "add a call" pad, where the keys build a number.
        dialFooter = new LinearLayout(this);
        dialFooter.setOrientation(LinearLayout.HORIZONTAL);
        dialFooter.setGravity(Gravity.CENTER);
        dialFooter.setVisibility(View.GONE);
        TextView cancel = Ui.label(this, "إلغاء", 14, Ui.DIM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> closePanel());
        TextView place = Ui.label(this, "اتصال", 15, Ui.GREEN);
        place.setGravity(Gravity.CENTER);
        place.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        place.setOnClickListener(v -> placeNewCall());
        dialFooter.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        dialFooter.addView(place, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        panel.addView(dialFooter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        return panel;
    }

    // ---- call plumbing ------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        CallOverlay.get().setFullScreenVisible(true);
        DialerInCallService.setListener(this);
        pickCall();
        if (activeSince > 0) {
            handler.removeCallbacks(tick);
            handler.post(tick);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        CallOverlay.get().setFullScreenVisible(false);
        super.onPause();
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
    public void onAudioStateChanged() {
        handler.post(this::syncAudio);
    }

    @Override
    public void onServiceGone() {
        handler.postDelayed(this::pickCall, 200);
    }

    private void pickCall() {
        List<Call> calls = DialerInCallService.calls();
        if (calls == null) {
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
                setTimerVisible(false);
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
        audioPrimed = false;
        userTouchedAudio = false;
        handler.removeCallbacks(verifyTask);
        lastTimerText = "";
        lastStateLabel = "";
        callback = new Call.Callback() {
            @Override
            public void onStateChanged(Call changed, int state) {
                runOnUiThread(InCallActivity.this::requestUpdate);
            }

            @Override
            public void onDetailsChanged(Call changed, Call.Details details) {
                runOnUiThread(InCallActivity.this::requestUpdate);
            }
        };
        try {
            call.registerCallback(callback);
        } catch (Exception ignored) {
        }
    }

    private void update() {
        Call current = call;
        if (current == null) {
            return;
        }
        Call.Details details = current.getDetails();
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

        int state = current.getState();
        boolean ringing = state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING;
        boolean ended = state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING;

        String label = stateLabel(state);
        if (!label.equals(lastStateLabel)) {
            lastStateLabel = label;
            stateView.setText(label);
        }
        if (ringing && keypadPanel.getVisibility() == View.VISIBLE) {
            closePanel();
        }
        incomingBar.setVisibility(ringing ? View.VISIBLE : View.GONE);
        inCallBar.setVisibility(ringing || ended ? View.GONE : View.VISIBLE);

        if (state == Call.STATE_DIALING || state == Call.STATE_CONNECTING
                || state == Call.STATE_ACTIVE || state == Call.STATE_AUDIO_PROCESSING) {
            primeAudioOnce();
        }

        if (state == Call.STATE_ACTIVE || state == Call.STATE_AUDIO_PROCESSING) {
            if (activeSince == 0) {
                activeSince = SystemClock.elapsedRealtime();
            }
            acquireProximity();
            handler.removeCallbacks(tick);
            handler.post(tick);
        } else if (state == Call.STATE_HOLDING) {
            releaseProximity();
        }

        if (ended) {
            releaseProximity();
            handler.removeCallbacks(tick);
            setTimerVisible(false);
            if (state == Call.STATE_DISCONNECTED) {
                scheduleFinish();
            }
        } else {
            updateTimer();
        }

        updateMergeButton();
        syncAudio();
    }

    /** Earpiece + unmuted at the start of a call; after that only on drift. */
    private void primeAudioOnce() {
        if (audioPrimed) {
            return;
        }
        audioPrimed = true;
        DialerInCallService svc = DialerInCallService.instance;
        if (svc != null) {
            onTelecom(svc::primeAudioForCall);
        }
        // Some phones accept a route set this early and drop it again when the
        // call really starts, and the ringback of an outgoing call then comes
        // out silent. Look again a moment later and re-assert it.
        handler.postDelayed(verifyTask, 700);
        handler.postDelayed(verifyTask, 2000);
    }

    /**
     * Re-applies earpiece + unmuted if the call drifted away from it. Bounded:
     * it runs at most twice per call, only while the call is being set up, and
     * never after the user pressed mute or speaker.
     */
    private void verifyAudio() {
        if (userTouchedAudio || isFinishing()) {
            return;
        }
        Call current = call;
        if (current == null) {
            return;
        }
        int state;
        try {
            state = current.getState();
        } catch (Exception e) {
            return;
        }
        if (state != Call.STATE_DIALING && state != Call.STATE_CONNECTING
                && state != Call.STATE_ACTIVE && state != Call.STATE_AUDIO_PROCESSING) {
            return;
        }
        DialerInCallService svc = DialerInCallService.instance;
        if (svc != null) {
            onTelecom(() -> svc.primeAudio(true));
        }
    }

    private void updateMergeButton() {
        List<Call> calls = DialerInCallService.calls();
        int live = 0;
        if (calls != null) {
            for (Call c : calls) {
                int s = c.getState();
                if (s != Call.STATE_DISCONNECTED && s != Call.STATE_DISCONNECTING) {
                    live++;
                }
            }
        }
        if (mergeButton != null) {
            mergeButton.box.setVisibility(live >= 2 ? View.VISIBLE : View.GONE);
        }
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

    private void updateTimer() {
        if (activeSince == 0) {
            setTimerVisible(false);
            return;
        }
        long seconds = Math.max(0, (SystemClock.elapsedRealtime() - activeSince) / 1000);
        String text = duration(seconds);
        if (!text.equals(lastTimerText)) {
            lastTimerText = text;
            timerView.setText(text);
        }
        setTimerVisible(true);
    }

    private void setTimerVisible(boolean visible) {
        int want = visible ? View.VISIBLE : View.GONE;
        if (timerVisibility != want) {
            timerVisibility = want;
            timerView.setVisibility(want);
        }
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

    /** Every Telecom mutation runs here, never on the main thread. */
    private void onTelecom(Runnable action) {
        Handler h = telecom;
        if (h == null) {
            return;
        }
        h.post(() -> {
            try {
                action.run();
            } catch (Exception ignored) {
            }
        });
    }

    private void answer() {
        final Call current = call;
        if (current != null) {
            onTelecom(() -> current.answer(VideoProfile.STATE_AUDIO_ONLY));
        }
        onTelecom(() -> {
            if (call != null) {
                return;
            }
            TelecomManager tm = (TelecomManager) getSystemService(TELECOM_SERVICE);
            if (tm != null) {
                tm.acceptRingingCall();
            }
        });
    }

    private void reject() {
        final Call current = call;
        if (current == null) {
            scheduleFinish();
            return;
        }
        // The screen closes on the state change / onCallRemoved, not before, so
        // a slow reject never leaves a live call without a screen.
        DialerInCallService.markRejected(current);
        onTelecom(() -> current.reject(false, null));
    }

    // ---- quick reply --------------------------------------------------------

    private static final String[] QUICK_REPLIES = {
            "مشغول، هكلمك بعدين",
            "مش قادر أرد دلوقتي",
            "ابعتلي رسالة",
            "هكلمك أول ما أفضى"
    };

    private void showQuickReplies() {
        CharSequence[] items = new CharSequence[QUICK_REPLIES.length + 1];
        for (int i = 0; i < QUICK_REPLIES.length; i++) {
            items[i] = QUICK_REPLIES[i];
        }
        items[QUICK_REPLIES.length] = "اكتب رسالة...";
        new AlertDialog.Builder(this)
                .setTitle("رد برسالة")
                .setItems(items, (dialog, which) -> {
                    if (which == QUICK_REPLIES.length) {
                        askCustomReply();
                    } else {
                        replyAndReject(QUICK_REPLIES[which]);
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void askCustomReply() {
        final EditText input = new EditText(this);
        input.setHint("اكتب رسالتك");
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.DIM);
        input.setTextSize(15);
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        new AlertDialog.Builder(this)
                .setTitle("رد برسالة")
                .setView(input)
                .setPositiveButton("ابعت", (dialog, which) -> {
                    String text = input.getText().toString().trim();
                    if (!text.isEmpty()) {
                        replyAndReject(text);
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    /** Rejects the call and sends the message; without SEND_SMS it just rejects. */
    private void replyAndReject(String text) {
        final String number = shownNumber;
        final Call current = call;
        if (current != null) {
            DialerInCallService.markRejected(current);
            onTelecom(() -> current.reject(false, null));
        } else {
            scheduleFinish();
        }
        if (TextUtils.isEmpty(number)) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "المكالمة اترفضت — الرسالة محتاجة صلاحية إرسال الرسايل",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final String body = text;
        new Thread(() -> {
            try {
                SmsManager manager = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? getSystemService(SmsManager.class) : SmsManager.getDefault();
                if (manager == null) {
                    return;
                }
                manager.sendMultipartTextMessage(number, null,
                        manager.divideMessage(body), null, null);
                SentSms.add(InCallActivity.this, number, body, System.currentTimeMillis());
            } catch (Exception ignored) {
            }
        }, "quick-reply").start();
    }

    private void hangup() {
        final Call current = call;
        if (current == null) {
            scheduleFinish();
            return;
        }
        onTelecom(current::disconnect);
    }

    private void mergeCalls() {
        List<Call> calls = DialerInCallService.calls();
        if (calls == null || calls.size() < 2) {
            return;
        }
        final Call first = call;
        Call other = null;
        for (Call c : calls) {
            if (c != first) {
                other = c;
                break;
            }
        }
        if (first == null || other == null) {
            return;
        }
        final Call second = other;
        onTelecom(() -> first.conference(second));
        closePanel();
    }

    private void placeNewCall() {
        String num = dialed.toString().trim();
        if (num.isEmpty()) {
            return;
        }
        final Uri uri = Uri.parse("tel:" + Uri.encode(num));
        onTelecom(() -> {
            TelecomManager tm = (TelecomManager) getSystemService(TELECOM_SERVICE);
            if (tm != null) {
                // Telecom puts the call that is up now on hold by itself.
                tm.placeCall(uri, new Bundle());
            }
        });
        closePanel();
    }

    private void toggleMute() {
        // Flip the UI first so the button always answers the finger, then tell
        // Telecom from the worker thread.
        userTouchedAudio = true;
        muteButton.on = !muteButton.on;
        paintToggle(muteButton);
        final boolean want = muteButton.on;
        DialerInCallService svc = DialerInCallService.instance;
        if (svc != null) {
            onTelecom(() -> svc.setMuted(want));
        }
    }

    private void toggleSpeaker() {
        userTouchedAudio = true;
        speakerButton.on = !speakerButton.on;
        paintToggle(speakerButton);
        final boolean want = speakerButton.on;
        DialerInCallService svc = DialerInCallService.instance;
        if (svc != null) {
            onTelecom(() -> svc.setAudioRoute(want
                    ? CallAudioState.ROUTE_SPEAKER : CallAudioState.ROUTE_EARPIECE));
        }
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
        if (state == null) {
            return;
        }
        // Take the truth from Telecom instead of assuming what we asked for.
        boolean mute = state.isMuted();
        boolean loud = state.getRoute() == CallAudioState.ROUTE_SPEAKER;
        if (muteButton.on != mute) {
            muteButton.on = mute;
            paintToggle(muteButton);
        }
        if (speakerButton.on != loud) {
            speakerButton.on = loud;
            paintToggle(speakerButton);
        }
    }

    /** Swaps pre-built drawables; no allocation, no layout pass. */
    private void paintToggle(RoundButton button) {
        if (button == null) {
            return;
        }
        button.icon.setImageDrawable(button.on ? button.iconOn : button.iconOff);
        button.circle.setBackground(button.on ? button.ringOn : button.ringOff);
        button.label.setTextColor(button.on ? button.onColor : Ui.DIM);
    }

    private void onKey(char ch) {
        if (panelMode == MODE_DIAL) {
            if (dialed.length() < 20) {
                dialed.append(ch);
            }
            dtmfView.setText(dialed.toString());
            return;
        }
        sendDtmf(ch);
    }

    private void sendDtmf(char ch) {
        final Call current = call;
        if (current == null) {
            return;
        }
        dtmf.append(ch);
        dtmfView.setText(dtmf.toString());
        onTelecom(() -> {
            current.playDtmfTone(ch);
            handler.postDelayed(() -> onTelecom(current::stopDtmfTone), 180);
        });
    }

    private void openAddCall() {
        openPanel(MODE_DIAL);
    }

    private void toggleKeypad() {
        if (keypadPanel.getVisibility() == View.VISIBLE) {
            closePanel();
        } else {
            openPanel(MODE_DTMF);
        }
    }

    private void openPanel(int mode) {
        panelMode = mode;
        dtmf.setLength(0);
        dialed.setLength(0);
        dtmfView.setText("");
        dtmfFooter.setVisibility(mode == MODE_DTMF ? View.VISIBLE : View.GONE);
        dialFooter.setVisibility(mode == MODE_DIAL ? View.VISIBLE : View.GONE);
        keypadPanel.setVisibility(View.VISIBLE);
        identity.setVisibility(View.GONE);
    }

    private void closePanel() {
        keypadPanel.setVisibility(View.GONE);
        identity.setVisibility(View.VISIBLE);
        dtmf.setLength(0);
        dialed.setLength(0);
        dtmfView.setText("");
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
            closePanel();
            return;
        }
        Call current = call;
        if (current == null || current.getState() == Call.STATE_DISCONNECTED) {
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
        Handler h = telecom;
        telecom = null;
        if (h != null) {
            h.removeCallbacksAndMessages(null);
        }
        if (worker != null) {
            worker.quitSafely();
            worker = null;
        }
        super.onDestroy();
    }
}
