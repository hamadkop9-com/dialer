package com.hamada.dialer;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * A small floating window for an active call, over whatever app is in front.
 *
 * It is an addition, never a replacement: the full call screen stays exactly as
 * it is, and this window hides itself while that screen is visible. Without the
 * «draw over other apps» permission it simply never appears and the app carries
 * on normally.
 */
final class CallOverlay {

    private static final String TAG = "CallOverlay";
    private static final CallOverlay INSTANCE = new CallOverlay();

    static CallOverlay get() {
        return INSTANCE;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateTime();
            if (view != null) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    private WindowManager wm;
    private View view;
    private TextView nameView;
    private TextView timeView;
    private WindowManager.LayoutParams params;
    private long startedAt = 0;
    /** A call is active, so the window is wanted. */
    private boolean wanted = false;
    /** The full call screen is in front, so the window steps aside. */
    private boolean fullScreenVisible = false;
    private Runnable onHangup;

    private CallOverlay() {
    }

    /** True when the app may draw over other apps. */
    static boolean canDraw(Context context) {
        try {
            return Settings.canDrawOverlays(context);
        } catch (Exception e) {
            return false;
        }
    }

    /** The call went active: show the window if the permission allows it. */
    void callStarted(Context context, String name, String number, Runnable onHangup) {
        this.onHangup = onHangup;
        this.startedAt = SystemClock.elapsedRealtime();
        this.wanted = true;
        build(context.getApplicationContext(), name, number);
        apply();
    }

    /** The call ended: the window goes away at once. */
    void callEnded() {
        wanted = false;
        apply();
        if (view != null && wm != null) {
            try {
                wm.removeView(view);
            } catch (Exception ignored) {
            }
            view = null;
        }
        handler.removeCallbacks(ticker);
    }

    /** The full call screen came to the front (or left it). */
    void setFullScreenVisible(boolean visible) {
        fullScreenVisible = visible;
        apply();
    }

    boolean isShowing() {
        return view != null;
    }

    // ---- window -------------------------------------------------------------

    private void apply() {
        boolean shouldShow = wanted && !fullScreenVisible && canDraw(currentContext);
        if (shouldShow && view == null) {
            attach();
        } else if (!shouldShow && view != null) {
            detach();
        }
    }

    private Context currentContext;

    private void build(Context app, String name, String number) {
        currentContext = app;
        if (view != null) {
            bind(name, number);
            return;
        }
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return;
        }

        LinearLayout card = new LinearLayout(app);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.glow(app, Ui.alpha(Ui.CARD, 0xF5), Ui.NEON, 22, 1.2f));
        int p = Ui.dp(app, 12);
        card.setPadding(p, Ui.dp(app, 8), p, Ui.dp(app, 8));

        LinearLayout texts = new LinearLayout(app);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        nameView = Ui.label(app, "", 14, Ui.TEXT);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        nameView.setGravity(Gravity.RIGHT);
        nameView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        nameView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        nameView.setMaxWidth(Ui.dp(app, 150));

        timeView = Ui.label(app, "00:00", 11, Ui.DIM);
        timeView.setSingleLine(true);
        timeView.setGravity(Gravity.RIGHT);
        timeView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        timeView.setTextDirection(View.TEXT_DIRECTION_LTR);
        timeView.setPadding(0, Ui.dp(app, 2), 0, 0);

        texts.addView(nameView);
        texts.addView(timeView);

        ImageView hangup = new ImageView(app);
        hangup.setImageDrawable(Glyphs.make(Glyphs.HANGUP, 0xFFFFFFFF));
        hangup.setBackground(Ui.round(app, Ui.RED, Ui.alpha(Ui.RED, 0xAA), 21));
        hangup.setPadding(Ui.dp(app, 10), Ui.dp(app, 10), Ui.dp(app, 10), Ui.dp(app, 10));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                Ui.dp(app, 42), Ui.dp(app, 42));
        hlp.setMarginStart(Ui.dp(app, 10));
        hangup.setLayoutParams(hlp);
        hangup.setOnClickListener(v -> {
            // No click tone here: nothing of ours may play while a call is up.
            if (onHangup != null) {
                onHangup.run();
            }
        });

        card.addView(texts);
        card.addView(hangup);
        bind(name, number);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Ui.dp(app, 12);
        params.y = Ui.dp(app, 80);

        // Dragging: the whole window follows the finger, kept inside the screen.
        card.setOnTouchListener(new View.OnTouchListener() {
            private int startX;
            private int startY;
            private float downX;
            private float downY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = params.x;
                        startY = params.y;
                        downX = event.getRawX();
                        downY = event.getRawY();
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        params.x = startX + (int) (event.getRawX() - downX);
                        params.y = startY + (int) (event.getRawY() - downY);
                        try {
                            wm.updateViewLayout(v, params);
                        } catch (Exception ignored) {
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        view = card;
    }

    private void bind(String name, String number) {
        if (nameView == null) {
            return;
        }
        String title = TextUtils.isEmpty(name) ? number : name;
        nameView.setText(TextUtils.isEmpty(title) ? "مكالمة" : title);
        updateTime();
    }

    private void updateTime() {
        if (timeView == null || startedAt == 0) {
            return;
        }
        long seconds = Math.max(0, (SystemClock.elapsedRealtime() - startedAt) / 1000);
        timeView.setText(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60));
    }

    private void attach() {
        if (view == null || wm == null) {
            return;
        }
        try {
            wm.addView(view, params);
            handler.removeCallbacks(ticker);
            handler.post(ticker);
            Log.d(TAG, "overlay shown");
        } catch (Exception e) {
            Log.d(TAG, "overlay failed: " + e);
            view = null;
        }
    }

    private void detach() {
        handler.removeCallbacks(ticker);
        if (view != null && wm != null) {
            try {
                wm.removeView(view);
            } catch (Exception ignored) {
            }
        }
        // Keep the view for the next attach only when a call is still running.
        if (!wanted) {
            view = null;
            nameView = null;
            timeView = null;
        }
        Log.d(TAG, "overlay hidden");
    }
}
