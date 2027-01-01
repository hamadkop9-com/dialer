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
    static final String REFRESH = "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -8,8s3.57,8 8,8c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z";
    static final String SEARCH = "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z";
    static final String MORE = "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z";
    static final String STAR = "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z";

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
