package com.hamada.dialer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

final class Ui {

    static final int BG = 0xFF05070D;
    static final int SURFACE = 0xFF0C1220;
    static final int CARD = 0xFF101828;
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
}
