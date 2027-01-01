package com.hamada.dialer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

final class Ui {

    static final int BG = 0xFF05070D;
    static final int SURFACE = 0xFF080C16;
    static final int CARD = 0xFF0A1322;
    static final int CARD_INNER = 0xFF070E1A;
    static final int NEON = 0xFF00E5FF;
    static final int TEXT = 0xFFE8F6FF;
    static final int DIM = 0xFF6E8CA0;
    static final int GREEN = 0xFF00FFA3;
    static final int RED = 0xFFFF2D6F;
    static final int LINE = 0x33FFFFFF;

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) {
            g.setStroke(dp(c, 1.2f), stroke);
        }
        return g;
    }

    static RippleDrawable touchable(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable body = round(c, fill, stroke, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), body, null);
    }

    static TextView label(Context c, String text, float size, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    static Button button(Context c, String text, float size, int textColor, int fill, int stroke) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(size);
        b.setTextColor(textColor);
        b.setBackground(round(c, fill, stroke, 14));
        int p = dp(c, 10);
        b.setPadding(p, p, p, p);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    // ---- neon glow ----------------------------------------------------------
    // The glow is drawn as a stack of translucent rounded strokes inside the
    // shape bounds (a layer-list built in code), so it works on every Android
    // version without images and without a software layer.

    static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static GradientDrawable panel(int fill, int radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        return g;
    }

    private static GradientDrawable disc(int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        return g;
    }

    private static GradientDrawable rim(Context c, int color, int radiusPx, float widthDp,
                                        int a, boolean oval) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(oval ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        g.setColor(Color.TRANSPARENT);
        if (!oval) {
            g.setCornerRadius(radiusPx);
        }
        g.setStroke(Math.max(1, dp(c, widthDp)), alpha(color, a));
        return g;
    }

    /** Rounded panel with a glowing rim in {@code color}. */
    static Drawable glow(Context c, int fill, int color, float radiusDp, float coreDp) {
        int r = dp(c, radiusDp);
        return new LayerDrawable(new Drawable[]{
                panel(fill, r),
                rim(c, color, r, coreDp * 4.4f, 0x12, false),
                rim(c, color, r, coreDp * 3.0f, 0x28, false),
                rim(c, color, r, coreDp * 1.9f, 0x4C, false),
                rim(c, color, r, coreDp, 0xE6, false)
        });
    }

    /** Dark circle with a glowing ring in {@code color}, for a call-type icon. */
    static Drawable ring(Context c, int color, float coreDp) {
        return new LayerDrawable(new Drawable[]{
                disc(CARD_INNER),
                rim(c, color, 0, coreDp * 4.2f, 0x10, true),
                rim(c, color, 0, coreDp * 2.8f, 0x24, true),
                rim(c, color, 0, coreDp * 1.8f, 0x46, true),
                rim(c, color, 0, coreDp, 0xE6, true)
        });
    }

    /** Thin glowing bar (the call-type stripe on the side of a row). */
    static Drawable bar(Context c, int color, float widthDp, float radiusDp) {
        int r = dp(c, radiusDp);
        return new LayerDrawable(new Drawable[]{
                panel(color, r),
                rim(c, color, r, widthDp * 2.6f, 0x1C, false),
                rim(c, color, r, widthDp * 1.6f, 0x33, false)
        });
    }

    /** Glowing underline used for the active bottom tab. */
    static Drawable underline(Context c, int color) {
        int r = dp(c, 2);
        return new LayerDrawable(new Drawable[]{
                panel(color, r),
                rim(c, color, r, 3.2f, 0x22, false),
                rim(c, color, r, 2.2f, 0x40, false),
                rim(c, color, r, 1.2f, 0x66, false)
        });
    }
}
