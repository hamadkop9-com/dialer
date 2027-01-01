package com.hamada.dialer;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.core.graphics.PathParser;

/**
 * Small vector icons drawn from path data (24x24 grid) so the UI needs no
 * bitmap assets. A glow is faked by painting the path a few times at growing
 * scale with low alpha, which reads as a soft halo on the dark background.
 */
final class Glyphs extends Drawable {

    static final String OUT = "M9,5v2h6.59L4,18.59 5.41,20 17,8.41V15h2V5z";
    static final String CALL = "M6.62,10.79c1.44,2.83 3.76,5.14 6.59,6.59l2.2,-2.2c0.27,-0.27 0.67,-0.36 1.02,-0.24c1.12,0.37 2.33,0.57 3.57,0.57c0.55,0 1,0.45 1,1L21,20c0,0.55 -0.45,1 -1,1c-9.39,0 -17,-7.61 -17,-17c0,-0.55 0.45,-1 1,-1h3.5c0.55,0 1,0.45 1,1c0,1.25 0.2,2.45 0.57,3.57c0.11,0.35 0.03,0.74 -0.25,1.02l-2.2,2.2z";
    static final String MISSED = "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z";
    static final String CHEVRON = "M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z";
    static final String BACK = "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z";
    static final String REFRESH = "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -8,8s3.57,8 8,8c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z";
    static final String SEARCH = "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z";
    static final String MORE = "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z";
    static final String STAR = "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z";
    static final String MIC_OFF = "M19,11h-1.7c0,0.74 -0.16,1.43 -0.43,2.05l1.23,1.23c0.56,-0.98 0.9,-2.09 0.9,-3.28zM12,4c1.1,0 2,0.9 2,2v5c0,0.1 -0.01,0.19 -0.02,0.29l2.02,2.02V6c0,-2.21 -1.79,-4 -4,-4 -1.86,0 -3.41,1.28 -3.86,3l1.71,1.71C9.98,5.73 10.9,4 12,4zM4.27,3L3,4.27l6.01,6.01V10c0,1.66 1.33,3 3,3 0.3,0 0.58,-0.05 0.85,-0.13l1.55,1.55c-0.73,0.33 -1.53,0.53 -2.4,0.53 -2.76,0 -5.3,-1.86 -5.3,-4.7H5.3c0,3.53 2.94,6.44 6.5,6.94V21h2.5v-3.9c0.62,-0.09 1.21,-0.25 1.76,-0.47L19.73,21 21,19.73 4.27,3z";
    static final String SPEAKER = "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z";
    static final String KEYPAD = "M12,19h2v2h-2V19zM12,15h2v2h-2V15zM12,11h2v2h-2V11zM8,19h2v2H8V19zM8,15h2v2H8V15zM8,11h2v2H8V11zM4,19h2v2H4V19zM4,15h2v2H4V15zM4,11h2v2H4V11zM4,7h16v2H4V7z";
    static final String HANGUP = "M12,9c-1.6,0 -3.15,0.25 -4.6,0.72v3.1c0,0.39 -0.23,0.74 -0.56,0.9 -0.98,0.49 -1.87,1.12 -2.66,1.85 -0.18,0.18 -0.43,0.28 -0.7,0.28 -0.28,0 -0.53,-0.11 -0.71,-0.29L0.29,13.08c-0.18,-0.17 -0.29,-0.42 -0.29,-0.7 0,-0.28 0.11,-0.53 0.29,-0.71C3.34,8.78 7.46,7 12,7s8.66,1.78 11.71,4.67c0.18,0.18 0.29,0.43 0.29,0.71 0,0.28 -0.11,0.53 -0.29,0.71l-2.48,2.48c-0.18,0.18 -0.43,0.29 -0.71,0.29 -0.27,0 -0.52,-0.1 -0.7,-0.28 -0.79,-0.74 -1.69,-1.36 -2.67,-1.85 -0.33,-0.16 -0.56,-0.5 -0.56,-0.9v-3.1C15.15,9.25 13.6,9 12,9z";
    static final String MESSAGE = "M20,2L4,2c-1.1,0 -1.99,0.9 -1.99,2L2,22l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2z";
    static final String SEND = "M2.01,21L23,12 2.01,3 2,10l15,2 -15,2z";
    static final String CALL_MERGE = "M17,20.41L18.41,19 15,15.59 13.59,17 17,20.41zM7.5,8H11v5.59L5.59,19 7,20.41l6,-6V8h3.5L12,3.5 7.5,8z";
    static final String PERSON_ADD = "M15,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM6,10L6,7L4,7v3L1,10v2h3v3h2v-3h3v-2L6,10zM15,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z";

    private final Path path;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean halo;

    private Glyphs(String data, int color, boolean halo) {
        this.path = PathParser.createPathFromPathData(data);
        this.paint.setStyle(Paint.Style.FILL);
        this.paint.setColor(color);
        this.halo = halo;
    }

    static Drawable make(String data, int color) {
        return new Glyphs(data, color, false);
    }

    static Drawable glow(String data, int color) {
        return new Glyphs(data, color, true);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0 || path == null) {
            return;
        }
        float s = Math.min(b.width(), b.height()) / 24f;
        canvas.save();
        canvas.translate(b.centerX() - 12f * s, b.centerY() - 12f * s);
        canvas.scale(s, s);
        if (halo) {
            int base = paint.getColor();
            float[] steps = {1.18f, 1.09f};
            int[] alphas = {0x1E, 0x33};
            for (int i = 0; i < steps.length; i++) {
                paint.setColor(Ui.alpha(base, alphas[i]));
                canvas.save();
                canvas.scale(steps[i], steps[i], 12f, 12f);
                canvas.drawPath(path, paint);
                canvas.restore();
            }
            paint.setColor(base);
        }
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    @Override
    public void setAlpha(int a) {
        paint.setAlpha(a);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        paint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
